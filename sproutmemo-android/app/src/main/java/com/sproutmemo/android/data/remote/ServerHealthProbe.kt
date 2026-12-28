package com.sproutmemo.android.data.remote

import android.net.Network
import android.net.NetworkCapabilities
import com.google.gson.Gson
import com.google.gson.JsonElement

/**
 * 重置作用域：仅清理当前用户 L3（退登/同服换号），或跨服务器全清 L3 并重置服务端目录状态。
 */
enum class ResetScope {
    USER_ONLY,
    FULL_SERVER_RESET
}

/**
 * 归一化服务器基地址（去首尾空格、去掉 `/api/v1` 及末尾斜杠；非空且缺协议时补全 `http://`）。
 */
fun normalizeServerUrl(raw: String?): String {
    var trimmed = raw?.trim()?.removeSuffix("/") ?: ""
    if (trimmed.isBlank()) return ""
    if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
        trimmed = "http://$trimmed"
    }
    trimmed = trimmed.removeSuffix("/")
    if (trimmed.endsWith("/api/v1", ignoreCase = true)) {
        trimmed = trimmed.substring(0, trimmed.length - "/api/v1".length).trim().removeSuffix("/")
    }
    return trimmed
}

/**
 * 单端 `/api/v1/ping` 探测结果。
 */
