package com.nlhaiuy.davnil.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.cacheKey
import com.nlhaiuy.davnil.data.isAudio
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.transfer.Transfers
import com.nlhaiuy.davnil.data.isVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    model: AppModel,
    client: WebDavClient,
    key: Browse,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onOpen: (androidx.navigation3.runtime.NavKey) -> Unit,
) {
    var entries by remember { mutableStateOf(model.cached(key.directory)) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // 先显示缓存，再在后台刷新
    suspend fun refresh() {
        refreshing = true
        try {
            entries = model.refresh(client, key.directory)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            snackbar.showSnackbar(describe(e))
        } finally {
            refreshing = false
        }
    }
    LaunchedEffect(key) { refresh() }

    // 多选状态，按 URL 记录
    var selection by remember { mutableStateOf(emptySet<String>()) }
    val selected = entries.orEmpty().filter { it.url in selection }
    BackHandler(selection.isNotEmpty()) { selection = emptySet() }
    fun toggle(entry: DavEntry) {
        selection = if (entry.url in selection) selection - entry.url else selection + entry.url
    }
    val transfers = remember { Transfers.get(context.applicationContext) }
    // 有上传完成时刷新当前目录
    val uploads by transfers.uploadsFinished.collectAsStateWithLifecycle()
    var seenUploads by remember { mutableIntStateOf(uploads) }
    LaunchedEffect(uploads) {
        if (uploads != seenUploads) {
            seenUploads = uploads
            refresh()
        }
    }
    val actions = rememberFileActions(model, client, key.directory, transfers, snackbar) {
        selection = emptySet()
        refresh()
    }

    var grid by remember { mutableStateOf(model.gridView) }
    var metered by remember { mutableStateOf(model.meteredThumbnails) }
    var menu by remember { mutableStateOf(false) }
    // 返回本页时重新读取，各层目录的设置保持一致
    LifecycleResumeEffect(Unit) {
        grid = model.gridView
        metered = model.meteredThumbnails
        onPauseOrDispose {}
    }
    val loader = remember(client) { model.imageLoader(client) }
    val allowNetwork = remember(metered, entries) {
        metered || !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
    }
    val music = LocalMusic.current
    fun open(entry: DavEntry) {
        when {
            selection.isNotEmpty() -> toggle(entry)
            entry.isDirectory -> onOpen(Browse(entry.url, entry.name))
            entry.isVideo -> onOpen(Play(key.directory, entry.url, entry.name))
            entry.isImage -> onOpen(Photo(key.directory, entry.url))
            // 同一文件夹里的音频就是播放列表
            entry.isAudio -> music?.playFolder(entries.orEmpty().filter { it.isAudio }, entry.url)
            else -> scope.launch { snackbar.showSnackbar("暂不支持打开此类文件") }
        }
    }
    // 放在外层，空列表加载出内容时不丢失滚动位置
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    Scaffold(
        topBar = {
            if (selection.isNotEmpty()) SelectionBar(
                selected = selected,
                actions = actions,
                onSelectAll = { selection = entries.orEmpty().map { it.url }.toSet() },
                onClose = { selection = emptySet() },
            ) else TopAppBar(
                title = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (canGoBack) IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton({ onOpen(TransferList) }) { Text("传输") }
                    NewMenu(actions)
                    TextButton({
                        grid = !grid
                        model.gridView = grid
                    }) { Text(if (grid) "列表" else "网格") }
                    Box {
                        TextButton({ menu = true }) { Text("更多") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(
                                text = { Text((if (metered) "✓ " else "") + "移动网络下加载缩略图") },
                                onClick = {
                                    metered = !metered
                                    model.meteredThumbnails = metered
                                    menu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("后台播放设置") },
                                onClick = {
                                    menu = false
                                    // Flyme 等系统需在应用详情里允许后台运行
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null),
                                        )
                                    )
                                },
                            )
                            if (!canGoBack) DropdownMenuItem(text = { Text("退出登录") }, onClick = model::logout)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refresh() } },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val list = entries
            if (grid) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(4.dp),
                ) {
                    gridItems(list.orEmpty(), key = { it.url }) { entry ->
                        Column(
                            Modifier.selectable(entry.url in selection, { open(entry) }, { toggle(entry) }).padding(4.dp)
                        ) {
                            Thumbnail(entry, loader, allowNetwork, Modifier.fillMaxWidth().aspectRatio(1f))
                            Text(
                                entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(list.orEmpty(), key = { it.url }) { entry ->
                        EntryRow(entry, loader, allowNetwork, entry.url in selection, { open(entry) }, { toggle(entry) })
                    }
                }
            }
            if (list != null && list.isEmpty()) Box(Modifier.align(Alignment.Center)) { Text("空文件夹") }
        }
    }
}

@Composable
private fun EntryRow(
    entry: DavEntry,
    loader: ImageLoader,
    allowNetwork: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = entry.size?.takeIf { !entry.isDirectory }?.let { size ->
            { Text(Formatter.formatShortFileSize(context, size)) }
        },
        leadingContent = { Thumbnail(entry, loader, allowNetwork, Modifier.size(48.dp)) },
        modifier = Modifier.selectable(selected, onClick, onLongClick),
    )
}

/** 单击打开，长按多选；选中项加底色。 */
@Composable
private fun Modifier.selectable(selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)

/** 图片显示缩略图；未加载出来时显示类型图标。只有可见项会发起请求。 */
@Composable
private fun Thumbnail(entry: DavEntry, loader: ImageLoader, allowNetwork: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val icon = when {
        entry.isDirectory -> R.drawable.ic_folder
        entry.isVideo -> R.drawable.ic_video
        entry.isAudio -> R.drawable.ic_music
        else -> R.drawable.ic_file
    }
    var shown by remember(entry.cacheKey) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (!shown) Icon(painterResource(icon), contentDescription = null, Modifier.size(32.dp))
        if (entry.isImage) {
            // 标准 WebDAV 没有缩略图接口，过大的原图不自动下载
            val download = allowNetwork && (entry.size ?: 0) <= MAX_THUMBNAIL_SOURCE
            val request = remember(entry.cacheKey, download) {
                ImageRequest.Builder(context)
                    .data(entry.url)
                    .diskCacheKey(entry.cacheKey)
                    .memoryCacheKey("thumb:${entry.cacheKey}")
                    .networkCachePolicy(if (download) CachePolicy.ENABLED else CachePolicy.DISABLED)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { shown = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val MAX_THUMBNAIL_SOURCE = 15L * 1024 * 1024
