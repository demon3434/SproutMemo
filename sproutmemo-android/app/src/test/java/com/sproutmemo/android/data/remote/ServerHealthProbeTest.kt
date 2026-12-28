package com.sproutmemo.android.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerHealthProbeTest {

    @Test
    fun pingResponseParser_strictlyValidatesPongAndExtractsServerId() {
        val valid = PingResponseParser.parse(
            url = "http://192.168.7.186:8070/",
            httpCode = 200,
            body = """{"code":200,"msg":"success","data":"pong","server_id":"srv-186"}"""
        )
        assertTrue(valid.isReachable)
        assertEquals("srv-186", valid.normalizedServerId)
        assertEquals("http://192.168.7.186:8070", valid.url)

        val legacy = PingResponseParser.parse(
            url = "http://192.168.7.186:8070",
            httpCode = 200,
            body = """{"code":200,"msg":"success","data":"pong"}"""
        )
        assertTrue(legacy.isReachable)
        assertEquals(null, legacy.normalizedServerId)

        // Never treat HTTP 401 or arbitrary HTML as healthy
        val unauthorized = PingResponseParser.parse(
            url = "http://192.168.7.2:8080",
            httpCode = 401,
            body = """{"detail":"Unauthorized"}"""
        )
        assertFalse(unauthorized.isReachable)

        val htmlResp = PingResponseParser.parse(
            url = "http://192.168.7.2:8080",
            httpCode = 200,
            body = "<html><body>Nginx welcome</body></html>"
        )
        assertFalse(htmlResp.isReachable)
    }

    @Test
    fun evaluateDualEndpointProbe_blocksMismatchAndResolvesConsistent() {
        val intra186 = PingProbeResult("http://192.168.7.186:8070", isReachable = true, serverId = "srv-186")
        val extra194 = PingProbeResult("https://memo.194.example", isReachable = true, serverId = "srv-194")
        val mismatch = evaluateDualEndpointProbe(intra186, extra194)
        assertTrue(mismatch is DualEndpointProbeDecision.MismatchedEndpoints)

        val extra186 = PingProbeResult("https://memo.186.example", isReachable = true, serverId = "srv-186")
        val resolved = evaluateDualEndpointProbe(intra186, extra186)
        assertTrue(resolved is DualEndpointProbeDecision.ResolvedServer)
        resolved as DualEndpointProbeDecision.ResolvedServer
        assertEquals("http://192.168.7.186:8070", resolved.preferredUrl)
        assertEquals("srv-186", resolved.serverId)

        val legacyIntra = PingProbeResult("http://192.168.7.10:8080", isReachable = true, serverId = null)
        val mixedLegacy = evaluateDualEndpointProbe(legacyIntra, extra186)
        assertTrue(mixedLegacy is DualEndpointProbeDecision.MismatchedEndpoints)

        val bothLegacy = evaluateDualEndpointProbe(legacyIntra, null)
        assertTrue(bothLegacy is DualEndpointProbeDecision.LegacyServerWithoutId)

        val unreachable = evaluateDualEndpointProbe(
            PingProbeResult("http://192.168.7.10:8080", isReachable = false),
            null
        )
        assertTrue(unreachable is DualEndpointProbeDecision.Unreachable)
    }

    @Test
    fun evaluateLoginAnchor_distinguishesCleanResumeUserAndServerChange() {
        assertEquals(
            LoginAnchorDecision.CleanStart,
            evaluateLoginAnchor(null, null, "srv-186", "alice")
        )

        assertEquals(
            LoginAnchorDecision.SameSessionResume,
            evaluateLoginAnchor("srv-186", "alice", "srv-186", "alice")
        )

        val userChanged = evaluateLoginAnchor("srv-186", "alice", "srv-186", "bob")
        assertTrue(userChanged is LoginAnchorDecision.ConflictRequiresReset)
        userChanged as LoginAnchorDecision.ConflictRequiresReset
        assertEquals(ResetScope.USER_ONLY, userChanged.resetScope)
        assertTrue(userChanged.isUserChanged)
        assertFalse(userChanged.isServerChanged)

        val serverChanged = evaluateLoginAnchor("srv-194", "alice", "srv-186", "alice")
        assertTrue(serverChanged is LoginAnchorDecision.ConflictRequiresReset)
        serverChanged as LoginAnchorDecision.ConflictRequiresReset
        assertEquals(ResetScope.FULL_SERVER_RESET, serverChanged.resetScope)
        assertTrue(serverChanged.isServerChanged)
        assertFalse(serverChanged.isUserChanged)
    }

    @Test
    fun networkSignatureAndCooldown_preventDuplicateProbing() {
        val sig1 = NetworkSignature(10L, NetworkTransportKind.WIFI, isVpn = false, isValidated = true, hasInternet = true)
        val sig1Dup = NetworkSignature(10L, NetworkTransportKind.WIFI, isVpn = false, isValidated = true, hasInternet = true)
        val sigCell = NetworkSignature(11L, NetworkTransportKind.CELLULAR, isVpn = false, isValidated = true, hasInternet = true)

        assertTrue(shouldProcessNetworkSignature(null, sig1))
        assertFalse(shouldProcessNetworkSignature(sig1, sig1Dup))
        assertTrue(shouldProcessNetworkSignature(sig1, sigCell))

        assertTrue(shouldAllowRouteProbe(10_000L, 0L, 10_000L, bypassCooldown = false))
        assertFalse(shouldAllowRouteProbe(15_000L, 10_000L, 10_000L, bypassCooldown = false))
        assertTrue(shouldAllowRouteProbe(20_000L, 10_000L, 10_000L, bypassCooldown = false))
        assertTrue(shouldAllowRouteProbe(12_000L, 10_000L, 10_000L, bypassCooldown = true))
    }
}

