package com.nlhaiuy.davnil.data

import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.coroutineContext

/**
 * 只读地检测服务器支持哪些功能。
 * 结果会被用户复制给别人看，所以不写入账户、地址和文件名。
 */
object ServerCheck {
    /** 公开资料没给缩略图的参数名，逐个尝试常见写法。 */
    private val THUMBNAIL_FORMS = listOf(
        "?width=200&height=200", "?width=200", "?w=200&h=200", "?maxwidth=200&maxheight=200",
        "?size=200x200", "?thumbnail=200x200", "?x=200&y=200", ";width=200;height=200",
    )
    private const val MAX_FOLDERS = 40

    suspend fun run(client: WebDavClient, progress: (String) -> Unit = {}): String {
        val report = StringBuilder("davnil 服务器检测\n")

        suspend fun step(title: String, check: suspend () -> String) {
            progress(title)
            val result = try {
                withContext(Dispatchers.IO) { check() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                "出错（${e.javaClass.simpleName}）"
            }
            report.append("\n【").append(title).append("】\n").append(result).append('\n')
        }

        step("协议") {
            val request = client.request(client.root).method("OPTIONS", null).build()
            client.http.newCall(request).execute().use {
                "OPTIONS ${it.code}，DAV: ${it.header("DAV") ?: "无"}"
            }
        }
        step("空间用量") { quota(client) }
        step("快照") { snapshots(client) }

        var image: DavEntry? = null
        var video: DavEntry? = null
        step("查找测试文件") {
            val queue = ArrayDeque(listOf(client.root.toString()))
            var folders = 0
            while (queue.isNotEmpty() && folders < MAX_FOLDERS && (image == null || video == null)) {
                coroutineContext.ensureActive()
                val entries = client.list(queue.removeFirst())
                folders++
                // 太小的图片看不出缩略图是否生效
                if (image == null) image = entries.firstOrNull {
                    it.name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg") && (it.size ?: 0) > 200_000
                }
                if (video == null) video = entries.firstOrNull { it.isVideo && (it.size ?: 0) > 0 }
                entries.filter { it.isDirectory && !it.name.startsWith(".") }.forEach { queue.add(it.url) }
            }
            "看了 $folders 个文件夹，图片：${image?.let { "有" } ?: "无"}，视频：${video?.let { "有" } ?: "无"}"
        }
        step("图片缩略图") {
            val target = image ?: return@step "没有大于 200 KB 的 JPG，未检测"
            thumbnails(client, target)
        }
        step("视频分段读取") {
            val target = video ?: return@step "没有视频，未检测"
            val request = client.request(target.url.toHttpUrl()).header("Range", "bytes=0-1").build()
            client.http.newCall(request).execute().use {
                "返回 ${it.code}，Content-Range: ${if (it.header("Content-Range") != null) "有" else "无"}"
            }
        }
        return report.toString()
    }

    private fun propfind(client: WebDavClient, url: HttpUrl, depth: Int, body: String): Request =
        client.request(url)
            .method("PROPFIND", body.toRequestBody())
            .header("Depth", depth.toString())
            .header("Content-Type", "application/xml; charset=utf-8")
            .build()

    private fun quota(client: WebDavClient): String {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop>""" +
            "<d:quota-used-bytes/><d:quota-available-bytes/></d:prop></d:propfind>"
        client.http.newCall(propfind(client, client.root, 0, body)).execute().use { response ->
            if (response.code != 207) return "返回 ${response.code}"
            val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(response.body.byteStream())
            fun value(name: String) =
                document.getElementsByTagNameNS("DAV:", name).item(0)?.textContent?.trim()?.toLongOrNull()
            return "已用：${value("quota-used-bytes") ?: "无"}，可用：${value("quota-available-bytes") ?: "无"}（字节）"
        }
    }

    private suspend fun snapshots(client: WebDavClient): String {
        val folder = client.root.newBuilder()
            .addPathSegment(".zfs").addPathSegment("snapshot").addPathSegment("").build()
        val entries = try {
            client.list(folder.toString())
        } catch (e: HttpStatusException) {
            return "无法访问（${e.code}）"
        }
        val names = entries.filter { it.isDirectory }.map { it.name }.sorted()
        if (names.isEmpty()) return "可以访问，但是空的"
        val inside = client.list(entries.first { it.name == names.last() }.url)
        return "可以访问，共 ${names.size} 个\n最早：${names.first()}\n最新：${names.last()}\n" +
            "最新快照内有 ${inside.size} 项"
    }

    private suspend fun thumbnails(client: WebDavClient, image: DavEntry): String {
        val original = image.size ?: 0
        val lines = mutableListOf("原图 $original 字节")
        for (form in THUMBNAIL_FORMS) {
            coroutineContext.ensureActive()
            val request = client.request((image.url + form).toHttpUrl())
                .header("Accept-Encoding", "identity")
                .build()
            val line = client.http.newCall(request).execute().use { response ->
                val length = response.body.contentLength()
                when {
                    !response.isSuccessful -> "返回 ${response.code}"
                    length >= original -> "原图"
                    else -> {
                        // 长度未知时最多读到原图大小
                        val source = response.body.source()
                        if (source.request(original)) "原图" else {
                            val bytes = source.buffer.readByteArray()
                            "缩小到 ${bytes.size} 字节${dimensions(bytes)}"
                        }
                    }
                }
            }
            lines += "$form → $line"
        }
        return lines.joinToString("\n")
    }

    private fun dimensions(bytes: ByteArray): String = runCatching {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth > 0) "，${options.outWidth}×${options.outHeight}" else "，不是图片"
    }.getOrDefault("")
}
