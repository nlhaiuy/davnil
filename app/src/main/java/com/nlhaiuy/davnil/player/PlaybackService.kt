package com.nlhaiuy.davnil.player

import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import com.nlhaiuy.davnil.data.Offline
import androidx.media3.datasource.cache.CacheDataSource
import android.os.SystemClock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.nlhaiuy.davnil.MainActivity
import com.nlhaiuy.davnil.data.CredentialStore
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.update.AutoUpdate
import okhttp3.Call

/** 音乐后台播放：通知栏、锁屏和耳机控制由 MediaSession 提供。 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var client: WebDavClient? = null
    private val scope = MainScope()
    private var unregisterNetwork: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        // 每次请求读取当前账户，切换账户后无需重启服务
        val calls = Call.Factory { request ->
            val account = CredentialStore(this).load()
            if (client?.account != account) client = account?.let(::WebDavClient)
            checkNotNull(client) { "未登录" }.authorizedHttp.newCall(request)
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(
                    // 依次尝试：离线文件、歌曲缓存、服务器
                    ResolvingDataSource.Factory(
                        DefaultDataSource.Factory(
                            this,
                            CacheDataSource.Factory()
                                .setCache(AudioCache.get(this))
                                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(calls))
                                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR),
                        )
                    ) { spec ->
                        Offline.file(this, spec.uri.toString())?.let { spec.withUri(Uri.fromFile(it)) } ?: spec
                    }
                )
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) =
                Diagnostics.record("音乐", "${error.errorCodeName}: ${error.cause}")
        })
        scope.launch {
            SleepTimer.state.collectLatest { sleep ->
                player.pauseAtEndOfMediaItems = sleep is Sleep.EndOfTrack
                if (sleep is Sleep.At) {
                    delay(sleep.time - SystemClock.elapsedRealtime())
                    player.pause()
                    SleepTimer.cancel()
                }
            }
        }
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) SleepTimer.cancel()
            }
        })
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                AutoUpdate.playing = isPlaying
            }
        })
        val queue = QueueStore(this)
        queue.restore(player)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                    )
                ) queue.save(player)
            }
        })
        // 播放中定期记录进度
        scope.launch {
            while (true) {
                delay(15_000)
                if (player.isPlaying) queue.save(player)
            }
        }
        keepPlayNext(player)
        addFolderCovers(player)
        resumeAfterNetworkLoss(player)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(Callback())
            .build()
    }

    private fun currentClient(): WebDavClient? {
        val account = CredentialStore(this).load()
        if (client?.account != account) client = account?.let(::WebDavClient)
        return client
    }

    /** 歌曲没有内嵌封面时用文件夹里的图片；只保留当前这首的，避免队列越来越大。 */
    private fun addFolderCovers(player: ExoPlayer) {
        val covers = HashMap<String, ByteArray?>()
        var covered: String? = null
        var job: Job? = null
        fun update() {
            val item = player.currentMediaItem ?: return
            if (player.playbackState != Player.STATE_READY || item.mediaId == covered) return
            if (job?.isActive == true) return
            // 换歌后去掉上一首补的封面
            covered?.let { old ->
                for (i in 0 until player.mediaItemCount) {
                    val other = player.getMediaItemAt(i)
                    if (other.mediaId == old && other.mediaMetadata.artworkData != null) {
                        val plain = MediaMetadata.Builder().setTitle(other.mediaMetadata.title).build()
                        player.replaceMediaItem(i, other.buildUpon().setMediaMetadata(plain).build())
                    }
                }
                covered = null
            }
            if (player.mediaMetadata.artworkData != null) return
            val url = item.mediaId
            val directory = url.substringBeforeLast('/') + "/"
            job = scope.launch {
                if (directory !in covers) {
                    try {
                        val current = currentClient() ?: return@launch
                        val cover = matchCover(current.list(directory))
                        covers[directory] = cover?.let { loadCover(this@PlaybackService, current, it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 封面是附加内容，下一首再试
                        return@launch
                    }
                }
                val data = covers[directory] ?: return@launch
                val now = player.currentMediaItem ?: return@launch
                if (now.mediaId != url || player.mediaMetadata.artworkData != null) return@launch
                covered = url
                val metadata = now.mediaMetadata.buildUpon()
                    .setArtworkData(data, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build()
                player.replaceMediaItem(player.currentMediaItemIndex, now.buildUpon().setMediaMetadata(metadata).build())
            }
        }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    update()
                }
            }
        })
    }

    /** 因断网停下的，网络恢复后接着播。 */
    private fun resumeAfterNetworkLoss(player: ExoPlayer) {
        var retry: Job? = null
        var waiting = false
        fun attempt() {
            if (waiting && player.playWhenReady && player.playbackState == Player.STATE_IDLE) player.prepare()
        }
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode != PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED &&
                    error.errorCode != PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                ) return
                waiting = true
                if (retry?.isActive != true) retry = scope.launch {
                    // 网络没有切换时靠定时重试
                    for (seconds in listOf(5L, 15L, 30L, 60L)) {
                        delay(seconds * 1000)
                        attempt()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    waiting = false
                    retry?.cancel()
                }
            }
        })
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { attempt() }
            }
        }
        val manager = getSystemService(ConnectivityManager::class.java)
        manager.registerDefaultNetworkCallback(callback)
        unregisterNetwork = { manager.unregisterNetworkCallback(callback) }
    }

    private inner class Callback : MediaSession.Callback {
        // 只接受本应用和系统信任的控制器（通知栏、蓝牙等）
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.isTrusted || controller.packageName == packageName) {
                super.onConnect(session, controller)
            } else {
                MediaSession.ConnectionResult.reject()
            }

        // 跨进程传递时播放地址会被去掉，这里用 mediaId 还原
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { it.buildUpon().setUri(it.mediaId).build() }.toMutableList()
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        AutoUpdate.playing = false
        unregisterNetwork?.invoke()
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
