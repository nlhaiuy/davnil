package com.nlhaiuy.davnil.ui

import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.produceState
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.VideoThumbnails
import com.nlhaiuy.davnil.data.AudioCovers
import java.io.File
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.layout.widthIn
import com.nlhaiuy.davnil.data.Place
import kotlinx.coroutines.Job
import android.net.ConnectivityManager
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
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
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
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
import com.nlhaiuy.davnil.data.SortBy
import com.nlhaiuy.davnil.data.sortedFor
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.cacheKey
import com.nlhaiuy.davnil.data.isInfiniCloud
import com.nlhaiuy.davnil.data.thumbnailUrl
import com.nlhaiuy.davnil.data.isAudio
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.isArchive
import com.nlhaiuy.davnil.data.modifiedDay
import com.nlhaiuy.davnil.transfer.Transfers
import com.nlhaiuy.davnil.data.isVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    model: AppModel,
    client: WebDavClient,
    key: Browse,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onOpen: (androidx.navigation3.runtime.NavKey) -> Unit,
    onSelecting: (Boolean) -> Unit,
    onJump: (String, String) -> Unit,
) {
    var entries by remember { mutableStateOf(model.cached(key.directory)) }
    var refreshing by remember { mutableStateOf(false) }
    // 只有下拉刷新才显示转圈；进目录时的后台刷新不打扰已经显示的列表
    var pulled by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var failure by remember { mutableStateOf<String?>(null) }

    // 先显示缓存，再在后台刷新
    suspend fun refresh() {
        refreshing = true
        failure = null
        try {
            entries = model.refresh(client, key.directory)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = describe(e)
            // 没有任何内容时显示整页错误，否则只提示
            if (entries == null) failure = message else snackbar.showSnackbar(message)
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
        // 搜索子文件夹的结果只用于打开
        if (entries.orEmpty().none { it.url == entry.url }) return
        selection = if (entry.url in selection) selection - entry.url else selection + entry.url
    }
    DisposableEffect(selection.isNotEmpty()) {
        onSelecting(selection.isNotEmpty())
        onDispose { onSelecting(false) }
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

    var favorites by remember { mutableStateOf(model.places.favorites) }
    var recent by remember { mutableStateOf(model.places.recentVideos) }
    var opening by remember { mutableStateOf<Job?>(null) }
    fun toggleFavorite(url: String, name: String) {
        model.places.toggleFavorite(Place(url, name))
        favorites = model.places.favorites
    }
    var grid by remember { mutableStateOf(model.gridView) }
    var metered by remember { mutableStateOf(model.meteredThumbnails) }
    var sort by remember { mutableStateOf(model.sortBy) }
    var viewMenu by remember { mutableStateOf(false) }
    // null 表示未在搜索
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    // 子文件夹搜索的结果；改动关键词后失效
    var deep by remember(query) { mutableStateOf<List<DavEntry>?>(null) }
    var searching by remember(query) { mutableStateOf(false) }
    val shown = remember(entries, sort, query, deep) {
        deep?.sortedFor(sort) ?: entries?.sortedFor(sort)
            ?.filter { query == null || it.name.contains(query.orEmpty().trim(), ignoreCase = true) }
    }
    LaunchedEffect(query, searching) {
        if (!searching) return@LaunchedEffect
        try {
            deep = model.search(client, key.directory, query.orEmpty().trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            snackbar.showSnackbar(describe(e))
        }
        searching = false
    }
    // 搜索结果可能来自子目录
    fun parentOf(url: String) = url.trimEnd('/').substringBeforeLast('/') + "/"
    BackHandler(query != null && selection.isEmpty()) { query = null }
    // 返回本页时重新读取，各层目录的设置保持一致
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        favorites = model.places.favorites
        recent = model.places.recentVideos
        grid = model.gridView
        metered = model.meteredThumbnails
        sort = model.sortBy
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
            entry.isVideo -> onOpen(Play(parentOf(entry.url), entry.url, entry.name))
            entry.isImage -> onOpen(Photo(parentOf(entry.url), entry.url))
            // 同一文件夹里的音频就是播放列表
            entry.isAudio -> music?.playFolder(
                shown.orEmpty().filter { it.isAudio && parentOf(it.url) == parentOf(entry.url) }, entry.url,
            )
            entry.isArchive -> onOpen(ArchiveFile(entry.url, entry.name, entry.size ?: -1))
            entry.name.endsWith(".pdf", ignoreCase = true) -> onOpen(PdfFile(entry.url, entry.name, entry.size ?: -1))
            entry.name.substringAfterLast('.', "").lowercase() in textExtensions ->
                onOpen(TextFile(entry.url, entry.name))
            opening == null -> opening = scope.launch {
                try {
                    if (!openExternally(context, client, entry)) snackbar.showSnackbar("没有能打开此文件的应用")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snackbar.showSnackbar(describe(e))
                } finally {
                    opening = null
                }
            }
        }
    }
    // 放在外层，空列表加载出内容时不丢失滚动位置
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val barColors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface)
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
            if (selection.isNotEmpty()) SelectionTopBar(
                count = selected.size,
                onSelectAll = { selection = shown.orEmpty().map { it.url }.toSet() },
                onClose = { selection = emptySet() },
                // 网格视图没有单项菜单，选中一项时放在这里
                more = {
                    selected.singleOrNull()?.let { entry ->
                        EntryMenu(entry, actions, favorites.any { it.url == entry.url }) {
                            toggleFavorite(entry.url, entry.name)
                        }
                    }
                },
            ) else if (query == null) {
                val folders = entries.orEmpty().count { it.isDirectory }
                val files = entries.orEmpty().size - folders
                val summary = listOfNotNull(
                    "$folders 个文件夹".takeIf { folders > 0 }, "$files 个文件".takeIf { files > 0 },
                ).joinToString(" · ")
                MediumFlexibleTopAppBar(
                    title = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    subtitle = if (summary.isEmpty()) null else {
                        { Text(summary) }
                    },
                    scrollBehavior = scrollBehavior,
                    colors = barColors,
                navigationIcon = {
                    if (query != null) IconButton({ query = null }) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = "退出搜索")
                    } else if (canGoBack) IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = "返回")
                    }
                },
                actions = {
                    if (query == null) {
                        IconButton({ query = "" }) { Icon(painterResource(R.drawable.ic_search), "搜索") }
                        NewMenu(
                            actions,
                            onRestore = if (client.isInfiniCloud) {
                                { onOpen(RestoreList(key.directory, key.title)) }
                            } else null,
                        )
                        Box {
                            IconButton({ viewMenu = true }) { Icon(painterResource(R.drawable.ic_more), "视图和排序") }
                            DropdownMenu(viewMenu, { viewMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (grid) "列表视图" else "网格视图") },
                                    leadingIcon = {
                                        Icon(painterResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid), null)
                                    },
                                    onClick = {
                                        grid = !grid
                                        model.gridView = grid
                                        viewMenu = false
                                    },
                                )
                                if (canGoBack) {
                                    val starred = favorites.any { it.url == key.directory }
                                    DropdownMenuItem(
                                        text = { Text(if (starred) "取消收藏" else "收藏此文件夹") },
                                        leadingIcon = {
                                            Icon(
                                                painterResource(
                                                    if (starred) R.drawable.ic_star else R.drawable.ic_star_outline
                                                ),
                                                null,
                                            )
                                        },
                                        onClick = {
                                            toggleFavorite(key.directory, key.title)
                                            viewMenu = false
                                        },
                                    )
                                }
                                HorizontalDivider()
                                for (option in SortBy.entries) {
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        leadingIcon = {
                                            if (sort == option) Icon(painterResource(R.drawable.ic_check), "当前排序")
                                        },
                                        onClick = {
                                            sort = option
                                            model.sortBy = option
                                            viewMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                )
            } else TopAppBar(
                title = {
                    val text = query.orEmpty()
                    val focus = remember { FocusRequester() }
                    // 从打开的文件返回时已有关键词，不再弹键盘
                    LaunchedEffect(Unit) { if (text.isEmpty()) focus.requestFocus() }
                    TextField(
                        text, { query = it }, Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
                        placeholder = { Text("搜索当前文件夹") }, singleLine = true, shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                        trailingIcon = {
                            if (text.isNotEmpty()) IconButton({
                                query = ""
                                focus.requestFocus()
                            }) { Icon(painterResource(R.drawable.ic_close), "清除") }
                        },
                    )
                },
                colors = barColors,
                navigationIcon = {
                    IconButton({ query = null }) { Icon(painterResource(R.drawable.ic_back), "退出搜索") }
                },
            )
            PathBar(client, key.directory, onJump)
            if (!query.isNullOrBlank() && selection.isEmpty()) {
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (deep == null) TextButton({ searching = true }, Modifier.padding(start = 8.dp)) {
                    Text("同时搜索子文件夹")
                }
            }
            // 根目录显示收藏和最近观看
            if (!canGoBack && query == null && selection.isEmpty() && (favorites.isNotEmpty() || recent.isNotEmpty())) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (place in recent.take(3)) {
                        AssistChip(
                            { onOpen(Play(place.directory, place.url, place.name)) },
                            { Text(place.name, Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_play), "继续观看", Modifier.size(18.dp)) },
                        )
                    }
                    for (place in favorites) {
                        AssistChip(
                            { onJump(place.url, place.name) },
                            { Text(place.name, maxLines = 1) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_star), "收藏", Modifier.size(18.dp)) },
                        )
                    }
                }
            }
            }
        },
        bottomBar = { if (selection.isNotEmpty()) SelectionBottomBar(selected, actions) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulled,
            onRefresh = {
                scope.launch {
                    pulled = true
                    try {
                        refresh()
                    } finally {
                        pulled = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val list = shown
            if (list == null) {
                val message = failure
                if (message == null) LoadingRows() else ErrorPage(message) { scope.launch { refresh() } }
            } else if (grid) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(4.dp),
                ) {
                    gridItems(list, key = { it.url }) { entry ->
                        val progress = remember(entry.url, resumes) {
                            if (entry.isVideo) model.progress(entry.url) else null
                        }
                        val watched = remember(entry.url, resumes) { entry.isVideo && model.watched(entry.url) }
                        val offline = remember(entry.url, resumes, entries) {
                            !entry.isDirectory && Offline.file(context, entry.url, entry.size) != null
                        }
                        Column(
                            Modifier.clip(RoundedCornerShape(12.dp))
                                .selectable(entry.url in selection, { open(entry) }, { toggle(entry) })
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))) {
                                Thumbnail(client, entry, loader, allowNetwork, Modifier.fillMaxSize())
                                if (entry.url in selection) Box(
                                    Modifier.fillMaxSize()
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_check), "已选", Modifier.size(40.dp),
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                                Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                                    if (watched) Badge(R.drawable.ic_eye, "已看")
                                    if (offline) Badge(R.drawable.ic_download, "已离线")
                                }
                                if (progress != null) LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                                )
                            }
                            Text(
                                entry.name,
                                // 有缩略图的照片和视频一行就够，省略中间以保留扩展名
                                maxLines = if (entry.isImage || entry.isVideo) 1 else 2,
                                overflow = if (entry.isImage || entry.isVideo) TextOverflow.MiddleEllipsis
                                else TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (music?.state?.url == entry.url) MaterialTheme.colorScheme.primary
                                else Color.Unspecified,
                            )
                        }
                    }
                }
            } else {
                val groups = list.partition { it.isDirectory }.toList().filter { it.isNotEmpty() }
                LazyColumn(
                    Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                  groups.forEachIndexed { number, group ->
                    if (number > 0) item(key = "gap") { Box(Modifier.height(10.dp)) }
                    itemsIndexed(group, key = { _, it -> it.url }) { index, entry ->
                        val progress = remember(entry.url, resumes) {
                            if (entry.isVideo) model.progress(entry.url) else null
                        }
                        val watched = remember(entry.url, resumes) { entry.isVideo && model.watched(entry.url) }
                        val offline = remember(entry.url, resumes, entries) {
                            !entry.isDirectory && Offline.file(context, entry.url, entry.size) != null
                        }
                        EntryRow(
                            client, entry, loader, allowNetwork,
                            index = index, count = group.size,
                            offline = offline,
                            selected = entry.url in selection,
                            location = if (deep != null) folderWithin(key.directory, entry.url) else null,
                            playing = music?.state?.url == entry.url,
                            progress = progress,
                            watched = watched,
                            onClick = { open(entry) },
                            onLongClick = { toggle(entry) },
                        ) {
                            if (deep != null) {
                                // 子文件夹结果不提供文件操作
                            } else if (selection.isEmpty()) {
                                EntryMenu(entry, actions, favorites.any { it.url == entry.url }) {
                                    toggleFavorite(entry.url, entry.name)
                                }
                            } else if (entry.url in selection) {
                                Icon(
                                    painterResource(R.drawable.ic_check), "已选",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                  }
                }
            }
            if (list != null && list.isEmpty()) Box(Modifier.align(Alignment.Center)) { Text(if (query == null) "空文件夹" else "没有匹配项") }
        }
    }

    opening?.let { job ->
        AlertDialog(
            onDismissRequest = {},
            text = { Text("正在下载并打开…") },
            confirmButton = { TextButton({ job.cancel() }) { Text("取消") } },
        )
    }
}

/** 搜索结果相对当前文件夹的位置；就在当前文件夹时为 null。 */
private fun folderWithin(directory: String, url: String): String? {
    val base = directory.toHttpUrl().pathSegments.count { it.isNotEmpty() }
    val parts = url.toHttpUrl().pathSegments.filter { it.isNotEmpty() }.drop(base).dropLast(1)
    return parts.takeIf { it.isNotEmpty() }?.joinToString("/")
}

/** 从根目录到当前目录的各级，点任意一级跳回。 */
@Composable
private fun PathBar(client: WebDavClient, directory: String, onJump: (String, String) -> Unit) {
    val parts = remember(directory) { ancestors(client, directory) }
    if (parts.size < 2) return
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEachIndexed { index, (url, name) ->
            if (index > 0) Text("›", color = MaterialTheme.colorScheme.outline)
            val last = index == parts.lastIndex
            TextButton({ onJump(url, name) }, enabled = !last) { Text(name) }
        }
    }
}

