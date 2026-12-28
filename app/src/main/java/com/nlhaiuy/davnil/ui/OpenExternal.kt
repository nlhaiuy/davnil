package com.nlhaiuy.davnil.ui

import com.nlhaiuy.davnil.data.Offline
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.safeFileName
import java.io.File

val textExtensions = setOf("txt", "md", "log", "json", "xml", "csv", "ini", "yml", "yaml", "srt", "ass", "lrc")

/** 下载到缓存后交给其他应用打开；没有能打开的应用时返回 false。 */
suspend fun openExternally(context: Context, client: WebDavClient, entry: DavEntry): Boolean {
    val folder = File(context.cacheDir, "open").apply {
        deleteRecursively()
        mkdirs()
    }
    val file = File(folder, safeFileName(entry.name))
    val local = Offline.file(context, entry.url, entry.size)
    if (local != null) local.copyTo(file) else client.saveTo(entry.url, file)
    return openLocal(context, file)
}

/** 把应用自己目录里的文件交给其他应用打开。 */
fun openLocal(context: Context, file: File): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val type = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase()) ?: "*/*"
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    view.clipData = ClipData.newRawUri(null, uri)
    return try {
        context.startActivity(view)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
