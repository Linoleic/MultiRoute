package com.multiroute.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnRouteLoopGuardTest {
    @Test
    fun exactPositiveOwnerUidIsSkipped() {
        assertTrue(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 10532,
                candidateUid = 10532,
                candidatePackageNames = listOf("org.example.client")
            )
        )
    }

    @Test
    fun ordinaryAppIsNotSkippedForMatchingAppIdAlone() {
        assertFalse(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 10532,
                candidateUid = 99910532,
                candidatePackageNames = listOf("org.example.ordinary"),
                vpnOwnerPackageNames = listOf("org.example.vpn")
            )
        )
    }

    @Test
    fun sameVpnPackagePreservesCrossUserAppIdSafety() {
        assertTrue(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 10532,
                candidateUid = 99910532,
                candidatePackageNames = listOf("org.example.vpn", "org.example.companion"),
                vpnOwnerPackageNames = listOf("org.example.vpn")
            )
        )
    }

    @Test
    fun knownVpnClientNameIsSkippedOnVpnRoute() {
        assertTrue(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 20001,
                candidateUid = 20555,
                candidatePackageNames = listOf("com.example.SingBoxClient")
            )
        )
    }

    @Test
    fun knownVpnClientNameIsNotSkippedForNonVpnRoute() {
        assertFalse(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = false,
                ownerUid = 20001,
                candidateUid = 20555,
                candidatePackageNames = listOf("com.example.clash")
            )
        )
    }

    @Test
    fun otherActiveVpnOwnerAndCloneUidsAreMutuallyExcluded() {
        assertTrue(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 10251,
                candidateUid = 10569,
                candidatePackageNames = listOf("com.tailscale.ipn"),
                vpnOwnerPackageNames = listOf("com.clash.meta"),
                otherVpnOwnerUids = setOf(10569, 10888),
                otherVpnOwnerPackages = setOf("com.tailscale.ipn", "org.example.wg")
            )
        )
        assertTrue(
            VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = 10251,
                candidateUid = 99910888,
                candidatePackageNames = listOf("org.example.wg"),
                vpnOwnerPackageNames = listOf("com.clash.meta"),
                otherVpnOwnerUids = setOf(10569, 10888),
                otherVpnOwnerPackages = setOf("com.tailscale.ipn", "org.example.wg")
            )
        )
    }
}
