package com.nlhaiuy.davnil.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import android.net.ConnectivityManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.Category
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.SortBy
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isAudio
import com.nlhaiuy.davnil.data.isArchive
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.isVideo
import com.nlhaiuy.davnil.data.sortedFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private fun icon(category: Category) = when (category) {
    Category.IMAGE -> R.drawable.ic_image
    Category.VIDEO -> R.drawable.ic_video
    Category.AUDIO -> R.drawable.ic_music
    Category.DOCUMENT -> R.drawable.ic_file
    Category.ARCHIVE -> R.drawable.ic_archive
}

/** 整个网盘里的文件按类型汇总。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(model: AppModel, client: WebDavClient, onOpen: (Category) -> Unit) {
    val context = LocalContext.current
    val state by model.categories.collectAsStateWithLifecycle()
    LaunchedEffect(client) { model.scanCategories(client, force = false) }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("分类") },
                    actions = {
                        TextButton({ model.scanCategories(client, force = true) }, enabled = !state.scanning) {
                            Text("重新扫描")
                        }
                    },
                )
                if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val status = state.error ?: when {
                state.scanning -> "正在扫描，已读取 ${state.folders} 个文件夹"
                state.scannedAt > 0 -> listOfNotNull(
                    if (System.currentTimeMillis() - state.scannedAt < 60_000) "刚刚扫描"
                    else "扫描于 " + DateUtils.getRelativeTimeSpanString(state.scannedAt),
                    "${state.failed} 个文件夹读取失败".takeIf { state.failed > 0 },
                    "文件夹太多，只扫描了一部分".takeIf { state.truncated },
                ).joinToString(" · ")
                else -> ""
            }
            Text(
                status, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(Category.entries, key = { it.name }) { category ->
                    val files = remember(state.files) { state.files.filter(category::matches) }
                    Surface(
                        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceBright,
                        modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable { onOpen(category) },
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TypeBadge(icon(category))
                            Text(category.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (state.scannedAt == 0L) "—"
                                else "${files.size} 个 · " +
                                    Formatter.formatShortFileSize(context, files.sumOf { it.size ?: 0 }),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 一个分类里的全部文件。图片和视频用缩略图网格，其余用列表。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryScreen(
    model: AppModel,
    client: WebDavClient,
    category: Category,
    onOpen: (NavKey) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val music = LocalMusic.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val state by model.categories.collectAsStateWithLifecycle()
    var sort by remember { mutableStateOf(model.sortBy) }
    var menu by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(client) { model.scanCategories(client, force = false) }
    val files = remember(state.files, category, sort) { state.files.filter(category::matches).sortedFor(sort) }
    val loader = remember(client) { model.imageLoader(client) }
    val allowNetwork = remember {
        model.meteredThumbnails || !context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
    }
    fun parentOf(url: String) = url.trimEnd('/').substringBeforeLast('/') + "/"

    fun open(entry: DavEntry) {
        when {
            entry.isVideo -> onOpen(Play(parentOf(entry.url), entry.url, entry.name))
            // 在整个分类里左右翻
            entry.isImage -> onOpen(Photo(model.categoryKey(category), entry.url))
            entry.isAudio -> {
                // 队列一次最多 500 首，从点的这首附近取
                val from = (files.indexOf(entry) - 100).coerceIn(0, (files.size - 500).coerceAtLeast(0))
                music?.playFolder(files.drop(from).take(500), entry.url)
            }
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

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(category.label) },
                    navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
                    actions = {
                        Box {
                            IconButton({ menu = true }) { Icon(painterResource(R.drawable.ic_sort), "排序") }
                            DropdownMenu(menu, { menu = false }) {
                                for (option in SortBy.entries) DropdownMenuItem(
                                    text = { Text(option.label) },
                                    leadingIcon = {
                                        if (sort == option) Icon(painterResource(R.drawable.ic_check), "当前排序")
                                    },
                                    onClick = {
                                        sort = option
                                        model.sortBy = option
                                        menu = false
                                    },
                                )
                            }
                        }
                    },
                )
                if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (files.isEmpty()) {
                Text(if (state.scanning) "扫描中…" else "没有${category.label}", Modifier.align(Alignment.Center))
            } else if (category == Category.IMAGE || category == Category.VIDEO) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp), modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(files, key = { it.url }) { entry ->
                        Column(
                            Modifier.clip(RoundedCornerShape(10.dp)).clickable { open(entry) }
                                .semantics { contentDescription = entry.name },
                        ) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))) {
                                Thumbnail(client, entry, loader, allowNetwork, Modifier.fillMaxSize())
                            }
                            // 视频光看一帧分不清，带上文件名
                            if (category == Category.VIDEO) Text(
                                entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(2.dp),
                            )
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    itemsIndexed(files, key = { _, it -> it.url }) { index, entry ->
                        val folder = parentOf(entry.url)
                        val path = remember(folder) { ancestors(client, folder) }
                        EntryRow(
                            client, entry, loader, allowNetwork,
                            index = index, count = files.size,
                            selected = false,
                            playing = music?.state?.url == entry.url,
                            progress = null,
                            watched = false,
                            offline = remember(entry.url) { Offline.file(context, entry.url, entry.size) != null },
                            location = path.drop(1).joinToString("/") { it.title }.ifEmpty { null },
                            onClick = { open(entry) },
                            onLongClick = {},
                        ) {
                            IconButton({ onOpen(path.last()) }) {
                                Icon(painterResource(R.drawable.ic_folder), "打开所在文件夹")
                            }
                        }
                    }
                }
            }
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
