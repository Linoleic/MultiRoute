package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnHidePolicyTest {

    @Test
    fun encodeAndParseRoundTripSanitizesInvalidEntries() {
        val encoded = VpnHidePolicy.encodeConfig(
            VpnHidePolicy.VpnHideConfig(
                enabled = true,
                packages = setOf("com.example.bank", "invalid pkg", "com.multiroute.probe", "com.example.bank"),
                uids = setOf(1000, 10528, 99901000, 99910528, 0)
            )
        )
        assertEquals(
            "enabled=1\npackages=com.example.bank,com.multiroute.probe\nuids=10528,99910528\n",
            encoded
        )

        val parsed = VpnHidePolicy.parseConfig(encoded)
        assertTrue(parsed.enabled)
        assertEquals(setOf("com.example.bank", "com.multiroute.probe"), parsed.packages)
        assertEquals(setOf(10528, 99910528), parsed.uids)
    }

    @Test
    fun shouldHideForUidProtectsSystemSelfAndVpnOwners() {
        val config = VpnHidePolicy.VpnHideConfig(
            enabled = true,
            packages = setOf("com.multiroute.probe", "io.github.linoleic.multiroute", "com.follow.clash"),
            uids = setOf(10528, 10251)
        )
        assertFalse(
            VpnHidePolicy.shouldHideForUid(config.copy(enabled = false), 10528, "io.github.linoleic.multiroute", emptySet()) {
                arrayOf("com.multiroute.probe")
            }
        )
        // System UIDs across user 0 and XSpace 999
        assertFalse(
            VpnHidePolicy.shouldHideForUid(config, 1000, "io.github.linoleic.multiroute", emptySet()) {
                arrayOf("android.uid.system")
            }
        )
        assertFalse(
            VpnHidePolicy.shouldHideForUid(config, 99901000, "io.github.linoleic.multiroute", emptySet()) {
                arrayOf("android.uid.system")
            }
        )
        // MultiRoute self-protection
        assertFalse(
            VpnHidePolicy.shouldHideForUid(config, 10400, "io.github.linoleic.multiroute", emptySet()) {
                arrayOf("io.github.linoleic.multiroute")
            }
        )
        // Active VPN owner protection
        assertFalse(
            VpnHidePolicy.shouldHideForUid(config, 10251, "io.github.linoleic.multiroute", setOf(10251)) {
                arrayOf("com.follow.clash")
            }
        )
        // Target app UID & XSpace clone UID match
        assertTrue(
            VpnHidePolicy.shouldHideForUid(config, 10528, "io.github.linoleic.multiroute", setOf(10251)) {
                arrayOf("com.multiroute.probe")
            }
        )
        assertTrue(
            VpnHidePolicy.shouldHideForUid(config, 99910528, "io.github.linoleic.multiroute", setOf(10251)) {
                arrayOf("com.multiroute.probe")
            }
        )
    }

    @Test
    fun shouldSuppressVpnCallbackOnlyForExplicitVpnOrNonNotVpnNonDefaultRequests() {
        assertFalse(VpnHidePolicy.shouldSuppressVpnCallback(isDefaultRequest = true, requestHasVpnTransport = false, requestHasNotVpnCapability = false))
        assertFalse(VpnHidePolicy.shouldSuppressVpnCallback(isDefaultRequest = false, requestHasVpnTransport = false, requestHasNotVpnCapability = true))
        assertTrue(VpnHidePolicy.shouldSuppressVpnCallback(isDefaultRequest = false, requestHasVpnTransport = true, requestHasNotVpnCapability = true))
        assertTrue(VpnHidePolicy.shouldSuppressVpnCallback(isDefaultRequest = false, requestHasVpnTransport = false, requestHasNotVpnCapability = false))
    }

    @Test
    fun filterAllNetworkIdsHandlesVpnRoutedAndBypassedApps() {
        val all = listOf(101, 108, 118, 120)
        // App routed through VPN 118 (underlying 108)
        assertEquals(
            listOf(101, 118),
            VpnHidePolicy.filterAllNetworkIds(
                allNetIds = all,
                vpnNetIds = setOf(118, 120),
                activeNetId = 118,
                underlyingNetIds = setOf(108)
            )
        )
        // App bypassed to physical 108
        assertEquals(
            listOf(101, 108),
            VpnHidePolicy.filterAllNetworkIds(
                allNetIds = all,
                vpnNetIds = setOf(118, 120),
                activeNetId = 108,
                underlyingNetIds = setOf(108)
            )
        )
    }
}