/** 网格缩略图上的小角标。 */
@Composable
private fun Badge(icon: Int, label: String) {
    Icon(
        painterResource(icon), label,
        Modifier.padding(start = 2.dp).size(20.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
            .padding(3.dp),
    )
}

/** 首次加载时的占位。 */
@Composable
private fun LoadingRows() {
    val color = MaterialTheme.colorScheme.surfaceVariant
    val alpha by rememberInfiniteTransition(label = "loading").animateFloat(
        0.4f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha",
    )
    Column(Modifier.fillMaxSize().padding(16.dp).graphicsLayer { this.alpha = alpha }) {
        repeat(8) {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(color, RoundedCornerShape(10.dp)))
                Column(Modifier.padding(start = 16.dp)) {
                    Box(Modifier.size(200.dp, 16.dp).background(color, RoundedCornerShape(4.dp)))
                    Box(Modifier.padding(top = 8.dp).size(96.dp, 12.dp).background(color, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}

@Composable
private fun ErrorPage(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message, textAlign = TextAlign.Center)
        Button(onRetry, Modifier.padding(top = 16.dp)) { Text("重试") }
    }
}

@Composable
fun EntryRow(
    client: WebDavClient,
    entry: DavEntry,
    loader: ImageLoader,
    allowNetwork: Boolean,
    index: Int,
    count: Int,
    selected: Boolean,
    playing: Boolean,
    progress: Float?,
    watched: Boolean,
    offline: Boolean,
    location: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val details = listOfNotNull(
        location,
        entry.size?.takeIf { !entry.isDirectory }?.let { Formatter.formatShortFileSize(context, it) },
        entry.modifiedDay,
        "已看".takeIf { watched },
        "已离线".takeIf { offline },
    ).joinToString(" · ")
    SegmentedListItem(
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 2.dp),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = {
            Thumbnail(client, entry, loader, allowNetwork, Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)))
        },
        trailingContent = trailing,
        supportingContent = {
            Column {
                if (details.isNotEmpty()) Text(details)
                if (progress != null) LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
                )
            }
        },
    ) {
        Text(
            entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }
}

