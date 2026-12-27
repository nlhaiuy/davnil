package com.nlhaiuy.davnil.ui

import com.nlhaiuy.davnil.data.Offline
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.nlhaiuy.davnil.data.safeFileName
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.ImageLoader
import coil3.request.ImageRequest
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.cacheKey
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.isInfiniCloud
import com.nlhaiuy.davnil.data.sortedFor
import kotlinx.coroutines.CancellationException
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

@Composable
fun ImageScreen(model: AppModel, client: WebDavClient, key: Photo, onBack: () -> Unit) {
    var images by remember { mutableStateOf(model.cached(key.directory)?.filter { it.isImage }) }
    var error by remember { mutableStateOf<String?>(null) }

    // 应用被系统回收后缓存为空，需要重新列目录
    LaunchedEffect(Unit) {
        if (images != null) return@LaunchedEffect
        try {
            images = model.refresh(client, key.directory).filter { it.isImage }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val list = images
        if (list.isNullOrEmpty()) {
            when {
                error != null -> Text(error.orEmpty(), color = Color.White)
                list == null -> CircularProgressIndicator()
                else -> Text("没有图片", color = Color.White)
            }
            IconButton(onBack, Modifier.align(Alignment.TopStart).safeDrawingPadding()) {
                Icon(painterResource(R.drawable.ic_back), "返回", tint = Color.White)
            }
        } else {
            Gallery(
                remember(list) { list.sortedFor(model.sortBy) }, key.url,
                remember(client) { model.imageLoader(client) }, client, onBack,
            ) { entry ->
                model.removeFromCache(key.directory, entry.url)
                images = list.filterNot { it.url == entry.url }
            }
        }
    }
}

@Composable
private fun Gallery(
    images: List<DavEntry>,
    start: String,
    loader: ImageLoader,
    client: WebDavClient,
    onBack: () -> Unit,
    onDeleted: (DavEntry) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<DavEntry?>(null) }
    var info by remember { mutableStateOf<DavEntry?>(null) }
    var busy by remember { mutableStateOf(false) }
    val drag = remember { Animatable(0f) }
    val dismiss = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(message) {
        if (message != null) {
            delay(2_500)
            message = null
        }
    }
    val activity = LocalContext.current as Activity
    val pager = rememberPagerState(images.indexOfFirst { it.url == start }.coerceAtLeast(0)) { images.size }
    var bars by remember { mutableStateOf(true) }
    val insets = remember { WindowCompat.getInsetsController(activity.window, activity.window.decorView) }

    DisposableEffect(Unit) {
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // 黑色背景上用浅色状态栏图标
        val lightStatus = insets.isAppearanceLightStatusBars
        insets.isAppearanceLightStatusBars = false
        onDispose {
            insets.isAppearanceLightStatusBars = lightStatus
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(bars) {
        if (bars) insets.show(WindowInsetsCompat.Type.systemBars())
        else insets.hide(WindowInsetsCompat.Type.systemBars())
    }

    // 未放大时竖直拖动不被缩放手势消费，向下拖过阈值即关闭
    val draggable = rememberDraggableState { delta ->
        scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) }
    }
    Box(
        Modifier.fillMaxSize().draggable(draggable, Orientation.Vertical, onDragStopped = {
            if (drag.value > dismiss) onBack() else drag.animateTo(0f)
        })
    ) {
        // 预先组合左右各一页，相邻图片提前加载
        HorizontalPager(
            pager, key = { images[it].url }, beyondViewportPageCount = 1,
            modifier = Modifier.graphicsLayer {
                translationY = drag.value
                val scale = 1f - (drag.value / size.height).coerceIn(0f, 0.3f)
                scaleX = scale
                scaleY = scale
            },
        ) { page ->
            Page(images[page], loader, visible = pager.settledPage == page) { bars = !bars }
        }
        if (bars) {
            // 删掉最后一张后页码会短暂越界
            val page = pager.currentPage.coerceIn(images.indices)
            val current = images[page]
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x80000000))
                    .safeDrawingPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onBack) {
                    Icon(painterResource(R.drawable.ic_back), "返回", tint = Color.White)
                }
                Text(
                    "${page + 1}/${images.size}  ${current.name}",
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x80000000))
                    .safeDrawingPadding(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton({
                    Transfers.get(context.applicationContext).download(listOf(current))
                    message = "已加入下载队列"
                }) { Icon(painterResource(R.drawable.ic_download), "下载", tint = Color.White) }
                IconButton({
                    scope.launch {
                        busy = true
                        try {
                            share(context, client, current)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = describe(e)
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy) { Icon(painterResource(R.drawable.ic_share), "分享", tint = Color.White) }
                IconButton({ info = current }) {
                    Icon(painterResource(R.drawable.ic_info), "照片信息", tint = Color.White)
                }
                IconButton({ confirmDelete = current }) {
                    Icon(painterResource(R.drawable.ic_delete), "删除", tint = Color.White)
                }
            }
        }
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        message?.let {
            Text(
                it, color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000)).padding(16.dp),
            )
        }
    }

    info?.let { PhotoInfo(it, loader) { info = null } }

    confirmDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除这张图片？") },
            text = { Text("${entry.name}\n\n将从云盘删除。" + if (client.isInfiniCloud) RECOVERY_HINT else "本应用无法恢复。") },
            confirmButton = {
                TextButton({
                    confirmDelete = null
                    scope.launch {
                        try {
                            client.delete(entry.url)
                            onDeleted(entry)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = describe(e)
                        }
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("取消") } },
        )
    }
}

/** 下载到缓存后交给系统分享。 */
private suspend fun share(context: Context, client: WebDavClient, entry: DavEntry) {
    val bytes = client.bytes(entry.url, 100L * 1024 * 1024)
    val file = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "share").apply {
            deleteRecursively()
            mkdirs()
        }
        File(folder, safeFileName(entry.name)).apply { writeBytes(bytes) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/*")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

@Composable
private fun Page(entry: DavEntry, loader: ImageLoader, visible: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    val zoomable = rememberZoomableState()
    val state = rememberZoomableImageState(zoomable)
    var failed by remember(entry.cacheKey) { mutableStateOf(false) }
    var attempt by remember(entry.cacheKey) { mutableStateOf(0) }

    // 划走后复位缩放
    LaunchedEffect(visible) {
        if (!visible) zoomable.resetZoom()
    }
    val request = remember(entry.cacheKey, attempt) {
        ImageRequest.Builder(context)
            .data(Offline.file(context, entry.url, entry.size) ?: entry.url)
            .diskCacheKey(entry.cacheKey)
            // 原图到达前先显示已有的缩略图
            .placeholderMemoryCacheKey("thumb:${entry.cacheKey}")
            .listener(onError = { _, _ -> failed = true }, onSuccess = { _, _ -> failed = false })
            .build()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ZoomableAsyncImage(
            model = request,
            imageLoader = loader,
            contentDescription = entry.name,
            state = state,
            onClick = { onTap() },
            modifier = Modifier.fillMaxSize(),
        )
        if (failed) {
            TextButton({ failed = false; attempt++ }) {
                Text("加载失败，点击重试", color = Color.White)
            }
        } else if (!state.isImageDisplayed) {
            CircularProgressIndicator()
        }
    }
}
