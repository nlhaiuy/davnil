package com.nlhaiuy.davnil.ui

import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.player.FolderPreferences
import com.nlhaiuy.davnil.data.Place
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.SurfaceView
import android.view.WindowManager
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isVideo
import com.nlhaiuy.davnil.data.sortedFor
import com.nlhaiuy.davnil.player.MpvPlayer
import com.nlhaiuy.davnil.player.PlaybackState
import com.nlhaiuy.davnil.player.StreamProxy
import com.nlhaiuy.davnil.player.SubtitleStyle
import com.nlhaiuy.davnil.player.matchSubtitles
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PlayerScreen(model: AppModel, client: WebDavClient, route: Play, onBack: () -> Unit) {
    var url by rememberSaveable { mutableStateOf(route.url) }
    var title by rememberSaveable { mutableStateOf(route.title) }
    key(url) {
        PlayerContent(model, client, Play(route.directory, url, title), onBack) { next ->
            url = next.url
            title = next.name
        }
    }
}

@Composable
private fun PlayerContent(
    model: AppModel,
    client: WebDavClient,
    key: Play,
    onBack: () -> Unit,
    onNext: (DavEntry) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as Activity
    val player = remember { MpvPlayer(context.applicationContext) }
    val state by player.state.collectAsStateWithLifecycle()
    var notice by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var hud by remember { mutableStateOf<Hud?>(null) }
    var portrait by remember { mutableStateOf<Boolean?>(null) }
    var locked by remember { mutableStateOf(false) }
    var lockHint by remember { mutableStateOf(false) }
    // 上次看到的位置；大于 0 时提示可从头播放
    var resumedFrom by remember { mutableStateOf(model.position(key.url)) }
    val next = remember {
        val videos = model.cached(key.directory).orEmpty().sortedFor(model.sortBy).filter { it.isVideo }
        val index = videos.indexOfFirst { it.url == key.url }
        if (index >= 0) videos.getOrNull(index + 1) else null
    }
    var countdown by remember { mutableStateOf<Int?>(null) }
    val preferences = remember { FolderPreferences(context, key.directory) }
    var applied by remember { mutableStateOf(false) }
    LaunchedEffect(state.loaded, state.tracks) {
        // 等轨道列表就绪后应用一次
        if (!applied && state.loaded && state.tracks.isNotEmpty()) {
            applied = true
            preferences.apply(player, state.tracks)
        }
    }

    LaunchedEffect(state.loaded) {
        if (state.loaded) model.places.addRecentVideo(Place(key.url, key.title, key.directory))
    }
    LaunchedEffect(state.ended) {
        countdown = null
        if (!state.ended || !state.loaded || next == null) return@LaunchedEffect
        countdown = 5
        while (true) {
            delay(1_000)
            val left = countdown ?: return@LaunchedEffect
            if (left <= 1) break
            countdown = left - 1
        }
        onNext(next)
    }
    LaunchedEffect(state.loaded) {
        if (state.loaded && resumedFrom > 0) {
            delay(6_000)
            resumedFrom = 0.0
        }
    }
    LaunchedEffect(lockHint) {
        if (lockHint) {
            delay(3_000)
            lockHint = false
        }
    }
    BackHandler(locked) { lockHint = true }
    var interaction by remember { mutableStateOf(0) }
    val proxy = remember {
        StreamProxy(client, key.url) { notice = "服务器不支持分段读取，拖动进度可能失败" }
    }

    fun save() {
        val s = player.state.value
        // 还没跳到上次位置时保存会把进度清掉
        if (!s.loaded) return
        model.savePosition(key.url, s.position, s.duration)
    }

    DisposableEffect(Unit) {
        val window = activity.window
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // 来电、其他应用播放、拔耳机时暂停
        val audio = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setOnAudioFocusChangeListener { change -> if (change < 0) player.setPaused(true) }
            .build()
        audio.requestAudioFocus(focus)
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = player.setPaused(true)
        }
        ContextCompat.registerReceiver(
            context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        onDispose {
            save()
            context.unregisterReceiver(noisy)
            audio.abandonAudioFocusRequest(focus)
            player.release()
            proxy.close()
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // 默认按画面比例决定方向，手动切换后以手动为准
    LaunchedEffect(portrait, state.aspect) {
        val vertical = portrait ?: state.aspect?.let { it < 1.0 } ?: false
        activity.requestedOrientation = if (vertical) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        player.setPaused(true)
        save()
    }

    // 先取字幕和字体，再开始播放
    LaunchedEffect(Unit) {
        var subtitles = emptyList<Pair<File, String>>()
        // 单个字幕或字体失败不影响其余的
        suspend fun <T> attempt(label: String, block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice = "${label}加载失败：${describe(e)}"
            null
        }
        val siblings = attempt("字幕列表") { model.cached(key.directory) ?: model.refresh(client, key.directory) }
        if (siblings != null) {
            val video = siblings.firstOrNull { it.url == key.url }
                ?: DavEntry(key.title, key.url, false, null, null)
            // 离线观看时字体拿不到，字幕仍要能用
            attempt("字体") { downloadFonts(model, client, siblings, player.fontsDir) }
            val folder = File(context.cacheDir, "subtitles").apply {
                deleteRecursively()
                mkdirs()
            }
            subtitles = matchSubtitles(video, siblings).mapIndexedNotNull { index, entry ->
                attempt("字幕") {
                    val file = File(folder, "$index.${entry.name.substringAfterLast('.')}")
                    file.writeBytes(
                        toUtf8(Offline.file(context, entry.url)?.readBytes() ?: client.bytes(entry.url, MAX_SUBTITLE))
                    )
                    file to entry.name
                }
            }
        }
        val local = Offline.file(context, key.url)
        player.load(local?.path ?: proxy.url, model.position(key.url), subtitles)
    }

    // 定期记录进度，应用被系统清理时不至于丢失
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            save()
        }
    }

    LaunchedEffect(controls, interaction, state.paused) {
        if (controls && !state.paused) {
            delay(4_000)
            controls = false
        }
    }
    LaunchedEffect(hud) {
        if (hud != null) {
            delay(800)
            hud = null
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4_000)
            notice = null
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { SurfaceView(it).apply { holder.addCallback(player) } },
            modifier = Modifier.fillMaxSize(),
        )
        if (locked) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { lockHint = true } })
        } else PlayerGestures(
            activity = activity,
            player = player,
            onTap = { controls = !controls },
            onHud = { hud = it },
        )

        if (!state.loaded && state.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        hud?.let { HudOverlay(it) }
        (state.error ?: notice)?.let {
            Text(
                it, color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp)
                    .background(Color(0xB3000000)).padding(12.dp),
            )
        }

        if (locked && lockHint) {
            IconButton(
                { locked = false; controls = true },
                Modifier.align(Alignment.CenterStart).padding(32.dp).size(56.dp)
                    .background(Color(0x99000000), RoundedCornerShape(28.dp)),
            ) { Icon(painterResource(R.drawable.ic_lock), "解锁", tint = Color.White) }
        }
        if (controls && panel == null && !locked) {
            IconButton(
                { locked = true; lockHint = true },
                Modifier.align(Alignment.CenterStart).padding(32.dp).size(56.dp)
                    .background(Color(0x99000000), RoundedCornerShape(28.dp)),
            ) { Icon(painterResource(R.drawable.ic_unlock), "锁定屏幕", tint = Color.White) }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x80000000))
                    .safeDrawingPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onBack) {
                    Icon(painterResource(R.drawable.ic_back), "返回", tint = Color.White)
                }
                Text(key.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            var dragging by remember { mutableStateOf(false) }
            var target by remember { mutableFloatStateOf(0f) }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x80000000))
                    .safeDrawingPadding().padding(horizontal = 16.dp),
            ) {
                Slider(
                    value = if (dragging) target else state.position.toFloat(),
                    onValueChange = {
                        dragging = true
                        target = it
                        interaction++
                    },
                    onValueChangeFinished = {
                        player.seekTo(target.toDouble())
                        dragging = false
                    },
                    valueRange = 0f..state.duration.toFloat().coerceAtLeast(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton({ player.togglePause(); interaction++ }) {
                        val icon = if (state.paused || state.ended) R.drawable.ic_play else R.drawable.ic_pause
                        Icon(painterResource(icon), "播放或暂停", tint = Color.White)
                    }
                    val shown = if (dragging) target.toDouble() else state.position
                    Text("${clock(shown)} / ${clock(state.duration)}", color = Color.White)
                    Box(Modifier.weight(1f))
                    @Composable
                    fun tool(icon: Int, label: String, open: () -> Unit) {
                        IconButton({ open(); interaction++ }) {
                            Icon(painterResource(icon), label, tint = Color.White)
                        }
                    }
                    tool(R.drawable.ic_speed, "倍速") { panel = Panel.SPEED }
                    if (state.tracks.count { it.type == "audio" } > 1) {
                        tool(R.drawable.ic_audio, "音轨") { panel = Panel.AUDIO }
                    }
                    tool(R.drawable.ic_subtitles, "字幕") {
                        player.refreshTracks()
                        panel = Panel.SUBTITLE
                    }
                    tool(R.drawable.ic_rotate, "旋转画面") {
                        portrait = !(portrait ?: ((state.aspect ?: 2.0) < 1.0))
                    }
                }
            }
        }
        panel?.let { PlayerPanel(it, state, player, preferences) { panel = null } }

        val left = countdown
        if (left != null && next != null && !locked) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(16.dp))
                    .padding(20.dp).widthIn(max = 360.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("$left 秒后播放下一个", color = Color.Gray)
                Text(next.name, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row {
                    TextButton({ countdown = null }) { Text("取消") }
                    TextButton({ onNext(next) }) { Text("立即播放") }
                }
            }
        } else if (state.loaded && resumedFrom > 0 && !locked) {
            Row(
                Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(start = 16.dp, bottom = 120.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(24.dp)).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("已从 ${clock(resumedFrom)} 继续", color = Color.White)
                TextButton({ player.seekTo(0.0); resumedFrom = 0.0 }) { Text("从头播放") }
            }
        }
    }
}

