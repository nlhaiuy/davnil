package com.nlhaiuy.davnil.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isImage
import com.nlhaiuy.davnil.data.thumbnailUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private val coverNames = listOf("cover", "folder", "front")
private const val SIDE = 512
private const val MAX_SOURCE = 10L * 1024 * 1024

fun matchCover(siblings: List<DavEntry>): DavEntry? = coverNames.firstNotNullOfOrNull { name ->
    siblings.firstOrNull { it.isImage && it.name.substringBeforeLast('.').equals(name, ignoreCase = true) }
}

/** 取封面并缩小；封面要随队列跨进程传递，不能太大。 */
suspend fun loadCover(context: Context, client: WebDavClient, cover: DavEntry): ByteArray? =
    withContext(Dispatchers.IO) {
        val data = Offline.file(context, cover.url)?.readBytes()
            ?: client.bytes(client.thumbnailUrl(cover, SIDE) ?: cover.url, MAX_SOURCE)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > SIDE * 2) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@withContext null
        val scale = SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
        val scaled = if (scale >= 1) bitmap else Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true,
        )
        ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
