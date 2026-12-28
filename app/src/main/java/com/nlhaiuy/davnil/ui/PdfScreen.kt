package com.nlhaiuy.davnil.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import android.util.LruCache
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.RemoteFile
import com.nlhaiuy.davnil.data.WebDavClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** 让 PdfRenderer 像读本地文件一样读服务器上的文件，翻到哪页下载哪页。 */
private fun remoteDescriptor(context: Context, file: RemoteFile, onError: () -> Unit): ParcelFileDescriptor {
    val thread = HandlerThread("pdf").apply { start() }
    val callback = object : ProxyFileDescriptorCallback() {
        override fun onGetSize(): Long = file.size()

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
            file.position(offset)
            val target = ByteBuffer.wrap(data, 0, size)
            while (target.hasRemaining() && file.read(target) >= 0) Unit
            target.position()
        } catch (_: Exception) {
            onError()
            throw ErrnoException("read", OsConstants.EIO)
        }

        override fun onRelease() {
            file.close()
            thread.quitSafely()
        }
    }
    return context.getSystemService(StorageManager::class.java)
        .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper))
}

private class Document(private val context: Context, private val client: WebDavClient, private val key: PdfFile) {
    private var renderer: PdfRenderer? = null
    private val lock = Mutex()
    @Volatile private var readFailed = false
    private val pages = object : LruCache<Int, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    /** 返回页数；需要密码或密码不对时抛 SecurityException。 */
    suspend fun open(password: String?): Int = locked {
        val local = key.local?.let(::File) ?: Offline.file(context, key.url, key.size.takeIf { it >= 0 })
        val descriptor = if (local != null) {
            ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            val size = key.size.takeIf { it >= 0 } ?: throw IOException("服务器没有给出文件大小")
            remoteDescriptor(context, RemoteFile(client, key.url, size)) { readFailed = true }
        }
        try {
            val opened = if (password == null) PdfRenderer(descriptor)
            else PdfRenderer(descriptor, LoadParams.Builder().setPassword(password).build())
            renderer = opened
            opened.pageCount
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
    }

    suspend fun page(index: Int, width: Int): Bitmap = locked {
        pages.get(index) ?: run { readFailed = false; checkNotNull(renderer).openPage(index) }.use { page ->
            var w = width
            var h = (w.toLong() * page.height / page.width.coerceAtLeast(1)).toInt()
            // 特别长的页按高度限制
            if (h > 4096) {
                w = (w * 4096L / h).toInt()
                h = 4096
            }
            val bitmap = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            // 读取中途断网时画出来的是残缺的页，不能缓存
            if (readFailed) throw IOException("网络读取失败")
            pages.put(index, bitmap)
            bitmap
        }
    }

    suspend fun close() = withContext(NonCancellable) {
        locked {
            renderer?.close()
            renderer = null
        }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfScreen(client: WebDavClient, key: PdfFile, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val document = remember(key) { Document(context.applicationContext, client, key) }
    val read = remember { context.getSharedPreferences("pdf_read", Context.MODE_PRIVATE) }
    var count by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var askPassword by remember { mutableStateOf(false) }

    LaunchedEffect(document, password) {
        try {
            count = document.open(password)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            askPassword = true
        } catch (e: Exception) {
            error = describe(e)
        }
    }
    DisposableEffect(document) {
        onDispose { CoroutineScope(Dispatchers.IO).launch { document.close() } }
    }

    if (askPassword) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text("需要密码") },
            text = {
                OutlinedTextField(
                    input, { input = it }, singleLine = true,
                    label = { Text(if (password == null) "文件密码" else "密码不对，再试一次") },
                    visualTransformation = PasswordVisualTransformation(),
                )
            },
            confirmButton = {
                TextButton({
                    askPassword = false
                    password = input
                }, enabled = input.isNotEmpty() && input != password) { Text("打开") }
            },
            dismissButton = { TextButton(onBack) { Text("取消") } },
        )
    }

    val total = count ?: 0
    val pager = rememberPagerState(read.getInt(key.url, 0)) { total }
    if (total > 0) LaunchedEffect(pager.currentPage) {
        read.edit().putInt(key.url, pager.currentPage).apply()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(key.title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (total > 0) Text(
                            "${pager.currentPage + 1} / $total", style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
                actions = {
                    IconButton({
                        if (key.local == null) scope.launch { snackbar.showSnackbar("正在下载…") }
                        scope.launch {
                            try {
                                val entry = DavEntry(key.title, key.url, false, key.size.takeIf { it >= 0 }, null)
                                val opened = key.local?.let { openLocal(context, File(it)) }
                                    ?: openExternally(context, client, entry)
                                if (!opened) snackbar.showSnackbar("没有能打开此文件的应用")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                snackbar.showSnackbar(describe(e))
                            }
                        }
                    }) { Icon(painterResource(R.drawable.ic_share), "用其他应用打开") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val message = error
            when {
                message != null -> Text("打不开这个文件\n$message", Modifier.align(Alignment.Center).padding(32.dp))
                total == 0 -> Loading(Modifier.align(Alignment.Center))
                else -> Column(Modifier.fillMaxSize()) {
                    // 按屏幕宽度的两倍渲染，放大后仍清楚
                    val width = (LocalWindowInfo.current.containerSize.width * 2).coerceIn(720, 2400)
                    VerticalPager(
                        pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = 8.dp,
                    ) { index -> PdfPage(document, index, width) }
                    if (total > 5) {
                        var dragging by remember { mutableStateOf<Float?>(null) }
                        Slider(
                            value = dragging ?: pager.currentPage.toFloat(),
                            onValueChange = { dragging = it },
                            onValueChangeFinished = {
                                val target = dragging?.roundToInt()
                                if (target != null) scope.launch { pager.scrollToPage(target) }
                                dragging = null
                            },
                            valueRange = 0f..(total - 1).toFloat(),
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        dragging?.let {
                            Text("第 ${it.roundToInt() + 1} 页", Modifier.align(Alignment.CenterHorizontally))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(document: Document, index: Int, width: Int) {
    var bitmap by remember(index) { mutableStateOf<Bitmap?>(null) }
    var error by remember(index) { mutableStateOf<String?>(null) }
    var attempt by remember(index) { mutableStateOf(0) }
    LaunchedEffect(index, width, attempt) {
        error = null
        try {
            bitmap = document.page(index, width)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val page = bitmap
        when {
            page != null -> ZoomableAsyncImage(page, "第 ${index + 1} 页", Modifier.fillMaxSize())
            error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error.orEmpty())
                TextButton({ attempt++ }) { Text("重试") }
            }
            else -> Loading()
        }
    }
}