private enum class Panel { SPEED, AUDIO, SUBTITLE }

/** 手势反馈。align 为 -1、0、1 表示左、中、右。 */
private data class Hud(val icon: Int, val text: String, val fraction: Float? = null, val align: Int = 0)

@Composable
private fun BoxScope.HudOverlay(hud: Hud) {
    val alignment = when (hud.align) {
        -1 -> Alignment.CenterStart
        1 -> Alignment.CenterEnd
        else -> Alignment.Center
    }
    Column(
        Modifier.align(alignment).padding(48.dp)
            .background(Color(0xB3000000), RoundedCornerShape(16.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(hud.icon), null, Modifier.size(32.dp), tint = Color.White)
        Text(hud.text, color = Color.White, modifier = Modifier.padding(top = 8.dp))
        hud.fraction?.let { value ->
            LinearProgressIndicator(progress = { value }, Modifier.padding(top = 8.dp).width(140.dp))
        }
    }
}

/** 画面内的选项面板：横屏靠右，竖屏靠底，不打断全屏。 */
@Composable
private fun BoxScope.PlayerPanel(
    panel: Panel,
    state: PlaybackState,
    player: MpvPlayer,
    preferences: FolderPreferences,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } })
    val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val shape = if (wide) RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
    else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    val size = if (wide) Modifier.width(320.dp).fillMaxHeight() else Modifier.fillMaxWidth().heightIn(max = 420.dp)
    Column(
        Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter).then(size)
            .background(Color(0xE61C1C1E), shape)
            .pointerInput(Unit) { detectTapGestures { } }
            .verticalScroll(rememberScrollState()).safeDrawingPadding().padding(vertical = 8.dp),
    ) {
        @Composable
        fun title(text: String) =
            Text(text, color = Color.Gray, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        @Composable
        fun option(text: String, selected: Boolean, onClick: () -> Unit) {
            Text(
                (if (selected) "✓  " else "      ") + text,
                color = Color.White,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        @Composable
        fun stepper(text: String, value: String, onStep: (Int) -> Unit) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = Color.White, modifier = Modifier.weight(1f))
                TextButton({ onStep(-1) }) { Text("－") }
                Text(value, color = Color.White)
                TextButton({ onStep(1) }) { Text("＋") }
            }
        }
        when (panel) {
            Panel.SPEED -> {
                title("倍速")
                for (speed in listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)) {
                    option("${speed}x", state.speed == speed) { player.setSpeed(speed); preferences.speed = speed.toFloat(); onClose() }
                }
            }
            Panel.AUDIO -> {
                title("音轨")
                for (track in state.tracks.filter { it.type == "audio" }) {
                    option(track.label, track.selected) {
                        player.selectTrack("audio", track.id)
                        preferences.setTrack("audio", track.id)
                        onClose()
                    }
                }
            }
            Panel.SUBTITLE -> {
                val tracks = state.tracks.filter { it.type == "sub" }
                val style = remember { SubtitleStyle(player.context) }
                var scale by remember { mutableFloatStateOf(style.scale) }
                var position by remember { mutableIntStateOf(style.position) }
                var delayed by remember { mutableStateOf(player.subtitleDelay()) }
                title("字幕")
                option("关闭", tracks.none { it.selected }) {
                    player.selectTrack("sub", null)
                    preferences.setTrack("sub", null)
                }
                for (track in tracks) {
                    option(track.label, track.selected) {
                        player.selectTrack("sub", track.id)
                        preferences.setTrack("sub", track.id)
                    }
                }
                title("调整")
                stepper("字号", "${(scale * 100).roundToInt()}%") {
                    player.adjustSubtitleStyle(scale = it * 0.1f)
                    scale = style.scale
                }
                stepper("高度", "${100 - position}") {
                    player.adjustSubtitleStyle(position = -it * 5)
                    position = style.position
                }
                stepper("延迟", "%.1f 秒".format(delayed)) {
                    player.adjustSubtitleDelay(it * 0.5)
                    delayed += it * 0.5
                }
            }
        }
    }
}

