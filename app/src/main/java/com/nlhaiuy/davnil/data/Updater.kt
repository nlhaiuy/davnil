package com.nlhaiuy.davnil.data

import android.content.Context
import android.content.Intent
import com.nlhaiuy.davnil.R
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

data class Update(val version: Long, val url: String)

/** 从公开仓库的 Releases 检查并安装新版本。不携带任何账户信息。 */
object Updater {
    private val http = OkHttpClient()

    fun installedVersion(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** 没有更新时返回 null。 */
    suspend fun check(context: Context): Update? = withContext(Dispatchers.IO) {
        latest(context.getString(R.string.update_api), context.getString(R.string.update_downloads), installedVersion(context))
    }

    /** 先问接口；接口限流或连不上时改看发布页。两条路都不通就报接口的错误。 */
    internal fun latest(api: String, downloads: String, installed: Long): Update? = try {
        fromApi(api, downloads, installed)
    } catch (e: Exception) {
        try {
            fromPage(downloads, installed)
        } catch (_: Exception) {
            throw e
        }
    }

    private fun fromApi(api: String, downloads: String, installed: Long): Update? =
        http.newCall(Request.Builder().url(api).build()).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val json = JSONObject(response.body.string())
            val version = json.getString("tag_name").removePrefix("v").toLongOrNull() ?: return null
            if (version <= installed) return null
            val url = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
            if (!url.startsWith(downloads)) throw IOException("下载地址异常")
            Update(version, url)
        }

    /** releases/latest 会跳转到 releases/tag/v版本号，不受接口限额影响。 */
    private fun fromPage(downloads: String, installed: Long): Update? {
        val client = http.newBuilder().followRedirects(false).build()
        val request = Request.Builder().url("${downloads}releases/latest").head().build()
        val location = client.newCall(request).execute().use { it.header("Location") }
        val version = location?.substringAfterLast("/tag/v", "")?.toLongOrNull() ?: throw IOException("读不到版本号")
        if (version <= installed) return null
        return Update(version, "${downloads}releases/download/v$version/app-release.apk")
    }

    suspend fun download(context: Context, update: Update): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "update").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(folder, "davnil.apk")
        http.newCall(Request.Builder().url(update.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            file.outputStream().use { response.body.byteStream().copyTo(it) }
        }
        file
    }

    /** 交给系统安装器；系统会校验签名是否与已安装版本一致。 */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
