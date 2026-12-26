package com.nlhaiuy.davnil.player

import android.content.Context

/** 字幕默认样式。 */
class SubtitleStyle(context: Context) {
    private val prefs = context.getSharedPreferences("subtitle", Context.MODE_PRIVATE)

    var scale: Float
        get() = prefs.getFloat("scale", 1f)
        set(value) = prefs.edit().putFloat("scale", value.coerceIn(0.5f, 2.5f)).apply()

    var position: Int
        get() = prefs.getInt("position", 100)
        set(value) = prefs.edit().putInt("position", value.coerceIn(50, 100)).apply()
}
