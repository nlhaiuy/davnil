package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.lazy.itemsIndexed
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.Archive
import com.nlhaiuy.davnil.data.ArchiveItem
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.RemoteFile
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.childrenOf
import com.nlhaiuy.davnil.data.filesUnder
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.safeFileName
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.PasswordRequiredException
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

private const val MAX_VIEW = 500L * 1024 * 1024
private const val MAX_TEXT = 1024L * 1024
private const val MAX_THUMBNAIL = 20L * 1024 * 1024

/** 一次打开的压缩包：列目录、按需取出单个文件。 */
private class Session(private val context: Context, private val client: WebDavClient, private val key: ArchiveFile) {
    private var archive: Archive? = null
    private val lock = Mutex()
    var password: String? = null
        private set

    /** 换密码后重新打开。 */
    suspend fun open(newPassword: String? = password): List<ArchiveItem> = locked {
        archive?.close()
        archive = null
        password = newPassword
        File(context.cacheDir, "open").deleteRecursively()
        val local = Offline.file(context, key.url, key.size.takeIf { it >= 0 })
        val channel = if (local != null) FileInputStream(local).channel else {
            val size = key.size.takeIf { it >= 0 } ?: throw java.io.IOException("服务器没有给出文件大小")
            RemoteFile(client, key.url, size)
        }
        Archive.open(channel, key.title, password).also { archive = it }.items
    }

    /** 取出到缓存；已经取过的直接用。 */
    suspend fun file(item: ArchiveItem): File = locked {
        val folder = File(context.cacheDir, "open/archive/${item.path.hashCode()}")
        val target = File(folder, safeFileName(item.name))
        if (!target.isFile) {
            folder.mkdirs()
            val part = File(folder, "part")
            val job = coroutineContext
            part.outputStream().use { checkNotNull(archive).extract(item, it, MAX_VIEW) { job.ensureActive() } }
            if (!part.renameTo(target)) throw java.io.IOException("无法保存")
        }
        target
    }

    /** 存到系统的 Download/davnil，folders 是其下的子目录。 */
    suspend fun save(item: ArchiveItem, folders: List<String> = emptyList()) = locked {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeFileName(item.name))
            put(MediaStore.Downloads.RELATIVE_PATH, (listOf(Environment.DIRECTORY_DOWNLOADS, "davnil") + folders.map(::safeFileName)).joinToString("/"))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw java.io.IOException("无法创建下载文件")
        var done = false
        try {
            val job = coroutineContext
            resolver.openOutputStream(uri)!!.use { output: OutputStream ->
                checkNotNull(archive).extract(item, output, Long.MAX_VALUE) { job.ensureActive() }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            done = true
        } finally {
            if (!done) resolver.delete(uri, null, null)
        }
    }

    /** 密码不对时忘掉它，下次重新问。 */
    fun forgetPassword() {
        password = null
    }

    suspend fun close() = withContext(NonCancellable) { locked { archive?.close() } }

