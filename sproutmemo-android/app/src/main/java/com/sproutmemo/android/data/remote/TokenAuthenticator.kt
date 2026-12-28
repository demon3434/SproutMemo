package com.sproutmemo.android.data.remote

import com.google.gson.Gson
import com.sproutmemo.android.data.local.SessionGenerationGate
import com.sproutmemo.android.data.local.TokenManager
import com.sproutmemo.android.data.remote.model.ApiResponse
import com.sproutmemo.android.data.remote.model.TokenData
import com.sproutmemo.android.data.sync.NoteSyncManager
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.util.concurrent.TimeUnit

class TokenAuthenticator(
    private val tokenManager: TokenManager,
    @Suppress("UNUSED_PARAMETER") private val baseUrl: String
) : Authenticator {

    private val gson = Gson()
    private val refreshClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    override fun authenticate(route: Route?, response: Response): Request? {
        val path = response.request.url.encodedPath
        // 登录接口返回 401（如密码错误）或刷新接口自身返回 401 时不触发全局会话过期弹窗
        if (path.endsWith("/auth/login")) {
            return null
        }
        if (path.endsWith("/auth/refresh")) {
            return null
        }

        val capturedGeneration = SessionGenerationGate.currentGeneration()
        val refreshToken = tokenManager.getRefreshTokenSync()
        if (refreshToken.isNullOrEmpty()) {
            if (SessionGenerationGate.isCurrent(capturedGeneration)) {
                NoteSyncManager.pauseForAuthExpired()
                runBlocking { tokenManager.clearTokensOnly() }
                SessionManager.notifySessionExpired()
            }
            return null
        }

        synchronized(this) {
            if (!SessionGenerationGate.isCurrent(capturedGeneration)) {
                return null
            }

            val currentAccessToken = tokenManager.getAccessTokenSync()
            val requestToken = response.request.header("Authorization")?.replace("Bearer ", "")

            // 已被其他并发线程刷新成功，直接使用新令牌重试
            if (currentAccessToken != null && currentAccessToken != requestToken) {
                return response.request.newBuilder()
                    .header("Authorization", "Bearer $currentAccessToken")
                    .build()
            }

            val jsonBody = gson.toJson(mapOf("refresh_token" to refreshToken))
            val requestBody = jsonBody.toRequestBody("application/json".toMediaType())
            val activeServerUrl = NetworkProbe.formatBaseUrl(tokenManager.getActiveServerUrlSync())
            val refreshRequest = Request.Builder()
                .url("${activeServerUrl.removeSuffix("/")}/auth/refresh")
                .post(requestBody)
                .build()

            try {
                refreshClient.newCall(refreshRequest).execute().use { refreshResponse ->
                    if (!SessionGenerationGate.isCurrent(capturedGeneration)) {
                        return null
                    }
                    if (refreshResponse.isSuccessful) {
                        val responseBodyStr = refreshResponse.body?.string()
                        if (!responseBodyStr.isNullOrEmpty()) {
                            val apiResponse = gson.fromJson<ApiResponse<TokenData>>(
                                responseBodyStr,
                                object : com.google.gson.reflect.TypeToken<ApiResponse<TokenData>>() {}.type
                            )
                            if (apiResponse.code == 200 && apiResponse.data != null) {
                                val newAccess = apiResponse.data.access_token
                                val newRefresh = apiResponse.data.refresh_token
                                runBlocking { tokenManager.saveTokens(newAccess, newRefresh) }
                                return response.request.newBuilder()
                                    .header("Authorization", "Bearer $newAccess")
                                    .build()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // 刷新失败且仍处于同一会话代际：暂停后台同步队列，仅清 Token，保留会话锚点与离线草稿/Outbox，并通知 UI 触发重登引导
            if (SessionGenerationGate.isCurrent(capturedGeneration)) {
                NoteSyncManager.pauseForAuthExpired()
                runBlocking { tokenManager.clearTokensOnly() }
                SessionManager.notifySessionExpired()
            }
            return null
        }
    }
}
