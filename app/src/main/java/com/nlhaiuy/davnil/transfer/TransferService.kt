package com.nlhaiuy.davnil.transfer

import com.nlhaiuy.davnil.data.Offline
import java.io.File
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.nlhaiuy.davnil.MainActivity
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.CredentialStore
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.HttpStatusException
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.safeFileName
import com.nlhaiuy.davnil.data.uniqueName
import com.nlhaiuy.davnil.ui.describe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 逐个执行传输队列。 */
class TransferService : JobService() {
    private var scope: CoroutineScope? = null
    private val running = mutableMapOf<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()
    /** 正在上传、还没出现在服务器列表里的名字，避免并行时重名。 */
    private val reserved = mutableMapOf<String, String>()
    private val reportedAt = ConcurrentHashMap<String, Long>()

    private var succeeded = 0
    private var failures = 0
    private val transfers get() = Transfers.get(this)
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onStartJob(params: JobParameters): Boolean {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "文件传输", NotificationManager.IMPORTANCE_LOW)
        )
        setNotification(params, NOTIFICATION, notification("准备传输", 0, -1), JOB_END_NOTIFICATION_POLICY_REMOVE)
        transfers.serviceRunning = true
        succeeded = 0
        failures = 0
        transfers.cancelRunning = { id ->
            running[id]?.cancel()
            calls[id]?.cancel()
        }
        val scope = MainScope().also { this.scope = it }
        scope.launch {
            while (true) {
                while (running.size < PARALLEL) {
                    val next = nextItem() ?: break
                    running[next.id] = launch { run(next.id) }
                }
                if (running.isEmpty()) break
                delay(300)
                running.filterValues { it.isCompleted }.keys.toList().forEach {
                    running.remove(it)
                    calls.remove(it)
                    reserved.remove(it)
                }
            }
            finish()
            summarize()
            jobFinished(params, false)
        }
        return true
    }

    /** 队列跑完后留一条结果通知。 */
    private fun summarize() {
        if (succeeded == 0 && failures == 0) return
        val text = listOfNotNull(
            "$succeeded 个完成".takeIf { succeeded > 0 },
            "$failures 个失败，可在传输页重试".takeIf { failures > 0 },
        ).joinToString("，")
        notifications.notify(
            SUMMARY,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_file)
                .setContentTitle(if (failures > 0) "传输结束" else "传输完成")
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(open())
                .build(),
        )
    }

    private fun open() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    /** 小文件可以同时传几个，大文件单独传。 */
    private fun nextItem(): Transfer? {
        val items = transfers.items.value
        val active = items.filter { it.id in running }
        fun small(item: Transfer) = item.total in 0..SMALL
        return items.firstOrNull { item ->
            item.status == Status.QUEUED && item.id !in running &&
                (active.isEmpty() || (small(item) && active.all(::small))) &&
                // 同一个离线文件不能同时写两份
                !(item.offline && active.any { it.offline && it.remote == item.remote })
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        calls.values.forEach { it.cancel() }
        scope?.cancel()
        finish()
        val byUser = params.stopReason == JobParameters.STOP_REASON_USER
        // 应用自己取消（切换网络条件）时稍后按新条件重排
        val byApp = params.stopReason == JobParameters.STOP_REASON_CANCELLED_BY_APP
        transfers.items.value.filter { it.status == Status.RUNNING }.forEach { item ->
            transfers.change(item.id) {
                if (byUser) it.copy(status = Status.FAILED, error = "已停止")
                else it.copy(status = Status.QUEUED)
            }
        }
        if (byApp) mainExecutor.execute { transfers.schedule() }
        return !byUser && !byApp
    }

    private fun finish() {
        transfers.serviceRunning = false
        transfers.cancelRunning = null
        running.clear()
        calls.clear()
        reserved.clear()
    }

    private suspend fun run(id: String) {
        transfers.change(id) { it.copy(status = Status.RUNNING, error = null) }
        var attempt = 0
        var reached = 0L
        while (true) try {
            val account = CredentialStore(this).load() ?: throw IOException("未登录")
            val client = WebDavClient(account)
            val http = client.http.newBuilder()
                // 大文件上传结束后服务器可能处理较久
                .readTimeout(3, TimeUnit.MINUTES)
                .writeTimeout(3, TimeUnit.MINUTES)
                .build()
            val item = transfers.find(id) ?: return
            if (item.upload) upload(client, http, item) else download(client, http, item)
            transfers.change(id) { it.copy(status = Status.DONE, done = it.total.coerceAtLeast(it.done)) }
            succeeded++
            if (item.upload) {
                transfers.deleteStagedCopy(item)
                transfers.uploadFinished()
            }
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 取消引起的网络异常不算失败
            coroutineContext.ensureActive()
            Diagnostics.record("传输", "${e.javaClass.simpleName}: ${e.message}")
            val item = transfers.find(id) ?: return
            // 下载能续传：比上次多收到了数据，就重新计次
            if (!item.upload && item.done > reached) {
                reached = item.done
                attempt = 0
            }
            if (attempt < RETRY_DELAYS.size && retryable(e, item.upload)) {
                val wait = RETRY_DELAYS[attempt++]
                transfers.change(id) { it.copy(error = "${describe(e)}，$wait 秒后重试") }
                // 这期间断网超过任务要求时，系统会停掉任务，联网后重新排队
                delay(wait * 1000)
                transfers.change(id) { it.copy(error = null) }
            } else {
                failures++
                transfers.change(id) { it.copy(status = Status.FAILED, error = describe(e)) }
                return
            }
        }
    }

    private suspend fun upload(client: WebDavClient, http: OkHttpClient, item: Transfer) {
        val source = Uri.parse(item.local)
        var name = item.name
        // 首次上传避开同名文件；重试时目标处可能是自己传了一半的文件
        if (!item.started) {
            val listed = client.list(item.remote).map { it.name }.toSet()
            val pending = reserved.filterKeys { it != item.id }.values
                .filter { it.startsWith(item.remote + "\n") }.map { it.substringAfter('\n') }
            name = uniqueName(name, listed + pending)
            reserved[item.id] = item.remote + "\n" + name
            transfers.change(item.id) { it.copy(name = name, started = true) }
        }
        val type = mimeType(name).toMediaTypeOrNull()
        val body = object : RequestBody() {
            override fun contentType() = type
            override fun contentLength() = item.total
            override fun writeTo(sink: BufferedSink) {
                val input = contentResolver.openInputStream(source) ?: throw IOException("无法读取源文件")
                input.use {
                    val buffer = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                        sent += count
                        report(item.id, name, sent, item.total)
                    }
                }
            }
        }
        val request = client.request(client.child(item.remote, name))
            .put(body)
            .apply { if (!item.started) header("If-None-Match", "*") }
            .build()
        execute(item.id, http, request) { code, _ ->
            if (code == 412) {
                // 刚好出现了同名文件：下次换一个名字
                transfers.change(item.id) { it.copy(started = false) }
            }
            if (code !in listOf(200, 201, 204)) throw HttpStatusException(code)
        }
    }

    private suspend fun download(client: WebDavClient, http: OkHttpClient, item: Transfer) {
        var target = if (item.offline) {
            Offline.part(this, item.remote).takeIf { it.isFile }?.let(Uri::fromFile)
        } else item.local?.let(Uri::parse)
        var offset = 0L
        if (target != null) {
            // 上次的半成品可能已被系统清理
            offset = runCatching {
                contentResolver.openFileDescriptor(target!!, "r")!!.use { it.statSize }
            }.getOrElse { target = null; 0L }
        }
        val destination = target ?: if (item.offline) {
            // 先写到 .part，完整后再改名
            Offline.folder(this).mkdirs()
            Uri.fromFile(Offline.part(this, item.remote))
        } else createDownload(item.name, item.folder).also { uri ->
            transfers.change(item.id) { it.copy(local = uri.toString()) }
        }
        // 内容已完整时再请求续传只会得到 416
        if (offset > 0 && offset == item.total && item.etag != null) offset = 0
        val request = client.request(item.remote.toHttpUrl())
            .header("Accept-Encoding", "identity")
            .apply {
                if (offset > 0 && item.etag != null) {
                    header("Range", "bytes=$offset-")
                    header("If-Range", item.etag)
                }
            }
            .build()
        execute(item.id, http, request) { code, response ->
            if (code != 200 && code != 206) throw HttpStatusException(code)
            val resumed = code == 206
            if (resumed && response.header("Content-Range")?.startsWith("bytes $offset-") != true) {
                throw IOException("服务器返回的续传位置不对")
            }
            // 弱 ETag 不能用于续传
            val etag = response.header("ETag")?.takeUnless { it.startsWith("W/") }
            var received = if (resumed) offset else 0L
            val length = response.body.contentLength()
            val total = if (length >= 0) received + length else item.total
            mainExecutor.execute { transfers.change(item.id) { it.copy(etag = etag, total = total) } }
            val output = contentResolver.openOutputStream(destination, if (resumed) "wa" else "wt")
                ?: throw IOException("无法写入下载目录")
            output.use { sink ->
                val input = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    sink.write(buffer, 0, count)
                    received += count
                    report(item.id, item.name, received, total)
                }
            }
        }
        if (item.offline) {
            val part = File(destination.path!!)
            if (!part.renameTo(Offline.target(this, item.remote))) throw IOException("无法保存离线文件")
            Offline.record(this, item.remote, item.name)
        } else {
            contentResolver.update(
                destination, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null,
            )
        }
    }

    private fun createDownload(name: String, folder: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeFileName(name))
            put(MediaStore.Downloads.MIME_TYPE, mimeType(name))
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/davnil/$folder".trimEnd('/'))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建下载文件")
    }

    private suspend fun execute(
        id: String,
        http: OkHttpClient,
        request: Request,
        handle: (Int, okhttp3.Response) -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            val newCall = http.newCall(request)
            calls[id] = newCall
            coroutineContext.ensureActive()
            newCall.execute().use { handle(it.code, it) }
        }

    private fun mimeType(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    /** 从 IO 线程调用；限制刷新频率。 */
    private fun report(id: String, name: String, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        // 并行时各项分别节流会刷新过密，这里按项记录
        if (now - (reportedAt[id] ?: 0) < 500) return
        reportedAt[id] = now
        mainExecutor.execute {
            if (transfers.find(id)?.status != Status.RUNNING) return@execute
            transfers.change(id, persist = false) { it.copy(done = done) }
            notifications.notify(NOTIFICATION, notification(name, done, total))
        }
    }

    private fun notification(title: String, done: Long, total: Long): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_file)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total <= 0)
            .setContentIntent(open())
            .build()

    private companion object {
        const val CHANNEL = "transfer"
        const val NOTIFICATION = 100
        const val SUMMARY = 101
        const val PARALLEL = 3
        const val SMALL = 20L * 1024 * 1024
    }
}
