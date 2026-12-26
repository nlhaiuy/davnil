package com.nlhaiuy.davnil.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

data class Capacity(val used: Long, val total: Long)

/** InfiniCLOUD 的 REST API。账户和 key 只发给官方接口服务器。 */
suspend fun capacity(
    client: WebDavClient,
    apiKey: String,
    base: HttpUrl = apiBase(client),
): Capacity = withContext(Dispatchers.IO) {
    val keyHeader = if (client.root.host.endsWith(".infini-cloud.net")) "X-InfiniCLOUD-API-KEY" else "X-TeraCLOUD-API-KEY"
    val request = Request.Builder()
        .url(base.newBuilder().addPathSegments("v2/api/ba/dataset/(capacity)").build())
        .header("Authorization", Credentials.basic(client.account.user, client.account.password, Charsets.UTF_8))
        .header(keyHeader, apiKey)
        .header("User-Agent", "davnil")
        .header("Accept", "application/json")
        .build()
    // 不跟随跳转，避免 key 被带到别处
    client.http.newBuilder().followRedirects(false).build().newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw HttpStatusException(response.code)
        val json = JSONObject(response.body.string())
        if (json.optInt("result", -1) != 0) throw IOException("接口返回错误 ${json.optInt("result", -1)}")
        val root = json.getJSONObject("dataset").getJSONObject("__ROOT__")
        Capacity(used = root.getLong("used"), total = root.getLong("quota"))
    }
}

private fun apiBase(client: WebDavClient): HttpUrl {
    check(client.isInfiniCloud) { "只支持 InfiniCLOUD" }
    return if (client.root.host.endsWith(".infini-cloud.net")) "https://api.infini-cloud.net/".toHttpUrl()
    else "https://api.teracloud.jp/".toHttpUrl()
}
