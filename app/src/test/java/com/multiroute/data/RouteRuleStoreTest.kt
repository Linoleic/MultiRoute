package com.multiroute.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteRuleStoreTest {
    @Test fun migrationChangesOnlyRulesAndIsIdempotent() {
        val vpn = "vpn:com.example.vpn"
        val mapping = mapOf("tun0" to vpn, "tun1" to "invalid")
        val entries = mapOf(
            "com.example.app" to "tun0",
            "com.example.app@999" to "tun0",
            "uid_10001" to "tun0",
            "uid_bad" to "tun0",
            "dual_wifi_last_pass" to "tun0",
            "com.example.other" to "tun1",
            "uid_10002" to 42
        )
        val changes = legacyVpnRuleChanges(entries, mapping)
        assertEquals(mapOf("com.example.app" to vpn, "com.example.app@999" to vpn, "uid_10001" to vpn), changes)
        assertTrue(legacyVpnRuleChanges(entries + changes, mapping).isEmpty())
    }
}
