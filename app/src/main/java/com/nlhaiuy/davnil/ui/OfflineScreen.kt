package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.lazy.itemsIndexed
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation3.runtime.NavKey
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.isAudio
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.isArchive
import com.nlhaiuy.davnil.data.isVideo
import kotlinx.coroutines.launch

/** 集中查看、播放和删除离线保存的文件。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineScreen(onOpen: (NavKey) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val music = LocalMusic.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var items by remember { mutableStateOf(Offline.list(context)) }
    var unknown by remember { mutableStateOf(Offline.unindexed(context)) }

    fun open(item: Offline.Item) {
        val entry = DavEntry(item.name, item.url, false, item.file.length(), null)
        val directory = item.url.substringBeforeLast('/') + "/"
        when {
            entry.isVideo -> onOpen(Play(directory, item.url, item.name))
            entry.isImage -> onOpen(Photo(directory, item.url))
            entry.isAudio -> music?.playFolder(
                items.map { DavEntry(it.name, it.url, false, it.file.length(), null) }.filter { it.isAudio },
                item.url,
            )
            entry.isArchive -> onOpen(ArchiveFile(item.url, item.name, item.file.length()))
            item.name.endsWith(".pdf", ignoreCase = true) -> onOpen(PdfFile(item.url, item.name, item.file.length()))
            item.name.substringAfterLast('.', "").lowercase() in textExtensions && item.file.length() <= 1024 * 1024 ->
                onOpen(TextFile(item.url, item.name))
            else -> {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", item.file)
                val type = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase()) ?: "*/*"
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                view.clipData = ClipData.newRawUri(null, uri)
                try {
                    context.startActivity(view)
                } catch (_: ActivityNotFoundException) {
                    scope.launch { snackbar.showSnackbar("没有能打开此文件的应用") }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("离线文件") },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (items.isEmpty() && unknown.isEmpty()) {
                Text("还没有离线文件", Modifier.align(Alignment.Center))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (items.isNotEmpty()) item {
                    val total = items.sumOf { it.file.length() }
                    Text(
                        "${items.size} 个文件，${Formatter.formatShortFileSize(context, total)}",
                        Modifier.padding(16.dp),
                    )
                }
                itemsIndexed(items, key = { _, it -> it.url }) { index, item ->
                    ListItem(
                        colors = groupColors(),
                        headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(Formatter.formatShortFileSize(context, item.file.length())) },
                        leadingContent = {
                            val entry = DavEntry(item.name, item.url, false, null, null)
                            TypeBadge(
                                when {
                                    entry.isVideo -> R.drawable.ic_video
                                    entry.isAudio -> R.drawable.ic_music
                                    entry.isImage -> R.drawable.ic_image
                                    entry.isArchive -> R.drawable.ic_archive
                                    item.name.endsWith(".pdf", ignoreCase = true) -> R.drawable.ic_pdf
                                    else -> R.drawable.ic_file
                                },
                            )
                        },
                        trailingContent = {
                            IconButton({
                                Offline.remove(context, item.url)
                                items = Offline.list(context)
                            }) { Icon(painterResource(R.drawable.ic_delete), "移除离线") }
                        },
                        modifier = Modifier.groupItem(index, items.size).clickable { open(item) },
                    )
                }
                if (unknown.isNotEmpty()) item {
                    ListItem(
                        headlineContent = { Text("旧版本保存的 ${unknown.size} 个文件") },
                        supportingContent = { Text("没有记录文件名；在原文件夹里仍可离线打开") },
                        trailingContent = {
                            TextButton({
                                unknown.forEach { it.delete() }
                                unknown = Offline.unindexed(context)
                            }) { Text("删除") }
                        },
                    )
                }
            }
        }
    }
}
