package com.sproutmemo.android.data.remote

import java.util.concurrent.ConcurrentHashMap

enum class ConnectionStatus {
    INTRANET, EXTRANET, OFFLINE
}

enum class NetworkTransport {
    WIFI, CELLULAR, ETHERNET, VPN, NONE
}

internal object ServerEndpointRegistry {
    private val verifiedEndpointServerIds = ConcurrentHashMap<String, String>()

    fun record(baseUrl: String, serverId: String) {
        val cleanUrl = normalizeServerUrl(baseUrl)
        val cleanId = serverId.trim()
        if (cleanUrl.isNotBlank() && cleanId.isNotEmpty()) {
            verifiedEndpointServerIds[cleanUrl] = cleanId
        }
    }

    fun registerDecision(decision: DualEndpointProbeDecision.ResolvedServer) {
        listOfNotNull(decision.intranetResult, decision.extranetResult).forEach { result ->
            result.normalizedServerId?.takeIf { result.isReachable }?.let { record(result.url, it) }
        }
    }

    fun isVerifiedForServer(baseUrl: String, expectedServerId: String): Boolean {
        val cleanUrl = normalizeServerUrl(baseUrl)
        val cleanId = expectedServerId.trim()
        return cleanUrl.isNotBlank() && cleanId.isNotEmpty() && verifiedEndpointServerIds[cleanUrl] == cleanId
    }

    fun verifyMatchesBlocking(baseUrl: String, expectedServerId: String?, timeoutMs: Long = 1500L): Boolean {
        val cleanUrl = normalizeServerUrl(baseUrl).takeIf { it.isNotBlank() } ?: return false
        val expected = expectedServerId?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        verifiedEndpointServerIds[cleanUrl]?.let { return it == expected }
        val probe = NetworkProbe.probePingBlocking(cleanUrl, timeoutMs)
        val observedId = probe.normalizedServerId
        if (probe.isReachable && observedId != null) record(cleanUrl, observedId)
        return probe.isReachable && observedId == expected
    }

    fun clear() {
        verifiedEndpointServerIds.clear()
    }
}

