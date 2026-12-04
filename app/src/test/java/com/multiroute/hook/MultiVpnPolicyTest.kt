package com.multiroute.hook

import com.multiroute.hook.MultiVpnPolicy.MultiVpnConfig
import com.multiroute.hook.MultiVpnPolicy.SlotRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiVpnPolicyTest {

    @Test
    fun parseAndEncodeConfigSanitizesPackages() {
        val encoded = MultiVpnPolicy.encodeConfig(
            MultiVpnConfig(
                enabled = true,
                secondaryPackages = setOf(
                    "com.tailscale.ipn",
                    "com.follow.clash",
                    "invalid pkg",
                    "singleword",
                    " com.follow.clash "
                )
            )
        )
        assertEquals("enabled=1\npackages=com.follow.clash,com.tailscale.ipn\n", encoded)

        val parsed = MultiVpnPolicy.parseConfig(encoded)
        assertTrue(parsed.enabled)
        assertEquals(setOf("com.follow.clash", "com.tailscale.ipn"), parsed.secondaryPackages)

        val empty = MultiVpnPolicy.parseConfig(null)
        assertFalse(empty.enabled)
        assertTrue(empty.secondaryPackages.isEmpty())
    }

    @Test
    fun resolvePrepareDecisionRoutesSecondaryRevocationLockdownAndAlwaysOn() {
        val config = MultiVpnConfig(enabled = true, secondaryPackages = setOf("com.tailscale.ipn"))

        // 1. Pre-consent check (old=pkg, new=null) -> SECONDARY_CREATE
        val preConsent = MultiVpnPolicy.resolvePrepareDecision(
            config = config,
            oldPackage = "com.tailscale.ipn",
            newPackage = null,
            lockdownEnabled = false,
            primaryAlwaysOnPackage = null,
            existingSecondaryPackages = emptySet()
        )
        assertEquals(SlotRoute.SECONDARY_CREATE, preConsent.route)
        assertEquals("com.tailscale.ipn", preConsent.targetPackage)

        // 2. Grant consent (old=null, new=pkg) -> SECONDARY_CREATE
        val grant = MultiVpnPolicy.resolvePrepareDecision(
            config = config,
            oldPackage = null,
            newPackage = "com.tailscale.ipn",
            lockdownEnabled = false,
            primaryAlwaysOnPackage = null,
            existingSecondaryPackages = emptySet()
        )
        assertEquals(SlotRoute.SECONDARY_CREATE, grant.route)
        assertEquals("com.tailscale.ipn", grant.targetPackage)

        // 3. Revocation of active secondary slot -> SECONDARY_EXISTING_ONLY even when disabled
        val revokeSecondary = MultiVpnPolicy.resolvePrepareDecision(
            config = MultiVpnConfig(enabled = false, secondaryPackages = emptySet()),
            oldPackage = "com.tailscale.ipn",
            newPackage = MultiVpnPolicy.LEGACY_VPN,
            lockdownEnabled = false,
            primaryAlwaysOnPackage = null,
            existingSecondaryPackages = setOf("com.tailscale.ipn")
        )
        assertEquals(SlotRoute.SECONDARY_EXISTING_ONLY, revokeSecondary.route)
        assertEquals("com.tailscale.ipn", revokeSecondary.targetPackage)

        // 4. Revocation of non-secondary -> PRIMARY
        val revokePrimary = MultiVpnPolicy.resolvePrepareDecision(
            config = config,
            oldPackage = "com.follow.clash",
            newPackage = MultiVpnPolicy.LEGACY_VPN,
            lockdownEnabled = false,
            primaryAlwaysOnPackage = null,
            existingSecondaryPackages = setOf("com.tailscale.ipn")
        )
        assertEquals(SlotRoute.PRIMARY, revokePrimary.route)

        // 5. Lockdown enabled -> always PRIMARY
        val lockdown = MultiVpnPolicy.resolvePrepareDecision(
            config = config,
            oldPackage = "com.tailscale.ipn",
            newPackage = null,
            lockdownEnabled = true,
            primaryAlwaysOnPackage = null,
            existingSecondaryPackages = setOf("com.tailscale.ipn")
        )
        assertEquals(SlotRoute.PRIMARY, lockdown.route)

        // 6. Primary Always-On matches secondary package -> PRIMARY
        val alwaysOn = MultiVpnPolicy.resolvePrepareDecision(
            config = config,
            oldPackage = "com.tailscale.ipn",
            newPackage = null,
            lockdownEnabled = false,
            primaryAlwaysOnPackage = "com.tailscale.ipn",
            existingSecondaryPackages = emptySet()
        )
        assertEquals(SlotRoute.PRIMARY, alwaysOn.route)
    }

    @Test
    fun resolveCallerSecondaryPackageAndStaleSlots() {
        val config = MultiVpnConfig(enabled = true, secondaryPackages = setOf("com.tailscale.ipn"))
        assertEquals(
            "com.tailscale.ipn",
            MultiVpnPolicy.resolveCallerSecondaryPackage(
                config = config,
                callerPackages = listOf("com.tailscale.ipn"),
                existingSecondaryPackages = emptySet(),
                lockdownEnabled = false,
                primaryAlwaysOnPackage = null
            )
        )
        assertNull(
            MultiVpnPolicy.resolveCallerSecondaryPackage(
                config = config,
                callerPackages = listOf("com.follow.clash"),
                existingSecondaryPackages = setOf("com.tailscale.ipn"),
                lockdownEnabled = false,
                primaryAlwaysOnPackage = null
            )
        )
        assertEquals(
            setOf("com.wireguard.android"),
            MultiVpnPolicy.computeStaleSecondaryPackages(
                config = config,
                existingSecondaryPackages = setOf("com.tailscale.ipn", "com.wireguard.android")
            )
        )
        assertEquals(
            setOf("com.tailscale.ipn", "com.wireguard.android"),
            MultiVpnPolicy.computeStaleSecondaryPackages(
                config = MultiVpnConfig(enabled = false, secondaryPackages = setOf("com.tailscale.ipn")),
                existingSecondaryPackages = setOf("com.tailscale.ipn", "com.wireguard.android")
            )
        )
    }
}
