package com.nlhaiuy.davnil.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

fun sha1(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/** 目录列表存到本机，冷启动和离线时也能立即显示。 */
class ListingStore(private val folder: File) {
    private fun file(directory: String) = File(folder, sha1(directory))

    fun load(directory: String): List<DavEntry>? = runCatching {
        val array = JSONObject(file(directory).readText()).getJSONArray("items")
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            DavEntry(
                name = o.getString("name"),
                url = o.getString("url"),
                isDirectory = o.getBoolean("dir"),
                size = if (o.has("size")) o.getLong("size") else null,
                modified = if (o.has("modified")) o.getString("modified") else null,
            )
        }
    }.getOrNull()

    fun save(directory: String, entries: List<DavEntry>) {
        runCatching {
            val array = JSONArray()
            entries.forEach {
                array.put(
                    JSONObject().put("name", it.name).put("url", it.url).put("dir", it.isDirectory)
                        .put("size", it.size).put("modified", it.modified)
                )
            }
            folder.mkdirs()
            file(directory).writeText(JSONObject().put("url", directory).put("items", array).toString())
        }
    }

    /** 删除该目录及其子目录的记录。 */
    fun forget(prefix: String) {
        folder.listFiles()?.forEach {
            val url = runCatching { JSONObject(it.readText()).getString("url") }.getOrNull()
            if (url == null || url.startsWith(prefix)) it.delete()
        }
    }

    fun clear() {
        folder.deleteRecursively()
    }
}
