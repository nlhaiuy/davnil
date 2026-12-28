package com.nlhaiuy.davnil.data

import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import me.zhanghai.android.libarchive.Archive as Libarchive

private const val DIRECTORY = 0x4000 // AE_IFDIR
private const val FILE_TYPE = 0xF000

/** RAR 和带密码的 zip 用 libarchive 读。每次从头打开；读取位置由 channel 决定，所以同一时间只能有一个。 */
private fun openReader(channel: SeekableByteChannel, password: String?, vararg formats: Int): Long {
    val archive = Libarchive.readNew()
    try {
        for (format in formats) Libarchive.readSupportFormatByCode(archive, format)
        // 默认目标编码装不下中文，文件名一转换就报错
        Libarchive.setCharset(archive, "UTF-8".toByteArray())
        if (password != null) Libarchive.readAddPassphrase(archive, password.toByteArray())
        channel.position(0)
        val buffer = ByteBuffer.allocateDirect(64 * 1024)
        Libarchive.readSetReadCallback<Any?>(archive) { _, _ ->
            buffer.clear()
            if (channel.read(buffer) < 0) null else buffer.apply { flip() }
        }
        // 有定位回调，跳过文件内容时就不用下载
        Libarchive.readSetSeekCallback<Any?>(archive) { _, _, offset, whence ->
            val base = when (whence) {
                1 -> channel.position()
                2 -> channel.size()
                else -> 0L
            }
            channel.position(base + offset)
            channel.position()
        }
        // 回调用不到它，但不设的话 libarchive 打开时会空指针崩溃
        Libarchive.readSetCallbackData<Any?>(archive, null)
        Libarchive.readOpen1(archive)
        return archive
    } catch (e: Exception) {
        Libarchive.free(archive)
        throw e
    }
}

/** 中文系统打的旧版 RAR 可能不是 UTF-8。 */
private fun entryName(entry: Long): String =
    ArchiveEntry.pathnameUtf8(entry) ?: decodeName(ArchiveEntry.pathname(entry) ?: ByteArray(0))

internal fun listRar(channel: SeekableByteChannel): List<ArchiveItem> = try {
    val archive = openReader(channel, null, *rarFormats)
    try {
        val items = LinkedHashMap<String, ArchiveItem>()
        while (true) {
            val entry = Libarchive.readNextHeader(archive)
            if (entry == 0L) break
            val path = clean(entryName(entry))
            val directory = ArchiveEntry.filetype(entry) and FILE_TYPE == DIRECTORY
            if (path.isNotEmpty()) items[path] = ArchiveItem(path, directory, ArchiveEntry.size(entry))
            Libarchive.readDataSkip(archive)
        }
        items.values.toList()
    } finally {
        Libarchive.free(archive)
    }
} catch (e: ArchiveException) {
    throw IOException("读不了这个 RAR（可能加密、分卷或已损坏）", e)
}

private val rarFormats = intArrayOf(Libarchive.FORMAT_RAR, Libarchive.FORMAT_RAR_V5)

internal fun openRarEntry(channel: SeekableByteChannel, path: String): InputStream =
    openEntry(openReader(channel, null, *rarFormats), path, encryptedAllowed = false)

/** 只用来读带密码的 zip 条目。 */
internal fun openZipEntry(channel: SeekableByteChannel, path: String, password: String): InputStream =
    openEntry(openReader(channel, password, Libarchive.FORMAT_ZIP), path, encryptedAllowed = true)

private fun openEntry(archive: Long, path: String, encryptedAllowed: Boolean): InputStream {
    try {
        while (true) {
            val entry = Libarchive.readNextHeader(archive)
            if (entry == 0L) throw IOException("压缩包里找不到这个文件")
            // 列目录用的是另一个库时，两边对文件名编码的理解可能不同，按两种方式都比一下
            val raw = ArchiveEntry.pathname(entry)?.let { clean(decodeName(it)) }
            if (clean(entryName(entry)) == path || raw == path) {
                if (!encryptedAllowed && ArchiveEntry.isEncrypted(entry)) throw IOException("暂不支持加密的 RAR")
                break
            }
            Libarchive.readDataSkip(archive)
        }
    } catch (e: Exception) {
        Libarchive.free(archive)
        throw e
    }
    return object : InputStream() {
        private var closed = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val buffer = ByteBuffer.wrap(target, offset, length)
            try {
                Libarchive.readData(archive, buffer)
            } catch (e: ArchiveException) {
                throw IOException("解压失败，文件可能已损坏", e)
            }
            val count = buffer.position() - offset
            return if (count == 0) -1 else count
        }

        override fun close() {
            if (closed) return
            closed = true
            Libarchive.free(archive)
        }
    }
}
