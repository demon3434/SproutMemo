package com.sproutmemo.android.ui.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.local.SessionGenerationGate
import com.sproutmemo.android.data.local.SessionResetCoordinator
import com.sproutmemo.android.data.local.UnsyncedDraftSummary
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.DualEndpointProbeDecision
import com.sproutmemo.android.data.remote.LoginAnchorDecision
import com.sproutmemo.android.data.remote.NetworkProbe
import com.sproutmemo.android.data.remote.NetworkProbeManager
import com.sproutmemo.android.data.remote.NsdHelper
import com.sproutmemo.android.data.remote.ResetScope
import com.sproutmemo.android.data.remote.SessionManager
import com.sproutmemo.android.data.remote.evaluateLoginAnchor
import com.sproutmemo.android.data.remote.model.UserDto
import com.sproutmemo.android.data.remote.normalizeServerUrl
import com.sproutmemo.android.data.sync.NoteSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class AuthState {
    object Idle : AuthState()
    object Loading : AuthState()
    data class Success(val role: String, val userId: String) : AuthState()
    data class Error(val message: String) : AuthState()
}

data class PendingLoginConflict(
    val username: String,
    val password: String,
    val intraUrl: String,
    val extraUrl: String,
    val preferredUrl: String,
    val targetServerId: String?,
    val decision: LoginAnchorDecision.ConflictRequiresReset,
    val draftSummary: UnsyncedDraftSummary,
    val probeDecision: DualEndpointProbeDecision
)

