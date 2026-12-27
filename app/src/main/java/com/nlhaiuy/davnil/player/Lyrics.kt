package com.nlhaiuy.davnil.player

import com.nlhaiuy.davnil.data.DavEntry

/** 同目录下的同名 .lrc。 */
fun matchLyrics(song: DavEntry, siblings: List<DavEntry>): DavEntry? {
    val name = song.name.substringBeforeLast('.')
    return siblings.firstOrNull { !it.isDirectory && it.name.equals("$name.lrc", ignoreCase = true) }
}

data class LyricLine(val time: Long, val text: String)

private val timeTag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

/** 解析 LRC；时间单位毫秒，一行可带多个时间标签。 */
fun parseLrc(content: String): List<LyricLine> {
    // 正的 offset 表示歌词提前显示
    val offset = offsetTag.find(content)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    return content.lineSequence().flatMap { line ->
        val tags = timeTag.findAll(line).toList()
        val text = timeTag.replace(line, "").trim()
        tags.asSequence().map { tag ->
            val (minutes, seconds, fraction) = tag.destructured
            val millis = fraction.padEnd(3, '0').toLong()
            LyricLine((minutes.toLong() * 60_000 + seconds.toLong() * 1000 + millis - offset).coerceAtLeast(0), text)
        }
    }.sortedBy { it.time }.toList()
}
