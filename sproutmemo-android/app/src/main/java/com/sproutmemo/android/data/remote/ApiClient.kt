package com.sproutmemo.android.data.remote

import android.content.Context
import com.sproutmemo.android.BuildConfig
import com.sproutmemo.android.data.local.TokenManager
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object ApiClient {

    @Volatile
    private var apiService: ApiService? = null
    @Volatile
    private var uploadService: ApiService? = null
    @Volatile
    private var tokenManager: TokenManager? = null

    fun getTokenManager(context: Context): TokenManager {
        return tokenManager ?: synchronized(this) {
            tokenManager ?: TokenManager(context.applicationContext).also { tokenManager = it }
        }
    }

    fun updateBaseUrl(context: Context) {
        val appCtx = context.applicationContext
        synchronized(this) {
            apiService = buildRetrofit(appCtx, connectSec = 15, readSec = 30, writeSec = 30, enableLogging = true)
                .create(ApiService::class.java)
            uploadService = buildRetrofit(appCtx, connectSec = 10, readSec = 45, writeSec = 45, enableLogging = false)
                .create(ApiService::class.java)
        }
    }

    fun getService(context: Context): ApiService {
        return apiService ?: synchronized(this) {
            apiService ?: buildRetrofit(
                context.applicationContext,
                connectSec = 15,
                readSec = 30,
                writeSec = 30,
                enableLogging = true
            ).create(ApiService::class.java).also {
                apiService = it
            }
        }
    }

    /** 专用于媒体分片与阶段性上传的服务实例（10s 连接 / 45s 读写超时，关闭大包日志防止 OOM） */
    fun getUploadService(context: Context): ApiService {
        return uploadService ?: synchronized(this) {
            uploadService ?: buildRetrofit(
                context.applicationContext,
                connectSec = 10,
                readSec = 45,
                writeSec = 45,
                enableLogging = false
            ).create(ApiService::class.java).also {
                uploadService = it
            }
        }
    }

    private fun buildRetrofit(
        context: Context,
        connectSec: Long,
        readSec: Long,
        writeSec: Long,
        enableLogging: Boolean
    ): Retrofit {
        val tm = getTokenManager(context)
        val baseUrl = NetworkProbe.formatBaseUrl(tm.getActiveServerUrlSync())

        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(connectSec, TimeUnit.SECONDS)
            .readTimeout(readSec, TimeUnit.SECONDS)
            .writeTimeout(writeSec, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tm))
            .authenticator(TokenAuthenticator(tm, baseUrl))

        if (enableLogging) {
            val loggingInterceptor = HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
            }
            clientBuilder.addInterceptor(loggingInterceptor)
        }

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(clientBuilder.build())
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    fun getFullAttachmentUrl(context: Context, relativePath: String): String {
        val activeUrl = getTokenManager(context).getActiveServerUrlSync()
        return buildFullAttachmentUrl(activeUrl, relativePath)
    }

    fun buildFullAttachmentUrl(activeServerUrl: String, relativePath: String): String {
        if (relativePath.startsWith("http://") || relativePath.startsWith("https://")) {
            return relativePath
        }
        val activeUrl = activeServerUrl.trim().removeSuffix("/")
        // Remove "/api/v1" suffix if it exists, since uploads are served at root
        val cleanActiveUrl = if (activeUrl.endsWith("api/v1")) {
            activeUrl.substring(0, activeUrl.length - 6).trim().removeSuffix("/")
        } else if (activeUrl.endsWith("api/v1/")) {
            activeUrl.substring(0, activeUrl.length - 7).trim().removeSuffix("/")
        } else {
            activeUrl
        }
        val cleanPath = if (relativePath.startsWith("/")) relativePath else "/$relativePath"
        val pathWithUploads = if (cleanPath.startsWith("/uploads/")) cleanPath else "/uploads$cleanPath"
        return "$cleanActiveUrl$pathWithUploads"
    }
}
