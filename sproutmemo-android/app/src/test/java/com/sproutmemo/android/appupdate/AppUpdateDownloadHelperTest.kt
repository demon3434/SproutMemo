package com.sproutmemo.android.appupdate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AppUpdateDownloadHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun makeRelease(bytes: ByteArray, versionCode: Long = 2L, versionName: String = "1.1", sha: String = sha256(bytes)) =
        RemoteAppRelease(
            versionCode = versionCode,
            versionName = versionName,
            packageName = "com.sproutmemo.android",
            abiList = listOf("arm64-v8a"),
            fileName = "SproutMemo-v$versionName.apk",
            fileSize = bytes.size.toLong(),
            sha256 = sha,
            releaseNotes = "test",
            uploadedAt = "2026-12-28T21:00:00",
            downloadUrl = "/api/v1/app-update/download"
        )

    @Test
    fun versionComparisonAndFileHelpers() {
        assertTrue(AppUpdateDownloadHelper.isRemoteNewer(1L, 2L))
        assertFalse(AppUpdateDownloadHelper.isRemoteNewer(2L, 2L))
        assertFalse(AppUpdateDownloadHelper.isRemoteNewer(3L, 2L))
        assertEquals(12L, AppUpdateDownloadHelper.extractVersionCodeFromFileName("sproutmemo-v1.5-12.apk"))
        assertNull(AppUpdateDownloadHelper.extractVersionCodeFromFileName("random.apk"))
        assertEquals(1024L, AppUpdateDownloadHelper.parseContentRangeTotal("bytes 100-1023/1024", 100L))
        assertNull(AppUpdateDownloadHelper.parseContentRangeTotal("bytes 99-1023/1024", 100L))
    }

    @Test
    fun cleanupStaleApksAndVerifiedCacheReuse() {
        val dir = tempFolder.newFolder("updates")
        val oldApk = File(dir, "sproutmemo-v1.0-1.apk").apply { writeText("old") }
        val sameApk = File(dir, "sproutmemo-v1.1-2.apk").apply { writeText("same") }
        val tempPart = File(dir, "sproutmemo-v1.2-3.apk.abc.download.tmp").apply { writeText("tmp") }
        val payload = "future-apk-bytes".toByteArray()
        val futureApk = File(dir, "sproutmemo-v1.2-3.apk").apply { writeBytes(payload) }

        val freed = AppUpdateDownloadHelper.cleanupStaleApks(dir, currentVersionCode = 2L)
        assertTrue(freed > 0L)
        assertFalse(oldApk.exists())
        assertFalse(sameApk.exists())
        assertFalse(tempPart.exists())
        assertTrue(futureApk.exists())

        val rel = makeRelease(payload, versionCode = 3L, versionName = "1.2")
        assertNotNull(AppUpdateDownloadHelper.findVerifiedCachedApk(dir, rel))

        val wrongRel = rel.copy(sha256 = "0".repeat(64))
        assertNull(AppUpdateDownloadHelper.findVerifiedCachedApk(dir, wrongRel))
        assertFalse(futureApk.exists())
    }

    @Test
    fun rangeResume206AndFull200Fallback() = runBlocking {
        val dir = tempFolder.newFolder("range")
        val full = ByteArray(1024) { (it % 251).toByte() }
        val rel = makeRelease(full)
        val tmp = AppUpdateDownloadHelper.buildTempApkFile(dir, rel)
        tmp.writeBytes(full.copyOfRange(0, 400))

        var seenRange: String? = null
        val client206 = OkHttpClient.Builder().addInterceptor { chain ->
            seenRange = chain.request().header("Range")
            val slice = full.copyOfRange(400, full.size)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(206)
                .message("Partial Content")
                .header("Content-Range", "bytes 400-${full.size - 1}/${full.size}")
                .header("X-Apk-Sha256", rel.sha256)
                .body(slice.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()

        val result = AppUpdateDownloadHelper.executeApkStreamDownload(
            httpClient = client206,
            release = rel,
            targetDir = dir,
            isCancelledFlag = { false },
            onBindCall = {},
            onProgress = { _, _, _ -> },
            onVerifying = {}
        )
        assertEquals("bytes=400-", seenRange)
        assertArrayEquals(full, result.readBytes())
        result.delete()

        // 200 fallback overwrites stale temp bytes cleanly
        tmp.writeBytes(full.copyOfRange(0, 123))
        val client200 = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("X-Apk-Sha256", rel.sha256)
                .body(full.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }.build()
        val result2 = AppUpdateDownloadHelper.executeApkStreamDownload(
            httpClient = client200,
            release = rel,
            targetDir = dir,
            isCancelledFlag = { false },
            onBindCall = {},
            onProgress = { _, _, _ -> },
            onVerifying = {}
        )
        assertArrayEquals(full, result2.readBytes())
    }

    @Test
    fun http416AndShaMismatchRestartAndUserCancelDeletesTemp() = runBlocking {
        val dir = tempFolder.newFolder("errors")
        val full = "new-server-apk-content-123456".toByteArray()
        val rel = makeRelease(full)
        val tmp = AppUpdateDownloadHelper.buildTempApkFile(dir, rel)
        tmp.writeBytes("bad-prefix".toByteArray())

        val attempts = AtomicInteger(0)
        val client416 = OkHttpClient.Builder().addInterceptor { chain ->
            if (attempts.getAndIncrement() == 0) {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(416).message("Range Not Satisfiable")
                    .body("".toResponseBody("text/plain".toMediaType())).build()
            } else {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").header("X-Apk-Sha256", rel.sha256)
                    .body(full.toResponseBody("application/vnd.android.package-archive".toMediaType())).build()
            }
        }.build()
        val downloaded = AppUpdateDownloadHelper.executeApkStreamDownload(
            httpClient = client416, release = rel, targetDir = dir,
            isCancelledFlag = { false }, onBindCall = {}, onProgress = { _, _, _ -> }, onVerifying = {},
            delayFn = {}
        )
        assertArrayEquals(full, downloaded.readBytes())
        downloaded.delete()

        // SHA mismatch on server restarts from 0
        val newBytes = "updated-apk-payload-99999".toByteArray()
        val newSha = sha256(newBytes)
        val shaAttempts = AtomicInteger(0)
        tmp.writeBytes("stale-partial".toByteArray())
        val clientShaChange = OkHttpClient.Builder().addInterceptor { chain ->
            if (shaAttempts.getAndIncrement() == 0) {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(206).message("Partial").header("X-Apk-Sha256", newSha)
                    .body("x".toResponseBody("application/octet-stream".toMediaType())).build()
            } else {
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").header("X-Apk-Sha256", newSha)
                    .body(newBytes.toResponseBody("application/octet-stream".toMediaType())).build()
            }
        }.build()
        val downloadedNew = AppUpdateDownloadHelper.executeApkStreamDownload(
            httpClient = clientShaChange, release = rel, targetDir = dir,
            isCancelledFlag = { false }, onBindCall = {}, onProgress = { _, _, _ -> }, onVerifying = {},
            delayFn = {}
        )
        assertArrayEquals(newBytes, downloadedNew.readBytes())
        downloadedNew.delete()

        // User cancel deletes .tmp
        tmp.writeBytes("partial-cancel".toByteArray())
        var cancelled = false
        try {
            AppUpdateDownloadHelper.executeApkStreamDownload(
                httpClient = clientShaChange, release = rel, targetDir = dir,
                isCancelledFlag = { true }, onBindCall = {}, onProgress = { _, _, _ -> }, onVerifying = {}
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(tmp.exists())
    }

    @Test
    fun routeSwitchResumePreservesTempFileForSeamlessIntranetResume() = runBlocking {
        val dir = tempFolder.newFolder("switch")
        val full = ByteArray(512) { (it + 7).toByte() }
        val rel = makeRelease(full)
        val tmp = AppUpdateDownloadHelper.buildTempApkFile(dir, rel)
        tmp.writeBytes(full.copyOfRange(0, 200))

        val switchFlag = AtomicBoolean(true)
        var threwSwitch = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(206).message("Partial").header("X-Apk-Sha256", rel.sha256)
                .body(full.copyOfRange(200, full.size).toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }.build()

        try {
            AppUpdateDownloadHelper.executeApkStreamDownload(
                httpClient = client, release = rel, targetDir = dir,
                isCancelledFlag = { false },
                isRouteSwitchResumeFlag = { switchFlag.get() },
                onBindCall = {}, onProgress = { _, _, _ -> }, onVerifying = {}
            )
        } catch (_: RouteSwitchedResumeException) {
            threwSwitch = true
        }

        assertTrue(threwSwitch)
        assertTrue("Route switch MUST preserve .download.tmp!", tmp.exists())
        assertEquals(200L, tmp.length())
    }
}

