package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnTargetsTest {
    @Test
    fun forPackageAndPackageOfValidatePackageNames() {
        assertEquals("vpn:com.tailscale.ipn", VpnTargets.forPackage("com.tailscale.ipn"))
        assertEquals("com.tailscale.ipn", VpnTargets.packageOf("vpn:com.tailscale.ipn"))
        assertTrue(VpnTargets.isVpn("vpn:com.tailscale.ipn"))

        assertNull(VpnTargets.forPackage(""))
        assertNull(VpnTargets.forPackage("tun0"))
        assertNull(VpnTargets.packageOf("tun0"))
        assertNull(VpnTargets.packageOf("vpn:invalid"))
        assertFalse(VpnTargets.isVpn("sim_" + "a".repeat(64)))
    }

    @Test
    fun resolveHandlesSingleMissingAndAmbiguousInterfaces() {
        val map = mapOf(
            "vpn:com.tailscale.ipn" to listOf("tun1"),
            "vpn:com.example.dup" to listOf("tun2", "tun3")
        )
        assertEquals("tun1", VpnTargets.resolve("vpn:com.tailscale.ipn", map))
        assertNull(VpnTargets.resolve("vpn:com.other.vpn", map))
        assertNull(VpnTargets.resolve("vpn:com.example.dup", map))
        assertEquals("tun0", VpnTargets.resolve("tun0", map))
    }

    @Test
    fun resolveDynamicTargetDispatchesSimVpnAndPlainInterfaces() {
        val simKey = "sim_" + "a".repeat(64)
        val sims = mapOf(simKey to listOf("rmnet_data4"))
        val vpns = mapOf("vpn:com.tailscale.ipn" to listOf("tun1"))

        assertEquals("rmnet_data4", VpnTargets.resolveDynamicTarget(simKey, sims, vpns))
        assertEquals("tun1", VpnTargets.resolveDynamicTarget("vpn:com.tailscale.ipn", sims, vpns))
        assertEquals("wlan0", VpnTargets.resolveDynamicTarget("wlan0", sims, vpns))
    }

    @Test
    fun migrateMapValuesAndBackupsRewriteLegacyTunNamesOnlyWhenPersistentIdIsValid() {
        val migrations = mapOf("tun2" to "vpn:com.tailscale.ipn", "tun9" to "invalid")
        val rawRules = mapOf(
            "com.carriez.flutter_hbb" to "tun2",
            "uid_10568" to "tun2",
            "com.example.other" to "wlan0",
            "com.example.bad" to "tun9"
        )
        val migratedRules = VpnTargets.migrateMapValues(rawRules, migrations)
        assertEquals("vpn:com.tailscale.ipn", migratedRules["com.carriez.flutter_hbb"])
        assertEquals("vpn:com.tailscale.ipn", migratedRules["uid_10568"])
        assertEquals("wlan0", migratedRules["com.example.other"])
        assertEquals("tun9", migratedRules["com.example.bad"])

        val rawBackups = mapOf("tun2" to "wlan0", "wlan1" to "tun2")
        val migratedBackups = VpnTargets.migrateBackupMap(rawBackups, migrations)
        assertEquals("wlan0", migratedBackups["vpn:com.tailscale.ipn"])
        assertEquals("vpn:com.tailscale.ipn", migratedBackups["wlan1"])
    }
}
