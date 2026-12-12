package com.sproutmemo.android.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SttArchiveAndArbitrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleModel(id: String, downloaded: Boolean): SttModelItemUi = SttModelItemUi(
        id = id,
        name = id,
        engineType = "offline_sensevoice",
        badge = "",
        description = "",
        approxSizeMb = 75,
        serverSizeBytes = 0L,
        sha256 = "",
        recommended = false,
        availableOnServer = true,
        serverStatus = "ready",
        serverDownloadProgress = 100,
        serverErrorMessage = "",
        downloadPath = "/api/v1/stt/models/$id/download",
        isDownloadedLocally = downloaded,
        localSizeBytes = if (downloaded) 10_000_000L else 0L
    )

    @Test
    fun `extractZipSafely extracts valid files and rejects traversal`() {
        val validZip = tempFolder.newFile("valid.zip")
        ZipOutputStream(FileOutputStream(validZip)).use { zos ->
            zos.putNextEntry(ZipEntry("nested/tokens.txt"))
            zos.write("hello 0\n".toByteArray())
            zos.closeEntry()
        }
        val destDir = tempFolder.newFolder("out")
        SttArchiveHelper.extractZipSafely(validZip, destDir)
        assertTrue(File(destDir, "tokens.txt").isFile)

        val evilZip = tempFolder.newFile("evil.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        var rejected = false
        try {
            SttArchiveHelper.extractZipSafely(evilZip, tempFolder.newFolder("evil_out"))
        } catch (_: SecurityException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun `arbitrateEffectiveEngine follows 2-tier local and system priority`() {
        val models = listOf(
            sampleModel("sensevoice_small_int8", downloaded = true),
            sampleModel("paraformer_zh_small_int8", downloaded = false)
        )

        assertEquals(
            "sensevoice_small_int8",
            SttArchiveHelper.arbitrateEffectiveEngine("sensevoice_small_int8", models, sysSupported = true)
        )
        assertEquals(
            SttModelManager.ENGINE_SYSTEM,
            SttArchiveHelper.arbitrateEffectiveEngine(SttModelManager.ENGINE_SYSTEM, models, sysSupported = true)
        )
        assertEquals(
            "sensevoice_small_int8",
            SttArchiveHelper.arbitrateEffectiveEngine(SttModelManager.ENGINE_SYSTEM, models, sysSupported = false)
        )
        assertEquals(
            "sensevoice_small_int8",
            SttArchiveHelper.arbitrateEffectiveEngine("paraformer_zh_small_int8", models, sysSupported = true)
        )

        val noLocal = listOf(sampleModel("sensevoice_small_int8", downloaded = false))
        assertEquals(
            SttModelManager.ENGINE_SYSTEM,
            SttArchiveHelper.arbitrateEffectiveEngine("", noLocal, sysSupported = true)
        )
        assertEquals(
            SttModelManager.ENGINE_NONE,
            SttArchiveHelper.arbitrateEffectiveEngine("", noLocal, sysSupported = false)
        )
    }

    @Test
    fun `cleanSenseVoiceOutput strips tags and filters weak hallucinations`() {
        assertEquals(
            "这是一道二次函数题。",
            cleanSenseVoiceOutput("<|zh|><|NEUTRAL|><|Speech|>这是一道二次函数题。", rms = 0.05)
        )
        assertEquals(
            "",
            cleanSenseVoiceOutput("<|en|>Yeah.", rms = 0.006)
        )
        assertFalse(cleanSenseVoiceOutput("<|en|>Yeah.", rms = 0.05).isEmpty())
    }
}

