package com.nlhaiuy.davnil.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

/** 保存音乐队列和进度，下次打开应用时接着听。 */
class QueueStore(context: Context) {
    private val prefs = context.getSharedPreferences("queue", Context.MODE_PRIVATE)

    fun save(player: Player) {
        val array = JSONArray()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            array.put(JSONObject().put("url", item.mediaId).put("title", item.mediaMetadata.title?.toString()))
        }
        prefs.edit()
            .putString("items", array.toString())
            .putInt("index", player.currentMediaItemIndex)
            .putLong("position", player.currentPosition)
            .apply()
    }

    /** 只放回队列，不联网；按下播放时才开始加载。 */
    fun restore(player: Player) {
        val items = runCatching {
            val array = JSONArray(prefs.getString("items", "[]"))
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                val url = o.getString("url")
                MediaItem.Builder().setMediaId(url).setUri(url)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(o.optString("title")).build())
                    .build()
            }
        }.getOrDefault(emptyList())
        if (items.isEmpty()) return
        val index = prefs.getInt("index", 0).coerceIn(items.indices)
        player.setMediaItems(items, index, prefs.getLong("position", 0))
    }

    fun clear() = prefs.edit().clear().apply()
}
