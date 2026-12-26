package com.nlhaiuy.davnil.player

import android.net.Uri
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
import okhttp3.Call

/** 音乐后台播放：通知栏、锁屏和耳机控制由 MediaSession 提供。 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var client: WebDavClient? = null
    private val scope = MainScope()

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
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(Callback())
            .build()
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
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
