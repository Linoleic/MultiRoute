package com.multiroute.hotspot

import com.multiroute.automation.applyHotspotUpstream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotCommandTest {
    private val previous = HotspotSettings(vpnShareTarget = "tun0", vpnKillSwitchEnabled = true)

    @Test fun stopNeedsAnIdentifiableDumpAndChecksOnlyRequestedTransport() {
        val state = listOf("Tether state:", "  ap_br_wlan2 - TetheredState - lastError = 0")
        assertEquals(true, HotspotClientParser.tetheringActive(state, TetherType.WIFI))
        assertEquals(false, HotspotClientParser.tetheringActive(state, TetherType.USB))
        assertEquals(false, HotspotClientParser.tetheringActive(listOf("Upstream wanted: false"), TetherType.WIFI))
        assertNull(HotspotClientParser.tetheringActive(emptyList(), TetherType.WIFI))
        assertNull(HotspotClientParser.tetheringActive(listOf("Tether state:", "vendor0 - TetheredState"), TetherType.WIFI))
    }

    @Test fun unconfirmedWriteKeepsVpnAndDoesNotApplyPolicies() = runBlocking {
        val result = applyHotspotUpstream(previous, "wlan0", null, false,
            { false }, { error("must not clear VPN") }, { error("must not apply") })
        assertFalse(result.ok)
        assertEquals("hotspot_upstream_failed", result.code)
    }

    @Test fun physicalReplacementIsConfirmedBeforeClearingVpn() = runBlocking {
        val steps = mutableListOf<String>()
        val result = applyHotspotUpstream(previous, "wlan0", null, null,
            { steps.add(it) },
            { assertEquals(previous.copy(vpnShareTarget = ""), it); steps.add("saved") },
            { assertTrue(it); steps.add("applied") })
        assertTrue(result.ok)
        assertEquals(listOf("wlan0", "saved", "applied"), steps)
    }

    @Test fun policyFailureIsReportedForPhysicalAndVpnTargets() = runBlocking {
        for (vpn in listOf(null, "tun1")) {
            var saved = previous
            val result = applyHotspotUpstream(previous, vpn ?: "wlan0", vpn, false,
                { check(vpn == null); true }, { saved = it; true }, { false })
            assertEquals(vpn.orEmpty(), saved.vpnShareTarget)
            assertFalse(saved.vpnKillSwitchEnabled)
            assertFalse(result.ok)
            assertEquals("hotspot_policy_failed", result.code)
        }
    }

    @Test fun failedCommitRestoresPreviousSettings() = runBlocking {
        val writes = mutableListOf<HotspotSettings>()
        val result = applyHotspotUpstream(previous, "tun1", "tun1", null,
            { error("physical must stay unchanged") }, { writes.add(it); it == previous }, { error("must not apply") })
        assertEquals(listOf(previous.copy(vpnShareTarget = "tun1"), previous), writes)
        assertEquals("hotspot_settings_failed", result.code)
    }
}
