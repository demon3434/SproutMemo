package com.sproutmemo.android.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageIsolationGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun deviceStoreAllowList_rejectsNonAllowedKeys() {
        val devFile = File(tempFolder.newFolder("ds1"), "device.preferences_pb")
        val sesFile = File(tempFolder.newFolder("ss1"), "session.preferences_pb")
        val tm = TokenManager(
            deviceStore = PreferenceDataStoreFactory.create { devFile },
            sessionStore = PreferenceDataStoreFactory.create { sesFile }
        )

        var threw = false
        try {
            runBlocking {
                tm.writeDeviceStringChecked("access_token", "bad-secret")
            }
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException when writing access_token to L1", threw)

        runBlocking {
            tm.writeDeviceStringChecked("intranet_url", "http://192.168.7.186:8070")
            assertEquals("http://192.168.7.186:8070", tm.devicePrefKeys().let {
                assertTrue("intranet_url" in it)
                "http://192.168.7.186:8070"
            })
        }
    }

    @Test
    fun legacyMigration_isLosslessAndIdempotent() = runBlocking {
        val dir = tempFolder.newFolder("mig")
        val legacyStore = PreferenceDataStoreFactory.create { File(dir, "legacy.preferences_pb") }
        val deviceStore = PreferenceDataStoreFactory.create { File(dir, "device.preferences_pb") }
        val sessionStore = PreferenceDataStoreFactory.create { File(dir, "session.preferences_pb") }

        legacyStore.edit { p ->
            p[stringPreferencesKey("intranet_url")] = "http://192.168.7.186:8070"
            p[stringPreferencesKey("extranet_url")] = "https://memo.example.com"
            p[stringPreferencesKey("active_server_url")] = "http://192.168.7.186:8070"
            p[booleanPreferencesKey("stt_enabled")] = false
            p[stringPreferencesKey("selected_stt_engine")] = "paraformer_zh_small_int8"
            p[stringPreferencesKey("access_token")] = "acc-1"
            p[stringPreferencesKey("refresh_token")] = "ref-1"
            p[stringPreferencesKey("user_id")] = "u-1"
            p[stringPreferencesKey("user_role")] = "STUDENT"
            p[stringPreferencesKey("user_name")] = "xiaoming"
            p[intPreferencesKey("theme_id")] = 22
            p[stringPreferencesKey("video_quality")] = "1080p"
        }

        val tm = TokenManager(deviceStore = deviceStore, sessionStore = sessionStore, legacyStore = legacyStore)
        tm.ensureInitialized()

        assertEquals("http://192.168.7.186:8070", tm.getIntranetUrlSync())
        assertEquals("https://memo.example.com", tm.getExtranetUrlSync())
        assertEquals("http://192.168.7.186:8070", tm.getActiveServerUrlSync())
        assertFalse(tm.isSttEnabledSync())
        assertEquals("paraformer_zh_small_int8", tm.getSelectedSttEngineSync())
        assertEquals("acc-1", tm.getAccessTokenSync())
        assertEquals("ref-1", tm.getRefreshTokenSync())
        assertEquals("u-1", tm.getUserIdSync())
        assertEquals("xiaoming", tm.getCachedAnchorUsernameSync())
        assertEquals(22, tm.getThemeIdSync())
        assertEquals("1080p", tm.getVideoQualitySync())

        // Update values after migration and simulate second boot — must NOT be overwritten
        tm.saveServerUrls("http://10.0.0.5:8080", "https://new.example.com", "http://10.0.0.5:8080")
        tm.saveThemeId(19)
        val tm2 = TokenManager(deviceStore = deviceStore, sessionStore = sessionStore, legacyStore = legacyStore)
        tm2.ensureInitialized()
        assertEquals("http://10.0.0.5:8080", tm2.getIntranetUrlSync())
        assertEquals(19, tm2.getThemeIdSync())
    }

    @Test
    fun clearSessionPrefs_wipesL3CompletelyWhilePreservingL1() = runBlocking {
        val dir = tempFolder.newFolder("wipe")
        val tm = TokenManager(
            deviceStore = PreferenceDataStoreFactory.create { File(dir, "device.preferences_pb") },
            sessionStore = PreferenceDataStoreFactory.create { File(dir, "session.preferences_pb") }
        )
        tm.saveServerUrls("http://192.168.7.186:8070", "https://wan.example.com", "http://192.168.7.186:8070")
        tm.saveSttEnabled(true)
        tm.saveSelectedSttEngine("sensevoice_small_int8")
        assertTrue(tm.isWifiOnlyVideoUploadSync())
        tm.saveWifiOnlyVideoUpload(false)
        assertFalse(tm.isWifiOnlyVideoUploadSync())
        tm.saveTokens("acc", "ref")
        tm.saveUserInfo("uid-1", "STUDENT", "alice", "Alice", null, themeId = 20, videoQuality = "480p")
        tm.updateSessionAnchor("srv-186", "uid-1", "alice")

        tm.clearTokensOnly()
        assertNull(tm.getAccessTokenSync())
        assertNull(tm.getRefreshTokenSync())
        assertTrue(tm.hasCachedSessionAnchor())
        assertEquals("alice", tm.getCachedAnchorUsernameSync())
        assertEquals("srv-186", tm.getCachedAnchorServerIdSync())

        tm.clearSessionPrefs()
        assertTrue(tm.sessionPrefKeys().isEmpty())
        assertFalse(tm.hasCachedSessionAnchor())
        assertEquals(TokenManager.DEFAULT_THEME_ID, tm.getThemeIdSync())
        assertEquals(TokenManager.DEFAULT_VIDEO_QUALITY, tm.getVideoQualitySync())
        // L1 preserved
        assertEquals("http://192.168.7.186:8070", tm.getIntranetUrlSync())
        assertEquals("sensevoice_small_int8", tm.getSelectedSttEngineSync())
        assertFalse(tm.isWifiOnlyVideoUploadSync())
        assertTrue("wifi_only_video_upload" in tm.devicePrefKeys())
    }

    @Test
    fun diskCleanup_preservesL1SttModelsWhileClearingL3DraftsOutboxCacheAndMedia() {
        val filesDir = tempFolder.newFolder("files")
        val cacheDir = tempFolder.newFolder("cache")

        val sttModelDir = File(StorageDirs.sttModelsDir(filesDir), "sensevoice_small_int8").apply { mkdirs() }
        val modelWeight = File(sttModelDir, "model.int8.onnx").apply { writeText("weights") }
        val tokensTxt = File(sttModelDir, "tokens.txt").apply { writeText("tokens") }

        val draftsDir = StorageDirs.noteDraftsDir(filesDir)
        val draftFile = File(File(draftsDir, "create_srv1_u1"), "draft.json").apply {
            parentFile?.mkdirs()
            writeText("""{"hasUserContent":true}""")
        }
        val outboxFile = File(StorageDirs.noteOutboxDir(filesDir), "queue.json").apply {
            parentFile?.mkdirs()
            writeText("""{"tasks":[]}""")
        }
        val metaCacheFile = File(StorageDirs.metadataCacheDir(filesDir), "srv1_u1.json").apply {
            parentFile?.mkdirs()
            writeText("""{"savedAtEpochMs":1}""")
        }

        val scopedMedia = File(StorageDirs.userMediaCacheDir(cacheDir), "VID_123.mp4").apply { writeText("vid") }
        val legacyRec = File(cacheDir, "REC_20261208.m4a").apply { writeText("audio") }
        val appUpdateApk = File(StorageDirs.appUpdatesCacheDir(cacheDir), "sproutmemo-v1.1-2.apk").apply { writeText("apk") }
        val exoDir = File(cacheDir, "sprout_media_cache").apply { mkdirs() }
        val exoMarker = File(exoDir, "marker.v2").apply { writeText("exo") }

        DraftMediaStore.clearAllDraftsInDir(draftsDir)
        StorageDirs.clearNoteOutbox(filesDir)
        StorageDirs.clearMetadataCache(filesDir)
        StorageDirs.clearUserScopedMedia(cacheDir)

        assertFalse(draftFile.exists())
        assertFalse(outboxFile.exists())
        assertFalse(metaCacheFile.exists())
        assertFalse(scopedMedia.exists())
        assertFalse(legacyRec.exists())
        // L2 app update cache survives USER_ONLY L3 media cleanup
        assertTrue(appUpdateApk.exists())
        assertTrue(exoMarker.exists())
        assertTrue(modelWeight.exists())
        assertTrue(tokensTxt.exists())

        // FULL_SERVER_RESET explicitly wipes L2 app update cache without touching L1 STT models
        StorageDirs.clearAppUpdatesCache(cacheDir)
        assertFalse(appUpdateApk.exists())
        assertTrue(modelWeight.exists())
        assertTrue(tokensTxt.exists())
    }
}

