package com.sproutmemo.android.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.sproutmemo.android.data.local.TokenManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object NetworkProbeManager {
    private const val TAG = "NetworkProbeManager"
    const val AUTO_PROBE_COOLDOWN_MS = 15_000L
    const val RESUME_PROBE_COOLDOWN_MS = 10_000L
    const val INTRANET_HEAD_START_MS = 200L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val switchMutex = Mutex()
    private val signatureLock = Any()

    private var debounceJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var appContext: Context? = null

    @Volatile
    private var lastNetworkSignature: NetworkSignature? = null

    @Volatile
    private var lastProbeAtMs: Long = 0L

    @Volatile
    private var lastProbedEndpointsKey: String? = null

    private val _status = MutableStateFlow(ConnectionStatus.OFFLINE)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _isProbing = MutableStateFlow(false)
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()

    private val _probeStatusMessage = MutableStateFlow<String?>(null)
    val probeStatusMessage: StateFlow<String?> = _probeStatusMessage.asStateFlow()

    private val _currentTransport = MutableStateFlow(NetworkTransport.NONE)
    val currentTransport: StateFlow<NetworkTransport> = _currentTransport.asStateFlow()

    private val _isUnmeteredWifiFlow = MutableStateFlow(false)
    val isUnmeteredWifiFlow: StateFlow<Boolean> = _isUnmeteredWifiFlow.asStateFlow()

    private val _routeReadyEvents = MutableSharedFlow<ConnectionStatus>(extraBufferCapacity = 16)
    val routeReadyEvents: SharedFlow<ConnectionStatus> = _routeReadyEvents.asSharedFlow()

    private fun setConnectionStatus(next: ConnectionStatus) {
        val prev = _status.value
        _status.value = next
        if (next != ConnectionStatus.OFFLINE && next != prev) {
            _routeReadyEvents.tryEmit(next)
        }
    }

    fun isUnmeteredWifiNow(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val result = isCapabilitiesUnmeteredWifiOrEthernet(caps)
        _isUnmeteredWifiFlow.value = result
        return result
    }

    fun updateStatus(newStatus: ConnectionStatus) {
        setConnectionStatus(newStatus)
    }

    fun recordEndpointServerId(baseUrl: String, serverId: String) =
        ServerEndpointRegistry.record(baseUrl, serverId)

    fun registerVerifiedDecision(decision: DualEndpointProbeDecision.ResolvedServer) =
        ServerEndpointRegistry.registerDecision(decision)

    fun isEndpointVerifiedForServer(baseUrl: String, expectedServerId: String): Boolean =
        ServerEndpointRegistry.isVerifiedForServer(baseUrl, expectedServerId)

    fun clearVerifiedEndpoints() {
        ServerEndpointRegistry.clear()
        lastProbedEndpointsKey = null
        lastProbeAtMs = 0L
    }

    fun verifyEndpointMatchesServerBlocking(baseUrl: String, expectedServerId: String?, timeoutMs: Long = 1500L): Boolean =
        ServerEndpointRegistry.verifyMatchesBlocking(baseUrl, expectedServerId, timeoutMs)

    fun init(context: Context) {
        appContext = context.applicationContext
        syncStatusFromPreferences(context)
        startMonitoring(context)
    }

    fun syncStatusFromPreferences(context: Context) {
        try {
            val tokenManager = ApiClient.getTokenManager(context)
            val active = normalizeServerUrl(tokenManager.getActiveServerUrlSync())
            val intranet = normalizeServerUrl(tokenManager.getIntranetUrlSync())
            val extranet = normalizeServerUrl(tokenManager.getExtranetUrlSync())

            setConnectionStatus(
                when {
                    active.isNotBlank() && active == intranet -> ConnectionStatus.INTRANET
                    active.isNotBlank() && active == extranet -> ConnectionStatus.EXTRANET
                    else -> ConnectionStatus.OFFLINE
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing NetworkProbeManager status: ${e.message}")
        }
    }

    fun startMonitoring(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        if (networkCallback != null) return

        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handleNetworkChange(cm, networkHint = network)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                handleNetworkChange(cm, networkHint = network, specificCaps = networkCapabilities)
            }

            override fun onLost(network: Network) {
                handleNetworkChange(cm)
            }
        }

        networkCallback = callback
        try {
            cm.registerNetworkCallback(request, callback)
            Log.i(TAG, "ConnectivityManager.NetworkCallback registered successfully")
            handleNetworkChange(cm)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register NetworkCallback: ${e.message}")
        }
    }

    fun stopMonitoring() {
        val callback = networkCallback ?: return
        networkCallback = null
        debounceJob?.cancel()
        try {
            val cm = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(callback)
            Log.i(TAG, "NetworkCallback unregistered")
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering NetworkCallback: ${e.message}")
        }
    }

    private fun observeSignature(sig: NetworkSignature): Boolean {
        synchronized(signatureLock) {
            val changed = shouldProcessNetworkSignature(lastNetworkSignature, sig)
            if (changed) lastNetworkSignature = sig
            return changed
        }
    }

    private fun handleNetworkChange(
        cm: ConnectivityManager,
        networkHint: Network? = null,
        specificCaps: NetworkCapabilities? = null
    ) {
        val activeNetwork = cm.activeNetwork
        if (activeNetwork == null) {
            val offlineSig = NetworkSignature(0L, NetworkTransportKind.NONE, false, false, false)
            if (observeSignature(offlineSig)) {
                debounceJob?.cancel()
                _currentTransport.value = NetworkTransport.NONE
                _isUnmeteredWifiFlow.value = false
                setConnectionStatus(ConnectionStatus.OFFLINE)
                _probeStatusMessage.value = "网络已断开"
            }
            return
        }

        val targetNetwork = if (networkHint != null && networkHint == activeNetwork) networkHint else activeNetwork
        val caps = if (networkHint == activeNetwork && specificCaps != null) {
            specificCaps
        } else {
            cm.getNetworkCapabilities(targetNetwork)
        }
        _isUnmeteredWifiFlow.value = isCapabilitiesUnmeteredWifiOrEthernet(caps)
        val sig = extractNetworkSignature(targetNetwork, caps)
        if (!observeSignature(sig)) return

        _currentTransport.value = when {
            sig.transport == NetworkTransportKind.NONE -> NetworkTransport.NONE
            sig.isVpn -> NetworkTransport.VPN
            sig.transport == NetworkTransportKind.WIFI -> NetworkTransport.WIFI
            sig.transport == NetworkTransportKind.CELLULAR -> NetworkTransport.CELLULAR
            sig.transport == NetworkTransportKind.ETHERNET -> NetworkTransport.ETHERNET
            else -> NetworkTransport.CELLULAR
        }

        if (!sig.hasInternet) {
            setConnectionStatus(ConnectionStatus.OFFLINE)
            _probeStatusMessage.value = "无可用互联网连接"
            return
        }

        val context = appContext ?: return
        val tokenManager = ApiClient.getTokenManager(context)
        val intranetUrl = normalizeServerUrl(tokenManager.getIntranetUrlSync())
        val extranetUrl = normalizeServerUrl(tokenManager.getExtranetUrlSync())
        val activeServerId = tokenManager.getActiveServerIdSync()?.trim()?.takeIf { it.isNotEmpty() }

        if (_currentTransport.value == NetworkTransport.CELLULAR && NetworkProbe.isPrivateNetwork(intranetUrl)) {
            debounceJob?.cancel()
            if (extranetUrl.isNotBlank()) {
                if (activeServerId == null || isEndpointVerifiedForServer(extranetUrl, activeServerId)) {
                    scope.launch {
                        tokenManager.saveActiveServerUrl(extranetUrl)
                        setConnectionStatus(ConnectionStatus.EXTRANET)
                        _probeStatusMessage.value = "云端服务线路 (蜂窝快轨)"
                    }
                } else {
                    debounceJob = scope.launch {
                        probeAndSwitchExtranetOnly(context, extranetUrl, activeServerId)
                    }
                }
            }
            return
        }

        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(300)
            raceAndSwitchRoutesInternal(context, bypassCooldown = true, cooldownMs = AUTO_PROBE_COOLDOWN_MS)
        }
    }

    private suspend fun probeAndSwitchExtranetOnly(
        context: Context,
        extranetUrl: String,
        activeServerId: String?
    ) = withContext(Dispatchers.IO) {
        switchMutex.withLock {
            _isProbing.value = true
            _probeStatusMessage.value = "正在校验云端外网通道..."
            try {
                val tokenManager = ApiClient.getTokenManager(context)
                val hasActiveSession = !tokenManager.getAccessTokenSync().isNullOrBlank() || tokenManager.hasCachedSessionAnchor()
                val probe = NetworkProbe.probePing(extranetUrl, 1500L)
                if (isProbeAcceptable(probe, activeServerId, hasActiveSession, tokenManager)) {
                    lastProbeAtMs = System.currentTimeMillis()
                    tokenManager.saveActiveServerUrl(extranetUrl)
                    setConnectionStatus(ConnectionStatus.EXTRANET)
                    _probeStatusMessage.value = "已连接云端服务线路 (外网)"
                } else {
                    setConnectionStatus(ConnectionStatus.OFFLINE)
                    _probeStatusMessage.value = if (probe.isReachable && activeServerId != null) {
                        "安全拦截：外网服务器指纹与当前会话不匹配"
                    } else {
                        "云端外网不可达"
                    }
                }
            } finally {
                _isProbing.value = false
            }
        }
    }

    fun probeAndSelectBestUrl(context: Context, callback: ((ConnectionStatus) -> Unit)? = null) {
        scope.launch {
            val status = raceAndSwitchRoutesInternal(context, bypassCooldown = true, cooldownMs = AUTO_PROBE_COOLDOWN_MS)
            withContext(Dispatchers.Main) { callback?.invoke(status) }
        }
    }

    fun probeAndSelectBestUrlOnResume(context: Context, callback: ((ConnectionStatus) -> Unit)? = null) {
        scope.launch {
            val status = raceAndSwitchRoutesInternal(context, bypassCooldown = false, cooldownMs = RESUME_PROBE_COOLDOWN_MS)
            withContext(Dispatchers.Main) { callback?.invoke(status) }
        }
    }

    fun trySwitchToIntranet(context: Context, callback: ((Boolean) -> Unit)? = null) {
        scope.launch {
            val tokenManager = ApiClient.getTokenManager(context)
            val intranetUrl = normalizeServerUrl(tokenManager.getIntranetUrlSync())
            if (intranetUrl.isBlank()) {
                _probeStatusMessage.value = "未配置内网服务器地址"
                withContext(Dispatchers.Main) { callback?.invoke(false) }
                return@launch
            }

            switchMutex.withLock {
                _isProbing.value = true
                _probeStatusMessage.value = "正在探测家庭内网通道..."
                try {
                    val activeServerId = tokenManager.getActiveServerIdSync()?.trim()?.takeIf { it.isNotEmpty() }
                    val hasActiveSession = !tokenManager.getAccessTokenSync().isNullOrBlank() || tokenManager.hasCachedSessionAnchor()
                    val intraProbe = NetworkProbe.probePing(intranetUrl, 1200L)
                    if (isProbeAcceptable(intraProbe, activeServerId, hasActiveSession, tokenManager)) {
                        lastProbeAtMs = System.currentTimeMillis()
                        tokenManager.saveActiveServerUrl(intranetUrl)
                        setConnectionStatus(ConnectionStatus.INTRANET)
                        _probeStatusMessage.value = "已连接家庭局域网 (内网)"
                        withContext(Dispatchers.Main) { callback?.invoke(true) }
                    } else {
                        _probeStatusMessage.value = if (intraProbe.isReachable && activeServerId != null) {
                            "安全拦截：局域网服务器指纹不匹配"
                        } else {
                            "家庭内网不可达"
                        }
                        val extranetUrl = normalizeServerUrl(tokenManager.getExtranetUrlSync())
                        if (extranetUrl.isNotBlank()) {
                            val extraProbe = NetworkProbe.probePing(extranetUrl, 1500L)
                            if (isProbeAcceptable(extraProbe, activeServerId, hasActiveSession, tokenManager)) {
                                tokenManager.saveActiveServerUrl(extranetUrl)
                                setConnectionStatus(ConnectionStatus.EXTRANET)
                            }
                        }
                        withContext(Dispatchers.Main) { callback?.invoke(false) }
                    }
                } finally {
                    _isProbing.value = false
                }
            }
        }
    }

    private suspend fun raceAndSwitchRoutesInternal(
        context: Context,
        bypassCooldown: Boolean,
        cooldownMs: Long
    ): ConnectionStatus = withContext(Dispatchers.IO) {
        val tokenManager = ApiClient.getTokenManager(context)
        val intranetUrl = normalizeServerUrl(tokenManager.getIntranetUrlSync())
        val extranetUrl = normalizeServerUrl(tokenManager.getExtranetUrlSync())
        val endpointsKey = "$intranetUrl|$extranetUrl"

        switchMutex.withLock {
            if (intranetUrl.isBlank() && extranetUrl.isBlank()) {
                setConnectionStatus(ConnectionStatus.OFFLINE)
                _probeStatusMessage.value = "未配置服务器地址"
                return@withContext ConnectionStatus.OFFLINE
            }

            val endpointsChanged = lastProbedEndpointsKey != null && lastProbedEndpointsKey != endpointsKey
            val nowMs = System.currentTimeMillis()
            if (!shouldAllowRouteProbe(nowMs, lastProbeAtMs, cooldownMs, bypassCooldown || endpointsChanged)) {
                return@withContext _status.value
            }

            _isProbing.value = true
            _probeStatusMessage.value = "正在探测最佳线路..."
            lastProbedEndpointsKey = endpointsKey

            try {
                val activeServerId = tokenManager.getActiveServerIdSync()?.trim()?.takeIf { it.isNotEmpty() }
                val hasActiveSession = !tokenManager.getAccessTokenSync().isNullOrBlank() || tokenManager.hasCachedSessionAnchor()

                if (intranetUrl.isBlank()) {
                    val probe = NetworkProbe.probePing(extranetUrl, 1500L)
                    lastProbeAtMs = System.currentTimeMillis()
                    return@withContext applySingleProbeResult(probe, ConnectionStatus.EXTRANET, "已连接云端服务线路 (外网)", "外网服务不可达", activeServerId, hasActiveSession, tokenManager)
                }

                if (extranetUrl.isBlank()) {
                    val probe = NetworkProbe.probePing(intranetUrl, 1200L)
                    lastProbeAtMs = System.currentTimeMillis()
                    return@withContext applySingleProbeResult(probe, ConnectionStatus.INTRANET, "已连接家庭局域网 (内网)", "内网服务不可达", activeServerId, hasActiveSession, tokenManager)
                }

                var rejectedByMismatch = false
                val selectedUrl = coroutineScope {
                    val intraDeferred = async { NetworkProbe.probePing(intranetUrl, 1200L) }
                    val extraDeferred = async {
                        delay(INTRANET_HEAD_START_MS)
                        NetworkProbe.probePing(extranetUrl, 1500L)
                    }

                    val intraProbe = intraDeferred.await()
                    if (isProbeAcceptable(intraProbe, activeServerId, hasActiveSession, tokenManager)) {
                        extraDeferred.cancel()
                        intranetUrl
                    } else {
                        if (intraProbe.isReachable && activeServerId != null) {
                            rejectedByMismatch = true
                            DiagnosticLogger.log(TAG, "W", "拦截局域网异服 IP 碰撞: expected=$activeServerId actual=${intraProbe.normalizedServerId}")
                        }
                        val extraProbe = extraDeferred.await()
                        if (isProbeAcceptable(extraProbe, activeServerId, hasActiveSession, tokenManager)) {
                            extranetUrl
                        } else {
                            if (extraProbe.isReachable && activeServerId != null) {
                                rejectedByMismatch = true
                                DiagnosticLogger.log(TAG, "W", "拦截异服外网候选: expected=$activeServerId actual=${extraProbe.normalizedServerId}")
                            }
                            null
                        }
                    }
                }
                lastProbeAtMs = System.currentTimeMillis()

                if (selectedUrl != null) {
                    val isIntra = (selectedUrl == intranetUrl)
                    tokenManager.saveActiveServerUrl(selectedUrl)
                    val newStatus = if (isIntra) ConnectionStatus.INTRANET else ConnectionStatus.EXTRANET
                    setConnectionStatus(newStatus)
                    _probeStatusMessage.value = if (isIntra) "已连接家庭局域网 (内网)" else "已连接云端服务线路 (外网)"
                    newStatus
                } else {
                    setConnectionStatus(ConnectionStatus.OFFLINE)
                    _probeStatusMessage.value = if (rejectedByMismatch) {
                        "安全拦截：候选线路服务器指纹与当前会话不匹配"
                    } else {
                        "内外网线路均不可达"
                    }
                    ConnectionStatus.OFFLINE
                }
            } finally {
                _isProbing.value = false
            }
        }
    }

    private suspend fun applySingleProbeResult(
        probe: PingProbeResult, targetStatus: ConnectionStatus, okMsg: String, failMsg: String,
        activeServerId: String?, hasActiveSession: Boolean, tokenManager: TokenManager
    ): ConnectionStatus {
        return if (isProbeAcceptable(probe, activeServerId, hasActiveSession, tokenManager)) {
            tokenManager.saveActiveServerUrl(probe.url)
            setConnectionStatus(targetStatus)
            _probeStatusMessage.value = okMsg
            targetStatus
        } else {
            setConnectionStatus(ConnectionStatus.OFFLINE)
            _probeStatusMessage.value = if (probe.isReachable && activeServerId != null) {
                "安全拦截：候选线路服务器指纹与当前会话不匹配"
            } else failMsg
            ConnectionStatus.OFFLINE
        }
    }

    private suspend fun isProbeAcceptable(
        probe: PingProbeResult, activeServerId: String?, hasActiveSession: Boolean, tokenManager: TokenManager
    ): Boolean {
        if (!probe.isReachable) return false
        val observedId = probe.normalizedServerId
        if (observedId != null) recordEndpointServerId(probe.url, observedId)
        if (activeServerId != null) return observedId == activeServerId
        if (hasActiveSession && observedId != null) {
            tokenManager.saveActiveServerId(observedId)
            tokenManager.saveCachedAnchorServerId(observedId)
        }
        return true
    }
}