/** 单击打开，长按多选；选中项加底色。 */
@Composable
private fun Modifier.selectable(selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)

/** 图片显示缩略图；未加载出来时显示类型图标。只有可见项会发起请求。 */
@Composable
fun Thumbnail(client: WebDavClient, entry: DavEntry, loader: ImageLoader, allowNetwork: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val icon = when {
        entry.isDirectory -> R.drawable.ic_folder
        entry.isVideo -> R.drawable.ic_video
        entry.isAudio -> R.drawable.ic_music
        entry.isImage -> R.drawable.ic_image
        entry.isArchive -> R.drawable.ic_archive
        entry.name.endsWith(".pdf", ignoreCase = true) -> R.drawable.ic_pdf
        else -> R.drawable.ic_file
    }
    var shown by remember(entry.cacheKey) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (!shown) TypeBadge(icon, Modifier.fillMaxSize())
        if (entry.isVideo) {
            // 视频只在不计流量的网络上生成缩略图
            val frame by produceState<File?>(null, entry.cacheKey, allowNetwork) {
                val unmetered = !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                value = VideoThumbnails.get(context, client, entry, unmetered)
            }
            frame?.let {
                AsyncImage(
                    model = it, imageLoader = loader, contentDescription = null,
                    contentScale = ContentScale.Crop, onSuccess = { shown = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (entry.isAudio) {
            // 和视频一样，只在不计流量的网络上读取
            val cover by produceState<File?>(null, entry.cacheKey, allowNetwork) {
                val unmetered = !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                value = AudioCovers.get(context, client, entry, unmetered)
            }
            cover?.let {
                AsyncImage(
                    model = it, imageLoader = loader, contentDescription = null,
                    contentScale = ContentScale.Crop, onSuccess = { shown = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (entry.isImage) {
            // 优先用服务器缩小的图；只能下原图时，过大的不自动下载
            var serverFailed by remember(entry.cacheKey) { mutableStateOf(false) }
            val thumbnail = client.thumbnailUrl(entry)?.takeUnless { serverFailed }
            val download = allowNetwork && (thumbnail != null || (entry.size ?: 0) <= MAX_THUMBNAIL_SOURCE)
            val request = remember(entry.cacheKey, download, thumbnail) {
                ImageRequest.Builder(context)
                    .data(Offline.file(context, entry.url, entry.size) ?: thumbnail ?: entry.url)
                    .diskCacheKey(if (thumbnail != null) "server-thumb:${entry.cacheKey}" else entry.cacheKey)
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
                onError = { if (thumbnail != null && download) serverFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val MAX_THUMBNAIL_SOURCE = 15L * 1024 * 1024

/** 从根目录到 directory 的各级页面。 */
fun ancestors(client: WebDavClient, directory: String): List<Browse> {
    val rootSize = client.root.pathSegments.count { it.isNotEmpty() }
    val below = directory.toHttpUrl().pathSegments.filter { it.isNotEmpty() }.drop(rootSize)
    return listOf(Browse(client.root.toString(), "davnil")) + below.indices.map { index ->
        val builder = client.root.newBuilder()
        below.take(index + 1).forEach { builder.addPathSegment(it) }
        Browse(builder.addPathSegment("").build().toString(), below[index])
    }
}
