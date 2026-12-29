@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.nlhaiuy.davnil.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.isVideo
import com.nlhaiuy.davnil.data.isAudio
import com.nlhaiuy.davnil.data.EntryOrder
import com.nlhaiuy.davnil.player.matchLyrics
import com.nlhaiuy.davnil.player.matchSubtitles
import androidx.activity.result.PickVisualMediaRequest
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isValidName
import com.nlhaiuy.davnil.data.isInfiniCloud
import com.nlhaiuy.davnil.transfer.Transfers
import com.nlhaiuy.davnil.transfer.uploadFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

private const val MAX_QUEUE = 500

internal const val RECOVERY_HINT = "短期内可用“＋ → 找回删除的文件”尝试恢复，刚上传的文件可能找不回。"

private sealed interface FileDialog {
    data object NewFolder : FileDialog
    data class Rename(val entry: DavEntry) : FileDialog
    data class Delete(val entries: List<DavEntry>) : FileDialog
    data class PickTarget(val entries: List<DavEntry>, val copy: Boolean) : FileDialog
}

class FileActions internal constructor(
    val newFolder: () -> Unit,
    val upload: () -> Unit,
    val uploadMedia: () -> Unit,
    val uploadTree: () -> Unit,
    val saveOffline: (List<DavEntry>) -> Unit,
    val playAll: (DavEntry) -> Unit,
    val playNext: (DavEntry) -> Unit,
    val enqueue: (DavEntry) -> Unit,
    val removeOffline: (DavEntry) -> Unit,
    val download: (List<DavEntry>) -> Unit,
    val rename: (DavEntry) -> Unit,
    val move: (List<DavEntry>) -> Unit,
    val copy: (List<DavEntry>) -> Unit,
    val delete: (List<DavEntry>) -> Unit,
)

