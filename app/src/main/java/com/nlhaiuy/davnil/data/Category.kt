package com.nlhaiuy.davnil.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private val documentExtensions = setOf("pdf", "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "csv")

enum class Category(val label: String) {
    IMAGE("图片"), VIDEO("视频"), AUDIO("音乐"), DOCUMENT("文档"), ARCHIVE("压缩包");

    fun matches(entry: DavEntry): Boolean = !entry.isDirectory && when (this) {
        IMAGE -> entry.isImage
        VIDEO -> entry.isVideo
        AUDIO -> entry.isAudio
        DOCUMENT -> entry.name.substringAfterLast('.', "").lowercase() in documentExtensions
        ARCHIVE -> entry.isArchive
    }
}

private const val MAX_FOLDERS = 5000
private const val PARALLEL = 4

data class Scan(val files: List<DavEntry>, val folders: Int, val failed: Int, val truncated: Boolean)

/**
 * 从 root 起逐层列目录，收集能归类的文件。跳过点开头的隐藏项。
 * 根目录读不到就抛出；子目录读不到只记数。
 */
suspend fun scan(root: String, list: suspend (String) -> List<DavEntry>, onProgress: (Int) -> Unit = {}): Scan {
    val files = mutableListOf<DavEntry>()
    val pending = ArrayDeque<String>()
    var folders = 0
    var failed = 0
    fun take(entries: List<DavEntry>) {
        folders++
        for (entry in entries) {
            if (entry.name.startsWith(".")) continue
            if (entry.isDirectory) pending += entry.url
            else if (Category.entries.any { it.matches(entry) }) files += entry
        }
        onProgress(folders)
    }
    take(list(root))
    while (pending.isNotEmpty() && folders + failed < MAX_FOLDERS) {
        val batch = List(minOf(PARALLEL, pending.size)) { pending.removeFirst() }
        val results = coroutineScope {
            batch.map { url ->
                async {
                    try {
                        list(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll()
        }
        for (entries in results) if (entries == null) failed++ else take(entries)
    }
    return Scan(files, folders, failed, truncated = pending.isNotEmpty())
}
