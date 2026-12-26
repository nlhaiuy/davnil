package com.nlhaiuy.davnil.data

import android.content.Context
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

    fun remove(context: Context, url: String) {
        target(context, url).delete()
    }

    fun size(context: Context): Long = folder(context).listFiles()?.sumOf { it.length() } ?: 0

    fun clear(context: Context) {
        folder(context).deleteRecursively()
    }
}