data class PingProbeResult(
    val url: String,
    val isReachable: Boolean,
    val serverId: String? = null,
    val httpCode: Int? = null,
    val errorMessage: String? = null
) {
    val normalizedServerId: String?
        get() = serverId?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * 严格解析 `/api/v1/ping` 响应体：必须为 HTTP 2xx 且 JSON 满足 `code == 200` 与 `data == "pong"`。
 * 绝不将 HTTP 401 或任意第三方 HTML/JSON 误判为健康。
 */
object PingResponseParser {
    fun parse(url: String, httpCode: Int, body: String?): PingProbeResult {
        val cleanUrl = normalizeServerUrl(url)
        if (httpCode !in 200..299) {
            return PingProbeResult(
                url = cleanUrl,
                isReachable = false,
                httpCode = httpCode,
                errorMessage = "HTTP $httpCode"
            )
        }
        if (body.isNullOrBlank()) {
            return PingProbeResult(
                url = cleanUrl,
                isReachable = false,
                httpCode = httpCode,
                errorMessage = "Empty ping body"
            )
        }
        return try {
            val element = Gson().fromJson(body, JsonElement::class.java)
            if (element == null || !element.isJsonObject) {
                return PingProbeResult(
                    url = cleanUrl,
                    isReachable = false,
                    httpCode = httpCode,
                    errorMessage = "Ping body is not a JSON object"
                )
            }
            val root = element.asJsonObject
            val code = root.get("code")?.takeIf { !it.isJsonNull }?.asInt
            val data = root.get("data")?.takeIf { !it.isJsonNull }?.asString
            val serverId = root.get("server_id")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
            if (code == 200 && data == "pong") {
                PingProbeResult(
                    url = cleanUrl,
                    isReachable = true,
                    serverId = serverId,
                    httpCode = httpCode
                )
            } else {
                PingProbeResult(
                    url = cleanUrl,
                    isReachable = false,
                    serverId = serverId,
                    httpCode = httpCode,
                    errorMessage = "Unexpected ping payload (code=$code, data=$data)"
                )
            }
        } catch (e: Exception) {
            PingProbeResult(
                url = cleanUrl,
                isReachable = false,
                httpCode = httpCode,
                errorMessage = e.message ?: "Invalid JSON"
            )
        }
    }
}

/**
 * 内外网双轨端点并发探测与 `server_id` 一致性仲裁结论。
 */
sealed interface DualEndpointProbeDecision {
    data class MismatchedEndpoints(
        val intranetResult: PingProbeResult,
        val extranetResult: PingProbeResult
    ) : DualEndpointProbeDecision

    data class ResolvedServer(
        val preferredUrl: String,
        val serverId: String,
        val intranetResult: PingProbeResult? = null,
        val extranetResult: PingProbeResult? = null
    ) : DualEndpointProbeDecision

    data class LegacyServerWithoutId(
        val preferredUrl: String,
        val intranetResult: PingProbeResult? = null,
        val extranetResult: PingProbeResult? = null
    ) : DualEndpointProbeDecision

    data class Unreachable(
        val intranetResult: PingProbeResult? = null,
        val extranetResult: PingProbeResult? = null
    ) : DualEndpointProbeDecision
}

fun evaluateDualEndpointProbe(
    intranetResult: PingProbeResult?,
    extranetResult: PingProbeResult?
): DualEndpointProbeDecision {
    val intraOk = intranetResult?.takeIf { it.isReachable }
    val extraOk = extranetResult?.takeIf { it.isReachable }

    if (intraOk == null && extraOk == null) {
        return DualEndpointProbeDecision.Unreachable(intranetResult, extranetResult)
    }

    if (intraOk != null && extraOk != null) {
        val intraId = intraOk.normalizedServerId
        val extraId = extraOk.normalizedServerId
        if (intraId != extraId) {
            return DualEndpointProbeDecision.MismatchedEndpoints(intraOk, extraOk)
        }
        return if (intraId != null) {
            DualEndpointProbeDecision.ResolvedServer(
                preferredUrl = intraOk.url,
                serverId = intraId,
                intranetResult = intranetResult,
                extranetResult = extranetResult
            )
        } else {
            DualEndpointProbeDecision.LegacyServerWithoutId(
                preferredUrl = intraOk.url,
                intranetResult = intranetResult,
                extranetResult = extranetResult
            )
        }
    }

    val singleOk = intraOk ?: extraOk!!
    val singleId = singleOk.normalizedServerId
    return if (singleId != null) {
        DualEndpointProbeDecision.ResolvedServer(
            preferredUrl = singleOk.url,
            serverId = singleId,
            intranetResult = intranetResult,
            extranetResult = extranetResult
        )
    } else {
        DualEndpointProbeDecision.LegacyServerWithoutId(
            preferredUrl = singleOk.url,
            intranetResult = intranetResult,
            extranetResult = extranetResult
        )
    }
}

/**
 * 登录提交前的会话归属锚点比对结果。
 */
sealed interface LoginAnchorDecision {
    data object CleanStart : LoginAnchorDecision
    data object SameSessionResume : LoginAnchorDecision
    data class ConflictRequiresReset(
        val resetScope: ResetScope,
        val previousUsername: String,
        val isServerChanged: Boolean,
        val isUserChanged: Boolean
    ) : LoginAnchorDecision
}

fun evaluateLoginAnchor(
    anchorServerId: String?,
    anchorUsername: String?,
    targetServerId: String?,
    inputUsername: String,
    previousKnownUrls: Set<String> = emptySet(),
    targetUrl: String = ""
): LoginAnchorDecision {
    val normAnchorServerId = anchorServerId?.trim()?.takeIf { it.isNotEmpty() }
    val normAnchorUser = anchorUsername?.trim()?.takeIf { it.isNotEmpty() }
    val normTargetServerId = targetServerId?.trim()?.takeIf { it.isNotEmpty() }
    val normInputUser = inputUsername.trim()
    val normTargetUrl = normalizeServerUrl(targetUrl)
    val normalizedKnownUrls = previousKnownUrls.map { normalizeServerUrl(it) }.filter { it.isNotEmpty() }.toSet()

    if (normAnchorUser == null && normAnchorServerId == null) {
        return LoginAnchorDecision.CleanStart
    }

    val isUserChanged = normAnchorUser != null && normAnchorUser != normInputUser
    val isServerChanged = when {
        normAnchorServerId != null && normTargetServerId != null -> normAnchorServerId != normTargetServerId
        normAnchorServerId != null && normTargetServerId == null -> true
        normAnchorServerId == null && normalizedKnownUrls.isNotEmpty() && normTargetUrl.isNotEmpty() -> {
            normTargetUrl !in normalizedKnownUrls
        }
        else -> false
    }

    if (!isServerChanged && !isUserChanged) {
        return LoginAnchorDecision.SameSessionResume
    }

    return LoginAnchorDecision.ConflictRequiresReset(
        resetScope = if (isServerChanged) ResetScope.FULL_SERVER_RESET else ResetScope.USER_ONLY,
        previousUsername = normAnchorUser.orEmpty(),
        isServerChanged = isServerChanged,
        isUserChanged = isUserChanged
    )
}

enum class NetworkTransportKind {
    NONE, WIFI, CELLULAR, ETHERNET, OTHER
}

data class NetworkSignature(
    val networkHandle: Long,
    val transport: NetworkTransportKind,
    val isVpn: Boolean,
    val isValidated: Boolean,
    val hasInternet: Boolean
)

fun shouldProcessNetworkSignature(
    previous: NetworkSignature?,
    current: NetworkSignature
): Boolean = previous == null || previous != current

fun shouldAllowRouteProbe(
    nowMs: Long,
    lastProbeAtMs: Long,
    cooldownMs: Long,
    bypassCooldown: Boolean
): Boolean {
    if (bypassCooldown) return true
    if (lastProbeAtMs <= 0L) return true
    return (nowMs - lastProbeAtMs) >= cooldownMs
}

fun extractNetworkSignature(network: Network, caps: NetworkCapabilities?): NetworkSignature {
    if (caps == null) {
        return NetworkSignature(0L, NetworkTransportKind.NONE, isVpn = false, isValidated = false, hasInternet = false)
    }
    val transport = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransportKind.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransportKind.CELLULAR
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransportKind.ETHERNET
        else -> NetworkTransportKind.OTHER
    }
    return NetworkSignature(
        networkHandle = network.networkHandle,
        transport = transport,
        isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    )
}

fun isCapabilitiesUnmeteredWifiOrEthernet(caps: NetworkCapabilities?): Boolean {
    if (caps == null) return false
    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
    val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    return isWifiOrEth && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

fun isPrivateNetworkAddress(url: String): Boolean {
    if (url.isBlank()) return false
    val host = url.trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .substringBefore("/")
        .substringBefore(":")
        .lowercase()
    if (host == "localhost" || host == "127.0.0.1" || host.endsWith(".local")) return true
    if (host.startsWith("192.168.") || host.startsWith("10.")) return true
    if (host.startsWith("172.")) {
        val parts = host.split(".")
        val second = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (second in 16..31) return true
    }
    return false
}
