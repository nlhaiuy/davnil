@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.nlhaiuy.davnil.ui

import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import android.os.SystemClock
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nlhaiuy.davnil.player.Sleep
import com.nlhaiuy.davnil.player.SleepTimer
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.player.LyricLine
import com.nlhaiuy.davnil.player.parseLrc
import com.nlhaiuy.davnil.player.matchLyrics
import com.nlhaiuy.davnil.data.Offline
import androidx.compose.ui.platform.LocalContext
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun MiniPlayer(music: Music, onOpen: () -> Unit) {
    val state = music.state
    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(music, state.url, state.playing) {
        do {
            position = music.player.currentPosition
            delay(1_000)
        } while (state.playing)
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceBright,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.clickable(onClick = onOpen).navigationBarsPadding()) {
            LinearProgressIndicator(
                progress = { if (state.duration > 0) position.toFloat() / state.duration else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                drawStopIndicator = {},
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(state.artwork, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(state.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val second = state.error?.let { "播放失败：$it" } ?: state.artist
                    if (second != null) Text(
                        second, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(music::togglePause) {
                    Icon(painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play), "播放或暂停")
                }
                IconButton({ music.player.seekToNext() }) {
                    Icon(painterResource(R.drawable.ic_next), "下一首")
                }
            }
        }
    }
}

/** 封面；没有内嵌图片时显示音符。 */
@Composable
private fun Cover(artwork: ByteArray?, modifier: Modifier) {
    val image = remember(artwork) {
        artwork?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(painterResource(R.drawable.ic_music), null, Modifier.fillMaxSize(0.5f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(model: AppModel, client: WebDavClient, onBack: () -> Unit) {
    val music = LocalMusic.current
    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var lyrics by remember { mutableStateOf(emptyList<LyricLine>()) }
    val url = music?.state?.url
    var queueOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(music) {
        while (music != null) {
            position = music.player.currentPosition
            delay(300)
        }
    }
    // 歌词：同目录下的同名 .lrc
    LaunchedEffect(url) {
        lyrics = emptyList()
        if (url == null) return@LaunchedEffect
        try {
            val directory = url.substringBeforeLast('/') + "/"
            val siblings = model.cached(directory)
                ?: runCatching { model.refresh(client, directory) }.getOrElse { Offline.siblings(context, directory) }
            val song = siblings.firstOrNull { it.url == url } ?: return@LaunchedEffect
            val file = matchLyrics(song, siblings) ?: return@LaunchedEffect
            val data = Offline.file(context, file.url)?.readBytes() ?: client.bytes(file.url, 1024L * 1024)
            lyrics = parseLrc(String(toUtf8(data), Charsets.UTF_8).removePrefix("\uFEFF"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 歌词是附加内容，取不到不影响播放
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("正在播放") },
                actions = {
                    val sleep by SleepTimer.state.collectAsStateWithLifecycle()
                    var sleepMenu by remember { mutableStateOf(false) }
                    FilledTonalButton({ sleepMenu = true }) {
                        Text(
                            when (val value = sleep) {
                                null -> "定时"
                                Sleep.EndOfTrack -> "本曲后停"
                                is Sleep.At -> {
                                    val minutes = (value.time - SystemClock.elapsedRealtime()) / 60_000 + 1
                                    "$minutes 分后停"
                                }
                            }
                        )
                    }
                    if (sleepMenu) ActionSheet(
                        "定时停止", { sleepMenu = false },
                        buildList {
                            for (minutes in listOf(15, 30, 60)) {
                                add(SheetAction(R.drawable.ic_pause, "$minutes 分钟后") { SleepTimer.after(minutes) })
                            }
                            add(SheetAction(R.drawable.ic_music, "播完本曲") { SleepTimer.endOfTrack() })
                            if (sleep != null) add(SheetAction(R.drawable.ic_close, "取消定时") { SleepTimer.cancel() })
                        },
                    )
                    IconButton({ queueOpen = true }) {
                        Icon(painterResource(R.drawable.ic_queue), "播放列表")
                    }
                },
                navigationIcon = {
                    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") }
                },
            )
        },
    ) { padding ->
        if (music == null) return@Scaffold
        val state = music.state
        Column(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            var showLyrics by rememberSaveable { mutableStateOf(true) }
            Box(
                Modifier.weight(1f).fillMaxWidth().clickable(enabled = lyrics.isNotEmpty()) { showLyrics = !showLyrics },
                contentAlignment = Alignment.Center,
            ) {
                if (showLyrics && lyrics.isNotEmpty()) {
                    Lyrics(lyrics, position) { music.player.seekTo(it) }
                } else {
                    Cover(state.artwork, Modifier.padding(8.dp).aspectRatio(1f).clip(RoundedCornerShape(40.dp)))
                }
            }
            if (lyrics.isNotEmpty()) FilledTonalButton({ showLyrics = !showLyrics }, Modifier.padding(bottom = 8.dp)) {
                Text(if (showLyrics) "显示封面" else "显示歌词")
            }
            Text(
                state.title.orEmpty(), style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            state.artist?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            state.error?.let { Text("播放失败：$it", color = MaterialTheme.colorScheme.error) }
            val duration = state.duration.coerceAtLeast(1)
            // 波浪进度条垫在下面，上面的滑块只留手柄；播放时起波浪，暂停时变直
            val shownPosition = dragging ?: position.coerceAtMost(duration).toFloat()
            Box(contentAlignment = Alignment.Center) {
                LinearWavyProgressIndicator(
                    progress = { (shownPosition / duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    amplitude = { if (state.playing) 1f else 0f },
                )
                Slider(
                    value = shownPosition,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { music.player.seekTo(it.toLong()) }
                        dragging = null
                    },
                    valueRange = 0f..duration.toFloat(),
                    colors = SliderDefaults.colors(
                        activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
                    ),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock((dragging?.toLong() ?: position) / 1000.0))
                Text(clock(state.duration / 1000.0))
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconToggleButton(
                    state.shuffle, { music.player.shuffleModeEnabled = it }, Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(),
                ) {
                    Icon(painterResource(R.drawable.ic_shuffle), if (state.shuffle) "关闭随机" else "随机播放")
                }
                FilledTonalIconButton({ music.player.seekToPrevious() }, IconButtonDefaults.shapes(), Modifier.size(64.dp)) {
                    Icon(painterResource(R.drawable.ic_previous), "上一首")
                }
                // 播放时是圆角方块，暂停时是圆
                FilledIconButton(
                    music::togglePause, Modifier.size(96.dp),
                    shape = RoundedCornerShape(animateDpAsState(if (state.playing) 28.dp else 48.dp).value),
                ) {
                    Icon(
                        painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                        "播放或暂停", Modifier.size(48.dp),
                    )
                }
                FilledTonalIconButton({ music.player.seekToNext() }, IconButtonDefaults.shapes(), Modifier.size(64.dp)) {
                    Icon(painterResource(R.drawable.ic_next), "下一首")
                }
                FilledIconToggleButton(
                    state.repeat != Player.REPEAT_MODE_OFF,
                    {
                        music.player.repeatMode = when (state.repeat) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                    },
                    Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(),
                ) {
                    val one = state.repeat == Player.REPEAT_MODE_ONE
                    Icon(
                        painterResource(if (one) R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                        when (state.repeat) {
                            Player.REPEAT_MODE_ALL -> "列表循环"
                            Player.REPEAT_MODE_ONE -> "单曲循环"
                            else -> "不循环"
                        },
                    )
                }
            }
        }
    }

    if (queueOpen && music != null) {
        ModalBottomSheet({ queueOpen = false }) { QueueList(music) }
    }
}

/** 播放列表：点选播放，拖右侧把手排序，可移除。 */
@Composable
private fun QueueList(music: Music) {
    val state = music.state
    var dragged by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    Text(
        "播放列表 · ${state.queue.size} 首", Modifier.padding(start = 24.dp, bottom = 12.dp),
        style = MaterialTheme.typography.titleMedium,
    )
    LazyColumn(state = rememberLazyListState(state.index)) {
        itemsIndexed(state.queue, key = { index, _ -> state.queueKeys.getOrElse(index) { index.toString() } }) { index, title ->
            val id = state.queueKeys.getOrElse(index) { index.toString() }
            var height by remember { mutableIntStateOf(1) }
            Row(
                Modifier.fillMaxWidth().onSizeChanged { height = it.height }
                    .zIndex(if (dragged == id) 1f else 0f)
                    .graphicsLayer { translationY = if (dragged == id) offset else 0f }
                    .padding(horizontal = 12.dp, vertical = 1.dp).clip(RoundedCornerShape(20.dp))
                    // 正在放的那首加底色；拖动中的行也要不透明
                    .background(
                        if (index == state.index) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceBright
                    )
                    .clickable { music.playAt(index) }
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (index == state.index) MaterialTheme.colorScheme.primary else Color.Unspecified,
                )
                IconButton({ music.remove(index) }) { Icon(painterResource(R.drawable.ic_close), "移除") }
                Icon(
                    painterResource(R.drawable.ic_drag), "拖动排序",
                    Modifier.pointerInput(id) {
                        detectVerticalDragGestures(
                            onDragStart = { dragged = id; offset = 0f },
                            onDragEnd = { dragged = null },
                            onDragCancel = { dragged = null },
                        ) { change, amount ->
                            change.consume()
                            offset += amount
                            // 越过相邻项一半时交换位置
                            val from = music.state.queueKeys.indexOf(id)
                            if (offset > height / 2 && from < music.state.queueKeys.lastIndex) {
                                music.move(from, from + 1)
                                offset -= height
                            } else if (offset < -height / 2 && from > 0) {
                                music.move(from, from - 1)
                                offset += height
                            }
                        }
                    }.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun Lyrics(lines: List<LyricLine>, position: Long, onSeek: (Long) -> Unit) {
    val list = rememberLazyListState()
    val current = lines.indexOfLast { it.time <= position }
    LaunchedEffect(current) {
        if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current)
    }
    // 上下各留半屏，当前这句总在中间
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(), state = list, horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(vertical = (maxHeight / 2 - 24.dp).coerceAtLeast(0.dp)),
        ) {
            itemsIndexed(lines) { index, line ->
                Text(
                    line.text,
                    modifier = Modifier.fillMaxWidth().clickable { onSeek(line.time) }.padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    style = if (index == current) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                    color = if (index == current) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}