@Composable
private fun PlayerGestures(
    activity: Activity,
    player: MpvPlayer,
    onTap: () -> Unit,
    onHud: (Hud) -> Unit,
) {
    val audio = remember { activity.getSystemService(AudioManager::class.java) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                var normalSpeed: Double? = null
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = {
                        normalSpeed = player.state.value.speed
                        player.setSpeed(2.0)
                        onHud(Hud(R.drawable.ic_speed, "2 倍速播放中"))
                    },
                    onPress = {
                        tryAwaitRelease()
                        normalSpeed?.let { player.setSpeed(it) }
                        normalSpeed = null
                    },
                    // 左侧后退、右侧快进、中间暂停
                    onDoubleTap = { offset ->
                        when {
                            offset.x < size.width / 3f -> {
                                player.seekBy(-10.0)
                                onHud(Hud(R.drawable.ic_rewind, "10 秒", align = -1))
                            }
                            offset.x > size.width * 2f / 3f -> {
                                player.seekBy(10.0)
                                onHud(Hud(R.drawable.ic_forward, "10 秒", align = 1))
                            }
                            else -> player.togglePause()
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                var startX = 0f
                var dx = 0f
                var dy = 0f
                var startLevel = 0f
                var horizontal: Boolean? = null
                fun maxVolume() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                detectDragGestures(
                    onDragStart = { offset ->
                        startX = offset.x
                        dx = 0f
                        dy = 0f
                        horizontal = null
                        startLevel = if (startX < size.width / 2) {
                            activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                        } else {
                            audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume()
                        }
                    },
                    onDragEnd = { if (horizontal == true) player.seekBy(seekOffset(dx, size.width)) },
                ) { change, amount ->
                    change.consume()
                    dx += amount.x
                    dy += amount.y
                    val isHorizontal = horizontal ?: (abs(dx) > abs(dy)).also { horizontal = it }
                    if (isHorizontal) {
                        val seconds = seekOffset(dx, size.width).roundToInt()
                        onHud(
                            if (seconds >= 0) Hud(R.drawable.ic_forward, "快进 $seconds 秒")
                            else Hud(R.drawable.ic_rewind, "后退 ${-seconds} 秒")
                        )
                    } else {
                        val level = (startLevel - dy / size.height).coerceIn(0f, 1f)
                        if (startX < size.width / 2) {
                            activity.window.attributes = activity.window.attributes.apply {
                                screenBrightness = level
                            }
                            onHud(Hud(R.drawable.ic_brightness, "亮度 ${(level * 100).roundToInt()}%", level))
                        } else {
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * maxVolume()).roundToInt(), 0)
                            onHud(Hud(R.drawable.ic_volume, "音量 ${(level * 100).roundToInt()}%", level))
                        }
                    }
                }
            }
    )
}

/** 划过整个屏幕宽度约等于 120 秒。 */
private fun seekOffset(dx: Float, width: Int): Double = (dx / width * 120).toDouble()

/** 视频目录下有 Fonts 文件夹时下载其中的字体，供 ASS 字幕使用。 */
private suspend fun downloadFonts(model: AppModel, client: WebDavClient, siblings: List<DavEntry>, target: File) {
    val folder = siblings.firstOrNull { it.isDirectory && it.name.equals("fonts", ignoreCase = true) } ?: return
    model.refresh(client, folder.url)
        .filter { !it.isDirectory && it.name.substringAfterLast('.').lowercase() in setOf("ttf", "otf", "ttc") }
        .take(MAX_FONTS)
        .forEach { font ->
            // 文件名取自 URL 最后一段，拒绝带路径分隔符的名字
            val name = font.url.toHttpUrl().pathSegments.last { it.isNotEmpty() }
            if ('/' !in name) File(target, name).writeBytes(client.bytes(font.url, MAX_FONT))
        }
}

internal fun clock(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private const val MAX_SUBTITLE = 10L * 1024 * 1024
private const val MAX_FONT = 40L * 1024 * 1024
private const val MAX_FONTS = 30
