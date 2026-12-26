package com.nlhaiuy.davnil.data

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class DavEntry(
    val name: String,
    val url: String,
    val isDirectory: Boolean,
    val size: Long?,
    val modified: String?,
)

private val videoExtensions = setOf("mp4", "mkv", "m4v", "webm", "mov", "avi", "ts")

val DavEntry.isVideo: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in videoExtensions

private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

val DavEntry.isImage: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in imageExtensions

private val audioExtensions = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

val DavEntry.isAudio: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in audioExtensions

/** 文件内容变化后缓存键随之变化，避免显示旧图。 */
val DavEntry.cacheKey: String get() = "$url|$size|$modified"

fun isValidName(name: String): Boolean = name.isNotBlank() && '/' !in name && name != "." && name != ".."

private val dayFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** 服务器给出的修改时间，按本机时区显示为日期。 */
val DavEntry.modifiedDay: String?
    get() = runCatching {
        ZonedDateTime.parse(modified, DateTimeFormatter.RFC_1123_DATE_TIME)
            .withZoneSameInstant(ZoneId.systemDefault())
            .format(dayFormat)
    }.getOrNull()

/** 用作本地文件名时去掉路径分隔符和特殊目录名。 */
fun safeFileName(name: String): String =
    name.replace('/', '_').replace('\\', '_').takeUnless { it.isBlank() || it == "." || it == ".." } ?: "file"

/** 重名时得到 "name (1).ext"。 */
fun uniqueName(name: String, taken: Set<String>): String {
    if (name !in taken) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(1) { it + 1 }
        .map { "${name.substring(0, dot)} ($it)${name.substring(dot)}" }
        .first { it !in taken }
}

enum class SortBy(val label: String) { NAME("名称"), NEWEST("修改时间"), LARGEST("大小") }

private fun DavEntry.modifiedAt(): Long = runCatching {
    ZonedDateTime.parse(modified, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
}.getOrDefault(0)

/** 按时间或大小排序时文件夹仍在前，相同值按名称排。 */
fun List<DavEntry>.sortedFor(sort: SortBy): List<DavEntry> = when (sort) {
    SortBy.NAME -> sortedWith(EntryOrder)
    SortBy.NEWEST -> sortedWith(
        compareByDescending<DavEntry> { it.isDirectory }.thenByDescending { it.modifiedAt() }.then(EntryOrder)
    )
    SortBy.LARGEST -> sortedWith(
        compareByDescending<DavEntry> { it.isDirectory }.thenByDescending { it.size ?: 0 }.then(EntryOrder)
    )
}

/** 文件夹在前；数字按数值比较，让第 2 集排在第 10 集前面。 */
object EntryOrder : Comparator<DavEntry> {
    private val chunk = Regex("\\d+|\\D+")

    override fun compare(a: DavEntry, b: DavEntry): Int {
        if (a.isDirectory != b.isDirectory) return if (a.isDirectory) -1 else 1
        val x = chunk.findAll(a.name).map { it.value }.toList()
        val y = chunk.findAll(b.name).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val result = if (x[i][0].isDigit() && y[i][0].isDigit()) {
                x[i].toBigInteger().compareTo(y[i].toBigInteger())
            } else {
                x[i].compareTo(y[i], ignoreCase = true)
            }
            if (result != 0) return result
        }
        return x.size - y.size
    }
}
