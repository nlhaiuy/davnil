package com.nlhaiuy.davnil.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 离线保存的文件放在应用私有目录，按地址命名。 */
object Offline {
    fun folder(context: Context) = File(context.filesDir, "offline")

    fun target(context: Context, url: String): File {
        val extension = url.substringAfterLast('/').substringAfterLast('.', "").filter { it.isLetterOrDigit() }
        return File(folder(context), sha1(url) + if (extension.isEmpty()) "" else ".$extension")
    }

    /** 下载中的半成品。 */
    fun part(context: Context, url: String) = File(target(context, url).path + ".part")

    /** 已离线且大小与服务器一致时返回本机文件。 */
    fun file(context: Context, url: String, size: Long? = null): File? =
        target(context, url).takeIf { it.isFile && (size == null || it.length() == size) }

    /** 一个离线文件；文件名是地址的摘要，原名和地址另外记录。 */
    data class Item(val url: String, val name: String, val file: File)

    private fun index(context: Context) = context.getSharedPreferences("offline", Context.MODE_PRIVATE)

    fun record(context: Context, url: String, name: String) {
        val value = JSONObject().put("url", url).put("name", name).toString()
        index(context).edit().putString(target(context, url).name, value).apply()
    }

    /** 有记录且文件还在的项目。 */
    fun list(context: Context): List<Item> = index(context).all.mapNotNull { (key, value) ->
        val file = File(folder(context), key)
        if (!file.isFile) return@mapNotNull null
        runCatching {
            val o = JSONObject(value as String)
            Item(o.getString("url"), o.getString("name"), file)
        }.getOrNull()
    }.sortedBy { it.name.lowercase() }

    /** 没有记录的文件，是记录功能出现之前保存的。 */
    fun unindexed(context: Context): List<File> {
        val known = index(context).all.keys
        return folder(context).listFiles().orEmpty().filter { !it.name.endsWith(".part") && it.name !in known }
    }

    /** 断网又没有目录缓存时，用离线记录代替同目录的文件列表。 */
    fun siblings(context: Context, directory: String): List<DavEntry> =
        list(context).filter { it.url.substringBeforeLast('/') + "/" == directory }
            .map { DavEntry(it.name, it.url, false, it.file.length(), null) }

    fun remove(context: Context, url: String) {
        val file = target(context, url)
        file.delete()
        index(context).edit().remove(file.name).apply()
    }

    fun size(context: Context): Long = folder(context).listFiles()?.sumOf { it.length() } ?: 0

    fun clear(context: Context) {
        folder(context).deleteRecursively()
        index(context).edit().clear().apply()
    }
}
