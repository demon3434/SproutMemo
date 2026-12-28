package com.sproutmemo.android.data.local

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.sproutmemo.android.appupdate.SproutAppUpdateHolder
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.MediaCacheManager
import com.sproutmemo.android.data.remote.NetworkProbeManager
import com.sproutmemo.android.data.remote.ResetScope
import com.sproutmemo.android.data.remote.SessionManager
import com.sproutmemo.android.data.remote.SessionMetadataRepository
import com.sproutmemo.android.data.sync.NoteSyncManager
import com.sproutmemo.android.data.sync.NoteSyncWorker
import com.sproutmemo.android.stt.SproutSttHolder
import com.sproutmemo.android.ui.components.NoteAttachmentRotator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ResetPipelineActions(
    val advanceGeneration: () -> Long,
    val cancelAttachmentRotations: () -> Unit,
    val cancelOutboxSyncAndAwaitIdle: suspend () -> Unit = {},
    val cancelWorkManagerSync: () -> Unit = {},
    val cancelSttDownload: () -> Unit,
    val resetSttCatalog: suspend () -> Unit,
    val resetAppUpdate: suspend () -> Unit = {},
    val clearVerifiedEndpoints: () -> Unit,
    val clearSessionPrefs: suspend () -> Unit,
    val clearServerUrls: suspend () -> Unit,
    val clearDrafts: suspend () -> Unit,
    val clearOutbox: suspend () -> Unit = {},
    val clearUserScopedMedia: suspend () -> Unit,
    val clearMediaCache: suspend () -> Unit,
    val clearImageCache: suspend () -> Unit,
    val resetSessionExpiredFlag: () -> Unit,
    val clearMetadataCache: () -> Unit = {},
    val clearDiskMetadataCache: suspend () -> Unit = {},
    val updateBaseUrl: () -> Unit = {}
)

internal suspend fun executeResetPipeline(
    scope: ResetScope,
    clearDrafts: Boolean,
    clearServerUrls: Boolean,
    actions: ResetPipelineActions
) {
    actions.advanceGeneration()
    actions.cancelAttachmentRotations()
    actions.cancelOutboxSyncAndAwaitIdle()
    actions.cancelWorkManagerSync()

    if (scope == ResetScope.FULL_SERVER_RESET) {
        actions.cancelSttDownload()
        actions.resetSttCatalog()
        actions.resetAppUpdate()
        actions.clearVerifiedEndpoints()
    }

    actions.clearSessionPrefs()
    if (clearServerUrls) {
        actions.clearServerUrls()
    }

    if (clearDrafts) {
        actions.clearDrafts()
        actions.clearOutbox()
    }

    actions.clearUserScopedMedia()
    actions.clearMediaCache()
    actions.clearImageCache()
    actions.clearMetadataCache()
    actions.clearDiskMetadataCache()
    actions.resetSessionExpiredFlag()
    actions.updateBaseUrl()
    actions.advanceGeneration()
}

/**
 * 全局串口原子化会话与服务器切换清理协调器。
 * 严格按先推进并发代际、再停飞挂起任务、后按分层清空 L3 与重建网络基址的顺序执行，
 * 全程 100% 保留 L1（`sprout_device_prefs` 与 `filesDir/stt_models/`）。
 */
object SessionResetCoordinator {
    private val resetMutex = Mutex()

    @OptIn(ExperimentalCoilApi::class)
    suspend fun reset(
        context: Context,
        scope: ResetScope,
        clearDrafts: Boolean = true,
        clearServerUrls: Boolean = false
    ) {
        val appCtx = context.applicationContext
        val tokenManager = ApiClient.getTokenManager(appCtx)
        resetMutex.withLock {
            executeResetPipeline(
                scope = scope,
                clearDrafts = clearDrafts,
                clearServerUrls = clearServerUrls,
                actions = ResetPipelineActions(
                    advanceGeneration = { SessionGenerationGate.advanceGeneration() },
                    cancelAttachmentRotations = { NoteAttachmentRotator.cancelAllAndClear() },
                    cancelOutboxSyncAndAwaitIdle = { NoteSyncManager.cancelAllAndAwaitIdle() },
                    cancelWorkManagerSync = { NoteSyncWorker.cancelAll(appCtx) },
                    cancelSttDownload = {
                        runCatching { SproutSttHolder.getModelManager(appCtx).cancelCurrentDownload() }
                    },
                    resetSttCatalog = {
                        runCatching { SproutSttHolder.getModelManager(appCtx).resetServerCatalogState() }
                    },
                    resetAppUpdate = {
                        runCatching { SproutAppUpdateHolder.getManager(appCtx).onServerReset() }
                        withContext(Dispatchers.IO) {
                            StorageDirs.clearAppUpdatesCache(appCtx)
                        }
                    },
                    clearVerifiedEndpoints = { NetworkProbeManager.clearVerifiedEndpoints() },
                    clearSessionPrefs = { tokenManager.clearSessionPrefs() },
                    clearServerUrls = { tokenManager.clearActiveServerUrls() },
                    clearDrafts = {
                        withContext(Dispatchers.IO) {
                            DraftMediaStore.clearAllDrafts(appCtx)
                        }
                    },
                    clearOutbox = { NoteSyncManager.clearAll(appCtx) },
                    clearUserScopedMedia = {
                        withContext(Dispatchers.IO) {
                            StorageDirs.clearUserScopedMedia(appCtx)
                        }
                    },
                    clearMediaCache = {
                        withContext(Dispatchers.IO) {
                            MediaCacheManager.clearCache(appCtx)
                        }
                    },
                    clearImageCache = {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                appCtx.imageLoader.memoryCache?.clear()
                                appCtx.imageLoader.diskCache?.clear()
                            }
                        }
                    },
                    resetSessionExpiredFlag = { SessionManager.resetExpiredFlag() },
                    clearMetadataCache = { SessionMetadataRepository.clear() },
                    clearDiskMetadataCache = {
                        withContext(Dispatchers.IO) {
                            SessionMetadataRepository.clear(clearDisk = true)
                            StorageDirs.clearMetadataCache(appCtx)
                        }
                    },
                    updateBaseUrl = { ApiClient.updateBaseUrl(appCtx) }
                )
            )
        }
    }
}

