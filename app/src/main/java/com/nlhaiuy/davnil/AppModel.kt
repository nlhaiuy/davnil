package com.nlhaiuy.davnil

import android.os.SystemClock
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.player.AudioCache
import com.nlhaiuy.davnil.data.ListingStore
import com.nlhaiuy.davnil.data.Places
import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.nlhaiuy.davnil.data.Account
import com.nlhaiuy.davnil.data.Category
import com.nlhaiuy.davnil.data.scan
import com.nlhaiuy.davnil.ui.describe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.nlhaiuy.davnil.data.CredentialStore
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.SortBy
import com.nlhaiuy.davnil.data.safeFileName
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

/** 整个应用共用的状态：当前账户、目录缓存、播放进度。 */
class AppModel(application: Application) : AndroidViewModel(application) {
    private val store = CredentialStore(application)
    private val positions = application.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val listings = ConcurrentHashMap<String, List<DavEntry>>()
    private val disk = ListingStore(application.filesDir.resolve("listings"))
    val places = Places(application)

    private val _client = MutableStateFlow(store.load()?.let(::WebDavClient))
    val client = _client.asStateFlow()

    private val settings = application.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // 磁盘缓存整个应用只能有一个实例
    private val imageDisk = DiskCache.Builder()
        .directory(application.cacheDir.resolve("images").toOkioPath())
        .maxSizeBytes(512L * 1024 * 1024)
        .build()
    private var loader: Pair<WebDavClient, ImageLoader>? = null

