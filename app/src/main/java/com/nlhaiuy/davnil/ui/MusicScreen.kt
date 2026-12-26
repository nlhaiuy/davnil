package com.nlhaiuy.davnil.ui

import android.graphics.BitmapFactory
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun MiniPlayer(music: Music, onOpen: () -> Unit) {
    val state = music.state
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).navigationBarsPadding()
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.error?.let { "播放失败：$it" } ?: state.title.orEmpty(),
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            IconButton(music::togglePause) {
                Icon(painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play), "播放或暂停")
            }
            IconButton({ music.player.seekToNext() }) {
                Icon(painterResource(R.drawable.ic_next), "下一首")
            }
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
            val siblings = model.cached(directory) ?: model.refresh(client, directory)
            val name = siblings.firstOrNull { it.url == url }?.name?.substringBeforeLast('.') ?: return@LaunchedEffect
            val file = siblings.firstOrNull { it.name.equals("$name.lrc", ignoreCase = true) } ?: return@LaunchedEffect
            lyrics = parseLrc(String(toUtf8(client.bytes(file.url, 1024L * 1024)), Charsets.UTF_8).removePrefix("\uFEFF"))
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
                navigationIcon = {
                    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") }
                },
            )
        },
    ) { padding ->
        if (music == null) return@Scaffold
        val state = music.state
        Column(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val cover = remember(state.artwork) {
                    state.artwork?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                }
                when {
                    lyrics.isNotEmpty() -> Lyrics(lyrics, position) { music.player.seekTo(it) }
                    cover != null -> Image(cover, contentDescription = null, Modifier.fillMaxSize())
                    else -> Icon(painterResource(R.drawable.ic_music), null, Modifier.size(128.dp))
                }
            }
            Text(
                state.title.orEmpty(), style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            state.artist?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            state.error?.let { Text("播放失败：$it", color = MaterialTheme.colorScheme.error) }
            val duration = state.duration.coerceAtLeast(1)
            Slider(
                value = dragging ?: position.coerceAtMost(duration).toFloat(),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { music.player.seekTo(it.toLong()) }
                    dragging = null
                },
                valueRange = 0f..duration.toFloat(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock((dragging?.toLong() ?: position) / 1000.0))
                Text(clock(state.duration / 1000.0))
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton({ music.player.shuffleModeEnabled = !state.shuffle }) {
                    Text(if (state.shuffle) "随机" else "顺序")
                }
                IconButton({ music.player.seekToPrevious() }) {
                    Icon(painterResource(R.drawable.ic_previous), "上一首")
                }
                IconButton(music::togglePause, Modifier.size(72.dp)) {
                    Icon(
                        painterResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play),
                        "播放或暂停", Modifier.size(48.dp),
                    )
                }
                IconButton({ music.player.seekToNext() }) {
                    Icon(painterResource(R.drawable.ic_next), "下一首")
                }
                TextButton({
                    music.player.repeatMode = when (state.repeat) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }) {
                    Text(
                        when (state.repeat) {
                            Player.REPEAT_MODE_ALL -> "列表循环"
                            Player.REPEAT_MODE_ONE -> "单曲循环"
                            else -> "不循环"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun Lyrics(lines: List<LyricLine>, position: Long, onSeek: (Long) -> Unit) {
    val list = rememberLazyListState()
    val current = lines.indexOfLast { it.time <= position }
    LaunchedEffect(current) {
        if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem((current - 3).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, horizontalAlignment = Alignment.CenterHorizontally) {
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
