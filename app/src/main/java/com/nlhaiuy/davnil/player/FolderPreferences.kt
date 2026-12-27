package com.nlhaiuy.davnil.player

import android.content.Context

/** 同一文件夹里的视频沿用上次的倍速、音轨和字幕选择。 */
class FolderPreferences(context: Context, private val folder: String) {
    private val prefs = context.getSharedPreferences("folders", Context.MODE_PRIVATE)

    var speed: Float
        get() = prefs.getFloat("speed:$folder", 1f)
        set(value) = prefs.edit().putFloat("speed:$folder", value).apply()

    var fill: Fill
        get() = Fill.entries.getOrElse(prefs.getInt("fill:$folder", 0)) { Fill.FIT }
        set(value) = prefs.edit().putInt("fill:$folder", value.ordinal).apply()

    /** 轨道编号；0 表示关闭，null 表示没选过。 */
    fun track(type: String): Int? = prefs.getInt("$type:$folder", -1).takeIf { it >= 0 }

    fun setTrack(type: String, id: Int?) = prefs.edit().putInt("$type:$folder", id ?: 0).apply()

    /** 手动为某个视频挑的字幕文件地址。 */
    fun subtitleFile(video: String): String? = prefs.getString("subfile:$video", null)

    fun setSubtitleFile(video: String, subtitle: String?) =
        prefs.edit().putString("subfile:$video", subtitle).apply()

    /** 文件加载后应用一次。 */
    fun apply(player: MpvPlayer, tracks: List<Track>, keepSubtitle: Boolean = false) {
        if (speed != 1f) player.setSpeed(speed.toDouble())
        player.setFill(fill)
        for (type in listOf("audio", "sub")) {
            // 手动挑过字幕文件时不按文件夹的记录覆盖
            if (type == "sub" && keepSubtitle) continue
            val id = track(type) ?: continue
            if (id == 0 && type == "sub") player.selectTrack(type, null)
            else if (tracks.any { it.type == type && it.id == id }) player.selectTrack(type, id)
        }
    }
}
