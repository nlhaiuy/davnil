package com.nlhaiuy.davnil.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.BufferedSink
import java.io.IOException

/** 只在快照里还能找到的项目。entry 指向快照内的只读副本。 */
data class Deleted(val entry: DavEntry, val snapshotTime: String)

private val snapshotStamp = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}h\\d{2}")

/**
 * 对比各个快照和现在的目录，找出删除、改名或移走的项目。
 * 同名项目取最新的那份快照。
 */
suspend fun findDeleted(
    client: WebDavClient,
    directory: String,
    progress: (done: Int, total: Int) -> Unit = { _, _ -> },
): List<Deleted> = coroutineScope {
    val rootSize = client.root.pathSegments.count { it.isNotEmpty() }
    val below = directory.toHttpUrl().pathSegments.filter { it.isNotEmpty() }.drop(rootSize)
    val base = client.root.newBuilder()
        .addPathSegment(".zfs").addPathSegment("snapshot").addPathSegment("").build()
    // 名称前缀分每日和每几小时两种，要按时间而不是按名称排
    val snapshots = client.list(base.toString())
        .filter { it.isDirectory }
        .map { it to (snapshotStamp.find(it.name)?.value ?: "") }
        .sortedByDescending { it.second }
    val gate = Semaphore(4)
    var done = 0
    val listings = snapshots.map { (snapshot, time) ->
        async {
            val folder: HttpUrl = snapshot.url.toHttpUrl().newBuilder().apply {
                removePathSegment(snapshot.url.toHttpUrl().pathSize - 1)
                below.forEach { addPathSegment(it) }
                addPathSegment("")
            }.build()
            val entries = gate.withPermit {
                try {
                    client.list(folder.toString())
                } catch (e: HttpStatusException) {
                    // 那时还没有这个文件夹
                    if (e.code == 404) emptyList() else throw e
                }
            }
            synchronized(gate) { progress(++done, snapshots.size) }
            time to entries
        }
    }.awaitAll()
    val present = client.list(directory).mapTo(HashSet()) { it.name }
    val found = LinkedHashMap<String, Deleted>()
    for ((time, entries) in listings) {
        for (entry in entries) {
            if (entry.name !in present) found.getOrPut(entry.name) { Deleted(entry, time) }
        }
    }
    found.values.sortedWith(compareBy(EntryOrder) { it.entry })
}

/** 从快照复制回原来的文件夹，不覆盖同名项目。 */
suspend fun restore(client: WebDavClient, item: Deleted, directory: String) {
    try {
        client.copy(item.entry, directory)
    } catch (e: HttpStatusException) {
        // 服务器不肯直接复制快照里的文件时，读出来再传回去
        if (item.entry.isDirectory || e.code !in listOf(403, 405, 409, 501, 502)) throw e
        reupload(client, item.entry, directory)
    }
}

private suspend fun reupload(client: WebDavClient, source: DavEntry, directory: String) =
    withContext(Dispatchers.IO) {
        client.http.newCall(client.request(source.url.toHttpUrl()).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val length = response.body.contentLength()
            val body = object : RequestBody() {
                override fun contentType(): MediaType? = null
                override fun contentLength() = length
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    sink.writeAll(response.body.source())
                }
            }
            val request = client.request(client.child(directory, source.name))
                .put(body)
                .header("If-None-Match", "*")
                .build()
            client.http.newCall(request).execute().use {
                if (it.code !in listOf(200, 201, 204)) throw HttpStatusException(it.code)
            }
        }
    }
