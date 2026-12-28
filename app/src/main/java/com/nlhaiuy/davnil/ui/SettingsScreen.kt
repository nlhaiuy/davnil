package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.app.KeyguardManager
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.player.AudioCache
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nlhaiuy.davnil.data.Update
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.update.AutoUpdate
import com.nlhaiuy.davnil.update.ShizukuInstall
import kotlinx.coroutines.CancellationException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nlhaiuy.davnil.ThemeMode
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isInfiniCloud
import com.nlhaiuy.davnil.player.SubtitleStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(model: AppModel, client: WebDavClient, onOpenOffline: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val style = remember { SubtitleStyle(context) }
    var scale by remember { mutableFloatStateOf(style.scale) }
    var position by remember { mutableIntStateOf(style.position) }
    var metered by remember { mutableStateOf(model.meteredThumbnails) }
    var cache by remember { mutableLongStateOf(-1L) }
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { cache = model.cacheSize() }
    var update by remember { mutableStateOf<Update?>(null) }
    var updateStatus by remember { mutableStateOf("当前版本 ${Updater.installedVersion(context)}") }
    val transfers = remember { Transfers.get(context.applicationContext) }
    var wifiOnly by remember { mutableStateOf(transfers.wifiOnly) }
    var audioLimit by remember { mutableLongStateOf(AudioCache.limitMb(context)) }
    var audioSize by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(Unit) { audioSize = withContext(Dispatchers.IO) { AudioCache.size(context) } }
    var appLock by remember { mutableStateOf(model.appLock) }
    val secure = remember { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
    var offlineSize by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(Unit) { offlineSize = withContext(Dispatchers.IO) { Offline.size(context) } }
    var log by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }

    val theme by model.theme.collectAsStateWithLifecycle()

    Scaffold(topBar = { TopAppBar(title = { Text("设置") }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("账户")
            Group {
                ListItem(
                    headlineContent = { Text(client.account.user) },
                    supportingContent = { Text(client.account.url) },
                    trailingContent = { TextButton({ confirmLogout = true }) { Text("退出登录") } },
                )
                if (client.isInfiniCloud) CapacityItem(client)
                if (client.isInfiniCloud) ListItem(
                    headlineContent = { Text("网页版账户") },
                    supportingContent = { Text("免费账户两年不登录网页版会被删除") },
                    modifier = Modifier.clickable { openMyPage(context) },
                )
            }
            Section("外观与浏览")
            Group {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (mode in ThemeMode.entries) {
                        FilterChip(theme == mode, { model.setTheme(mode) }, { Text(mode.label) })
                    }
                }
                ListItem(
                    headlineContent = { Text("移动网络下加载缩略图") },
                    trailingContent = { Switch(metered, null) },
                    modifier = Modifier.toggleable(metered, role = Role.Switch) {
                        metered = it
                        model.meteredThumbnails = it
                    },
                )
            }
            Section("播放")
            Group {
                var videoWarning by remember { mutableStateOf(model.meteredVideoWarning) }
                ListItem(
                    headlineContent = { Text("用流量播放视频前提醒") },
                    trailingContent = { Switch(videoWarning, null) },
                    modifier = Modifier.toggleable(videoWarning, role = Role.Switch) {
                        videoWarning = it
                        model.meteredVideoWarning = it
                    },
                )
                Stepper("字幕字号", "${(scale * 100).roundToInt()}%") { step ->
                    style.scale += step * 0.1f
                    scale = style.scale
                }
                Stepper("字幕高度", if (position == 100) "最底部" else "上移 ${100 - position}%") { step ->
                    style.position -= step * 5
                    position = style.position
                }
                ListItem(
                    headlineContent = { Text("歌曲缓存") },
                    supportingContent = {
                        Text(if (audioSize < 0) "计算中…" else "已用 ${Formatter.formatShortFileSize(context, audioSize)}")
                    },
                    trailingContent = {
                        TextButton({
                            scope.launch {
                                audioSize = withContext(Dispatchers.IO) {
                                    AudioCache.clear(context)
                                    AudioCache.size(context)
                                }
                            }
                        }, enabled = audioSize > 0) { Text("清除") }
                    },
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (limit in AudioCache.LIMITS) {
                        FilterChip(audioLimit == limit, {
                            AudioCache.setLimitMb(context, limit)
                            audioLimit = limit
                        }, { Text(if (limit < 1024) "$limit MB" else "${limit / 1024} GB") })
                    }
                }
                Text(
                    "缓存上限在应用下次启动后生效", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
            Section("传输与存储")
            Group {
                ListItem(
                    headlineContent = { Text("仅在 Wi-Fi 下上传下载") },
                    trailingContent = { Switch(wifiOnly, null) },
                    modifier = Modifier.toggleable(wifiOnly, role = Role.Switch) {
                        wifiOnly = it
                        transfers.wifiOnly = it
                    },
                )
                ListItem(
                    headlineContent = { Text("离线文件") },
                    modifier = Modifier.clickable(onClick = onOpenOffline),
                    supportingContent = {
                        Text(if (offlineSize < 0) "计算中…" else "已用 ${Formatter.formatShortFileSize(context, offlineSize)}")
                    },
                    trailingContent = {
                        TextButton({ confirmClear = true }, enabled = offlineSize > 0) { Text("全部移除") }
                    },
                )
                ListItem(
                    headlineContent = { Text("缓存") },
                    supportingContent = { Text(if (cache < 0) "计算中…" else Formatter.formatShortFileSize(context, cache)) },
                    trailingContent = {
                        TextButton({
                            cache = -1
                            scope.launch {
                                model.clearCache()
                                cache = model.cacheSize()
                            }
                        }, enabled = cache > 0) { Text("清除") }
                    },
                )
            }
            Section("安全与后台")
            Group {
                ListItem(
                    headlineContent = { Text("应用锁") },
                    supportingContent = {
                        Text(if (secure) "离开超过 30 秒后需要指纹或锁屏密码" else "请先在系统里设置锁屏密码")
                    },
                    trailingContent = { Switch(appLock, null, enabled = secure) },
                    modifier = Modifier.toggleable(appLock, enabled = secure, role = Role.Switch) {
                        appLock = it
                        model.appLock = it
                    },
                )
                ListItem(
                    headlineContent = { Text("后台运行") },
                    supportingContent = { Text("息屏后音乐或传输中断时，在这里允许后台运行并关闭电池限制") },
                    modifier = Modifier.clickable {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            )
                        )
                    },
                )
            }
            Section("关于与排错")
            Group {
                ListItem(
                    headlineContent = { Text("检查更新") },
                    supportingContent = { Text(updateStatus) },
                    modifier = Modifier.clickable {
                        updateStatus = "检查中…"
                        scope.launch {
                            try {
                                update = Updater.check(context)
                                updateStatus = if (update == null) "已是最新版本" else "有新版本"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                updateStatus = describe(e)
                            }
                        }
                    },
                )
                var auto by remember { mutableStateOf(AutoUpdate.enabled(context)) }
                var shizuku by remember { mutableStateOf<String?>(null) }
                fun toggle(value: Boolean) {
                    shizuku = null
                    if (!value) {
                        auto = false
                        AutoUpdate.setEnabled(context, false)
                        return
                    }
                    scope.launch {
                        when {
                            !ShizukuInstall.await() -> shizuku = "Shizuku 没有运行，请先启动它"
                            !ShizukuInstall.requestPermission() -> shizuku = "没有获得 Shizuku 授权"
                            else -> {
                                auto = true
                                AutoUpdate.setEnabled(context, true)
                            }
                        }
                    }
                }
                // 重启手机后 Shizuku 要重新启动，开着也可能暂时用不了
                LaunchedEffect(auto) {
                    if (auto && !(ShizukuInstall.await() && ShizukuInstall.authorized())) {
                        shizuku = "Shizuku 现在不可用，启动它之后自动恢复"
                    }
                }
                ListItem(
                    headlineContent = { Text("自动更新") },
                    supportingContent = { Text(shizuku ?: "通过 Shizuku 在后台安装，不打断播放和传输") },
                    trailingContent = { Switch(auto, { toggle(it) }) },
                    modifier = Modifier.clickable { toggle(!auto) },
                )
                ListItem(
                    headlineContent = { Text("服务器检测") },
                    supportingContent = { Text("只读，查看服务器支持哪些功能") },
                    modifier = Modifier.clickable { checking = true },
                )
                ListItem(
                    headlineContent = { Text("错误日志") },
                    supportingContent = { Text("闪退或出错后，在这里复制内容") },
                    modifier = Modifier.clickable { log = Diagnostics.read() },
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    update?.let { found -> UpdateDialog(found) { update = null } }
    if (checking) ServerCheckDialog(client) { checking = false }

    log?.let { text ->
        AlertDialog(
            onDismissRequest = { log = null },
            title = { Text("错误日志") },
            text = { Text(text.ifEmpty { "暂无记录" }.takeLast(4000), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton({
                    clipboard.setPrimaryClip(ClipData.newPlainText("davnil", text))
                    log = null
                }, enabled = text.isNotEmpty()) { Text("复制") }
            },
            dismissButton = {
                TextButton({
                    Diagnostics.clear()
                    log = null
                }) { Text("清空") }
            },
        )
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("移除全部离线文件？") },
        text = { Text("只删除本机副本，云盘里的文件不受影响。") },
        confirmButton = {
            TextButton({
                confirmClear = false
                scope.launch {
                    withContext(Dispatchers.IO) { Offline.clear(context) }
                    offlineSize = 0
                }
            }) { Text("移除") }
        },
        dismissButton = { TextButton({ confirmClear = false }) { Text("取消") } },
    )

    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("退出登录？") },
        text = { Text("本机的离线文件、收藏、传输队列、播放进度、缓存和 API key 会一起清除。云盘里的文件不受影响。") },
        confirmButton = { TextButton(model::logout) { Text("退出") } },
        dismissButton = { TextButton({ confirmLogout = false }) { Text("取消") } },
    )
}

@Composable
private fun Section(title: String) {
    Text(
        title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun Stepper(title: String, value: String, onStep: (Int) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(value) },
        trailingContent = {
            Row {
                TextButton({ onStep(-1) }) { Text("－") }
                TextButton({ onStep(1) }) { Text("＋") }
            }
        },
    )
}
