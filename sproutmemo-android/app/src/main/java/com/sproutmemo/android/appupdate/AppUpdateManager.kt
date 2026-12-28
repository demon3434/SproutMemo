package com.sproutmemo.android.appupdate

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.data.local.TokenManager
import com.sproutmemo.android.data.remote.AuthInterceptor
import com.sproutmemo.android.data.remote.ConnectionStatus
import com.sproutmemo.android.data.remote.DiagnosticLogger
import com.sproutmemo.android.data.remote.NetworkProbe
import com.sproutmemo.android.data.remote.NetworkProbeManager
import com.sproutmemo.android.data.remote.model.ApiResponse
import com.sproutmemo.android.data.remote.model.AppUpdateLatestDto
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
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SproutMemo Android 客户端自更新单例管理器（无 Hilt）。
 *
 * - 独立 OkHttpClient 仅挂载 AuthInterceptor，严禁挂载 TokenAuthenticator，防止免登录接口误触登出弹窗；
 * - 内存态维护 dismissedVersionCodeInSession 与勿扰抑制集合 suppressionReasons（不落盘）；
 * - 支持 HTTP Range 206 断点续传、外网切回内网零重下无缝续传、锁屏断流自动恢复与 L2 缓存回收。
 */
class AppUpdateManager(
    private val context: Context,
    private val tokenManager: TokenManager
) {
    companion object {
        private const val TAG = "AppUpdateManager"
        private const val LATEST_PATH = "/api/v1/app-update/latest"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val hasAttemptedStartupCheck = AtomicBoolean(false)

    // 严格仅存内存，严禁写入 DataStore
    @Volatile private var dismissedVersionCodeInSession: Long? = null
    @Volatile private var activeCall: Call? = null
    @Volatile private var downloadJob: Job? = null
    @Volatile private var isCancelRequested: Boolean = false
    @Volatile private var routeSwitchResumeRequested: Boolean = false
    @Volatile private var isAppInForeground: Boolean = true

    private val _suppressionReasons = MutableStateFlow<Set<String>>(emptySet())
    private val _isSafeOverlayVisible = MutableStateFlow(true)
    val isSafeOverlayVisible: StateFlow<Boolean> = _isSafeOverlayVisible.asStateFlow()

    // 专用免认证刷新客户端：保留内外网重定向与故障转移，严禁挂载 TokenAuthenticator
    private val updateHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tokenManager))
            .build()
    }

    private val installedVersion: Pair<Long, String> by lazy { readInstalledVersion() }

    private val _uiState = MutableStateFlow(
        AppUpdateUiState(
            currentVersionCode = installedVersion.first,
            currentVersionName = installedVersion.second
        )
    )
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppUpdateUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AppUpdateUiEvent> = _events.asSharedFlow()

    init {
        scope.launch {
            val freed = AppUpdateDownloadHelper.cleanupStaleApks(
                dir = StorageDirs.appUpdatesCacheDir(context),
                currentVersionCode = installedVersion.first
            )
            if (freed > 0L) {
                DiagnosticLogger.log(TAG, "I", "冷启动清理旧版/残留安装包 ${freed / 1024} KB")
            }
        }
        scope.launch {
            NetworkProbeManager.routeReadyEvents.collect { status ->
                if (status != ConnectionStatus.OFFLINE) {
                    checkOnStartupIfNeeded()
                    resumePausedDownloadIfNeeded()
                }
            }
        }
        if (NetworkProbeManager.status.value != ConnectionStatus.OFFLINE) {
            checkOnStartupIfNeeded()
        }
    }

    private fun readInstalledVersion(): Pair<Long, String> = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = PackageInfoCompat.getLongVersionCode(info)
        val name = info.versionName.orEmpty().ifBlank { code.toString() }
        code to name
    }.getOrDefault(0L to "0.0.0")

    private fun mapDtoToRelease(dto: AppUpdateLatestDto): RemoteAppRelease? {
        if (!dto.has_release) return null
        val code = dto.version_code ?: return null
        val name = dto.version_name?.takeIf { it.isNotBlank() } ?: return null
        val dlUrl = dto.download_url?.takeIf { it.isNotBlank() } ?: "/api/v1/app-update/download"
        return RemoteAppRelease(
            versionCode = code, versionName = name, packageName = dto.package_name.orEmpty(),
            abiList = dto.abi_list,
            fileName = dto.file_name?.takeIf { it.isNotBlank() } ?: "SproutMemo-v$name.apk",
            fileSize = dto.file_size, sha256 = dto.sha256.orEmpty(),
            releaseNotes = dto.release_notes, uploadedAt = dto.uploaded_at, downloadUrl = dlUrl
        )
    }

    fun setOverlaySuppressed(reason: String, suppressed: Boolean) {
        _suppressionReasons.update { current ->
            if (suppressed) current + reason else current - reason
        }
        val safe = _suppressionReasons.value.isEmpty()
        _isSafeOverlayVisible.value = safe
        if (safe) resumePausedDownloadIfNeeded()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) resumePausedDownloadIfNeeded()
    }

    fun resumePausedDownloadIfNeeded() {
        if (!isAppInForeground || !_isSafeOverlayVisible.value) return
        if (downloadJob?.isActive == true) return
        if (_uiState.value.downloadState is AppUpdateDownloadState.PausedForResume) {
            DiagnosticLogger.log(TAG, "I", "回到前台安全页，自动从断点继续下载更新包")
            startDownload(isAutoResume = true)
        }
    }

    fun checkOnStartupIfNeeded() {
        if (tokenManager.getActiveServerUrlSync().isBlank()) return
        if (!hasAttemptedStartupCheck.compareAndSet(false, true)) return
        scope.launch { performCheck(isManual = false) }
    }

    fun checkManually() {
        val st = _uiState.value
        when (st.downloadState) {
            is AppUpdateDownloadState.Downloading,
            is AppUpdateDownloadState.Verifying,
            is AppUpdateDownloadState.ReadyToInstall -> {
                reopenDialog()
                return
            }
            is AppUpdateDownloadState.PausedForResume -> {
                reopenDialog()
                resumePausedDownloadIfNeeded()
                return
            }
            else -> Unit
        }
        if (tokenManager.getActiveServerUrlSync().isBlank()) {
            _events.tryEmit(AppUpdateUiEvent.ShowToast("请先配置服务器地址后再检查更新", isError = true))
            return
        }
        if (st.isChecking) return
        scope.launch { performCheck(isManual = true) }
    }

    private fun fetchLatestReleaseDto(): AppUpdateLatestDto {
        val req = Request.Builder()
            .url("http://localhost$LATEST_PATH")
            .get()
            .header("Cache-Control", "no-store")
            .build()
        updateHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("服务器响应异常 (HTTP ${resp.code})")
            }
            val raw = resp.body?.string().orEmpty()
            val type = object : TypeToken<ApiResponse<AppUpdateLatestDto>>() {}.type
            val envelope = gson.fromJson<ApiResponse<AppUpdateLatestDto>>(raw, type)
                ?: throw IllegalStateException("解析版本信息失败")
            if (envelope.code != 200 || envelope.data == null) {
                throw IllegalStateException(envelope.msg ?: "获取版本信息失败")
            }
            return envelope.data
        }
    }

    private suspend fun performCheck(isManual: Boolean) {
        _uiState.update { it.copy(isChecking = true) }
        try {
            val release = mapDtoToRelease(fetchLatestReleaseDto())
            if (release == null) {
                _uiState.update { it.copy(isChecking = false, latestRelease = null, hasUpdate = false) }
                if (isManual) _events.tryEmit(AppUpdateUiEvent.ShowToast("服务端暂未发布新版安装包"))
                return
            }
            val hasUpdate = AppUpdateDownloadHelper.isRemoteNewer(installedVersion.first, release.versionCode)
            val cachedApk = if (hasUpdate) {
                AppUpdateDownloadHelper.findVerifiedCachedApk(StorageDirs.appUpdatesCacheDir(context), release)
            } else null
            val shouldPopup = hasUpdate && (isManual || dismissedVersionCodeInSession != release.versionCode)
            if (isManual && hasUpdate) dismissedVersionCodeInSession = null

            _uiState.update { state ->
                val keepCurrent = state.latestRelease?.versionCode == release.versionCode &&
                    (state.downloadState is AppUpdateDownloadState.Downloading ||
                        state.downloadState is AppUpdateDownloadState.Verifying ||
                        state.downloadState is AppUpdateDownloadState.PausedForResume)
                val nextDownloadState = when {
                    keepCurrent -> state.downloadState
                    cachedApk != null -> AppUpdateDownloadState.ReadyToInstall(cachedApk)
                    else -> AppUpdateDownloadState.Idle
                }
                state.copy(
                    isChecking = false, latestRelease = release, hasUpdate = hasUpdate,
                    downloadState = nextDownloadState,
                    showDialog = if (shouldPopup) true else state.showDialog,
                    isMinimizedToBackground = if (shouldPopup) false else state.isMinimizedToBackground,
                    pendingInstallPrompt = if (shouldPopup && cachedApk != null) true else state.pendingInstallPrompt
                )
            }
            if (isManual && !hasUpdate) {
                _events.tryEmit(AppUpdateUiEvent.ShowToast("当前已是最新版本 (v${installedVersion.second})"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DiagnosticLogger.log(TAG, "W", "检查应用更新失败: ${e.message}")
            _uiState.update { it.copy(isChecking = false) }
            if (isManual) {
                _events.tryEmit(AppUpdateUiEvent.ShowToast("检查更新失败：${e.message ?: "网络异常"}", isError = true))
            } else {
                hasAttemptedStartupCheck.set(false)
            }
        }
    }

    fun startDownload(isAutoResume: Boolean = false) {
        val release = _uiState.value.latestRelease ?: return
        if (_uiState.value.downloadState is AppUpdateDownloadState.Downloading ||
            _uiState.value.downloadState is AppUpdateDownloadState.Verifying
        ) return
        val currentReady = _uiState.value.downloadState
        if (currentReady is AppUpdateDownloadState.ReadyToInstall && currentReady.apkFile.isFile) {
            _uiState.update { it.copy(pendingInstallPrompt = false) }
            _events.tryEmit(AppUpdateUiEvent.TriggerInstall(currentReady.apkFile))
            return
        }

        isCancelRequested = false
        routeSwitchResumeRequested = false
        val cacheDir = StorageDirs.appUpdatesCacheDir(context)
        val tempFile = AppUpdateDownloadHelper.buildTempApkFile(cacheDir, release)
        val existingBytes = if (tempFile.isFile) tempFile.length() else 0L
        val initProgress = if (release.fileSize > 0L && existingBytes > 0L) {
            (existingBytes.toFloat() / release.fileSize.toFloat()).coerceIn(0.01f, 0.99f)
        } else 0.01f
        val keepMinimized = isAutoResume && _uiState.value.isMinimizedToBackground

        _uiState.update {
            it.copy(
                downloadState = AppUpdateDownloadState.Downloading(
                    progress = initProgress, downloadedBytes = existingBytes,
                    totalBytes = release.fileSize, speedBytesPerSec = 0L
                ),
                showDialog = !keepMinimized, isMinimizedToBackground = keepMinimized,
                pendingInstallPrompt = false
            )
        }
        if (isAppInForeground) AppUpdateDownloadService.startSafely(context)

        downloadJob = scope.launch {
            val initialUrl = tokenManager.getActiveServerUrlSync().trim().removeSuffix("/")
            val startedOnExtranet = !NetworkProbe.isPrivateNetwork(initialUrl)
            var autoSwitchedToIntranet = false
            var stageNote = ""

            val routeWatcherJob = if (startedOnExtranet) {
                launch {
                    tokenManager.activeServerUrlFlow.collect { latestUrl ->
                        val normLatest = latestUrl.trim().removeSuffix("/")
                        if (normLatest != initialUrl &&
                            NetworkProbe.isPrivateNetwork(normLatest) &&
                            !autoSwitchedToIntranet &&
                            !isCancelRequested &&
                            !routeSwitchResumeRequested
                        ) {
                            routeSwitchResumeRequested = true
                            stageNote = "已切入高速内网，正从断点续传…"
                            _events.tryEmit(AppUpdateUiEvent.ShowToast("已切入高速内网，正从断点继续下载"))
                            activeCall?.cancel()
                        }
                    }
                }
            } else null

            try {
                val cached = AppUpdateDownloadHelper.findVerifiedCachedApk(cacheDir, release)
                if (cached != null) {
                    onDownloadCompleted(cached)
                    return@launch
                }

                var completedApk: File? = null
                while (completedApk == null) {
                    routeSwitchResumeRequested = false
                    try {
                        completedApk = AppUpdateDownloadHelper.executeApkStreamDownload(
                            httpClient = updateHttpClient,
                            release = release,
                            targetDir = cacheDir,
                            isCancelledFlag = { isCancelRequested },
                            isRouteSwitchResumeFlag = { routeSwitchResumeRequested },
                            onBindCall = { activeCall = it },
                            onProgress = { downloaded, total, speed ->
                                val ratio = if (total > 0L) {
                                    (downloaded.toFloat() / total.toFloat()).coerceIn(0.01f, 0.99f)
                                } else 0.45f
                                _uiState.update {
                                    it.copy(
                                        downloadState = AppUpdateDownloadState.Downloading(
                                            progress = ratio, downloadedBytes = downloaded,
                                            totalBytes = total, speedBytesPerSec = speed,
                                            stageNote = stageNote
                                        )
                                    )
                                }
                            },
                            onVerifying = {
                                _uiState.update { it.copy(downloadState = AppUpdateDownloadState.Verifying) }
                            }
                        )
                    } catch (_: RouteSwitchedResumeException) {
                        if (autoSwitchedToIntranet || isCancelRequested) {
                            throw CancellationException("更新包下载因切网中断")
                        }
                        autoSwitchedToIntranet = true
                        routeSwitchResumeRequested = false
                        stageNote = "已切入高速内网，正从断点续传…"
                        DiagnosticLogger.log(TAG, "I", "检测到切回内网，保留断点并立即通过内网 Range 206 续传")
                    }
                }
                onDownloadCompleted(completedApk)
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        downloadState = AppUpdateDownloadState.Idle,
                        isMinimizedToBackground = false, pendingInstallPrompt = false
                    )
                }
                _events.tryEmit(AppUpdateUiEvent.ShowToast("已取消更新包下载"))
            } catch (e: Throwable) {
                val savedBytes = if (tempFile.isFile) tempFile.length() else 0L
                val savedRatio = if (release.fileSize > 0L && savedBytes > 0L) {
                    (savedBytes.toFloat() / release.fileSize.toFloat()).coerceIn(0.01f, 0.99f)
                } else 0f
                if (!isAppInForeground || !_isSafeOverlayVisible.value) {
                    DiagnosticLogger.log(TAG, "W", "后台/锁屏期间下载中断，保留断点 ${savedBytes}B: ${e.message}")
                    _uiState.update {
                        it.copy(
                            downloadState = AppUpdateDownloadState.PausedForResume(
                                progress = savedRatio, downloadedBytes = savedBytes, totalBytes = release.fileSize,
                                reason = "后台或锁屏期间网络曾中断，回到软件安全页后将自动从断点继续下载"
                            ),
                            isMinimizedToBackground = false, showDialog = true
                        )
                    }
                } else {
                    DiagnosticLogger.log(TAG, "E", "下载 APK 失败（保留断点 ${savedBytes}B）: ${e.message}", e)
                    _uiState.update {
                        it.copy(
                            downloadState = AppUpdateDownloadState.Failed(
                                message = e.message ?: "下载失败，请检查网络后重试",
                                downloadedBytes = savedBytes
                            ),
                            isMinimizedToBackground = false, showDialog = true
                        )
                    }
                }
            } finally {
                routeWatcherJob?.cancel()
                activeCall = null
                downloadJob = null
                AppUpdateDownloadService.stopSafely(context)
            }
        }
    }

    private fun onDownloadCompleted(apkFile: File) {
        val wasMinimized = _uiState.value.isMinimizedToBackground
        _uiState.update {
            it.copy(
                downloadState = AppUpdateDownloadState.ReadyToInstall(apkFile),
                isMinimizedToBackground = false, showDialog = true, pendingInstallPrompt = wasMinimized
            )
        }
        if (wasMinimized) {
            _events.tryEmit(AppUpdateUiEvent.ShowToast("新版本安装包已下载完成，点击立即安装"))
        } else {
            _events.tryEmit(AppUpdateUiEvent.TriggerInstall(apkFile))
        }
    }

    fun minimizeDownloadToBackground() {
        _uiState.update { it.copy(showDialog = false, isMinimizedToBackground = true) }
        _events.tryEmit(AppUpdateUiEvent.ShowToast("已在后台继续下载，完成后将提示安装"))
    }

    fun cancelDownload() {
        isCancelRequested = true
        activeCall?.cancel()
        downloadJob?.cancel(CancellationException("用户取消更新包下载"))
        AppUpdateDownloadService.stopSafely(context)
        scope.launch {
            AppUpdateDownloadHelper.cleanupOtherTempFiles(StorageDirs.appUpdatesCacheDir(context), keepTempName = null)
        }
        _uiState.update {
            it.copy(
                downloadState = AppUpdateDownloadState.Idle,
                isMinimizedToBackground = false, pendingInstallPrompt = false
            )
        }
    }

    fun dismissForCurrentSession() {
        _uiState.value.latestRelease?.versionCode?.let { dismissedVersionCodeInSession = it }
        _uiState.update {
            it.copy(showDialog = false, isMinimizedToBackground = false, pendingInstallPrompt = false)
        }
    }

    fun reopenDialog() {
        if (_uiState.value.latestRelease != null) {
            _uiState.update { it.copy(showDialog = true, isMinimizedToBackground = false) }
        }
    }

    fun onServerReset() {
        isCancelRequested = true
        activeCall?.cancel()
        downloadJob?.cancel(CancellationException("服务器已切换，取消旧服安装包下载"))
        activeCall = null
        downloadJob = null
        AppUpdateDownloadService.stopSafely(context)
        dismissedVersionCodeInSession = null
        hasAttemptedStartupCheck.set(false)
        _uiState.update {
            AppUpdateUiState(currentVersionCode = installedVersion.first, currentVersionName = installedVersion.second)
        }
    }
}

