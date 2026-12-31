package com.star.schedule.integration.wakeup

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeUpProxyProbeTest {

    @Test
    fun parse_validOkAndRetryPayloads() {
        val ok = WakeUpProxyProbeParser.parse(
            """{"status":"ok","proxyVersion":2,"coldStart":true,"sourceStatus":"ok"}""",
        )
        assertEquals(
            WakeUpProxyProbeReply(
                isRetry = false,
                proxyVersion = 2,
                coldStart = true,
                sourceStatus = WakeUpSourceAccessStatus.Ok,
            ),
            ok,
        )

        val retry = WakeUpProxyProbeParser.parse(
            """{"status":"retry","proxyVersion":2,"coldStart":false,"sourceStatus":"unknown"}""",
        )
        assertEquals(
            WakeUpProxyProbeReply(
                isRetry = true,
                proxyVersion = 2,
                coldStart = false,
                sourceStatus = WakeUpSourceAccessStatus.Unknown,
            ),
            retry,
        )
    }

    @Test
    fun parse_rejectsMalformedOrUnknownPayloads() {
        assertNull(WakeUpProxyProbeParser.parse(null))
        assertNull(WakeUpProxyProbeParser.parse(""))
        assertNull(WakeUpProxyProbeParser.parse("{}"))
        assertNull(WakeUpProxyProbeParser.parse("""{"status":"unknown","proxyVersion":2}"""))
        assertNull(WakeUpProxyProbeParser.parse("""{"status":"ok","proxyVersion":0}"""))
        assertNull(WakeUpProxyProbeParser.parse("not-json"))
    }

    @Test
    fun resolveQuickState_coversAllStatesWithoutSignatureCheck() {
        assertEquals(
            WakeUpProxyState.NotInstalled,
            WakeUpProxyProbeParser.resolveQuickState(
                packageInstalled = false,
                looksLikeOurProxyPackage = false,
                probeReply = null,
                legacyHasInitResponded = false,
            ),
        )

        val normal = WakeUpProxyProbeParser.resolveQuickState(
            packageInstalled = true,
            looksLikeOurProxyPackage = false,
            probeReply = WakeUpProxyProbeReply(
                isRetry = false,
                proxyVersion = 2,
                coldStart = true,
                sourceStatus = WakeUpSourceAccessStatus.Ok,
            ),
            legacyHasInitResponded = false,
        )
        assertEquals(WakeUpProxyState.Normal(proxyVersion = 2), normal)
        assertTrue(normal.canToggleSimulation)

        val updateFromOldProbe = WakeUpProxyProbeParser.resolveQuickState(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeReply = WakeUpProxyProbeReply(
                isRetry = false,
                proxyVersion = 1,
                coldStart = false,
                sourceStatus = WakeUpSourceAccessStatus.Ok,
            ),
            legacyHasInitResponded = false,
        )
        assertEquals(
            WakeUpProxyState.UpdateAvailable(installedVersion = 1, expectedVersion = 2),
            updateFromOldProbe,
        )
        assertTrue(updateFromOldProbe.canToggleSimulation)

        val updateFromLegacyProxy = WakeUpProxyProbeParser.resolveQuickState(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeReply = null,
            legacyHasInitResponded = true,
        )
        assertEquals(
            WakeUpProxyState.UpdateAvailable(installedVersion = 1, expectedVersion = 2),
            updateFromLegacyProxy,
        )
        assertTrue(updateFromLegacyProxy.canToggleSimulation)

        val blocked = WakeUpProxyProbeParser.resolveQuickState(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeReply = null,
            legacyHasInitResponded = false,
        )
        assertEquals(WakeUpProxyState.AssociatedLaunchBlocked(), blocked)
        assertTrue(blocked.canToggleSimulation)

        val mismatch = WakeUpProxyProbeParser.resolveQuickState(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeReply = WakeUpProxyProbeReply(
                isRetry = false,
                proxyVersion = 2,
                coldStart = false,
                sourceStatus = WakeUpSourceAccessStatus.PermissionDenied,
            ),
            legacyHasInitResponded = false,
        )
        assertEquals(WakeUpProxyState.PermissionMismatch(proxyVersion = 2), mismatch)
        assertFalse(mismatch.canToggleSimulation)
        assertTrue(mismatch.isConflict)

        assertEquals(
            WakeUpProxyState.Conflict,
            WakeUpProxyProbeParser.resolveQuickState(
                packageInstalled = true,
                looksLikeOurProxyPackage = false,
                probeReply = null,
                legacyHasInitResponded = false,
            ),
        )
    }

    @Test
    fun inspectWithColdStartVerification_retriesAfterRunningProcessReturnsRetry() = runTest {
        val replies = ArrayDeque(
            listOf(
                WakeUpProxyProbeReply(
                    isRetry = true,
                    proxyVersion = 2,
                    coldStart = false,
                    sourceStatus = WakeUpSourceAccessStatus.Unknown,
                ),
                WakeUpProxyProbeReply(
                    isRetry = false,
                    proxyVersion = 2,
                    coldStart = true,
                    sourceStatus = WakeUpSourceAccessStatus.Ok,
                ),
            ),
        )
        val waited = mutableListOf<Long>()
        val result = WakeUpProxyProbeParser.inspectWithColdStartVerification(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeCold = { replies.removeFirstOrNull() },
            probeNormal = { null },
            probeLegacyHasInit = { false },
            delayMs = { waited += it },
            retryDelayMs = 700L,
        )
        assertEquals(WakeUpProxyState.Normal(proxyVersion = 2), result)
        assertEquals(listOf(700L), waited)
    }

    @Test
    fun inspectWithColdStartVerification_reportsBlockedWhenColdWakeupFailsAfterRetry() = runTest {
        val replies = ArrayDeque<WakeUpProxyProbeReply?>(
            listOf(
                WakeUpProxyProbeReply(
                    isRetry = true,
                    proxyVersion = 2,
                    coldStart = false,
                    sourceStatus = WakeUpSourceAccessStatus.Unknown,
                ),
                null,
            ),
        )
        val result = WakeUpProxyProbeParser.inspectWithColdStartVerification(
            packageInstalled = true,
            looksLikeOurProxyPackage = true,
            probeCold = { replies.removeFirstOrNull() },
            probeNormal = { null },
            probeLegacyHasInit = { false },
            delayMs = {},
        )
        assertEquals(WakeUpProxyState.AssociatedLaunchBlocked(proxyVersion = 2), result)
        assertTrue(result.canToggleSimulation)
    }
}