class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val tokenManager = ApiClient.getTokenManager(application)
    private val gson = Gson()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val intranetUrl: StateFlow<String> = tokenManager.intranetUrlFlow
    val extranetUrl: StateFlow<String> = tokenManager.extranetUrlFlow
    val activeServerUrl: StateFlow<String> = tokenManager.activeServerUrlFlow
    val cachedAnchorUsername: StateFlow<String?> = tokenManager.cachedAnchorUsernameFlow

    val isDiscovering = MutableStateFlow(false)

    private val _sessionEpoch = MutableStateFlow(0)
    val sessionEpoch: StateFlow<Int> = _sessionEpoch.asStateFlow()

    private val _isResettingSession = MutableStateFlow(false)
    val isResettingSession: StateFlow<Boolean> = _isResettingSession.asStateFlow()

    private val _pendingLoginConflict = MutableStateFlow<PendingLoginConflict?>(null)
    val pendingLoginConflict: StateFlow<PendingLoginConflict?> = _pendingLoginConflict.asStateFlow()

    private val _pendingEndpointMismatch = MutableStateFlow<DualEndpointProbeDecision.MismatchedEndpoints?>(null)
    val pendingEndpointMismatch: StateFlow<DualEndpointProbeDecision.MismatchedEndpoints?> =
        _pendingEndpointMismatch.asStateFlow()

    init {
        checkAutoLogin()
    }

    fun getPreFillUsername(): String {
        return tokenManager.getCachedAnchorUsernameSync()
            ?: tokenManager.getUserNameSync()
            ?: ""
    }

    fun dismissPendingConflict() {
        _pendingLoginConflict.value = null
    }

    fun dismissEndpointMismatch() {
        _pendingEndpointMismatch.value = null
    }

    fun checkAutoLogin() {
        viewModelScope.launch {
            tokenManager.ensureInitialized()
            val accessToken = tokenManager.getAccessTokenSync()
            val role = tokenManager.getUserRoleSync()
            val userId = tokenManager.getUserIdSync()
            if (!accessToken.isNullOrEmpty() && !role.isNullOrEmpty() && !userId.isNullOrEmpty()) {
                if (role == "ADMIN") {
                    SessionResetCoordinator.reset(
                        context = getApplication(),
                        scope = ResetScope.USER_ONLY,
                        clearDrafts = true
                    )
                    _authState.value = AuthState.Idle
                } else {
                    _authState.value = AuthState.Success(role, userId)
                    refreshSessionProfileInBackground()
                }
            }
        }
    }

    private fun refreshSessionProfileInBackground() {
        viewModelScope.launch(Dispatchers.IO) {
            val capturedGen = SessionGenerationGate.currentGeneration()
            try {
                val res = ApiClient.getService(getApplication()).getCurrentUser()
                if (res.isSuccessful && res.body()?.code == 200) {
                    val user = res.body()?.data
                    if (user != null && SessionGenerationGate.isCurrent(capturedGen)) {
                        tokenManager.applyServerUserPreferences(user.theme_id, user.video_quality)
                        val activeId = tokenManager.getActiveServerIdSync()
                        tokenManager.updateSessionAnchor(activeId, user.id, user.username)
                    }
                }
            } catch (_: Exception) {
                // 401 is dispatched by TokenAuthenticator -> SessionManager; network offline stays non-blocking.
            }
        }
    }

    fun discoverLanServer(onDiscovered: (String) -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            isDiscovering.value = true
            try {
                val found = NsdHelper.discoverServer(getApplication())
                if (found != null) {
                    onDiscovered(found)
                } else {
                    onError("未在局域网内扫描到 SproutMemo 服务 (mDNS)，请手动输入 IP 地址")
                }
            } catch (e: Exception) {
                onError("mDNS 扫描异常: ${e.localizedMessage}")
            } finally {
                isDiscovering.value = false
            }
        }
    }

    fun login(usernameInput: String, passwordInput: String, intraUrl: String, extraUrl: String) {
        val username = usernameInput.trim()
        val password = passwordInput
        val cleanIntra = normalizeServerUrl(intraUrl)
        val cleanExtra = normalizeServerUrl(extraUrl)

        if (username.isBlank() || password.isBlank()) {
            _authState.value = AuthState.Error("请输入用户名和密码")
            return
        }
        if (cleanIntra.isBlank() && cleanExtra.isBlank()) {
            _authState.value = AuthState.Error("请至少配置一个内网或外网服务器地址")
            return
        }

        viewModelScope.launch {
            tokenManager.ensureInitialized()
            _authState.value = AuthState.Loading

            val probeDecision = NetworkProbe.probeDualEndpoints(cleanIntra, cleanExtra)
            val preferredUrl: String
            val targetServerId: String?
            when (probeDecision) {
                is DualEndpointProbeDecision.Unreachable -> {
                    _authState.value = AuthState.Error("无法连接到服务器，请检查内外网 URL 配置或网络状态")
                    return@launch
                }
                is DualEndpointProbeDecision.MismatchedEndpoints -> {
                    _pendingEndpointMismatch.value = probeDecision
                    _authState.value = AuthState.Idle
                    return@launch
                }
                is DualEndpointProbeDecision.ResolvedServer -> {
                    preferredUrl = probeDecision.preferredUrl
                    targetServerId = probeDecision.serverId
                }
                is DualEndpointProbeDecision.LegacyServerWithoutId -> {
                    preferredUrl = probeDecision.preferredUrl
                    targetServerId = null
                }
            }

            val anchorDecision = evaluateLoginAnchor(
                anchorServerId = tokenManager.getCachedAnchorServerIdSync() ?: tokenManager.getActiveServerIdSync(),
                anchorUsername = tokenManager.getCachedAnchorUsernameSync() ?: tokenManager.getUserNameSync(),
                targetServerId = targetServerId,
                inputUsername = username,
                previousKnownUrls = setOf(
                    tokenManager.getIntranetUrlSync(),
                    tokenManager.getExtranetUrlSync(),
                    tokenManager.getActiveServerUrlSync()
                ),
                targetUrl = preferredUrl
            )

            val draftSummary = withContext(Dispatchers.IO) {
                NoteDraftStore.summarizeAllUnsyncedWork(getApplication())
            }
            val hasPriorSessionState = tokenManager.hasCachedSessionAnchor() ||
                draftSummary.hasUnsyncedDrafts ||
                !tokenManager.getAccessTokenSync().isNullOrBlank() ||
                !tokenManager.getRefreshTokenSync().isNullOrBlank()

            if (anchorDecision is LoginAnchorDecision.ConflictRequiresReset && hasPriorSessionState) {
                _pendingLoginConflict.value = PendingLoginConflict(
                    username = username,
                    password = password,
                    intraUrl = cleanIntra,
                    extraUrl = cleanExtra,
                    preferredUrl = preferredUrl,
                    targetServerId = targetServerId,
                    decision = anchorDecision,
                    draftSummary = draftSummary,
                    probeDecision = probeDecision
                )
                _authState.value = AuthState.Idle
                return@launch
            }

            executeLoginNetworkCall(
                username = username,
                password = password,
                intraUrl = cleanIntra,
                extraUrl = cleanExtra,
                preferredUrl = preferredUrl,
                targetServerId = targetServerId,
                probeDecision = probeDecision
            )
        }
    }

    fun confirmPendingConflictLogin() {
        val conflict = _pendingLoginConflict.value ?: return
        _pendingLoginConflict.value = null
        viewModelScope.launch {
            _isResettingSession.value = true
            _authState.value = AuthState.Loading
            try {
                SessionResetCoordinator.reset(
                    context = getApplication(),
                    scope = conflict.decision.resetScope,
                    clearDrafts = true,
                    clearServerUrls = false
                )
                _sessionEpoch.value += 1
            } finally {
                _isResettingSession.value = false
            }

            executeLoginNetworkCall(
                username = conflict.username,
                password = conflict.password,
                intraUrl = conflict.intraUrl,
                extraUrl = conflict.extraUrl,
                preferredUrl = conflict.preferredUrl,
                targetServerId = conflict.targetServerId,
                probeDecision = conflict.probeDecision
            )
        }
    }

    private suspend fun executeLoginNetworkCall(
        username: String,
        password: String,
        intraUrl: String,
        extraUrl: String,
        preferredUrl: String,
        targetServerId: String?,
        probeDecision: DualEndpointProbeDecision
    ) {
        val app = getApplication<Application>()
        tokenManager.saveServerUrls(intraUrl, extraUrl, preferredUrl)
        ApiClient.updateBaseUrl(app)
        if (probeDecision is DualEndpointProbeDecision.ResolvedServer) {
            NetworkProbeManager.registerVerifiedDecision(probeDecision)
        }
        val capturedGen = SessionGenerationGate.currentGeneration()

        try {
            val apiService = ApiClient.getService(app)
            val res = apiService.login(mapOf("username" to username, "password" to password))
            if (!SessionGenerationGate.isCurrent(capturedGen)) {
                _authState.value = AuthState.Idle
                return
            }

            if (res.isSuccessful && res.body()?.code == 200) {
                val data = res.body()?.data
                if (data != null) {
                    val accessToken = data["access_token"] as? String ?: ""
                    val refreshToken = data["refresh_token"] as? String ?: ""
                    val userObj = data["user"]
                    val userDto = gson.fromJson(gson.toJson(userObj), UserDto::class.java)

                    if (userDto.role == "ADMIN") {
                        _authState.value = AuthState.Error("管理员账号仅支持 Web 端登录，手机/Pad 客户端仅供家长和学生使用")
                        return
                    }

                    tokenManager.saveTokens(accessToken, refreshToken)
                    val boundJson = if (userDto.bound_students != null) gson.toJson(userDto.bound_students) else null
                    tokenManager.saveUserInfo(
                        userId = userDto.id,
                        role = userDto.role,
                        username = userDto.username,
                        nickname = userDto.nickname,
                        boundStudentsJson = boundJson,
                        themeId = userDto.theme_id,
                        videoQuality = userDto.video_quality
                    )
                    tokenManager.saveActiveServerId(targetServerId)
                    tokenManager.updateSessionAnchor(targetServerId, userDto.id, userDto.username)
                    SessionManager.resetExpiredFlag()
                    NetworkProbeManager.syncStatusFromPreferences(app)
                    NoteSyncManager.resumeAfterReauth(app)

                    _authState.value = AuthState.Success(userDto.role, userDto.id)
                } else {
                    _authState.value = AuthState.Error("登录数据格式错误")
                }
            } else {
                val rawError = res.errorBody()?.string()
                val errorMsg = try {
                    if (!rawError.isNullOrEmpty()) {
                        val json = gson.fromJson(rawError, Map::class.java)
                        (json["msg"] as? String) ?: (json["detail"] as? String) ?: "登录错误 (${res.code()})"
                    } else {
                        "登录错误 (${res.code()})"
                    }
                } catch (_: Exception) {
                    "登录失败 (${res.code()})"
                }
                _authState.value = AuthState.Error(errorMsg)
            }
        } catch (e: Exception) {
            _authState.value = AuthState.Error("网络连接失败: ${e.localizedMessage}")
        }
    }

    fun performActiveLogout() {
        if (_isResettingSession.value) return
        _isResettingSession.value = true
        _sessionEpoch.value += 1
        _authState.value = AuthState.Idle
        viewModelScope.launch {
            try {
                SessionResetCoordinator.reset(
                    context = getApplication(),
                    scope = ResetScope.USER_ONLY,
                    clearDrafts = true,
                    clearServerUrls = false
                )
            } finally {
                _isResettingSession.value = false
            }
        }
    }

    fun performServerSwitchReset(
        newIntraUrl: String,
        newExtraUrl: String,
        preferredUrl: String,
        newServerId: String?,
        resolvedDecision: DualEndpointProbeDecision.ResolvedServer?
    ) {
        if (_isResettingSession.value) return
        _isResettingSession.value = true
        _sessionEpoch.value += 1
        _authState.value = AuthState.Idle
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                SessionResetCoordinator.reset(
                    context = app,
                    scope = ResetScope.FULL_SERVER_RESET,
                    clearDrafts = true,
                    clearServerUrls = false
                )
                tokenManager.saveServerUrls(
                    normalizeServerUrl(newIntraUrl),
                    normalizeServerUrl(newExtraUrl),
                    normalizeServerUrl(preferredUrl)
                )
                tokenManager.saveActiveServerId(newServerId)
                if (resolvedDecision != null) {
                    NetworkProbeManager.registerVerifiedDecision(resolvedDecision)
                }
                ApiClient.updateBaseUrl(app)
                NetworkProbeManager.syncStatusFromPreferences(app)
            } finally {
                _isResettingSession.value = false
            }
        }
    }

    fun handleSessionExpiredConfirmed() {
        SessionManager.resetExpiredFlag()
        _sessionEpoch.value += 1
        _authState.value = AuthState.Idle
    }

    fun logout() = performActiveLogout()
}
