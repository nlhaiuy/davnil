package com.nlhaiuy.davnil.ui

import android.app.Activity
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
            Gallery(remember(list) { list.sortedFor(model.sortBy) }, key.url, remember(client) { model.imageLoader(client) }, onBack)
        }
    }
}

@Composable
private fun Gallery(images: List<DavEntry>, start: String, loader: ImageLoader, onBack: () -> Unit) {
    val activity = LocalContext.current as Activity
    val pager = rememberPagerState(images.indexOfFirst { it.url == start }.coerceAtLeast(0)) { images.size }
    var bars by remember { mutableStateOf(true) }
    val insets = remember { WindowCompat.getInsetsController(activity.window, activity.window.decorView) }

    DisposableEffect(Unit) {
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose { insets.show(WindowInsetsCompat.Type.systemBars()) }
    }
    LaunchedEffect(bars) {
        if (bars) insets.show(WindowInsetsCompat.Type.systemBars())
        else insets.hide(WindowInsetsCompat.Type.systemBars())
    }

    Box(Modifier.fillMaxSize()) {
        // 预先组合左右各一页，相邻图片提前加载
        HorizontalPager(pager, key = { images[it].url }, beyondViewportPageCount = 1) { page ->
            Page(images[page], loader, visible = pager.settledPage == page) { bars = !bars }
        }
        if (bars) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x80000000))
                    .safeDrawingPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onBack) {
                    Icon(painterResource(R.drawable.ic_back), "返回", tint = Color.White)
                }
                Text(
                    "${pager.currentPage + 1}/${images.size}  ${images[pager.currentPage].name}",
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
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
            .data(entry.url)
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
            androidx.compose.material3.TextButton({ failed = false; attempt++ }) {
                Text("加载失败，点击重试", color = Color.White)
            }
        } else if (!state.isImageDisplayed) {
            CircularProgressIndicator()
        }
    }
}
