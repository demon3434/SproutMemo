package com.sproutmemo.android.stt

import android.content.Context
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.data.local.TokenManager
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.AuthInterceptor
import com.sproutmemo.android.data.remote.DiagnosticLogger
import com.sproutmemo.android.data.remote.NetworkProbe
import com.sproutmemo.android.data.remote.TokenAuthenticator
import com.sproutmemo.android.data.remote.model.SttHostedModelDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manages on-device STT model catalog sync, background streaming downloads, and 2-tier engine arbitration.
 */
class SttModelManager(
    context: Context,
    private val tokenManager: TokenManager,
    private val systemSttEngine: SystemSttEngine,
    private val localSherpaEngine: LocalSherpaEngine
) {
    companion object {
        private const val TAG = "SttModelManager"
        const val ENGINE_SYSTEM = "system"
        const val ENGINE_NONE = "none"
        const val MODEL_SENSEVOICE_INT8 = "sensevoice_small_int8"
        const val MODEL_PARAFORMER_SMALL_INT8 = "paraformer_zh_small_int8"
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadMutex = Mutex()

    @Volatile
    private var activeDownloadCall: Call? = null
    @Volatile
    private var activeDownloadJob: Job? = null
    @Volatile
    private var isDownloadCancelRequested: Boolean = false
    @Volatile
    private var routeSwitchRestartRequested: Boolean = false

    private val downloadHttpClient: OkHttpClient by lazy {
        val baseUrl = NetworkProbe.formatBaseUrl(tokenManager.getActiveServerUrlSync())
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tokenManager))
            .authenticator(TokenAuthenticator(tokenManager, baseUrl))
            .build()
    }

    private val _uiState = MutableStateFlow(SttUiState())
    val uiState: StateFlow<SttUiState> = _uiState.asStateFlow()

    private val _downloadEvents = MutableSharedFlow<SttDownloadUiEvent>(extraBufferCapacity = 4)
    val downloadEvents: SharedFlow<SttDownloadUiEvent> = _downloadEvents.asSharedFlow()

    init {
        scope.launch {
            cleanupResidualsIfIdle()
            reloadLocalState()
        }
    }

    fun getModelsRootDir(): File = StorageDirs.sttModelsDir(appContext)

    suspend fun resetServerCatalogState() = withContext(Dispatchers.IO) {
        _uiState.update {
            it.copy(
                hasSyncedServerStatus = false,
                isRefreshingStatus = false,
                models = mergeModels(SttArchiveHelper.FALLBACK_MODELS)
            )
        }
        reloadLocalState()
    }

    fun getValidLocalModelDir(modelId: String): File? {
        val dir = File(getModelsRootDir(), modelId)
        return if (SttArchiveHelper.isValidModelDir(dir)) dir else null
    }

    fun isCurrentIntranet(): Boolean = NetworkProbe.isPrivateNetwork(tokenManager.getActiveServerUrlSync())

    suspend fun cleanupResidualsIfIdle(): Long = withContext(Dispatchers.IO) {
        if (downloadMutex.isLocked || _uiState.value.downloadingModelId != null) {
            return@withContext 0L
        }
        SttModelDownloadHelper.cleanupOrphanResiduals(
            modelsRootDir = getModelsRootDir(),
            isValidModelDir = SttArchiveHelper::isValidModelDir
        )
    }

    private fun mergeModels(dtos: List<SttHostedModelDto>): List<SttModelItemUi> =
        SttArchiveHelper.mergeCatalogWithLocal(
            dtos = dtos,
            modelsRootDir = getModelsRootDir(),
            computeSize = SttModelDownloadHelper::computePathSize
        )

    suspend fun reloadLocalState() = withContext(Dispatchers.IO) {
        cleanupResidualsIfIdle()
        val sysSupported = systemSttEngine.isAvailable()
        val enabled = tokenManager.isSttEnabledSync()
        val selected = tokenManager.getSelectedSttEngineSync()
        val currentDtos = if (_uiState.value.models.isEmpty()) {
            SttArchiveHelper.FALLBACK_MODELS
        } else {
            _uiState.value.models.map {
                SttHostedModelDto(
                    id = it.id,
                    name = it.name,
                    engine_type = it.engineType,
                    badge = it.badge,
                    description = it.description,
                    approx_size_mb = it.approxSizeMb,
                    size_bytes = it.serverSizeBytes,
                    sha256 = it.sha256,
                    recommended = it.recommended,
                    available_on_server = it.availableOnServer,
                    status = it.serverStatus,
                    download_progress = it.serverDownloadProgress,
                    error_message = it.serverErrorMessage,
                    download_path = it.downloadPath
                )
            }
        }
        val mergedModels = mergeModels(currentDtos)
        val totalDisk = SttModelDownloadHelper.computePathSize(getModelsRootDir())
        val effective = SttArchiveHelper.arbitrateEffectiveEngine(
            selected = selected,
            models = mergedModels,
            sysSupported = sysSupported
        )
        _uiState.update {
            it.copy(
                isFeatureEnabled = enabled,
                selectedEngineId = selected,
                effectiveEngineId = effective,
                isSystemSttSupported = sysSupported,
                models = mergedModels,
                totalLocalDiskBytes = totalDisk
            )
        }
    }

    suspend fun refreshServerStatus() = withContext(Dispatchers.IO) {
        _uiState.update { it.copy(isRefreshingStatus = true) }
        val sysSupported = systemSttEngine.isAvailable()
        try {
            val resp = ApiClient.getService(appContext).getSttStatus()
            val body = resp.body()
            if (!resp.isSuccessful || body == null || body.code != 200 || body.data == null) {
                throw RuntimeException(body?.msg ?: "HTTP ${resp.code()}")
            }
            val catalogDtos = body.data.models.ifEmpty { SttArchiveHelper.FALLBACK_MODELS }
            val merged = mergeModels(catalogDtos)
            val totalDisk = SttModelDownloadHelper.computePathSize(getModelsRootDir())
            val selected = tokenManager.getSelectedSttEngineSync()
            val effective = SttArchiveHelper.arbitrateEffectiveEngine(
                selected = selected,
                models = merged,
                sysSupported = sysSupported
            )

            _uiState.update {
                it.copy(
                    isFeatureEnabled = tokenManager.isSttEnabledSync(),
                    selectedEngineId = selected,
                    effectiveEngineId = effective,
                    hasSyncedServerStatus = true,
                    isRefreshingStatus = false,
                    isSystemSttSupported = sysSupported,
                    models = merged,
                    totalLocalDiskBytes = totalDisk
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DiagnosticLogger.log(TAG, "W", "拉取服务端 STT 模型目录失败（可能处于离线状态）: ${e.message}")
            val merged = mergeModels(SttArchiveHelper.FALLBACK_MODELS)
            val totalDisk = SttModelDownloadHelper.computePathSize(getModelsRootDir())
            val selected = tokenManager.getSelectedSttEngineSync()
            val effective = SttArchiveHelper.arbitrateEffectiveEngine(
                selected = selected,
                models = merged,
                sysSupported = sysSupported
            )
            _uiState.update {
                it.copy(
                    isFeatureEnabled = tokenManager.isSttEnabledSync(),
                    selectedEngineId = selected,
                    effectiveEngineId = effective,
                    isRefreshingStatus = false,
                    isSystemSttSupported = sysSupported,
                    models = merged,
                    totalLocalDiskBytes = totalDisk
                )
            }
        }
    }

    suspend fun setFeatureEnabled(enabled: Boolean) {
        tokenManager.saveSttEnabled(enabled)
        if (!enabled) {
            localSherpaEngine.release()
            systemSttEngine.cancel()
        }
        reloadLocalState()
    }

    suspend fun selectEngine(engineId: String) {
        val prev = tokenManager.getSelectedSttEngineSync()
        tokenManager.saveSelectedSttEngine(engineId)
        if (prev != engineId) {
            localSherpaEngine.release()
        }
        reloadLocalState()
    }

    suspend fun triggerServerModelSync(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val resp = ApiClient.getService(appContext).syncSttModels()
            val body = resp.body()
            if (!resp.isSuccessful || body == null || body.code != 200 || body.data == null) {
                throw RuntimeException(body?.msg ?: "触发失败 (HTTP ${resp.code()})")
            }
            refreshServerStatus()
            Result.success(body.data.message.ifBlank { "已通知服务器后台拉取模型" })
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    fun startModelDownload(model: SttModelItemUi, isUpdate: Boolean = false) {
        if (!downloadMutex.tryLock()) {
            _downloadEvents.tryEmit(SttDownloadUiEvent.Failed(model.name, "已有模型正在下载中，请稍候"))
            return
        }

        isDownloadCancelRequested = false
        routeSwitchRestartRequested = false
        activeDownloadJob = scope.launch {
            val initialUrl = tokenManager.getActiveServerUrlSync().trim().removeSuffix("/")
            val startedOnExtranet = !NetworkProbe.isPrivateNetwork(initialUrl)
            var autoRestartedOnIntranet = false
            DiagnosticLogger.log(TAG, "I", "开始下载模型 id=${model.id} intranet=${!startedOnExtranet} isUpdate=$isUpdate")

            val routeWatcherJob = if (startedOnExtranet) {
                launch {
                    tokenManager.activeServerUrlFlow.collect { latestUrl ->
                        val normLatest = latestUrl.trim().removeSuffix("/")
                        if (normLatest != initialUrl &&
                            NetworkProbe.isPrivateNetwork(normLatest) &&
                            !autoRestartedOnIntranet &&
                            !isDownloadCancelRequested &&
                            !routeSwitchRestartRequested
                        ) {
                            routeSwitchRestartRequested = true
                            _uiState.update {
                                it.copy(
                                    downloadProgress = 0.02f,
                                    downloadStageText = "检测到已切回内网，正在切换内网高速重连..."
                                )
                            }
                            activeDownloadCall?.cancel()
                        }
                    }
                }
            } else null

            try {
                _uiState.update {
                    it.copy(
                        downloadingModelId = model.id,
                        downloadProgress = 0.01f,
                        downloadStageText = "正在连接服务器请求模型..."
                    )
                }

                while (true) {
                    routeSwitchRestartRequested = false
                    try {
                        SttModelDownloadHelper.executeStreamDownload(
                            httpClient = downloadHttpClient,
                            model = model,
                            rootDir = getModelsRootDir(),
                            isCancelledFlag = { isDownloadCancelRequested },
                            isRouteSwitchRestartFlag = { routeSwitchRestartRequested },
                            onBindCall = { call -> activeDownloadCall = call },
                            onProgress = { progress, stageText ->
                                _uiState.update {
                                    it.copy(downloadProgress = progress, downloadStageText = stageText)
                                }
                            },
                            onBeforeReplaceFinalDir = {
                                localSherpaEngine.releaseIfLoaded(model.id)
                            }
                        )
                        break
                    } catch (switchAbort: RouteSwitchedDownloadAbortException) {
                        if (autoRestartedOnIntranet || isDownloadCancelRequested) {
                            throw CancellationException("模型下载因切网取消", switchAbort)
                        }
                        autoRestartedOnIntranet = true
                        routeSwitchRestartRequested = false
                        _uiState.update {
                            it.copy(
                                downloadProgress = 0.02f,
                                downloadStageText = "已切入高速内网，正在重新开始下载..."
                            )
                        }
                    } catch (e: Throwable) {
                        val canSwitchFallback = startedOnExtranet &&
                            !autoRestartedOnIntranet &&
                            !isDownloadCancelRequested &&
                            isCurrentIntranet()
                        if (canSwitchFallback && e !is CancellationException) {
                            autoRestartedOnIntranet = true
                            routeSwitchRestartRequested = false
                            _uiState.update {
                                it.copy(
                                    downloadProgress = 0.02f,
                                    downloadStageText = "检测到已切入内网，正在使用内网重试下载..."
                                )
                            }
                        } else {
                            throw e
                        }
                    }
                }

                tokenManager.saveSelectedSttEngine(model.id)
                _uiState.update {
                    it.copy(downloadingModelId = null, downloadProgress = 0f, downloadStageText = "")
                }
                routeWatcherJob?.cancel()
                downloadMutex.unlock()
                reloadLocalState()
                _downloadEvents.tryEmit(SttDownloadUiEvent.Completed(model.name, isUpdate))
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(downloadingModelId = null, downloadProgress = 0f, downloadStageText = "")
                }
                routeWatcherJob?.cancel()
                downloadMutex.unlock()
                reloadLocalState()
                _downloadEvents.tryEmit(SttDownloadUiEvent.Cancelled(model.name))
            } catch (e: Throwable) {
                DiagnosticLogger.log(TAG, "E", "下载离线模型 ${model.id} 失败: ${e.message}", e)
                _uiState.update {
                    it.copy(downloadingModelId = null, downloadProgress = 0f, downloadStageText = "")
                }
                routeWatcherJob?.cancel()
                downloadMutex.unlock()
                reloadLocalState()
                _downloadEvents.tryEmit(SttDownloadUiEvent.Failed(model.name, e.message ?: "网络异常"))
            } finally {
                routeWatcherJob?.cancel()
                activeDownloadCall = null
                activeDownloadJob = null
                if (downloadMutex.isLocked) {
                    runCatching { downloadMutex.unlock() }
                }
            }
        }
    }

    fun cancelCurrentDownload() {
        if (_uiState.value.downloadingModelId == null) return
        isDownloadCancelRequested = true
        _uiState.update { it.copy(downloadStageText = "正在中断连接并清理临时文件...") }
        activeDownloadCall?.cancel()
        activeDownloadJob?.cancel(CancellationException("用户手动取消模型下载"))
    }

    suspend fun deleteLocalModel(modelId: String) = withContext(Dispatchers.IO) {
        localSherpaEngine.releaseIfLoaded(modelId)
        val dir = File(getModelsRootDir(), modelId)
        if (dir.exists()) dir.deleteRecursively()
        val state = _uiState.value
        if (tokenManager.getSelectedSttEngineSync() == modelId) {
            val nextLocal = state.models.firstOrNull { it.id != modelId && getValidLocalModelDir(it.id) != null }?.id
            val nextEngine = when {
                nextLocal != null -> nextLocal
                state.isSystemSttSupported -> ENGINE_SYSTEM
                else -> ""
            }
            tokenManager.saveSelectedSttEngine(nextEngine)
        }
        reloadLocalState()
        DiagnosticLogger.log(TAG, "I", "已清理本地离线模型缓存: $modelId")
    }

    fun getCurrentEngineDisplayName(): String {
        val st = _uiState.value
        if (!st.isFeatureEnabled) return "已停用"
        return when (val eff = st.effectiveEngineId) {
            ENGINE_SYSTEM -> "系统自带语音"
            ENGINE_NONE -> "待下载离线模型"
            else -> st.models.firstOrNull { it.id == eff }?.name ?: eff
        }
    }
}

