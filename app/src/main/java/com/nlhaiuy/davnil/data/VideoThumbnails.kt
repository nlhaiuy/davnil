package com.nlhaiuy.davnil.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext

/** 只读取取帧需要的片段生成视频缩略图，结果存到缓存。 */
object VideoThumbnails {
    private val oneAtATime = Mutex()

    fun folder(context: Context) = File(context.cacheDir, "video-thumbs")

    suspend fun get(context: Context, client: WebDavClient, entry: DavEntry, allowNetwork: Boolean): File? =
        withContext(Dispatchers.IO) {
            val name = sha1(entry.cacheKey)
            val image = File(folder(context), "$name.jpg")
            val failed = File(folder(context), "$name.none")
            if (image.isFile) return@withContext image
            val size = entry.size
            if (!allowNetwork || failed.exists() || size == null) return@withContext null
            oneAtATime.withLock {
                folder(context).mkdirs()
                val retriever = MediaMetadataRetriever()
                val source = RangeSource(client, entry.url, size, coroutineContext)
                try {
                    retriever.setDataSource(source)
                    val frame = retriever.getScaledFrameAtTime(
                        10_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320,
                    )
                    if (frame == null) {
                        if (!source.networkFailed) failed.createNewFile()
                        null
                    } else {
                        image.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                        image
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 滑走时中断不算失败，下次再试
                    coroutineContext.ensureActive()
                    // 网络问题下次再试，只记住视频本身取不出帧的情况
                    if (!source.networkFailed) failed.createNewFile()
                    null
                } finally {
                    retriever.release()
                }
            }
        }

    /** 按块请求，单个视频最多下载 24 MB。 */
    internal class RangeSource(
        private val client: WebDavClient,
        private val url: String,
        private val length: Long,
        private val job: CoroutineContext,
    ) : MediaDataSource() {
        private val chunks = LinkedHashMap<Long, ByteArray>(16, 0.75f, true)
        private var downloaded = 0L
        var networkFailed = false
            private set

        override fun getSize() = length

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            job.ensureActive()
            if (position >= length) return -1
            val index = position / CHUNK
            val chunk = chunks[index] ?: fetch(index)
            val from = (position - index * CHUNK).toInt()
            val count = minOf(size, chunk.size - from)
            if (count <= 0) return -1
            System.arraycopy(chunk, from, buffer, offset, count)
            return count
        }

        private fun fetch(index: Long): ByteArray {
            if (downloaded > LIMIT) throw IOException("超过缩略图下载上限")
            val start = index * CHUNK
            val end = minOf(start + CHUNK, length) - 1
            val request = client.request(url.toHttpUrl()).header("Range", "bytes=$start-$end").build()
            var unsupported = false
            val bytes = try {
                client.http.newCall(request).execute().use {
                    // 返回整个文件说明不支持分段；其他状态码多半是暂时的
                    unsupported = it.code == 200
                    if (it.code != 206) throw IOException("分段读取失败：${it.code}")
                    it.body.bytes()
                }
            } catch (e: IOException) {
                if (!unsupported) networkFailed = true
                throw e
            }
            downloaded += bytes.size
            chunks[index] = bytes
            if (chunks.size > 16) chunks.remove(chunks.keys.first())
            return bytes
        }

        override fun close() = chunks.clear()
    }

    private const val CHUNK = 256L * 1024
    private const val LIMIT = 24L * 1024 * 1024
}