    private suspend fun <T> locked(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { lock.withLock { block() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(client: WebDavClient, key: ArchiveFile, meteredThumbnails: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val session = remember(key) { Session(context.applicationContext, client, key) }
    var items by remember { mutableStateOf<List<ArchiveItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var directory by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<Pair<String, Job>?>(null) }
    var viewing by remember { mutableStateOf<ArchiveItem?>(null) }
    var text by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var saveAll by remember { mutableStateOf<List<ArchiveItem>?>(null) }
    // 非空时弹密码框，输对后继续原来要做的事
    var afterPassword by remember { mutableStateOf<(() -> Unit)?>(null) }
    var resume by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    // 只给能直接定位的 zip 做缩略图；7z、RAR 可能要先解开前面所有数据
    val thumbnails = remember {
        key.title.substringAfterLast('.').lowercase() in setOf("zip", "cbz") &&
            (meteredThumbnails || !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
    }
    var progress by remember { mutableStateOf("") }
    // 每个目录记住滚动位置；看图看到哪张下次打开还能找到
    val lists = remember(key) { HashMap<String, LazyListState>() }
    val read = remember { context.getSharedPreferences("archive_read", Context.MODE_PRIVATE) }
    fun readKey(folder: String) = "${key.url}\n$folder"

    LaunchedEffect(session) {
        try {
            items = session.open()
        } catch (e: CancellationException) {
            throw e
        } catch (_: PasswordRequiredException) {
            afterPassword = {}
        } catch (e: Exception) {
            error = describe(e)
        }
    }
    DisposableEffect(session) {
        onDispose {
            // 页面的协程已经取消，关闭另起一个
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { session.close() }
        }
    }

    fun work(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        progress = label
        busy = label to scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("davnil", "压缩包操作失败", e)
                val wrong = session.password != null && e is java.io.IOException
                if (wrong) session.forgetPassword()
                scope.launch { snackbar.showSnackbar(if (wrong) "打不开：密码不对或文件损坏" else describe(e)) }
            } finally {
                busy = null
            }
        }
    }

    fun extension(item: ArchiveItem) = item.name.substringAfterLast('.', "").lowercase()

    fun withPassword(needed: Boolean, action: () -> Unit) {
        if (needed && session.password == null) afterPassword = action else action()
    }

    fun open(item: ArchiveItem) {
        if (item.encrypted && session.password == null) {
            afterPassword = { open(item) }
            return
        }
        when {
            item.isDirectory -> directory = item.path
            item.isPicture -> viewing = item
            extension(item) in textExtensions && item.size <= MAX_TEXT -> work("正在读取…") {
                val file = session.file(item)
                text = item.name to withContext(Dispatchers.IO) {
                    String(toUtf8(file.readBytes()), Charsets.UTF_8).removePrefix("\uFEFF").lines()
                }
            }
            else -> work("正在解出…") {
                val file = session.file(item)
                if (extension(item) == "pdf") {
                    pdf = PdfFile("${key.url}\n${item.path}", item.name, file.length(), file.path)
                } else if (!openLocal(context, file)) {
                    scope.launch { snackbar.showSnackbar("没有能打开此文件的应用") }
                }
            }
        }
    }

    BackHandler(pdf != null || text != null || viewing != null || directory.isNotEmpty()) {
        when {
            pdf != null -> pdf = null
            text != null -> text = null
            viewing != null -> viewing = null
            else -> directory = directory.substringBeforeLast('/', "")
        }
    }

    LaunchedEffect(resume, busy) {
        val action = resume
        if (action != null && busy == null) {
            resume = null
            action()
        }
    }

    val children = remember(items, directory) { items?.let { childrenOf(it, directory) } }
    val shownText = text
    val shownImage = viewing
    val shownPdf = pdf

    if (shownPdf != null) {
        PdfScreen(client, shownPdf) { pdf = null }
        return
    }

    if (shownImage != null && children != null) {
        val images = children.filter { !it.isDirectory && it.isPicture }
        val pager = rememberPagerState(images.indexOf(shownImage).coerceAtLeast(0)) { images.size }
        LaunchedEffect(pager.currentPage) {
            val path = images.getOrNull(pager.currentPage)?.path ?: return@LaunchedEffect
            read.edit().putString(readKey(directory), path).apply()
            // 返回列表时停在刚看的那张附近
            val index = children.indexOfFirst { it.path == path }
            val list = lists[directory]
            if (list != null && list.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                list.requestScrollToItem(index)
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, key = { images[it].path }) { page ->
                ArchiveImage(session, images[page])
            }
            IconButton({ viewing = null }, Modifier.safeDrawingPadding()) {
                Icon(painterResource(R.drawable.ic_back), "返回", tint = Color.White)
            }
            Text(
                "${pager.currentPage + 1}/${images.size}",
                Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 12.dp),
                color = Color.White,
            )
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        shownText?.first ?: directory.substringAfterLast('/').ifEmpty { key.title },
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                },
                navigationIcon = {
                    IconButton({
                        when {
                            text != null -> text = null
                            directory.isNotEmpty() -> directory = directory.substringBeforeLast('/', "")
                            else -> onBack()
                        }
                    }) { Icon(painterResource(R.drawable.ic_back), "返回") }
                },
                actions = {
                    val files = items?.let { filesUnder(it, directory) }.orEmpty()
                    if (shownText == null && files.isNotEmpty()) {
                        IconButton({ saveAll = files }) {
                            Icon(painterResource(R.drawable.ic_download), "全部保存")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val message = error
            when {
                shownText != null -> SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        items(shownText.second) { Text(it) }
                    }
                }
                message != null -> Text(
                    "打不开这个压缩包\n$message", Modifier.align(Alignment.Center).padding(32.dp),
                )
                children == null -> Loading(Modifier.align(Alignment.Center))
                children.isEmpty() -> Text("压缩包是空的", Modifier.align(Alignment.Center))
                else -> {
                    val last = read.getString(readKey(directory), null)
                    val state = lists.getOrPut(directory) {
                        LazyListState(children.indexOfFirst { it.path == last }.coerceAtLeast(0))
                    }
                    LazyColumn(Modifier.fillMaxSize(), state) {
                    itemsIndexed(children, key = { _, it -> it.path }) { index, item ->
                        ListItem(
                            colors = groupColors(),
                            headlineContent = {
                                Text(
                                    item.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    color = if (item.path == last) MaterialTheme.colorScheme.primary
                                    else Color.Unspecified,
                                )
                            },
                            supportingContent = if (item.isDirectory) null else {
                                { Text(Formatter.formatShortFileSize(context, item.size.coerceAtLeast(0))) }
                            },
                            leadingContent = {
                                val icon = when {
                                    item.isDirectory -> R.drawable.ic_folder
                                    item.isPicture -> R.drawable.ic_image
                                    else -> R.drawable.ic_file
                                }
                                if (thumbnails && item.isPicture && !item.encrypted && item.size in 1..MAX_THUMBNAIL) {
                                    ArchiveThumbnail(session, item, icon)
                                } else TypeBadge(icon)
                            },
                            trailingContent = if (item.isDirectory) null else {
                                {
                                    IconButton({
                                        withPassword(item.encrypted) {
                                            work("正在保存…") {
                                                session.save(item)
                                                scope.launch { snackbar.showSnackbar("已保存到 Download/davnil") }
                                            }
                                        }
                                    }) { Icon(painterResource(R.drawable.ic_download), "保存到手机") }
                                }
                            },
                            modifier = Modifier.groupItem(index, children.size).clickable { open(item) },
                        )
                    }
                    }
                }
            }
        }
    }

    saveAll?.let { files ->
        val total = Formatter.formatShortFileSize(context, files.sumOf { it.size.coerceAtLeast(0) })
        // 按压缩包名建文件夹，里面保持原来的结构
        val root = key.title.substringBeforeLast('.')
        AlertDialog(
            onDismissRequest = { saveAll = null },
            title = { Text("全部保存到手机？") },
            text = { Text("${files.size} 个文件，共 $total，存到 Download/davnil/$root") },
            confirmButton = {
                TextButton({
                    saveAll = null
                    withPassword(files.any { it.encrypted }) {
                        work("正在保存…") {
                            files.forEachIndexed { index, item ->
                                progress = "正在保存 ${index + 1}/${files.size}\n${item.name}"
                                session.save(item, listOf(root) + item.path.split('/').dropLast(1))
                            }
                            scope.launch { snackbar.showSnackbar("已保存 ${files.size} 个文件") }
                        }
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton({ saveAll = null }) { Text("取消") } },
        )
    }

    afterPassword?.let { action ->
        PasswordDialog(
            onDismiss = {
                afterPassword = null
                if (items == null) onBack()
            },
        ) { input ->
            afterPassword = null
            work("正在打开…") {
                try {
                    items = session.open(input)
                    resume = action
                } catch (e: PasswordRequiredException) {
                    throw e
                } catch (e: java.io.IOException) {
                    // 目录也加密时，密码不对会在这里失败
                    if (items == null) {
                        session.forgetPassword()
                        afterPassword = action
                    }
                    throw e
                }
            }
        }
    }

    busy?.let { (_, job) ->
        AlertDialog(
            onDismissRequest = {},
            text = { Text(progress) },
            confirmButton = { TextButton({ job.cancel() }) { Text("取消") } },
        )
    }
}

@Composable
private fun PasswordDialog(onDismiss: () -> Unit, onPassword: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("需要密码") },
        text = {
            OutlinedTextField(
                input, { input = it }, singleLine = true, label = { Text("压缩包密码") },
                visualTransformation = PasswordVisualTransformation(),
            )
        },
        confirmButton = { TextButton({ onPassword(input) }, enabled = input.isNotEmpty()) { Text("打开") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
}

private val ArchiveItem.isPicture: Boolean
    get() = DavEntry(name, "", isDirectory, size, null).isImage

/** 只有滚到眼前的项才解出；滚走或离开页面时取消。 */
@Composable
private fun ArchiveThumbnail(session: Session, item: ArchiveItem, icon: Int) {
    var file by remember(item.path) { mutableStateOf<File?>(null) }
    LaunchedEffect(item.path) {
        try {
            file = session.file(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("davnil", "缩略图失败", e)
        }
    }
    val loaded = file
    if (loaded == null) TypeBadge(icon)
    else AsyncImage(loaded, null, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
}

@Composable
private fun ArchiveImage(session: Session, item: ArchiveItem) {
    var file by remember(item.path) { mutableStateOf<File?>(null) }
    var error by remember(item.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.path) {
        try {
            file = session.file(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (item.encrypted && e is java.io.IOException) {
                session.forgetPassword()
                error = "打不开：密码不对或文件损坏"
            } else error = describe(e)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val loaded = file
        when {
            loaded != null -> ZoomableAsyncImage(loaded, item.name, Modifier.fillMaxSize())
            error != null -> Text(error.orEmpty(), color = Color.White)
            else -> CircularProgressIndicator()
        }
    }
}
