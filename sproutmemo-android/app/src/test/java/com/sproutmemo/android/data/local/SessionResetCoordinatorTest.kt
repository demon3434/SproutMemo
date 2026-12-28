package com.sproutmemo.android.data.local

import com.sproutmemo.android.data.remote.ResetScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionResetCoordinatorTest {

    @Test
    fun `USER_ONLY with clearDrafts advances generation twice skips STT reset and wipes L3`() = runBlocking {
        val log = mutableListOf<String>()
        val initialGen = SessionGenerationGate.currentGeneration()

        executeResetPipeline(
            scope = ResetScope.USER_ONLY,
            clearDrafts = true,
            clearServerUrls = false,
            actions = ResetPipelineActions(
                advanceGeneration = {
                    val next = SessionGenerationGate.advanceGeneration()
                    log += "gen:$next"
                    next
                },
                cancelAttachmentRotations = { log += "rotator" },
                cancelSttDownload = { log += "sttCancel" },
                resetSttCatalog = { log += "sttCatalog" },
                resetAppUpdate = { log += "appUpdateReset" },
                clearVerifiedEndpoints = { log += "endpoints" },
                clearSessionPrefs = { log += "sessionPrefs" },
                clearServerUrls = { log += "serverUrls" },
                clearDrafts = { log += "drafts" },
                clearUserScopedMedia = { log += "userMedia" },
                clearMediaCache = { log += "exoCache" },
                clearImageCache = { log += "coilCache" },
                resetSessionExpiredFlag = { log += "expiredFlag" },
                updateBaseUrl = { log += "updateBaseUrl" }
            )
        )

        assertFalse("sttCancel" in log)
        assertFalse("sttCatalog" in log)
        assertFalse("appUpdateReset" in log)
        assertFalse("endpoints" in log)
        assertFalse("serverUrls" in log)
        assertEquals(
            listOf(
                "gen:${initialGen + 1}",
                "rotator",
                "sessionPrefs",
                "drafts",
                "userMedia",
                "exoCache",
                "coilCache",
                "expiredFlag",
                "updateBaseUrl",
                "gen:${initialGen + 2}"
            ),
            log
        )
        assertFalse(SessionGenerationGate.isCurrent(initialGen))
        assertTrue(SessionGenerationGate.isCurrent(initialGen + 2))
    }

    @Test
    fun `FULL_SERVER_RESET cancels STT resets catalog clears verified endpoints before clearing session`() = runBlocking {
        val log = mutableListOf<String>()

        executeResetPipeline(
            scope = ResetScope.FULL_SERVER_RESET,
            clearDrafts = true,
            clearServerUrls = true,
            actions = ResetPipelineActions(
                advanceGeneration = { log += "gen"; SessionGenerationGate.advanceGeneration() },
                cancelAttachmentRotations = { log += "rotator" },
                cancelSttDownload = { log += "sttCancel" },
                resetSttCatalog = { log += "sttCatalog" },
                resetAppUpdate = { log += "appUpdateReset" },
                clearVerifiedEndpoints = { log += "endpoints" },
                clearSessionPrefs = { log += "sessionPrefs" },
                clearServerUrls = { log += "serverUrls" },
                clearDrafts = { log += "drafts" },
                clearUserScopedMedia = { log += "userMedia" },
                clearMediaCache = { log += "exoCache" },
                clearImageCache = { log += "coilCache" },
                resetSessionExpiredFlag = { log += "expiredFlag" },
                updateBaseUrl = { log += "updateBaseUrl" }
            )
        )

        assertEquals(
            listOf(
                "gen",
                "rotator",
                "sttCancel",
                "sttCatalog",
                "appUpdateReset",
                "endpoints",
                "sessionPrefs",
                "serverUrls",
                "drafts",
                "userMedia",
                "exoCache",
                "coilCache",
                "expiredFlag",
                "updateBaseUrl",
                "gen"
            ),
            log
        )
    }

    @Test
    fun `clearDrafts false preserves drafts while wiping rest of L3`() = runBlocking {
        val log = mutableListOf<String>()
        val capturedGen = SessionGenerationGate.currentGeneration()

        executeResetPipeline(
            scope = ResetScope.USER_ONLY,
            clearDrafts = false,
            clearServerUrls = false,
            actions = ResetPipelineActions(
                advanceGeneration = { SessionGenerationGate.advanceGeneration() },
                cancelAttachmentRotations = { log += "rotator" },
                cancelSttDownload = { log += "sttCancel" },
                resetSttCatalog = { log += "sttCatalog" },
                resetAppUpdate = { log += "appUpdateReset" },
                clearVerifiedEndpoints = { log += "endpoints" },
                clearSessionPrefs = { log += "sessionPrefs" },
                clearServerUrls = { log += "serverUrls" },
                clearDrafts = { log += "drafts" },
                clearUserScopedMedia = { log += "userMedia" },
                clearMediaCache = { log += "exoCache" },
                clearImageCache = { log += "coilCache" },
                resetSessionExpiredFlag = { log += "expiredFlag" }
            )
        )

        assertFalse("drafts" in log)
        assertTrue("sessionPrefs" in log)
        assertTrue("userMedia" in log)
        assertFalse(SessionGenerationGate.isCurrent(capturedGen))
    }

    @Test
    fun `reset stops Outbox sync and WorkManager before wiping session Outbox and disk metadata cache`() = runBlocking {
        val log = mutableListOf<String>()

        executeResetPipeline(
            scope = ResetScope.USER_ONLY,
            clearDrafts = true,
            clearServerUrls = false,
            actions = ResetPipelineActions(
                advanceGeneration = { log += "gen"; SessionGenerationGate.advanceGeneration() },
                cancelAttachmentRotations = { log += "rotator" },
                cancelOutboxSyncAndAwaitIdle = { log += "outboxCancel" },
                cancelWorkManagerSync = { log += "wmCancel" },
                cancelSttDownload = { log += "sttCancel" },
                resetSttCatalog = { log += "sttCatalog" },
                resetAppUpdate = { log += "appUpdateReset" },
                clearVerifiedEndpoints = { log += "endpoints" },
                clearSessionPrefs = { log += "sessionPrefs" },
                clearServerUrls = { log += "serverUrls" },
                clearDrafts = { log += "drafts" },
                clearOutbox = { log += "outboxClear" },
                clearUserScopedMedia = { log += "userMedia" },
                clearMediaCache = { log += "exoCache" },
                clearImageCache = { log += "coilCache" },
                clearMetadataCache = { log += "memMeta" },
                clearDiskMetadataCache = { log += "diskMeta" },
                resetSessionExpiredFlag = { log += "expiredFlag" },
                updateBaseUrl = { log += "updateBaseUrl" }
            )
        )

        assertEquals(
            listOf(
                "gen",
                "rotator",
                "outboxCancel",
                "wmCancel",
                "sessionPrefs",
                "drafts",
                "outboxClear",
                "userMedia",
                "exoCache",
                "coilCache",
                "memMeta",
                "diskMeta",
                "expiredFlag",
                "updateBaseUrl",
                "gen"
            ),
            log
        )
    }
}

