package com.nlhaiuy.davnil.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.nlhaiuy.davnil.player.loadCover
import com.nlhaiuy.davnil.player.matchCover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

private const val SIDE = 192

/** 列表里的歌曲封面：先取歌曲内嵌的图，没有就用文件夹里的 cover.jpg 一类。和视频缩略图放在同一个缓存目录。 */
object AudioCovers {
    private val oneAtATime = Mutex()
    private val folderLock = Mutex()

    /** 本次运行中已经确认没有封面图的文件夹。 */
    private val bare = HashSet<String>()

    suspend fun get(context: Context, client: WebDavClient, entry: DavEntry, allowNetwork: Boolean): File? =
        withContext(Dispatchers.IO) {
            embedded(context, client, entry, allowNetwork) ?: folderCover(context, client, entry, allowNetwork)
        }

    private suspend fun embedded(context: Context, client: WebDavClient, entry: DavEntry, allowNetwork: Boolean): File? {
        val folder = VideoThumbnails.folder(context)
        val name = "a-" + sha1(entry.cacheKey)
        val image = File(folder, "$name.jpg")
        val none = File(folder, "$name.none")
        if (image.isFile) return image
        if (none.exists()) return null
        val local = Offline.file(context, entry.url, entry.size)
        val size = entry.size
        if (local == null && (!allowNetwork || size == null)) return null
        return oneAtATime.withLock {
            folder.mkdirs()
            val retriever = MediaMetadataRetriever()
            val source = if (local == null) VideoThumbnails.RangeSource(client, entry.url, size!!, coroutineContext) else null
            try {
                if (source == null) retriever.setDataSource(local!!.path) else retriever.setDataSource(source)
                val picture = retriever.embeddedPicture
                if (picture != null && save(picture, image)) image
                else {
                    if (source?.networkFailed != true) none.createNewFile()
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                if (source?.networkFailed != true) none.createNewFile()
                null
            } finally {
                retriever.release()
            }
        }
    }

    private suspend fun folderCover(context: Context, client: WebDavClient, entry: DavEntry, allowNetwork: Boolean): File? {
        val directory = entry.url.substringBeforeLast('/') + "/"
        val image = File(VideoThumbnails.folder(context), "d-${sha1(directory)}.jpg")
        return folderLock.withLock {
            if (image.isFile) return@withLock image
            if (!allowNetwork || directory in bare) return@withLock null
            try {
                val cover = matchCover(client.list(directory))
                val data = cover?.let { loadCover(context, client, it) }
                image.parentFile?.mkdirs()
                if (data != null && save(data, image)) image else null.also { bare += directory }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun save(data: ByteArray, target: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIDE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return true
    }
}
