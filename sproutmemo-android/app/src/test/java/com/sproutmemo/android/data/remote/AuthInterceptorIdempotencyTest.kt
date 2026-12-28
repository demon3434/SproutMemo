package com.sproutmemo.android.data.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.sproutmemo.android.data.local.TokenManager
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class AuthInterceptorIdempotencyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeChain(private val initialRequest: Request) : Interceptor.Chain {
        val seenUrls = mutableListOf<String>()

        override fun request(): Request = initialRequest
        override fun proceed(request: Request): Response {
            val urlStr = request.url.toString()
            seenUrls.add(urlStr)
            if (request.url.host == "192.168.7.186") {
                throw IOException("intranet timeout")
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("{}".toResponseBody("application/json".toMediaType()))
                .build()
        }

        override fun connection(): Connection? = null
        override fun call(): Call = throw UnsupportedOperationException()
        override fun connectTimeoutMillis(): Int = 1000
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun readTimeoutMillis(): Int = 1000
        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        override fun writeTimeoutMillis(): Int = 1000
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    }

    private fun createTokenManager(): TokenManager = runBlocking {
        val devFile = File(tempFolder.newFolder("dev"), "device.preferences_pb")
        val sesFile = File(tempFolder.newFolder("ses"), "session.preferences_pb")
        TokenManager(
            deviceStore = PreferenceDataStoreFactory.create { devFile },
            sessionStore = PreferenceDataStoreFactory.create { sesFile }
        ).apply {
            saveServerUrls(
                intranet = "http://192.168.7.186:8070/api/v1/",
                extranet = "https://memo.example.com/api/v1/",
                active = "http://192.168.7.186:8070/api/v1/"
            )
            saveTokens("tok-1", "ref-1")
            saveActiveServerId("srv-1")
        }
    }

    @Test
    fun `blocks extranet failover retry for non-idempotent POST and PUT without X-Idempotency-Key`() {
        val tm = createTokenManager()
        val interceptor = AuthInterceptor(
            tokenManager = tm,
            verifyEndpoint = { _, _ -> true },
            onExtranetFailoverStatus = {}
        )

        val postChain = FakeChain(
            Request.Builder()
                .url("http://192.168.7.186:8070/api/v1/notes")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
        )
        var threwPost = false
        try {
            interceptor.intercept(postChain)
        } catch (_: IOException) {
            threwPost = true
        }
        assertTrue(threwPost)
        assertEquals(1, postChain.seenUrls.size)
        assertEquals("http://192.168.7.186:8070/api/v1/notes", postChain.seenUrls[0])

        val putChain = FakeChain(
            Request.Builder()
                .url("http://192.168.7.186:8070/api/v1/notes/123")
                .put("{}".toRequestBody("application/json".toMediaType()))
                .build()
        )
        var threwPut = false
        try {
            interceptor.intercept(putChain)
        } catch (_: IOException) {
            threwPut = true
        }
        assertTrue(threwPut)
        assertEquals(1, putChain.seenUrls.size)
    }

    @Test
    fun `allows extranet failover retry for GET HEAD and POST carrying X-Idempotency-Key`() {
        val tm = createTokenManager()
        var failoverStatus: ConnectionStatus? = null
        val interceptor = AuthInterceptor(
            tokenManager = tm,
            verifyEndpoint = { _, _ -> true },
            onExtranetFailoverStatus = { failoverStatus = it }
        )

        val getChain = FakeChain(
            Request.Builder().url("http://192.168.7.186:8070/api/v1/notes").get().build()
        )
        val getRes = interceptor.intercept(getChain)
        assertEquals(200, getRes.code)
        assertEquals(2, getChain.seenUrls.size)
        assertEquals(ConnectionStatus.EXTRANET, failoverStatus)

        // Reset active URL back to intranet for idempotent POST test
        runBlocking { tm.saveActiveServerUrl("http://192.168.7.186:8070/api/v1/") }
        val postIdemChain = FakeChain(
            Request.Builder()
                .url("http://192.168.7.186:8070/api/v1/notes/commit")
                .header("X-Idempotency-Key", "req-uuid-1")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
        )
        val postRes = interceptor.intercept(postIdemChain)
        assertEquals(200, postRes.code)
        assertEquals(2, postIdemChain.seenUrls.size)
        assertTrue(postIdemChain.seenUrls[1].startsWith("https://memo.example.com"))
    }
}