/** 文件操作及其对话框。onDone 在云端内容变化后调用。 */
@Composable
fun rememberFileActions(
    model: AppModel,
    client: WebDavClient,
    directory: String,
    transfers: Transfers,
    snackbar: SnackbarHostState,
    onDone: suspend () -> Unit,
): FileActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val music = LocalMusic.current

    // 通知权限只影响能否看到进度，拒绝也照常传输
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotification() {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) {
            transfers.upload(files, directory)
            scope.launch { snackbar.showSnackbar("已加入上传队列") }
            askNotification()
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { files ->
        if (files.isNotEmpty()) {
            transfers.upload(files, directory)
            scope.launch { snackbar.showSnackbar("已加入上传队列") }
            askNotification()
        }
    }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null && busy == null) {
            busy = "整理文件夹"
            scope.launch {
                val message = try {
                    val count = uploadFolder(context.applicationContext, client, transfers, tree, directory)
                    if (count > 0) askNotification()
                    "已建立文件夹，$count 个文件加入上传队列"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    describe(e)
                }
                busy = null
                onDone()
                snackbar.showSnackbar(message)
            }
        }
    }

    /** 逐项执行，单项失败不影响其余项。 */
    fun <T> perform(label: String, targets: List<T>, action: suspend (T) -> Unit) {
        dialog = null
        if (busy != null) return
        busy = label
        scope.launch {
            var failed = 0
            var reason = ""
            for (target in targets) {
                try {
                    action(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    reason = describe(e)
                }
            }
            busy = null
            onDone()
            // “加入队列”只是排上了，并没有传完
            val success = if (label.startsWith("加入")) "已$label" else "${label}完成"
            snackbar.showSnackbar(if (failed == 0) success else "$failed 项${label}失败：$reason")
        }
    }

    when (val current = dialog) {
        null -> Unit
        FileDialog.NewFolder -> NameDialog("新建文件夹", "", { dialog = null }) { name ->
            perform("新建", listOf(name)) { client.createFolder(directory, it) }
        }
        is FileDialog.Rename -> NameDialog(
            "重命名", current.entry.name, { dialog = null }, keepExtension = !current.entry.isDirectory,
        ) { name ->
            perform("重命名", listOf(current.entry)) {
                if (name != it.name) {
                    client.move(it, directory, name)
                    if (it.isDirectory) model.forget(it.url)
                    model.places.forget(it.url)
                }
            }
        }
        is FileDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("删除 ${current.entries.size} 项？") },
            text = {
                Text(
                    current.entries.take(5).joinToString("\n") { it.name } +
                        (if (current.entries.size > 5) "\n…" else "") +
                        "\n\n将从云盘删除，文件夹内的内容一起删除。" +
                        if (client.isInfiniCloud) RECOVERY_HINT else "本应用无法恢复。"
                )
            },
            confirmButton = {
                TextButton({
                    perform("删除", current.entries) {
                        client.delete(it.url)
                        model.places.forget(it.url)
                        if (it.isDirectory) model.forget(it.url)
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton({ dialog = null }) { Text("取消") } },
        )
        is FileDialog.PickTarget -> FolderPicker(model, client, directory, current, { dialog = null }) { target ->
            val label = if (current.copy) "复制" else "移动"
            perform(label, current.entries) {
                if (current.copy) {
                    client.copy(it, target)
                } else {
                    client.move(it, target)
                    model.places.forget(it.url)
                    if (it.isDirectory) model.forget(it.url)
                }
                model.forget(target)
            }
        }
    }
    busy?.let {
        AlertDialog(
            onDismissRequest = {}, confirmButton = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Loading()
                    Text("正在$it…", Modifier.padding(start = 16.dp))
                }
            },
        )
    }

    return FileActions(
        newFolder = { dialog = FileDialog.NewFolder },
        upload = { picker.launch(arrayOf("*/*")) },
        uploadMedia = {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        },
        uploadTree = { treePicker.launch(null) },
        download = { entries ->
            askNotification()
            perform("加入下载队列", entries) { entry ->
                if (entry.isDirectory) {
                    transfers.downloadTree(model.collectFiles(client, entry))
                } else {
                    transfers.download(listOf(entry))
                }
            }
        },
        saveOffline = { entries ->
            askNotification()
            perform("加入离线队列", entries) { entry ->
                if (entry.isDirectory) {
                    transfers.saveOffline(model.collectFiles(client, entry).map { pair -> pair.first })
                } else {
                    val siblings = model.cached(directory).orEmpty()
                    // 视频连同字幕、歌曲连同歌词一起保存
                    val extra = when {
                        entry.isVideo -> matchSubtitles(entry, siblings)
                        entry.isAudio -> listOfNotNull(matchLyrics(entry, siblings))
                        else -> emptyList()
                    }
                    transfers.saveOffline(listOf(entry) + extra)
                }
            }
        },
        playAll = { folder ->
            scope.launch {
                if (busy != null) return@launch
                busy = "读取歌曲"
                try {
                    val songs = model.collectFiles(client, folder)
                        .filter { it.first.isAudio }
                        .sortedWith(compareBy<Pair<DavEntry, String>> { it.second }.thenBy(EntryOrder) { it.first })
                        .map { it.first }
                    busy = null
                    if (songs.isEmpty()) snackbar.showSnackbar("这个文件夹里没有歌曲")
                    // 队列要整体传给播放服务，过长会失败
                    else music?.playAll(songs.take(MAX_QUEUE))
                    if (songs.size > MAX_QUEUE) snackbar.showSnackbar("只加入了前 $MAX_QUEUE 首")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    busy = null
                    snackbar.showSnackbar(describe(e))
                }
            }
        },
        playNext = { entry ->
            music?.playNext(listOf(entry))
            scope.launch { snackbar.showSnackbar("下一首播放") }
        },
        enqueue = { entry ->
            music?.enqueue(listOf(entry))
            scope.launch { snackbar.showSnackbar("已加入队列") }
        },
        removeOffline = { entry ->
            Offline.remove(context, entry.url)
            scope.launch {
                onDone()
                snackbar.showSnackbar("已移除离线文件")
            }
        },
        rename = { dialog = FileDialog.Rename(it) },
        move = { dialog = FileDialog.PickTarget(it, copy = false) },
        copy = { dialog = FileDialog.PickTarget(it, copy = true) },
        delete = { dialog = FileDialog.Delete(it) },
    )
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    keepExtension: Boolean = false,
    onConfirm: (String) -> Unit,
) {
    // 重命名文件时默认只选中扩展名前面的部分，直接输入就能换名
    var value by remember {
        val dot = initial.lastIndexOf('.')
        val end = if (keepExtension && dot > 0) dot else initial.length
        mutableStateOf(TextFieldValue(initial, TextRange(0, end)))
    }
    val name = value.text
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LaunchedEffect(Unit) { focus.requestFocus() }
            OutlinedTextField(
                value, { value = it }, Modifier.focusRequester(focus), label = { Text("名称") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (isValidName(name)) onConfirm(name) }),
            )
        },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = isValidName(name)) { Text("确定") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderPicker(
    model: AppModel,
    client: WebDavClient,
    source: String,
    request: FileDialog.PickTarget,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val root = client.root.toString()
    var path by remember { mutableStateOf(listOf(root)) }
    val current = path.last()
    var folders by remember { mutableStateOf<List<DavEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(current) {
        folders = null
        error = null
        try {
            folders = model.refresh(client, current).filter { it.isDirectory }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
    }
    // 不能放进自己内部
    val selectedUrls = request.entries.map { it.url }
    val allowed = current.trimEnd('/') != source.trimEnd('/') &&
        request.entries.none { it.isDirectory && current.startsWith(it.url.trimEnd('/') + "/") }

    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 直接完全展开，否则底部的“放到这里”会在屏幕外
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (path.size > 1) IconButton({ path = path.dropLast(1) }) {
                Icon(painterResource(R.drawable.ic_back), "返回上一级")
            }
            val name = if (path.size > 1) current.toHttpUrl().pathSegments.last { it.isNotEmpty() } else "根目录"
            Text(
                (if (request.copy) "复制到：" else "移动到：") + name,
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton({ creating = true }, enabled = folders != null) { Text("新建文件夹") }
        }
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (folders == null && error == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.height(320.dp)) {
            items(folders.orEmpty().filter { it.url !in selectedUrls }, key = { it.url }) { folder ->
                ListItem(
                    headlineContent = { Text(folder.name) },
                    leadingContent = { TypeBadge(R.drawable.ic_folder, Modifier.size(40.dp)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { path = path + folder.url },
                )
            }
        }
        Button(
            { onPick(current) },
            Modifier.fillMaxWidth().padding(16.dp),
            enabled = allowed && folders != null,
        ) { Text("放到这里") }
    }

    if (creating) NameDialog("新建文件夹", "", { creating = false }) { name ->
        creating = false
        scope.launch {
            try {
                client.createFolder(current, name)
                // 直接进入新建的文件夹
                path = path + client.child(current, name, directory = true).toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describe(e)
            }
        }
    }
}

/** 右下角的新建和上传按钮，点开是一组大按钮。 */
@Composable
fun NewFab(actions: FileActions, onRestore: (() -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    BackHandler(open) { open = false }
    FloatingActionButtonMenu(
        expanded = open,
        modifier = Modifier.offset(x = 16.dp, y = 16.dp),
        button = {
            ToggleFloatingActionButton(checked = open, onCheckedChange = { open = it }) {
                val icon by remember { derivedStateOf { if (checkedProgress > 0.5f) R.drawable.ic_close else R.drawable.ic_add } }
                Icon(
                    painterResource(icon), "新建或上传",
                    with(ToggleFloatingActionButtonDefaults) { Modifier.animateIcon({ checkedProgress }) },
                )
            }
        },
    ) {
        @Composable
        fun item(icon: Int, label: String, run: () -> Unit) {
            FloatingActionButtonMenuItem(
                onClick = { open = false; run() },
                text = { Text(label) },
                icon = { Icon(painterResource(icon), null) },
            )
        }
        if (onRestore != null) item(R.drawable.ic_refresh, "找回删除的文件", onRestore)
        item(R.drawable.ic_folder, "新建文件夹", actions.newFolder)
        item(R.drawable.ic_image, "上传照片和视频", actions.uploadMedia)
        item(R.drawable.ic_file, "上传文件", actions.upload)
        item(R.drawable.ic_move, "上传文件夹", actions.uploadTree)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(count: Int, onSelectAll: () -> Unit, onClose: () -> Unit, more: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text("已选 $count 项") },
        navigationIcon = {
            IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), "取消选择") }
        },
        actions = {
            IconButton(onSelectAll) { Icon(painterResource(R.drawable.ic_select_all), "全选") }
            more()
        },
    )
}

/** 多选操作：浮在列表上方的圆角工具栏。 */
@Composable
fun SelectionBottomBar(selected: List<DavEntry>, actions: FileActions) {
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            val row: RowScope = this
            @Composable
            fun action(icon: Int, label: String, enabled: Boolean = selected.isNotEmpty(), run: () -> Unit) {
                Column(
                    with(row) { Modifier.weight(1f) }.clip(RoundedCornerShape(24.dp))
                        .clickable(enabled = enabled, onClick = run).padding(vertical = 8.dp)
                        .alpha(if (enabled) 1f else 0.38f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(painterResource(icon), contentDescription = null)
                    Text(label, style = MaterialTheme.typography.labelSmall)
                }
            }
            action(R.drawable.ic_download, "下载") { actions.download(selected) }
            action(R.drawable.ic_check, "离线") { actions.saveOffline(selected) }
            action(R.drawable.ic_move, "移动") { actions.move(selected) }
            action(R.drawable.ic_copy, "复制") { actions.copy(selected) }
            action(R.drawable.ic_edit, "重命名", selected.size == 1) { actions.rename(selected[0]) }
            action(R.drawable.ic_delete, "删除") { actions.delete(selected) }
        }
    }
}

/** 单个项目的"⋮"按钮，点开底部面板。 */
@Composable
fun EntryMenu(entry: DavEntry, actions: FileActions, favorite: Boolean, onFavorite: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), "更多操作") }
    if (!open) return
    val list = buildList {
        fun item(icon: Int, label: String, danger: Boolean = false, run: () -> Unit) {
            add(SheetAction(icon, label, danger, run = run))
        }
        if (entry.isDirectory) {
            item(if (favorite) R.drawable.ic_star else R.drawable.ic_star_outline, if (favorite) "取消收藏" else "收藏", run = onFavorite)
            item(R.drawable.ic_play, "播放全部（含子文件夹）") { actions.playAll(entry) }
        }
        if (entry.isAudio) {
            item(R.drawable.ic_next, "下一首播放") { actions.playNext(entry) }
            item(R.drawable.ic_queue, "加入队列") { actions.enqueue(entry) }
        }
        item(R.drawable.ic_download, "下载") { actions.download(listOf(entry)) }
        if (!entry.isDirectory && Offline.file(context, entry.url) != null) {
            item(R.drawable.ic_close, "移除离线") { actions.removeOffline(entry) }
        } else {
            item(R.drawable.ic_check, "离线保存") { actions.saveOffline(listOf(entry)) }
        }
        item(R.drawable.ic_move, "移动") { actions.move(listOf(entry)) }
        item(R.drawable.ic_copy, "复制") { actions.copy(listOf(entry)) }
        item(R.drawable.ic_edit, "重命名") { actions.rename(entry) }
        item(R.drawable.ic_delete, "删除", danger = true) { actions.delete(listOf(entry)) }
    }
    ActionSheet(entry.name, { open = false }, list)
}
