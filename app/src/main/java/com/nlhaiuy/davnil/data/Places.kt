package com.nlhaiuy.davnil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Place(val url: String, val name: String, val directory: String = url)

/** 上次所在目录、收藏的目录和最近看过的视频。 */
class Places(context: Context) {
    private val prefs = context.getSharedPreferences("places", Context.MODE_PRIVATE)

    var lastFolder: String?
        get() = prefs.getString("last", null)
        set(value) = prefs.edit().putString("last", value).apply()

    var favorites: List<Place>
        get() = read("favorites")
        private set(value) = write("favorites", value)

    var recentVideos: List<Place>
        get() = read("recent")
        private set(value) = write("recent", value)

    fun toggleFavorite(place: Place) {
        val current = favorites
        favorites = if (current.any { it.url == place.url }) current.filterNot { it.url == place.url }
        else current + place
    }

    fun addRecentVideo(place: Place) {
        recentVideos = (listOf(place) + recentVideos.filterNot { it.url == place.url }).take(10)
    }

    /** 删除或移动后去掉失效的记录。 */
    fun forget(url: String) {
        favorites = favorites.filterNot { it.url.startsWith(url) }
        recentVideos = recentVideos.filterNot { it.url.startsWith(url) }
    }

    fun clear() = prefs.edit().clear().apply()

    private fun read(key: String): List<Place> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Place(o.getString("url"), o.getString("name"), o.getString("directory"))
        }
    }.getOrDefault(emptyList())

    private fun write(key: String, places: List<Place>) {
        val array = JSONArray()
        places.forEach { array.put(JSONObject().put("url", it.url).put("name", it.name).put("directory", it.directory)) }
        prefs.edit().putString(key, array.toString()).apply()
    }
}
