package com.nlhaiuy.davnil.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import com.nlhaiuy.davnil.data.Diagnostics
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

data class Track(val id: Int, val type: String, val label: String, val selected: Boolean)

data class PlaybackState(
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val paused: Boolean = false,
    val loaded: Boolean = false,
    val ended: Boolean = false,
    val error: String? = null,
    val tracks: List<Track> = emptyList(),
    val speed: Double = 1.0,
    /** 显示宽高比，未知时为 null。 */
    val aspect: Double? = null,
)

enum class Fill(val label: String) { FIT("适应屏幕"), CROP("裁切铺满"), STRETCH("拉伸铺满") }

/** libmpv 的薄封装。除回调外，所有方法都在主线程调用。 */
class MpvPlayer(val context: Context) : SurfaceHolder.Callback, MPVLib.EventObserver {
    val fontsDir: File
    private val mpv: MPVLib
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    val state = _state.asStateFlow()

    private var released = false
    private var surfaceReady = false
    private var pendingUrl: String? = null
    private var resumeAt = 0.0
    private var subtitles: List<Pair<File, String>> = emptyList()

    private val style = SubtitleStyle(context)

    init {
        val configDir = File(context.filesDir, "mpv").apply { mkdirs() }
        fontsDir = File(context.cacheDir, "fonts").apply {
            deleteRecursively()
            mkdirs()
        }
        installFallbackFont(configDir)

        mpv = checkNotNull(MPVLib.create(context)) { "无法初始化播放器" }
        mpv.requestLogMessages("warn")
        mapOf(
            "config" to "yes",
            "config-dir" to configDir.path,
            "vo" to "gpu",
            "gpu-context" to "android",
            "opengl-es" to "yes",
            // 硬解失败时 mpv 自动退回软解
            "hwdec" to "mediacodec,mediacodec-copy",
            "ao" to "audiotrack,opensles",
            "keep-open" to "yes",
            "sub-auto" to "no",
            "sub-fonts-dir" to fontsDir.path,
            "sub-scale" to style.scale.toString(),
            "sub-pos" to style.position.toString(),
            "cache" to "yes",
            "demuxer-max-bytes" to "64MiB",
            "demuxer-max-back-bytes" to "32MiB",
        ).forEach { (name, value) -> mpv.setOptionString(name, value) }
        mpv.init()
        mpv.setOptionString("force-window", "no")
        mpv.addObserver(this)
        mpv.addLogObserver(object : MPVLib.LogObserver {
            override fun logMessage(prefix: String, level: Int, text: String) {
                if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR) Diagnostics.record("视频/$prefix", text)
            }
        })
        mpv.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("speed", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("sid", MPVLib.MpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("aid", MPVLib.MpvFormat.MPV_FORMAT_STRING)
    }

    /** libass 缺中文字体会显示方块，用系统里的 CJK 字体兜底。 */
    private fun installFallbackFont(configDir: File) {
        val target = File(configDir, "subfont.ttf")
        if (target.exists()) return
        val source = listOf("NotoSansCJK-Regular.ttc", "NotoSansSC-Regular.otf", "DroidSansFallback.ttf")
            .map { File("/system/fonts", it) }
            .firstOrNull { it.canRead() } ?: return
        runCatching { source.copyTo(target) }
    }

    fun load(url: String, resumeAt: Double, subtitles: List<Pair<File, String>>) {
        if (released) return
        this.resumeAt = resumeAt
        this.subtitles = subtitles
        if (surfaceReady) mpv.command(arrayOf("loadfile", url)) else pendingUrl = url
    }

    /** 出错或断流后重新打开同一个文件，字幕和倍速保留。 */
    fun reload(url: String, resumeAt: Double) {
        if (released) return
        _state.value = PlaybackState(speed = _state.value.speed)
        load(url, resumeAt, subtitles)
        mpv.setPropertyBoolean("pause", false)
    }

    /** 播放中追加一个字幕并立即使用。 */
    fun addSubtitle(file: File, title: String) {
        if (released || !_state.value.loaded) return
        subtitles = subtitles + (file to title)
        mpv.command(arrayOf("sub-add", file.path, "select", title))
        refreshTracks()
    }

    fun setPaused(paused: Boolean) {
        if (!released) mpv.setPropertyBoolean("pause", paused)
    }

    fun togglePause() {
        if (released) return
        if (_state.value.ended) {
            seekTo(0.0)
            setPaused(false)
        } else {
            setPaused(!_state.value.paused)
        }
    }

    fun seekTo(seconds: Double) {
        if (!released && _state.value.loaded) mpv.command(arrayOf("seek", seconds.toString(), "absolute"))
    }

    fun seekBy(seconds: Double) {
        if (!released && _state.value.loaded) mpv.command(arrayOf("seek", seconds.toString(), "relative"))
    }

    fun setSpeed(speed: Double) {
        if (!released) mpv.setPropertyDouble("speed", speed)
    }

    /** 画面填充方式。 */
    fun setFill(mode: Fill) {
        if (released) return
        mpv.setPropertyString("keepaspect", if (mode == Fill.STRETCH) "no" else "yes")
        mpv.setPropertyDouble("panscan", if (mode == Fill.CROP) 1.0 else 0.0)
    }

    fun selectTrack(type: String, id: Int?) {
        if (released) return
        mpv.setPropertyString(if (type == "audio") "aid" else "sid", id?.toString() ?: "no")
    }

    fun adjustSubtitleDelay(seconds: Double) {
        if (released) return
        mpv.setPropertyDouble("sub-delay", (mpv.getPropertyDouble("sub-delay") ?: 0.0) + seconds)
    }

    /** 调整并记住字号（倍数）和位置（100 为最底部）。 */
    fun adjustSubtitleStyle(scale: Float = 0f, position: Int = 0) {
        if (released) return
        style.scale += scale
        style.position += position
        mpv.setPropertyDouble("sub-scale", style.scale.toDouble())
        mpv.setPropertyInt("sub-pos", style.position)
    }

    fun release() {
        if (released) return
        released = true
        mpv.removeObserver(this)
        if (surfaceReady) detach()
        mpv.destroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (released) return
        mpv.attachSurface(holder.surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", "gpu")
        surfaceReady = true
        pendingUrl?.let { mpv.command(arrayOf("loadfile", it)) }
        pendingUrl = null
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!released) mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!released && surfaceReady) detach()
    }