    fun imageLoader(client: WebDavClient): ImageLoader {
        loader?.let { if (it.first === client) return it.second }
        val context = getApplication<Application>()
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { client.authorizedHttp }))
                add(AnimatedImageDecoder.Factory())
            }
            .diskCache(imageDisk)
            .crossfade(true)
            .build()
            .also { loader = client to it }
    }

    var gridView: Boolean
        get() = settings.getBoolean("grid", false)
        set(value) = settings.edit().putBoolean("grid", value).apply()

    var meteredThumbnails: Boolean
        get() = settings.getBoolean("meteredThumbnails", true)
        set(value) = settings.edit().putBoolean("meteredThumbnails", value).apply()

    var meteredVideoWarning: Boolean
        get() = settings.getBoolean("meteredVideoWarning", true)
        set(value) = settings.edit().putBoolean("meteredVideoWarning", value).apply()

    private val _theme = MutableStateFlow(ThemeMode.entries.getOrElse(settings.getInt("theme", 0)) { ThemeMode.SYSTEM })
    val theme = _theme.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        settings.edit().putInt("theme", mode.ordinal).apply()
        _theme.value = mode
    }

    var appLock: Boolean
        get() = settings.getBoolean("lock", false)
        set(value) = settings.edit().putBoolean("lock", value).apply()

    private val _locked = MutableStateFlow(appLock)
    val locked = _locked.asStateFlow()
    private var leftAt = 0L

    fun onLeave() {
        // 进画中画后再退到后台时，保留最早离开的时间
        if (leftAt == 0L) leftAt = SystemClock.elapsedRealtime()
    }

    /** 离开超过 30 秒再回来需要解锁。 */
    fun onReturn() {
        if (appLock && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > 30_000) _locked.value = true
        leftAt = 0
    }

    fun unlock() {
        leftAt = 0
        _locked.value = false
    }

    var sortBy: SortBy
        get() = SortBy.entries.getOrElse(settings.getInt("sort", 0)) { SortBy.NAME }
        set(value) = settings.edit().putInt("sort", value.ordinal).apply()

    /** 图片缓存加字幕、字体缓存的字节数。 */
    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) {
        val extra = listOf("subtitles", "fonts", "video-thumbs").sumOf { name ->
            getApplication<Application>().cacheDir.resolve(name).walk().filter { it.isFile }.sumOf { it.length() }
        }
        imageDisk.size + extra
    }

    suspend fun clearCache() {
        loader?.second?.memoryCache?.clear()
        withContext(Dispatchers.IO) {
            imageDisk.clear()
            listOf("subtitles", "fonts", "video-thumbs").forEach {
                getApplication<Application>().cacheDir.resolve(it).deleteRecursively()
            }
        }
    }

    private val _shared = MutableStateFlow(emptyList<File>())
    val shared = _shared.asStateFlow()

    /** 分享来的文件先复制到应用内：对方给的读取权限只在短时间内有效。 */
    fun acceptShare(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        var name: String? = null
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) name = it.getString(0) }
                        val safe = safeFileName(name ?: uri.lastPathSegment ?: "file")
                        val folder = context.filesDir.resolve("shared/${UUID.randomUUID()}").apply { mkdirs() }
                        val file = folder.resolve(safe)
                        context.contentResolver.openInputStream(uri)!!.use { input ->
                            file.outputStream().use { input.copyTo(it) }
                        }
                        file
                    }.getOrNull()
                }
            }
            _shared.value += files
        }
    }

    fun uploadShared(directory: String) {
        Transfers.get(getApplication()).upload(_shared.value.map(Uri::fromFile), directory)
        _shared.value = emptyList()
    }

    fun discardShared() {
        _shared.value.forEach { it.parentFile?.deleteRecursively() }
        _shared.value = emptyList()
    }

    data class Categories(
        val files: List<DavEntry> = emptyList(),
        val scannedAt: Long = 0,
        val scanning: Boolean = false,
        val folders: Int = 0,
        val failed: Int = 0,
        val truncated: Boolean = false,
        val error: String? = null,
    )

    private val _categories = MutableStateFlow(Categories())
    val categories = _categories.asStateFlow()
    private var scanJob: Job? = null
    private val scanPrefs = application.getSharedPreferences("categories", Context.MODE_PRIVATE)

    /** 分类里的文件当作一个"目录"缓存起来，看图页按它左右翻。 */
    fun categoryKey(category: Category) = "category:${category.name}"

    /** 不强制时先用上次的结果，超过一天才重新扫描。 */
    fun scanCategories(client: WebDavClient, force: Boolean) {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            if (_categories.value.scannedAt == 0L) {
                val saved = withContext(Dispatchers.IO) { disk.load("category:all") }
                if (saved != null) _categories.value = Categories(
                    saved, scanPrefs.getLong("at", 0), failed = scanPrefs.getInt("failed", 0),
                    truncated = scanPrefs.getBoolean("truncated", false),
                )
            }
            val age = System.currentTimeMillis() - _categories.value.scannedAt
            if (!force && age < 24 * 3600_000L) return@launch
            _categories.value = _categories.value.copy(scanning = true, folders = 0, error = null)
            try {
                val result = scan(client.root.toString(), { refresh(client, it) }) {
                    _categories.value = _categories.value.copy(folders = it)
                }
                val now = System.currentTimeMillis()
                _categories.value = Categories(
                    result.files, now, folders = result.folders, failed = result.failed, truncated = result.truncated,
                )
                withContext(Dispatchers.IO) {
                    disk.save("category:all", result.files)
                    Category.entries.forEach { category ->
                        listings.remove(categoryKey(category))
                        disk.save(categoryKey(category), result.files.filter(category::matches))
                    }
                }
                scanPrefs.edit().putLong("at", now).putInt("failed", result.failed)
                    .putBoolean("truncated", result.truncated).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _categories.value = _categories.value.copy(scanning = false, error = describe(e))
            }
        }
    }

    /** 在目录及子目录中按名称搜索，最多扫描 500 个文件夹。 */
    suspend fun search(client: WebDavClient, directory: String, query: String): List<DavEntry> {
        val found = mutableListOf<DavEntry>()
        val pending = ArrayDeque(listOf(directory))
        var scanned = 0
        while (pending.isNotEmpty() && scanned < 500 && found.size < 500) {
            val entries = refresh(client, pending.removeFirst())
            scanned++
            found += entries.filter { it.name.contains(query, ignoreCase = true) }
            pending += entries.filter { it.isDirectory }.map { it.url }
        }
        return found
    }

    /** 列出文件夹内全部文件，返回 (文件, 相对目录)。 */
    suspend fun collectFiles(
        client: WebDavClient,
        folder: DavEntry,
        path: String = safeFileName(folder.name),
        depth: Int = 0,
    ): List<Pair<DavEntry, String>> {
        require(depth < 20) { "文件夹层级过深" }
        return refresh(client, folder.url).flatMap {
            if (it.isDirectory) collectFiles(client, it, "$path/${safeFileName(it.name)}", depth + 1)
            else listOf(it to path)
        }
    }

    /** 用列出根目录来验证账户，成功才保存。 */
    suspend fun login(account: Account) {
        val candidate = WebDavClient(account)
        val root = candidate.list(candidate.root.toString())
        store.save(account)
        listings.clear()
        disk.clear()
        listings[candidate.root.toString()] = root
        disk.save(candidate.root.toString(), root)
        _client.value = candidate
    }

    fun logout() {
        scanJob?.cancel()
        _categories.value = Categories()
        scanPrefs.edit().clear().apply()
        discardShared()
        Transfers.get(getApplication()).clear()
        store.clear()
        viewModelScope.launch(Dispatchers.IO) { Offline.clear(getApplication()) }
        val app = getApplication<Application>()
        listOf("queue", "folders", "archive_read", "pdf_read").forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().apply() }
        viewModelScope.launch(Dispatchers.IO) { AudioCache.clear(app) }
        positions.edit().clear().apply()
        listings.clear()
        disk.clear()
        places.clear()
        loader?.second?.memoryCache?.clear()
        loader = null
        viewModelScope.launch(Dispatchers.IO) { imageDisk.clear() }
        _client.value = null
    }

    fun cached(directory: String): List<DavEntry>? =
        listings[directory] ?: disk.load(directory)?.also { listings[directory] = it }

    suspend fun refresh(client: WebDavClient, directory: String): List<DavEntry> =
        client.list(directory).also {
            listings[directory] = it
            withContext(Dispatchers.IO) { disk.save(directory, it) }
        }

    /** 移动、删除后丢弃该目录及子目录的缓存。 */
    fun forget(directory: String) {
        listings.keys.removeAll { it.startsWith(directory) }
        disk.forget(directory)
    }

    fun removeFromCache(directory: String, url: String) {
        // 在分类里删掉的文件，汇总里也要去掉
        val files = _categories.value.files
        if (files.any { it.url == url }) {
            _categories.value = _categories.value.copy(files = files.filterNot { it.url == url })
            disk.save("category:all", _categories.value.files)
        }
        cached(directory)?.let { list ->
            val remaining = list.filterNot { it.url == url }
            listings[directory] = remaining
            disk.save(directory, remaining)
        }
    }

    fun position(url: String): Double = positions.getFloat(url, 0f).toDouble()

    /** 已观看比例，没有记录时为 null。 */
    fun progress(url: String): Float? = positions.getFloat("progress:$url", -1f).takeIf { it >= 0 }

    fun watched(url: String): Boolean = positions.getBoolean("watched:$url", false)

    fun savePosition(url: String, position: Double, duration: Double) {
        if (duration <= 0) return
        // 快看完或刚开头时不记录
        val keep = position > 10 && position < duration - 30
        positions.edit().apply {
            if (position >= duration - 30) putBoolean("watched:$url", true)
            if (keep) putFloat(url, position.toFloat()) else remove(url)
            if (keep) putFloat("progress:$url", (position / duration).toFloat()) else remove("progress:$url")
        }.apply()
    }
}
