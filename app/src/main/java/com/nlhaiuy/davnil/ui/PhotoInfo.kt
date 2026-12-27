package com.nlhaiuy.davnil.ui

import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.text.format.Formatter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.Offline
import com.nlhaiuy.davnil.data.cacheKey
import com.nlhaiuy.davnil.data.modifiedDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 照片信息。尺寸和拍摄信息从已经下载的原图里读，不再联网。 */
@Composable
fun PhotoInfo(entry: DavEntry, loader: ImageLoader, onClose: () -> Unit) {
    val context = LocalContext.current
    val details by produceState(emptyList<String>(), entry.cacheKey) {
        value = withContext(Dispatchers.IO) {
            val local = Offline.file(context, entry.url, entry.size)
            if (local != null) read(local)
            else loader.diskCache?.openSnapshot(entry.cacheKey)?.use { read(it.data.toFile()) }.orEmpty()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("照片信息") },
        text = {
            val basic = listOfNotNull(
                entry.name,
                entry.size?.let { "大小：${Formatter.formatFileSize(context, it)}" },
                entry.modifiedDay?.let { "修改时间：$it" },
            )
            Text((basic + details).joinToString("\n"))
        },
        confirmButton = { TextButton(onClose) { Text("关闭") } },
    )
}

private fun read(file: File): List<String> = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val exif = ExifInterface(file.path)
    // 竖拍的照片宽高要对调
    val turned = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8
    val width = if (turned) bounds.outHeight else bounds.outWidth
    val height = if (turned) bounds.outWidth else bounds.outHeight
    val camera = listOfNotNull(
        exif.getAttribute(ExifInterface.TAG_MAKE)?.trim(),
        exif.getAttribute(ExifInterface.TAG_MODEL)?.trim(),
    ).distinct().joinToString(" ")
    listOfNotNull(
        "分辨率：$width × $height".takeIf { width > 0 },
        exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
            // EXIF 的日期用冒号分隔
            "拍摄时间：" + it.take(10).replace(':', '-') + it.drop(10)
        },
        "相机：$camera".takeIf { camera.isNotEmpty() },
    )
}.getOrDefault(emptyList())
