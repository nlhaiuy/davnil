package com.nlhaiuy.davnil.player

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/** 听过的歌曲缓存。同一目录整个进程只能打开一次。 */
object AudioCache {
    val LIMITS = listOf(512L, 1024L, 2048L, 4096L)
    private var cache: SimpleCache? = null

    fun limitMb(context: Context): Long =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getLong("audioCacheMb", 1024L)

    /** 新上限在应用下次启动后生效。 */
    fun setLimitMb(context: Context, value: Long) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putLong("audioCacheMb", value).apply()

    @Synchronized
    fun get(context: Context): SimpleCache = cache ?: run {
        val app = context.applicationContext
        val evictor: CacheEvictor = LeastRecentlyUsedCacheEvictor(limitMb(app) * 1024 * 1024)
        SimpleCache(File(app.filesDir, "audio-cache"), evictor, StandaloneDatabaseProvider(app))
            .also { cache = it }
    }

    fun size(context: Context): Long = get(context).cacheSpace

    fun clear(context: Context) {
        val target = get(context)
        target.keys.toList().forEach(target::removeResource)
    }
}
