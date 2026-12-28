package com.sproutmemo.android.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.legacyAuthDataStore: DataStore<Preferences> by preferencesDataStore(name = "user_auth_prefs")
private val Context.deviceDataStore: DataStore<Preferences> by preferencesDataStore(name = "sprout_device_prefs")
private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "sprout_session_prefs")

class TokenManager internal constructor(
    private val deviceStore: DataStore<Preferences>,
    private val sessionStore: DataStore<Preferences>,
    private val legacyStore: DataStore<Preferences>? = null
) {
    constructor(context: Context) : this(
        deviceStore = context.applicationContext.deviceDataStore,
        sessionStore = context.applicationContext.sessionDataStore,
        legacyStore = context.applicationContext.legacyAuthDataStore
    )

    companion object {
        const val CURRENT_MIGRATION_VERSION = 2
        const val DEFAULT_THEME_ID = 18
        const val DEFAULT_VIDEO_QUALITY = "720p"
        const val DEFAULT_WIFI_ONLY_VIDEO_UPLOAD = true

        // L1 设备永久区 keys
        private val KEY_INTRANET_URL = stringPreferencesKey("intranet_url")
        private val KEY_EXTRANET_URL = stringPreferencesKey("extranet_url")
        private val KEY_ACTIVE_SERVER_URL = stringPreferencesKey("active_server_url")
        private val KEY_STT_ENABLED = booleanPreferencesKey("stt_enabled")
        private val KEY_SELECTED_STT_ENGINE = stringPreferencesKey("selected_stt_engine")
        private val KEY_WIFI_ONLY_VIDEO_UPLOAD = booleanPreferencesKey("wifi_only_video_upload")
        private val KEY_MIGRATION_VERSION = intPreferencesKey("prefs_migration_version")

        val DEVICE_PREFS_ALLOWED_KEYS: Set<String> = setOf(
            "intranet_url",
            "extranet_url",
            "active_server_url",
            "stt_enabled",
            "selected_stt_engine",
            "wifi_only_video_upload",
            "prefs_migration_version"
        )

        // L3 会话临时区 keys
        private val KEY_ACCESS_TOKEN = stringPreferencesKey("access_token")
        private val KEY_REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        private val KEY_USER_ID = stringPreferencesKey("user_id")
        private val KEY_USER_ROLE = stringPreferencesKey("user_role")
        private val KEY_USER_NAME = stringPreferencesKey("user_name")
        private val KEY_USER_NICKNAME = stringPreferencesKey("user_nickname")
        private val KEY_BOUND_STUDENTS_JSON = stringPreferencesKey("bound_students_json")
        private val KEY_ACTIVE_SERVER_ID = stringPreferencesKey("active_server_id")
        private val KEY_CACHED_ANCHOR_SERVER_ID = stringPreferencesKey("cached_anchor_server_id")
        private val KEY_CACHED_ANCHOR_USER_ID = stringPreferencesKey("cached_anchor_user_id")
        private val KEY_CACHED_ANCHOR_USERNAME = stringPreferencesKey("cached_anchor_username")
        private val KEY_THEME_ID = intPreferencesKey("theme_id")
        private val KEY_VIDEO_QUALITY = stringPreferencesKey("video_quality")

        internal fun assertDeviceKeyAllowed(keyName: String) {
            require(keyName in DEVICE_PREFS_ALLOWED_KEYS) {
                "禁止向 L1 设备永久区写入非白名单键: $keyName"
            }
        }
    }

    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    // 内存镜像状态流，消除 UI 主线程 runBlocking 阻塞
    private val _accessTokenFlow = MutableStateFlow<String?>(null)
    val accessTokenFlow: StateFlow<String?> = _accessTokenFlow.asStateFlow()

    private val _refreshTokenFlow = MutableStateFlow<String?>(null)
    val refreshTokenFlow: StateFlow<String?> = _refreshTokenFlow.asStateFlow()

    private val _userIdFlow = MutableStateFlow<String?>(null)
    val userIdFlow: StateFlow<String?> = _userIdFlow.asStateFlow()

    private val _userRoleFlow = MutableStateFlow<String?>(null)
    val userRoleFlow: StateFlow<String?> = _userRoleFlow.asStateFlow()

    private val _userNameFlow = MutableStateFlow<String?>(null)
    val userNameFlow: StateFlow<String?> = _userNameFlow.asStateFlow()

    private val _userNicknameFlow = MutableStateFlow<String?>(null)
    val userNicknameFlow: StateFlow<String?> = _userNicknameFlow.asStateFlow()

    private val _boundStudentsJsonFlow = MutableStateFlow<String?>(null)
    val boundStudentsJsonFlow: StateFlow<String?> = _boundStudentsJsonFlow.asStateFlow()

    private val _activeServerIdFlow = MutableStateFlow<String?>(null)
    val activeServerIdFlow: StateFlow<String?> = _activeServerIdFlow.asStateFlow()

    private val _cachedAnchorServerIdFlow = MutableStateFlow<String?>(null)
    val cachedAnchorServerIdFlow: StateFlow<String?> = _cachedAnchorServerIdFlow.asStateFlow()

    private val _cachedAnchorUserIdFlow = MutableStateFlow<String?>(null)
    val cachedAnchorUserIdFlow: StateFlow<String?> = _cachedAnchorUserIdFlow.asStateFlow()

    private val _cachedAnchorUsernameFlow = MutableStateFlow<String?>(null)
    val cachedAnchorUsernameFlow: StateFlow<String?> = _cachedAnchorUsernameFlow.asStateFlow()

    private val _intranetUrlFlow = MutableStateFlow("")
    val intranetUrlFlow: StateFlow<String> = _intranetUrlFlow.asStateFlow()

    private val _extranetUrlFlow = MutableStateFlow("")
    val extranetUrlFlow: StateFlow<String> = _extranetUrlFlow.asStateFlow()

    private val _activeServerUrlFlow = MutableStateFlow("")
    val activeServerUrlFlow: StateFlow<String> = _activeServerUrlFlow.asStateFlow()

    private val _themeIdFlow = MutableStateFlow(DEFAULT_THEME_ID)
    val themeIdFlow: StateFlow<Int> = _themeIdFlow.asStateFlow()

    private val _videoQualityFlow = MutableStateFlow(DEFAULT_VIDEO_QUALITY)
    val videoQualityFlow: StateFlow<String> = _videoQualityFlow.asStateFlow()

    private val _sttEnabledFlow = MutableStateFlow(true)
    val sttEnabledFlow: StateFlow<Boolean> = _sttEnabledFlow.asStateFlow()

    private val _selectedSttEngineFlow = MutableStateFlow("")
    val selectedSttEngineFlow: StateFlow<String> = _selectedSttEngineFlow.asStateFlow()

    private val _wifiOnlyVideoUploadFlow = MutableStateFlow(DEFAULT_WIFI_ONLY_VIDEO_UPLOAD)
    val wifiOnlyVideoUploadFlow: StateFlow<Boolean> = _wifiOnlyVideoUploadFlow.asStateFlow()

    init {
        initScope.launch {
            ensureInitialized()
        }
    }

    suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            migrateLegacyIfNeededLocked()
            val devPrefs = deviceStore.data.first()
            val sesPrefs = sessionStore.data.first()
            refreshMirrorsFromPrefs(devPrefs, sesPrefs)
            initialized = true
        }
    }

    private fun ensureInitializedBlocking() {
        if (initialized) return
        runBlocking { ensureInitialized() }
    }

    private suspend fun migrateLegacyIfNeededLocked() {
        TokenManagerMigration.migrateLegacyIfNeeded(
            deviceStore = deviceStore,
            sessionStore = sessionStore,
            legacyStore = legacyStore,
            currentVersion = CURRENT_MIGRATION_VERSION,
            keyIntranetUrl = KEY_INTRANET_URL,
            keyExtranetUrl = KEY_EXTRANET_URL,
            keyActiveServerUrl = KEY_ACTIVE_SERVER_URL,
            keySttEnabled = KEY_STT_ENABLED,
            keySelectedSttEngine = KEY_SELECTED_STT_ENGINE,
            keyMigrationVersion = KEY_MIGRATION_VERSION,
            keyAccessToken = KEY_ACCESS_TOKEN,
            keyRefreshToken = KEY_REFRESH_TOKEN,
            keyUserId = KEY_USER_ID,
            keyUserRole = KEY_USER_ROLE,
            keyUserName = KEY_USER_NAME,
            keyUserNickname = KEY_USER_NICKNAME,
            keyBoundStudentsJson = KEY_BOUND_STUDENTS_JSON,
            keyThemeId = KEY_THEME_ID,
            keyVideoQuality = KEY_VIDEO_QUALITY,
            keyCachedAnchorUserId = KEY_CACHED_ANCHOR_USER_ID,
            keyCachedAnchorUsername = KEY_CACHED_ANCHOR_USERNAME
        )
    }

    private fun refreshMirrorsFromPrefs(dev: Preferences, ses: Preferences) {
        val intra = dev[KEY_INTRANET_URL] ?: ""
        val extra = dev[KEY_EXTRANET_URL] ?: ""
        val active = dev[KEY_ACTIVE_SERVER_URL]?.takeIf { it.isNotBlank() } ?: intra
        _intranetUrlFlow.value = intra
        _extranetUrlFlow.value = extra
        _activeServerUrlFlow.value = active
        _sttEnabledFlow.value = dev[KEY_STT_ENABLED] ?: true
        _selectedSttEngineFlow.value = dev[KEY_SELECTED_STT_ENGINE] ?: ""
        _wifiOnlyVideoUploadFlow.value = dev[KEY_WIFI_ONLY_VIDEO_UPLOAD] ?: DEFAULT_WIFI_ONLY_VIDEO_UPLOAD

        _accessTokenFlow.value = ses[KEY_ACCESS_TOKEN]
        _refreshTokenFlow.value = ses[KEY_REFRESH_TOKEN]
        _userIdFlow.value = ses[KEY_USER_ID]
        _userRoleFlow.value = ses[KEY_USER_ROLE]
        _userNameFlow.value = ses[KEY_USER_NAME]
        _userNicknameFlow.value = ses[KEY_USER_NICKNAME]
        _boundStudentsJsonFlow.value = ses[KEY_BOUND_STUDENTS_JSON]
        _activeServerIdFlow.value = ses[KEY_ACTIVE_SERVER_ID]
        _cachedAnchorServerIdFlow.value = ses[KEY_CACHED_ANCHOR_SERVER_ID]
        _cachedAnchorUserIdFlow.value = ses[KEY_CACHED_ANCHOR_USER_ID]
        _cachedAnchorUsernameFlow.value = ses[KEY_CACHED_ANCHOR_USERNAME]
        _themeIdFlow.value = ses[KEY_THEME_ID] ?: DEFAULT_THEME_ID
        _videoQualityFlow.value = ses[KEY_VIDEO_QUALITY] ?: DEFAULT_VIDEO_QUALITY
    }

    internal suspend fun writeDeviceStringChecked(keyName: String, value: String) {
        assertDeviceKeyAllowed(keyName)
        val key = stringPreferencesKey(keyName)
        deviceStore.edit { it[key] = value }
    }

    suspend fun saveServerUrls(intranet: String, extranet: String, active: String) {
        ensureInitialized()
        val cleanIntra = intranet.trim()
        val cleanExtra = extranet.trim()
        val cleanActive = active.trim()
        assertDeviceKeyAllowed(KEY_INTRANET_URL.name)
        assertDeviceKeyAllowed(KEY_EXTRANET_URL.name)
        assertDeviceKeyAllowed(KEY_ACTIVE_SERVER_URL.name)
        deviceStore.edit { prefs ->
            prefs[KEY_INTRANET_URL] = cleanIntra
            prefs[KEY_EXTRANET_URL] = cleanExtra
            prefs[KEY_ACTIVE_SERVER_URL] = cleanActive
        }
        _intranetUrlFlow.value = cleanIntra
        _extranetUrlFlow.value = cleanExtra
        _activeServerUrlFlow.value = cleanActive
    }

    suspend fun saveActiveServerUrl(active: String) {
        ensureInitialized()
        val clean = active.trim()
        assertDeviceKeyAllowed(KEY_ACTIVE_SERVER_URL.name)
        deviceStore.edit { prefs -> prefs[KEY_ACTIVE_SERVER_URL] = clean }
        _activeServerUrlFlow.value = clean
    }

    suspend fun clearActiveServerUrls() {
        ensureInitialized()
        deviceStore.edit { prefs ->
            prefs.remove(KEY_INTRANET_URL)
            prefs.remove(KEY_EXTRANET_URL)
            prefs.remove(KEY_ACTIVE_SERVER_URL)
        }
        _intranetUrlFlow.value = ""
        _extranetUrlFlow.value = ""
        _activeServerUrlFlow.value = ""
    }

    suspend fun saveTokens(accessToken: String, refreshToken: String) {
        ensureInitialized()
        sessionStore.edit { prefs ->
            prefs[KEY_ACCESS_TOKEN] = accessToken
            prefs[KEY_REFRESH_TOKEN] = refreshToken
        }
        _accessTokenFlow.value = accessToken
        _refreshTokenFlow.value = refreshToken
    }

    suspend fun saveUserInfo(
        userId: String,
        role: String,
        username: String,
        nickname: String?,
        boundStudentsJson: String?,
        themeId: Int? = null,
        videoQuality: String? = null
    ) {
        ensureInitialized()
        val resolvedNick = nickname ?: username
        val resolvedTheme = themeId ?: _themeIdFlow.value
        val resolvedQuality = videoQuality?.trim()?.takeIf { it.isNotBlank() } ?: _videoQualityFlow.value
        sessionStore.edit { prefs ->
            prefs[KEY_USER_ID] = userId
            prefs[KEY_USER_ROLE] = role
            prefs[KEY_USER_NAME] = username
            prefs[KEY_USER_NICKNAME] = resolvedNick
            if (boundStudentsJson != null) prefs[KEY_BOUND_STUDENTS_JSON] = boundStudentsJson
            else prefs.remove(KEY_BOUND_STUDENTS_JSON)
            if (themeId != null) prefs[KEY_THEME_ID] = themeId
            if (!videoQuality.isNullOrBlank()) prefs[KEY_VIDEO_QUALITY] = resolvedQuality
        }
        _userIdFlow.value = userId
        _userRoleFlow.value = role
        _userNameFlow.value = username
        _userNicknameFlow.value = resolvedNick
        _boundStudentsJsonFlow.value = boundStudentsJson
        _themeIdFlow.value = resolvedTheme
        _videoQualityFlow.value = resolvedQuality
    }

    suspend fun applyServerUserPreferences(themeId: Int?, videoQuality: String?) {
        ensureInitialized()
        val nextTheme = themeId ?: _themeIdFlow.value
        val nextQuality = videoQuality?.trim()?.takeIf { it.isNotBlank() } ?: _videoQualityFlow.value
        sessionStore.edit { prefs ->
            if (themeId != null) prefs[KEY_THEME_ID] = themeId
            if (!videoQuality.isNullOrBlank()) prefs[KEY_VIDEO_QUALITY] = nextQuality
        }
        _themeIdFlow.value = nextTheme
        _videoQualityFlow.value = nextQuality
    }

    suspend fun saveActiveServerId(serverId: String?) {
        ensureInitialized()
        val clean = serverId?.trim()?.takeIf { it.isNotEmpty() }
        sessionStore.edit { prefs ->
            if (clean != null) prefs[KEY_ACTIVE_SERVER_ID] = clean
            else prefs.remove(KEY_ACTIVE_SERVER_ID)
        }
        _activeServerIdFlow.value = clean
    }

    suspend fun updateSessionAnchor(serverId: String?, userId: String, username: String) {
        ensureInitialized()
        val cleanServerId = serverId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanUserId = userId.trim()
        val cleanUsername = username.trim()
        sessionStore.edit { prefs ->
            if (cleanServerId != null) {
                prefs[KEY_ACTIVE_SERVER_ID] = cleanServerId
                prefs[KEY_CACHED_ANCHOR_SERVER_ID] = cleanServerId
            } else {
                prefs.remove(KEY_ACTIVE_SERVER_ID)
            }
            if (cleanUserId.isNotEmpty()) prefs[KEY_CACHED_ANCHOR_USER_ID] = cleanUserId
            if (cleanUsername.isNotEmpty()) prefs[KEY_CACHED_ANCHOR_USERNAME] = cleanUsername
        }
        _activeServerIdFlow.value = cleanServerId
        if (cleanServerId != null) _cachedAnchorServerIdFlow.value = cleanServerId
        if (cleanUserId.isNotEmpty()) _cachedAnchorUserIdFlow.value = cleanUserId
        if (cleanUsername.isNotEmpty()) _cachedAnchorUsernameFlow.value = cleanUsername
    }

    suspend fun saveCachedAnchorServerId(serverId: String?) {
        ensureInitialized()
        val clean = serverId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        sessionStore.edit { prefs -> prefs[KEY_CACHED_ANCHOR_SERVER_ID] = clean }
        _cachedAnchorServerIdFlow.value = clean
    }

    /** 401 令牌过期时仅清除 Token，保留会话锚点与偏好供同号重登无损恢复 */
    suspend fun clearTokensOnly() {
        ensureInitialized()
        sessionStore.edit { prefs ->
            val currentUserId = prefs[KEY_USER_ID]
            val currentUsername = prefs[KEY_USER_NAME]
            val currentServerId = prefs[KEY_ACTIVE_SERVER_ID]
            if (prefs[KEY_CACHED_ANCHOR_USER_ID].isNullOrBlank() && !currentUserId.isNullOrBlank()) {
                prefs[KEY_CACHED_ANCHOR_USER_ID] = currentUserId
                _cachedAnchorUserIdFlow.value = currentUserId
            }
            if (prefs[KEY_CACHED_ANCHOR_USERNAME].isNullOrBlank() && !currentUsername.isNullOrBlank()) {
                prefs[KEY_CACHED_ANCHOR_USERNAME] = currentUsername
                _cachedAnchorUsernameFlow.value = currentUsername
            }
            if (prefs[KEY_CACHED_ANCHOR_SERVER_ID].isNullOrBlank() && !currentServerId.isNullOrBlank()) {
                prefs[KEY_CACHED_ANCHOR_SERVER_ID] = currentServerId
                _cachedAnchorServerIdFlow.value = currentServerId
            }
            prefs.remove(KEY_ACCESS_TOKEN)
            prefs.remove(KEY_REFRESH_TOKEN)
        }
        _accessTokenFlow.value = null
        _refreshTokenFlow.value = null
    }

    /** Fail-Closed 整区清空 L3 会话数据，绝不触碰 L1 设备区 */
    suspend fun clearSessionPrefs() {
        ensureInitialized()
        sessionStore.edit { it.clear() }
        _accessTokenFlow.value = null
        _refreshTokenFlow.value = null
        _userIdFlow.value = null
        _userRoleFlow.value = null
        _userNameFlow.value = null
        _userNicknameFlow.value = null
        _boundStudentsJsonFlow.value = null
        _activeServerIdFlow.value = null
        _cachedAnchorServerIdFlow.value = null
        _cachedAnchorUserIdFlow.value = null
        _cachedAnchorUsernameFlow.value = null
        _themeIdFlow.value = DEFAULT_THEME_ID
        _videoQualityFlow.value = DEFAULT_VIDEO_QUALITY
    }

    suspend fun clearAuth() = clearSessionPrefs()

    suspend fun saveThemeId(themeId: Int) {
        ensureInitialized()
        sessionStore.edit { it[KEY_THEME_ID] = themeId }
        _themeIdFlow.value = themeId
    }

    suspend fun saveVideoQuality(quality: String) {
        ensureInitialized()
        val clean = quality.trim().lowercase()
        sessionStore.edit { it[KEY_VIDEO_QUALITY] = clean }
        _videoQualityFlow.value = clean
    }

    suspend fun saveSttEnabled(enabled: Boolean) {
        ensureInitialized()
        assertDeviceKeyAllowed(KEY_STT_ENABLED.name)
        deviceStore.edit { it[KEY_STT_ENABLED] = enabled }
        _sttEnabledFlow.value = enabled
    }

    suspend fun saveSelectedSttEngine(engineId: String) {
        ensureInitialized()
        assertDeviceKeyAllowed(KEY_SELECTED_STT_ENGINE.name)
        deviceStore.edit { it[KEY_SELECTED_STT_ENGINE] = engineId }
        _selectedSttEngineFlow.value = engineId
    }

    suspend fun saveWifiOnlyVideoUpload(enabled: Boolean) {
        ensureInitialized()
        assertDeviceKeyAllowed(KEY_WIFI_ONLY_VIDEO_UPLOAD.name)
        deviceStore.edit { it[KEY_WIFI_ONLY_VIDEO_UPLOAD] = enabled }
        _wifiOnlyVideoUploadFlow.value = enabled
    }

    fun hasCachedSessionAnchor(): Boolean {
        ensureInitializedBlocking()
        return !_cachedAnchorUsernameFlow.value.isNullOrBlank() ||
            !_cachedAnchorUserIdFlow.value.isNullOrBlank() ||
            !_cachedAnchorServerIdFlow.value.isNullOrBlank()
    }

    fun getIntranetUrlSync(): String { ensureInitializedBlocking(); return _intranetUrlFlow.value }
    fun getExtranetUrlSync(): String { ensureInitializedBlocking(); return _extranetUrlFlow.value }
    fun getActiveServerUrlSync(): String {
        ensureInitializedBlocking()
        return _activeServerUrlFlow.value.ifBlank { _intranetUrlFlow.value }
    }
    fun getAccessTokenSync(): String? { ensureInitializedBlocking(); return _accessTokenFlow.value }
    fun getRefreshTokenSync(): String? { ensureInitializedBlocking(); return _refreshTokenFlow.value }
    fun getUserRoleSync(): String? { ensureInitializedBlocking(); return _userRoleFlow.value }
    fun getUserIdSync(): String? { ensureInitializedBlocking(); return _userIdFlow.value }
    fun getUserNameSync(): String? { ensureInitializedBlocking(); return _userNameFlow.value }
    fun getActiveServerIdSync(): String? { ensureInitializedBlocking(); return _activeServerIdFlow.value }
    fun getCachedAnchorServerIdSync(): String? { ensureInitializedBlocking(); return _cachedAnchorServerIdFlow.value }
    fun getCachedAnchorUserIdSync(): String? { ensureInitializedBlocking(); return _cachedAnchorUserIdFlow.value }
    fun getCachedAnchorUsernameSync(): String? { ensureInitializedBlocking(); return _cachedAnchorUsernameFlow.value }
    fun getThemeIdSync(): Int { ensureInitializedBlocking(); return _themeIdFlow.value }
    fun getVideoQualitySync(): String { ensureInitializedBlocking(); return _videoQualityFlow.value }
    fun isSttEnabledSync(): Boolean { ensureInitializedBlocking(); return _sttEnabledFlow.value }
    fun getSelectedSttEngineSync(): String { ensureInitializedBlocking(); return _selectedSttEngineFlow.value }
    fun isWifiOnlyVideoUploadSync(): Boolean { ensureInitializedBlocking(); return _wifiOnlyVideoUploadFlow.value }

    suspend fun devicePrefKeys(): Set<String> = deviceStore.data.first().asMap().keys.map { it.name }.toSet()
    suspend fun sessionPrefKeys(): Set<String> = sessionStore.data.first().asMap().keys.map { it.name }.toSet()
}
