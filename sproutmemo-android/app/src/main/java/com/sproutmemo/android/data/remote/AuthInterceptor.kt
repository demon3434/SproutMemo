package com.sproutmemo.android.data.remote

import android.util.Log
import com.sproutmemo.android.data.local.TokenManager
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

class AuthInterceptor(
    private val tokenManager: TokenManager,
    private val verifyEndpoint: (baseUrl: String, expectedServerId: String?) -> Boolean = { baseUrl, expectedServerId ->
        NetworkProbeManager.verifyEndpointMatchesServerBlocking(
            baseUrl = baseUrl,
            expectedServerId = expectedServerId
        )
    },
    private val onExtranetFailoverStatus: (ConnectionStatus) -> Unit = { status ->
        NetworkProbeManager.updateStatus(status)
    }
) : Interceptor {

    companion object {
        internal fun isFailoverRetryPermitted(request: Request): Boolean {
            val method = request.method.uppercase()
            if (method == "GET" || method == "HEAD") return true
            return !request.header("X-Idempotency-Key").isNullOrBlank()
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val accessToken = tokenManager.getAccessTokenSync()

        val newRequest = if (!accessToken.isNullOrEmpty() && originalRequest.header("Authorization") == null) {
            originalRequest.newBuilder()
                .header("Authorization", "Bearer $accessToken")
                .build()
        } else {
            originalRequest
        }

        val activeServerUrl = tokenManager.getActiveServerUrlSync()
        var request = newRequest
        if (activeServerUrl.isNotBlank()) {
            request = applyRedirect(request, activeServerUrl)
        }

        return try {
            chain.proceed(request)
        } catch (e: IOException) {
            val intranetUrl = normalizeServerUrl(tokenManager.getIntranetUrlSync())
            val extranetUrl = normalizeServerUrl(tokenManager.getExtranetUrlSync())
            val currentServerUrl = normalizeServerUrl(tokenManager.getActiveServerUrlSync())

            val isCurrentIntranet = (intranetUrl.isNotBlank() && currentServerUrl == intranetUrl) ||
                NetworkProbe.isPrivateNetwork(currentServerUrl)

            if (isCurrentIntranet && extranetUrl.isNotBlank() && currentServerUrl != extranetUrl) {
                if (!isFailoverRetryPermitted(request)) {
                    runCatching {
                        Log.w("AuthInterceptor", "Skipped extranet failover retry for non-idempotent ${request.method} ${request.url.encodedPath}")
                    }
                    throw e
                }

                val activeServerId = tokenManager.getActiveServerIdSync()?.trim()?.takeIf { it.isNotEmpty() }
                val isSameServer = verifyEndpoint(extranetUrl, activeServerId)
                if (!isSameServer) {
                    runCatching {
                        Log.w("AuthInterceptor", "Blocked extranet failover to $extranetUrl due to server_id mismatch or unreachable")
                    }
                    throw e
                }

                runCatching {
                    Log.w("AuthInterceptor", "Intranet request failed. Falling back to verified Extranet URL: $extranetUrl")
                }
                runBlocking {
                    tokenManager.saveActiveServerUrl(extranetUrl)
                }
                onExtranetFailoverStatus(ConnectionStatus.EXTRANET)

                val fallbackRequest = applyRedirect(request, extranetUrl)
                chain.proceed(fallbackRequest)
            } else {
                throw e
            }
        }
    }

    private fun applyRedirect(request: Request, baseUrl: String): Request {
        try {
            val parsedUrl = baseUrl.toHttpUrlOrNull()
            if (parsedUrl != null) {
                val newUrl = request.url.newBuilder()
                    .scheme(parsedUrl.scheme)
                    .host(parsedUrl.host)
                    .port(parsedUrl.port)
                    .build()
                return request.newBuilder().url(newUrl).build()
            }
        } catch (e: Exception) {
            runCatching { Log.e("AuthInterceptor", "Error redirecting request to $baseUrl: ${e.message}") }
        }
        return request
    }
}
