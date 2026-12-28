package com.sproutmemo.android.data.remote

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
object MediaCacheManager {
    private const val CACHE_DIR_NAME = "sprout_media_cache"
    private const val MAX_CACHE_SIZE = 500 * 1024 * 1024L // 500 MB

    private var simpleCache: SimpleCache? = null

    private val okHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequestsPerHost = 20
            maxRequests = 64
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        if (simpleCache == null) {
            val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
            val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_SIZE)
            simpleCache = try {
                SimpleCache(cacheDir, evictor, null, null, false, true)
            } catch (e: Exception) {
                android.util.Log.w("MediaCacheManager", "SimpleCache init failed, clearing cache dir and retrying", e)
                try { cacheDir.deleteRecursively() } catch (ignored: Exception) {}
                SimpleCache(cacheDir, evictor, null, null, false, true)
            }
        }
        return simpleCache!!
    }

    fun createCacheDataSourceFactory(context: Context, token: String? = null): CacheDataSource.Factory {
        val cache = getCache(context)

        val httpFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okHttpClient).apply {
            val tokenManager = ApiClient.getTokenManager(context)
            val authToken = token ?: tokenManager.getAccessTokenSync()
            if (!authToken.isNullOrEmpty()) {
                setDefaultRequestProperties(mapOf(
                    "Authorization" to "Bearer $authToken"
                ))
            }
        }

        val defaultDataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)

        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(defaultDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    @Synchronized
    fun clearCache(context: Context) {
        val cache = try {
            getCache(context)
        } catch (e: Exception) {
            android.util.Log.w("MediaCacheManager", "clearCache init failed, skipping", e)
            return
        }
        try {
            cache.keys.toList().forEach { key ->
                cache.removeResource(key)
            }
        } catch (e: Exception) {
            android.util.Log.w("MediaCacheManager", "clearCache failed removing resources", e)
        }
    }
}
