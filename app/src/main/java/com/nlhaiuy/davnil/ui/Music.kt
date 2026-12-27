package com.nlhaiuy.davnil.ui

import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.player.PlaybackService
import com.nlhaiuy.davnil.player.markedPlayNext

data class MusicState(
    val url: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val artwork: ByteArray? = null,
    val playing: Boolean = false,
    val duration: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val error: String? = null,
    val index: Int = 0,
    val queue: List<String> = emptyList(),
    /** 队列里每一项的稳定标识；同一首歌可以出现多次。 */
    val queueKeys: List<String> = emptyList(),
)

/** 界面侧对后台播放器的访问。 */
class Music(val player: MediaController) {
    var state by mutableStateOf(MusicState())
        private set

    fun update() {
        val metadata = player.mediaMetadata
        val seen = HashMap<String, Int>()
        val keys = (0 until player.mediaItemCount).map {
            val id = player.getMediaItemAt(it).mediaId
            val number = seen.merge(id, 1, Int::plus)
            "$number $id"
        }
        state = MusicState(
            url = player.currentMediaItem?.mediaId,
            title = player.currentMediaItem?.let { metadata.title?.toString().orEmpty() },
            artist = metadata.artist?.toString(),
            artwork = metadata.artworkData,
            playing = player.isPlaying,
            duration = player.duration.coerceAtLeast(0),
            shuffle = player.shuffleModeEnabled,
            repeat = player.repeatMode,
            error = player.playerError?.errorCodeName,
            index = player.currentMediaItemIndex,
            queue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaMetadata.title.toString() },
            queueKeys = keys,
        )
    }

    fun playFolder(files: List<DavEntry>, start: String) {
        val index = files.indexOfFirst { it.url == start }.coerceAtLeast(0)
        // 点正在播放的歌曲时只恢复播放，不从头开始
        if (state.url != start || state.error != null) {
            player.setMediaItems(files.map(::mediaItem), index, 0)
            player.prepare()
        }
        // 恢复出来的队列还没有开始加载
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    private fun mediaItem(entry: DavEntry) = MediaItem.Builder()
        .setMediaId(entry.url)
        .setUri(entry.url)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(entry.name.substringBeforeLast('.')).build())
        .build()

    /** 从头播放这一批。 */
    fun playAll(files: List<DavEntry>) {
        if (files.isEmpty()) return
        player.setMediaItems(files.map(::mediaItem), 0, 0)
        player.prepare()
        player.play()
    }

    fun playNext(files: List<DavEntry>) {
        if (player.mediaItemCount == 0) playAll(files)
        else player.addMediaItems(player.currentMediaItemIndex + 1, files.map { mediaItem(it).markedPlayNext() })
    }

    fun enqueue(files: List<DavEntry>) {
        if (player.mediaItemCount == 0) playAll(files) else player.addMediaItems(files.map(::mediaItem))
    }

    fun move(from: Int, to: Int) {
        if (from in 0 until player.mediaItemCount && to in 0 until player.mediaItemCount) {
            player.moveMediaItem(from, to)
        }
    }

    fun remove(index: Int) {
        if (index in 0 until player.mediaItemCount) player.removeMediaItem(index)
    }

    fun playAt(index: Int) {
        player.seekTo(index, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun togglePause() {
        if (state.playing) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }

    fun stopAndClear() {
        player.stop()
        player.clearMediaItems()
    }
}

val LocalMusic = staticCompositionLocalOf<Music?> { null }

@Composable
fun rememberMusicController(): Music? {
    val context = LocalContext.current.applicationContext
    var music by remember { mutableStateOf<Music?>(null) }
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            if (future.isCancelled) return@addListener
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            val connected = Music(controller)
            controller.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = connected.update()
            })
            connected.update()
            music = connected
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            music = null
            MediaController.releaseFuture(future)
        }
    }
    return music
}
