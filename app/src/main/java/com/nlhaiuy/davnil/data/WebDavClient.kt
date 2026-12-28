package com.nlhaiuy.davnil.data

import java.io.File
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class HttpStatusException(val code: Int) : IOException("HTTP $code")

class WebDavClient(val account: Account) {
    val root: HttpUrl = account.url.trimEnd('/').plus("/").toHttpUrl()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** 供图片加载使用：同样只对账户所在服务器附加认证头。 */
    val authorizedHttp: OkHttpClient by lazy {
        http.newBuilder().addInterceptor { chain ->
            val original = chain.request()
            val auth = request(original.url).build().header("Authorization")
            chain.proceed(
                if (auth == null) original else original.newBuilder().header("Authorization", auth).build()
            )
        }.build()
    }

    /** 只给账户所在服务器的请求附加认证头。 */
    fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).header("User-Agent", "davnil").apply {
        if (url.sameOrigin(root)) {
            header("Authorization", Credentials.basic(account.user, account.password, Charsets.UTF_8))
        }
    }

    suspend fun list(directory: String): List<DavEntry> = withContext(Dispatchers.IO) {
        val url = directory.toHttpUrl()
        val request = request(url)
            .method("PROPFIND", PROPFIND_BODY.toRequestBody())
            .header("Depth", "1")
            .header("Content-Type", "application/xml; charset=utf-8")
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code != 207) throw HttpStatusException(response.code)
            parseMultistatus(response.request.url, response.body.byteStream())
        }
    }

    /** 新建文件夹；同名已存在时服务器返回 405。 */
    suspend fun createFolder(parent: String, name: String) =
        write(request(child(parent, name, directory = true)).method("MKCOL", null).build(), 201)

    /** 删除文件夹会连同内容一起删除。207 表示部分失败，按失败处理。 */
    suspend fun delete(url: String) = write(request(url.toHttpUrl()).delete().build(), 200, 204)

    suspend fun move(source: DavEntry, directory: String, name: String = source.name) =
        transfer("MOVE", source, directory, name)

    suspend fun copy(source: DavEntry, directory: String) = transfer("COPY", source, directory, source.name)

    private suspend fun transfer(method: String, source: DavEntry, directory: String, name: String) {
        val target = child(directory, name, source.isDirectory)
        write(
            request(source.url.toHttpUrl())
                .method(method, null)
                .header("Destination", target.toString())
                // 永不覆盖目标处的同名文件
                .header("Overwrite", "F")
                .build(),
            201, 204,
        )
    }

    private suspend fun write(request: Request, vararg success: Int) = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (response.code !in success) throw HttpStatusException(response.code)
        }
    }

    fun child(parent: String, name: String, directory: Boolean = false): HttpUrl {
        require(isValidName(name)) { "名称不能为空，也不能包含 /" }
        val base = parent.trimEnd('/').plus("/").toHttpUrl()
        return base.newBuilder().addPathSegment(name).apply { if (directory) addPathSegment("") }.build()
    }

    /** 流式下载到本机文件；取消协程时中断请求。 */
    suspend fun saveTo(url: String, target: File) = withContext(Dispatchers.IO) {
        http.newCall(request(url.toHttpUrl()).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            target.outputStream().use { output ->
                val input = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    suspend fun bytes(url: String, limit: Long): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request(url.toHttpUrl()).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val source = response.body.source()
            if (source.request(limit + 1)) throw IOException("文件过大")
            source.buffer.readByteArray()
        }
    }

    /** 只取开头 limit 字节；第二项表示后面还有没有。 */
    suspend fun head(url: String, limit: Int): Pair<ByteArray, Boolean> = withContext(Dispatchers.IO) {
        http.newCall(request(url.toHttpUrl()).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val source = response.body.source()
            val more = source.request(limit + 1L)
            source.buffer.readByteArray(minOf(source.buffer.size, limit.toLong())) to more
        }
    }

    private companion object {
        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop>
<d:resourcetype/><d:getcontentlength/><d:getlastmodified/>
</d:prop></d:propfind>"""
    }
}
