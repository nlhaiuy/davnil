package com.nlhaiuy.davnil.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

private val archiveExtensions = setOf("zip", "cbz", "7z", "rar", "cbr")

val DavEntry.isArchive: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in archiveExtensions

private const val BLOCK = 256 * 1024
private const val CACHED_BLOCKS = 32

/** 把服务器上的文件当成可任意定位读取的本地文件，只下载读到的部分。 */
class RemoteFile(private val client: WebDavClient, private val url: String, private val length: Long) :
    SeekableByteChannel {
    private var position = 0L
    private var open = true

    /** 压缩包的目录读取是大量零碎的小段，按块缓存。 */
    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > CACHED_BLOCKS
    }

    private fun block(index: Long): ByteArray = blocks[index] ?: run {
        val start = index * BLOCK
        val end = minOf(start + BLOCK, length) - 1
        val request = client.request(url.toHttpUrl())
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-$end")
            .build()
        client.http.newCall(request).execute().use { response ->
            if (response.code == 200) throw IOException("服务器不支持分段读取")
            if (response.code != 206) throw HttpStatusException(response.code)
            val bytes = response.body.bytes()
            if (bytes.size.toLong() != end - start + 1) throw IOException("读取不完整")
            bytes
        }
    }.also { blocks[index] = it }

    override fun read(target: ByteBuffer): Int {
        if (position >= length) return -1
        val data = block(position / BLOCK)
        val offset = (position % BLOCK).toInt()
        val count = minOf(target.remaining(), data.size - offset)
        target.put(data, offset, count)
        position += count
        return count
    }

    override fun position() = position
    override fun position(newPosition: Long) = apply { position = newPosition }
    override fun size() = length
    override fun write(source: ByteBuffer): Int = throw NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
    override fun isOpen() = open
    override fun close() {
        open = false
        blocks.clear()
    }
}

/** 压缩包里的一项；path 用 / 分隔，末尾不带 /。 */
data class ArchiveItem(val path: String, val isDirectory: Boolean, val size: Long, val encrypted: Boolean = false) {
    val name: String get() = path.substringAfterLast('/')
}

/** directory 为空表示最外层。很多压缩包不单独记录文件夹，从文件路径推出来。 */
fun childrenOf(items: List<ArchiveItem>, directory: String): List<ArchiveItem> {
    val prefix = if (directory.isEmpty()) "" else "$directory/"
    val children = LinkedHashMap<String, ArchiveItem>()
    for (item in items) {
        if (!item.path.startsWith(prefix) || item.path.length == prefix.length) continue
        val rest = item.path.substring(prefix.length)
        val name = rest.substringBefore('/')
        if ('/' in rest) children.getOrPut(name) { ArchiveItem(prefix + name, true, 0) }
        else if (name !in children || !item.isDirectory) children[name] = item
    }
    return children.values.sortedWith { a, b ->
        EntryOrder.compare(
            DavEntry(a.name, "", a.isDirectory, a.size, null),
            DavEntry(b.name, "", b.isDirectory, b.size, null),
        )
    }
}

/** directory 下（含子文件夹）的所有文件。 */
fun filesUnder(items: List<ArchiveItem>, directory: String): List<ArchiveItem> =
    items.filter { !it.isDirectory && (directory.isEmpty() || it.path.startsWith("$directory/")) }

/** 没有标明 UTF-8 的文件名，先按 UTF-8 试，不行就是中文系统常用的 GBK。 */
internal fun decodeName(raw: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
} catch (_: CharacterCodingException) {
    String(raw, Charset.forName("GBK"))
}

internal fun clean(path: String) = path.replace('\\', '/').trim('/')

/** 打开的压缩包。读取会阻塞，只能在后台线程上用，且不能并发。 */
class Archive private constructor(
    private val source: Closeable,
    val items: List<ArchiveItem>,
    private val stream: (String) -> InputStream,
) : Closeable {

    fun extract(item: ArchiveItem, output: OutputStream, limit: Long, checkCancelled: () -> Unit) {
        stream(item.path).use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                checkCancelled()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                // 不能相信压缩包里写的大小
                if (total > limit) throw IOException("解出来的文件过大")
                output.write(buffer, 0, count)
            }
        }
    }

    override fun close() = source.close()

    companion object {
        /** 目录本身加密又没给密码时抛 PasswordRequiredException。 */
        fun open(channel: SeekableByteChannel, name: String, password: String? = null): Archive =
            when (name.substringAfterLast('.').lowercase()) {
                "7z" -> sevenZip(channel, password)
                "rar", "cbr" -> Archive(channel, listRar(channel)) { path -> openRarEntry(channel, path) }
                else -> zip(channel, password)
            }

        private fun zip(channel: SeekableByteChannel, password: String?): Archive {
            val file = ZipFile.builder()
                .setSeekableByteChannel(channel)
                .setCharset(Charsets.UTF_8)
                // 否则打开时要逐个读取每个文件的头，远程文件太慢
                .setIgnoreLocalFileHeader(true)
                .get()
            val entries = LinkedHashMap<String, ZipArchiveEntry>()
            for (entry in file.entries) {
                val plain = entry.nameSource == ZipArchiveEntry.NameSource.NAME &&
                    !entry.generalPurposeBit.usesUTF8ForNames()
                entries[clean(if (plain) decodeName(entry.rawName) else entry.name)] = entry
            }
            val items = entries.map { (path, entry) ->
                ArchiveItem(path, entry.isDirectory, entry.size, entry.generalPurposeBit.usesEncryption())
            }
            return Archive(file, items) { path ->
                val entry = entries.getValue(path)
                // commons-compress 不会解密，加密的交给 libarchive
                if (entry.generalPurposeBit.usesEncryption()) {
                    openZipEntry(channel, path, password ?: throw PasswordRequiredException(path))
                } else {
                    if (!file.canReadEntryData(entry)) throw IOException("不支持这种压缩方式")
                    file.getInputStream(entry)
                }
            }
        }

        private fun sevenZip(channel: SeekableByteChannel, password: String?): Archive {
            val file = SevenZFile.builder()
                .setSeekableByteChannel(channel)
                // 字典过大的压缩包会耗尽内存
                .setMaxMemoryLimitKiB(192 * 1024)
                .apply { if (password != null) setPassword(password.toCharArray()) }
                .get()
            val entries = LinkedHashMap<String, SevenZArchiveEntry>()
            for (entry in file.entries) entries[clean(entry.name)] = entry
            val items = entries.map { (path, entry) ->
                val encrypted = entry.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true
                ArchiveItem(path, entry.isDirectory, entry.size, encrypted)
            }
            return Archive(file, items) { path -> file.getInputStream(entries.getValue(path)) }
        }
    }
}
