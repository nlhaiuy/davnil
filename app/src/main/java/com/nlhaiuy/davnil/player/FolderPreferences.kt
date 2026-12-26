package com.nlhaiuy.davnil.player

import android.content.Context

/** 同一文件夹里的视频沿用上次的倍速、音轨和字幕选择。 */
class FolderPreferences(context: Context, private val folder: String) {
    private val prefs = context.getSharedPreferences("folders", Context.MODE_PRIVATE)

    var speed: Float
        get() = prefs.getFloat("speed:$folder", 1f)
        set(value) = prefs.edit().putFloat("speed:$folder", value).apply()

    /** 轨道编号；0 表示关闭，null 表示没选过。 */
    fun track(type: String): Int? = prefs.getInt("$type:$folder", -1).takeIf { it >= 0 }

    fun setTrack(type: String, id: Int?) = prefs.edit().putInt("$type:$folder", id ?: 0).apply()

    /** 文件加载后应用一次。 */
    fun apply(player: MpvPlayer, tracks: List<Track>) {
        if (speed != 1f) player.setSpeed(speed.toDouble())
        for (type in listOf("audio", "sub")) {
            val id = track(type) ?: continue
            if (id == 0 && type == "sub") player.selectTrack(type, null)
            else if (tracks.any { it.type == type && it.id == id }) player.selectTrack(type, id)
        }
    }
}