    private fun detach() {
        surfaceReady = false
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    // 以下回调来自 mpv 的事件线程

    override fun event(eventId: Int) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_VIDEO_RECONFIG ||
            eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART
        ) main.post { readAspect() }
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
            main.post {
                if (released) return@post
                subtitles.forEachIndexed { index, (file, title) ->
                    val flag = if (index == 0) "select" else "auto"
                    mpv.command(arrayOf("sub-add", file.path, flag, title))
                }
                _state.update { it.copy(loaded = true) }
                if (resumeAt > 0) seekTo(resumeAt)
                refreshTracks()
            }
        }
    }

    override fun eventEndFile(reason: Int, error: Int) {
        if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) {
            Diagnostics.record("视频", "播放失败，mpv 错误 $error")
            _state.update { it.copy(error = "播放失败（mpv 错误 $error）") }
        }
    }

    override fun eventProperty(property: String, value: Double) {
        _state.update {
            when (property) {
                "time-pos" -> it.copy(position = value)
                "duration" -> it.copy(duration = value)
                "speed" -> it.copy(speed = value)
                else -> it
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        _state.update {
            when (property) {
                "pause" -> it.copy(paused = value)
                "eof-reached" -> it.copy(ended = value)
                else -> it
            }
        }
    }

    override fun eventProperty(property: String, value: String) {
        if (property == "sid" || property == "aid") main.post { refreshTracks() }
    }

    private fun readAspect() {
        if (released) return
        val width = mpv.getPropertyInt("video-params/dw") ?: return
        val height = mpv.getPropertyInt("video-params/dh") ?: return
        if (width <= 0 || height <= 0) return
        val rotated = (mpv.getPropertyInt("video-params/rotate") ?: 0) % 180 != 0
        val aspect = if (rotated) height.toDouble() / width else width.toDouble() / height
        _state.update { it.copy(aspect = aspect) }
    }

    fun subtitleDelay(): Double = if (released) 0.0 else mpv.getPropertyDouble("sub-delay") ?: 0.0

    fun refreshTracks() {
        if (released) return
        val count = mpv.getPropertyInt("track-list/count") ?: return
        val tracks = (0 until count).mapNotNull { i ->
            val type = mpv.getPropertyString("track-list/$i/type") ?: return@mapNotNull null
            val id = mpv.getPropertyInt("track-list/$i/id") ?: return@mapNotNull null
            val label = listOfNotNull(
                mpv.getPropertyString("track-list/$i/title"),
                mpv.getPropertyString("track-list/$i/lang"),
            ).joinToString(" · ").ifEmpty { "轨道 $id" }
            Track(id, type, label, mpv.getPropertyBoolean("track-list/$i/selected") == true)
        }
        _state.update { it.copy(tracks = tracks) }
    }
}
