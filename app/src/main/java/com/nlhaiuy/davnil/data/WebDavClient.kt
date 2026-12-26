package com.nlhaiuy.davnil.data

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
    fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).apply {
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

    suspend fun bytes(url: String, limit: Long): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request(url.toHttpUrl()).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val source = response.body.source()
            if (source.request(limit + 1)) throw IOException("文件过大")
            source.buffer.readByteArray()
        }
    }

    private companion object {
        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop>
<d:resourcetype/><d:getcontentlength/><d:getlastmodified/>
</d:prop></d:propfind>"""
    }
}
