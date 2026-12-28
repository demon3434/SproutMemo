package com.sproutmemo.android.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

object NetworkProbe {

    private val baseProbeClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(1200, TimeUnit.MILLISECONDS)
        .writeTimeout(1200, TimeUnit.MILLISECONDS)
        .build()

    private fun clientForTimeout(timeoutMs: Long): OkHttpClient {
        return if (timeoutMs == 1200L) {
            baseProbeClient
        } else {
            baseProbeClient.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs + 500L, TimeUnit.MILLISECONDS)
                .build()
        }
    }

    suspend fun probePing(rawUrl: String, timeoutMs: Long = 1200L): PingProbeResult {
        val cleanUrl = normalizeServerUrl(rawUrl)
        if (cleanUrl.isBlank()) {
            return PingProbeResult(url = "", isReachable = false, errorMessage = "服务器地址为空")
        }
        val testEndpoint = "${formatBaseUrl(cleanUrl)}ping"
        val request = Request.Builder().url(testEndpoint).get().build()
        val client = clientForTimeout(timeoutMs)

        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCompleted) return
                    cont.resume(
                        PingProbeResult(
                            url = cleanUrl,
                            isReachable = false,
                            errorMessage = e.message
                        )
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (cont.isCompleted) return
                        val body = runCatching { res.body?.string() }.getOrNull()
                        cont.resume(PingResponseParser.parse(cleanUrl, res.code, body))
                    }
                }
            })
        }
    }

    fun probePingBlocking(rawUrl: String, timeoutMs: Long = 1200L): PingProbeResult {
        val cleanUrl = normalizeServerUrl(rawUrl)
        if (cleanUrl.isBlank()) {
            return PingProbeResult(url = "", isReachable = false, errorMessage = "服务器地址为空")
        }
        val testEndpoint = "${formatBaseUrl(cleanUrl)}ping"
        val request = Request.Builder().url(testEndpoint).get().build()
        return try {
            clientForTimeout(timeoutMs).newCall(request).execute().use { res ->
                val body = runCatching { res.body?.string() }.getOrNull()
                PingResponseParser.parse(cleanUrl, res.code, body)
            }
        } catch (e: Exception) {
            PingProbeResult(url = cleanUrl, isReachable = false, errorMessage = e.message)
        }
    }

    suspend fun checkUrlHealthy(rawUrl: String, timeoutMs: Long = 1200L): Boolean =
        probePing(rawUrl, timeoutMs).isReachable

    suspend fun probeUrl(rawUrl: String): Boolean = checkUrlHealthy(rawUrl, 1200L)

    fun isPrivateNetwork(url: String): Boolean = isPrivateNetworkAddress(url)

    suspend fun probeDualEndpoints(
        intranetUrl: String,
        extranetUrl: String,
        intraTimeoutMs: Long = 1200L,
        extraTimeoutMs: Long = 1500L
    ): DualEndpointProbeDecision = withContext(Dispatchers.IO) {
        val cleanIntra = normalizeServerUrl(intranetUrl)
        val cleanExtra = normalizeServerUrl(extranetUrl)
        if (cleanIntra.isBlank() && cleanExtra.isBlank()) {
            return@withContext DualEndpointProbeDecision.Unreachable()
        }
        if (cleanIntra.isNotBlank() && cleanIntra == cleanExtra) {
            val single = probePing(cleanIntra, intraTimeoutMs)
            return@withContext evaluateDualEndpointProbe(single, null)
        }
        coroutineScope {
            val intraDeferred = if (cleanIntra.isNotBlank()) async { probePing(cleanIntra, intraTimeoutMs) } else null
            val extraDeferred = if (cleanExtra.isNotBlank()) async { probePing(cleanExtra, extraTimeoutMs) } else null
            evaluateDualEndpointProbe(
                intranetResult = intraDeferred?.await(),
                extranetResult = extraDeferred?.await()
            )
        }
    }

    fun formatBaseUrl(url: String): String {
        val clean = normalizeServerUrl(url)
        if (clean.isBlank()) {
            return "http://localhost/api/v1/"
        }
        return "$clean/api/v1/"
    }
}
