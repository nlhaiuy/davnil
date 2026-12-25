package com.nlhaiuy.davnil.player

import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.isVideo
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

private val subtitleExtensions = setOf("srt", "ass", "ssa", "vtt")

val DavEntry.isSubtitle: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in subtitleExtensions

private val DavEntry.baseName: String get() = name.substringBeforeLast('.')

/** 同名字幕：movie.mkv 匹配 movie.ass、movie.zh.srt、movie_chs.ass。 */
fun matchSubtitles(video: DavEntry, siblings: List<DavEntry>): List<DavEntry> {
    val videos = siblings.filter { it.isVideo }
    fun belongs(subtitle: DavEntry, candidate: DavEntry): Boolean {
        val s = subtitle.baseName
        val v = candidate.baseName
        return s.startsWith(v, ignoreCase = true) && (s.length == v.length || s[v.length] in "._-")
    }
    return siblings.filter { it.isSubtitle && belongs(it, video) }
        // 若另一个视频名字更长且也匹配，字幕归它
        .filter { sub -> videos.none { it.baseName.length > video.baseName.length && belongs(sub, it) } }
}

/** 识别 UTF-8 / UTF-16（带 BOM）/ GBK，统一转成 UTF-8 交给 mpv。 */
fun toUtf8(data: ByteArray): ByteArray {
    fun startsWith(vararg bom: Int) =
        data.size >= bom.size && bom.indices.all { data[it] == bom[it].toByte() }

    if (startsWith(0xEF, 0xBB, 0xBF)) return data
    if (startsWith(0xFF, 0xFE) || startsWith(0xFE, 0xFF)) {
        return String(data, Charsets.UTF_16).toByteArray(Charsets.UTF_8)
    }
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data))
        data
    } catch (_: CharacterCodingException) {
        String(data, Charset.forName("GB18030")).toByteArray(Charsets.UTF_8)
    }
}
