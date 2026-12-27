package com.nlhaiuy.davnil.transfer

import com.nlhaiuy.davnil.data.Offline
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.provider.OpenableColumns
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Diagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Status { QUEUED, RUNNING, DONE, FAILED }

data class Transfer(
    val id: String = UUID.randomUUID().toString(),
    val upload: Boolean,
    val name: String,
    /** 下载：远端文件地址；上传：目标目录地址。 */
    val remote: String,
    /** 上传：源文件；下载：开始后创建的目标文件。 */
    val local: String? = null,
    val total: Long = -1,
    val done: Long = 0,
    val status: Status = Status.QUEUED,
    val error: String? = null,
    /** 下载续传时校验远端文件是否变化。 */
    val etag: String? = null,
    /** 上传是否已经向服务器写过数据。 */
    val started: Boolean = false,
    /** 下载文件夹时，相对 Download/davnil 的子目录。 */
    val folder: String = "",
    /** 下载到应用内供离线使用。 */
    val offline: Boolean = false,
)

/** 名称和大小已经知道的手机文件。 */
internal class LocalFile(val uri: Uri, val name: String, val size: Long)

/** 传输队列。只在主线程修改，持久化后应用被回收也不丢。 */
class Transfers private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("transfers", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items = _items.asStateFlow()
    private val _uploadsFinished = MutableStateFlow(0)
    val uploadsFinished = _uploadsFinished.asStateFlow()

    /** 正在运行的任务注册在这里，用于取消当前项。 */
    internal var cancelRunning: ((String) -> Unit)? = null
    internal var serviceRunning = false

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifiOnly", false)
        set(value) {
            prefs.edit().putBoolean("wifiOnly", value).apply()
            // 按新的网络条件重新安排
            context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
            if (!serviceRunning) schedule()
        }

    fun download(entries: List<DavEntry>) = add(
        entries.filter { !it.isDirectory }.map {
            Transfer(upload = false, name = it.name, remote = it.url, total = it.size ?: -1)
        }
    )

    fun downloadTree(files: List<Pair<DavEntry, String>>) = add(
        files.map { (entry, folder) ->
            Transfer(
                upload = false, name = entry.name, remote = entry.url, total = entry.size ?: -1, folder = folder,
            )
        }
    )

    fun saveOffline(entries: List<DavEntry>) {
        val urls = entries.mapTo(HashSet()) { it.url }
        _items.update { list -> list.filterNot { it.offline && it.status == Status.FAILED && it.remote in urls } }
        add(entries.filter { entry ->
            !entry.isDirectory && Offline.file(context, entry.url, entry.size) == null &&
                // 已经在队列里的不重复添加
                _items.value.none { it.offline && it.remote == entry.url && it.status != Status.DONE }
        }.distinctBy { it.url }.map {
            Transfer(upload = false, name = it.name, remote = it.url, total = it.size ?: -1, offline = true)
        })
    }

    /** 删除为分享上传复制的临时文件。 */
    internal fun deleteStagedCopy(item: Transfer) {
        if (!item.upload) return
        val uri = Uri.parse(item.local ?: return)
        if (uri.scheme != "file") return
        val file = File(uri.path ?: return)
        if (file.parentFile?.parentFile == File(context.filesDir, "shared")) file.parentFile?.deleteRecursively()
    }

    fun upload(files: List<Uri>, directory: String) = add(
        files.map { uri ->
            // 应用重启后仍能读取源文件
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            var size = if (uri.scheme == "file") File(uri.path!!).length() else -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) cursor.getString(n)?.let { name = it }
                    if (s >= 0 && !cursor.isNull(s)) size = cursor.getLong(s)
                }
            }
            Transfer(upload = true, name = name, remote = directory, local = uri.toString(), total = size)
        }
    )

    /** 文件夹扫描时已读到名称和大小，授权也覆盖整个文件夹，不必在主线程上逐个查询。 */
    internal fun uploadListed(files: List<LocalFile>, directory: String) = add(
        files.map {
            Transfer(upload = true, name = it.name, remote = directory, local = it.uri.toString(), total = it.size)
        }
    )

    private fun add(new: List<Transfer>) {
        _items.update { it + new }
        save()
        schedule()
    }

    fun retry(id: String) {
        change(id) { it.copy(status = Status.QUEUED, error = null) }
        schedule()
    }

    fun remove(id: String) {
        val item = find(id) ?: return
        cancelRunning?.invoke(id)
        deleteStagedCopy(item)
        _items.update { list -> list.filterNot { it.id == id } }
        // 未下载完的文件不保留
        if (item.offline) {
            if (item.status != Status.DONE) Offline.part(context, item.remote).delete()
        } else if (!item.upload && item.status != Status.DONE) item.local?.let {
            runCatching { context.contentResolver.delete(Uri.parse(it), null, null) }
        }
        save()
    }

    fun retryFailed() {
        _items.update { list ->
            list.map { if (it.status == Status.FAILED) it.copy(status = Status.QUEUED, error = null) else it }
        }
        save()
        schedule()
    }

    fun clearFinished() {
        _items.update { list -> list.filterNot { it.status == Status.DONE } }
        save()
    }

    fun clear() {
        _items.value.forEach { remove(it.id) }
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    fun find(id: String): Transfer? = _items.value.firstOrNull { it.id == id }

    internal fun change(id: String, persist: Boolean = true, change: (Transfer) -> Transfer) {
        _items.update { list -> list.map { if (it.id == id) change(it) else it } }
        if (persist) save()
    }

    internal fun uploadFinished() = _uploadsFinished.update { it + 1 }

    /** 用户发起的数据传输任务，只能在应用处于前台时安排。 */
    fun schedule() {
        // 同一 ID 重复安排会打断正在运行的任务
        if (serviceRunning || _items.value.none { it.status == Status.QUEUED }) return
        val network = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            // 默认要求不是 VPN，开着代理时任务会一直排队
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .apply { if (wifiOnly) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
            .build()
        val bytes = _items.value.filter { it.status == Status.QUEUED }.sumOf { it.total.coerceAtLeast(0) }
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, TransferService::class.java))
            .setUserInitiated(true)
            .setRequiredNetwork(network)
            .setEstimatedNetworkBytes(bytes, bytes)
            .build()
        if (context.getSystemService(JobScheduler::class.java).schedule(job) != JobScheduler.RESULT_SUCCESS) {
            Diagnostics.record("传输", "系统拒绝安排传输任务")
        }
    }

    /** 任务还没开始时说明原因；正在运行时返回 null。 */
    fun waitingReason(): String? {
        if (serviceRunning) return null
        return when (val reason = context.getSystemService(JobScheduler::class.java).getPendingJobReason(JOB_ID)) {
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_CONNECTIVITY ->
                if (wifiOnly) "正在等待 Wi-Fi（可在设置中更改）" else "正在等待网络连接"
            JobScheduler.PENDING_JOB_REASON_BACKGROUND_RESTRICTION ->
                "系统限制了后台活动，请在系统设置里允许 davnil 后台运行"
            JobScheduler.PENDING_JOB_REASON_EXECUTING -> null
            JobScheduler.PENDING_JOB_REASON_INVALID_JOB_ID -> "任务没有安排成功，请重新打开本页"
            else -> "系统暂未开始任务（原因代码 $reason）"
        }
    }

    private fun save() {
        val array = JSONArray()
        _items.value.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id).put("upload", it.upload).put("name", it.name).put("remote", it.remote)
                    .put("local", it.local).put("total", it.total).put("done", it.done)
                    .put("status", it.status.name).put("error", it.error).put("etag", it.etag)
                    .put("started", it.started).put("folder", it.folder).put("offline", it.offline)
            )
        }
        prefs.edit().putString("items", array.toString()).apply()
    }

    private fun load(): List<Transfer> = runCatching {
        val array = JSONArray(prefs.getString("items", "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            fun text(key: String) = if (o.has(key)) o.getString(key) else null
            val status = Status.valueOf(o.getString("status"))
            Transfer(
                id = o.getString("id"), upload = o.getBoolean("upload"), name = o.getString("name"),
                remote = o.getString("remote"), local = text("local"), total = o.getLong("total"),
                done = o.getLong("done"),
                // 上次运行中被中断的任务重新排队
                status = if (status == Status.RUNNING) Status.QUEUED else status,
                error = text("error"), etag = text("etag"), started = o.getBoolean("started"),
                folder = o.optString("folder"),
                offline = o.optBoolean("offline"),
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val JOB_ID = 1

        @Volatile
        private var instance: Transfers? = null

        fun get(context: Context): Transfers = instance ?: synchronized(this) {
            instance ?: Transfers(context.applicationContext).also { instance = it }
        }
    }
}
