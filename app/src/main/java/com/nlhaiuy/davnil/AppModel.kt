package com.nlhaiuy.davnil

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.nlhaiuy.davnil.data.Account
import com.nlhaiuy.davnil.data.CredentialStore
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** 整个应用共用的状态：当前账户、目录缓存、播放进度。 */
class AppModel(application: Application) : AndroidViewModel(application) {
    private val store = CredentialStore(application)
    private val positions = application.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val listings = ConcurrentHashMap<String, List<DavEntry>>()

    private val _client = MutableStateFlow(store.load()?.let(::WebDavClient))
    val client = _client.asStateFlow()

    /** 用列出根目录来验证账户，成功才保存。 */
    suspend fun login(account: Account) {
        val candidate = WebDavClient(account)
        val root = candidate.list(candidate.root.toString())
        store.save(account)
        listings.clear()
        listings[candidate.root.toString()] = root
        _client.value = candidate
    }

    fun logout() {
        store.clear()
        positions.edit().clear().apply()
        listings.clear()
        _client.value = null
    }

    fun cached(directory: String): List<DavEntry>? = listings[directory]

    suspend fun refresh(client: WebDavClient, directory: String): List<DavEntry> =
        client.list(directory).also { listings[directory] = it }

    fun position(url: String): Double = positions.getFloat(url, 0f).toDouble()

    fun savePosition(url: String, position: Double, duration: Double) {
        if (duration <= 0) return
        // 快看完或刚开头时不记录
        val keep = position > 10 && position < duration - 30
        positions.edit().apply {
            if (keep) putFloat(url, position.toFloat()) else remove(url)
        }.apply()
    }
}
