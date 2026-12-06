package com.multiroute.util

/** VPN client self-routing policy shared by channel selection and route application. */
internal object VpnRouteLoopGuard {
    private val knownVpnClientKeywords = listOf(
        "clash", "v2ray", "wireguard", "singbox", "nekobox", "shadowsocks",
        "tailscale", "zerotier", "openvpn"
    )

    /**
     * Returns true when routing [candidateUid] through a VPN would route the VPN client (or
     * another active VPN owner) into a VPN tunnel and risk a routing loopback.
     */
    fun shouldSkip(
        isVpn: Boolean,
        ownerUid: Int,
        candidateUid: Int,
        candidatePackageNames: Iterable<String>,
        vpnOwnerPackageNames: Iterable<String> = emptyList(),
        otherVpnOwnerUids: Set<Int> = emptySet(),
        otherVpnOwnerPackages: Set<String> = emptySet()
    ): Boolean {
        if (!isVpn) return false
        if (ownerUid > 0 && candidateUid == ownerUid) return true
        if (candidateUid > 0 && candidateUid in otherVpnOwnerUids) return true

        val candidatePackages = candidatePackageNames.toList()
        val ownerPackages = vpnOwnerPackageNames.toSet()
        val sameVpnPackage = candidatePackages.any { it in ownerPackages }
        val otherVpnPackage = otherVpnOwnerPackages.isNotEmpty() && candidatePackages.any { it in otherVpnOwnerPackages }
        val knownClient = candidatePackages.any { packageName ->
            knownVpnClientKeywords.any { keyword -> packageName.contains(keyword, ignoreCase = true) }
        }
        val candidateAppId = if (candidateUid > 0) candidateUid % 100000 else -1
        val sameAppId = ownerUid > 0 && candidateUid > 0 && ownerUid % 100000 == candidateAppId
        val matchesOtherAppId = candidateAppId > 0 && otherVpnOwnerUids.any { it > 0 && it % 100000 == candidateAppId }
        return knownClient ||
            (sameAppId && sameVpnPackage) ||
            (matchesOtherAppId && (otherVpnOwnerPackages.isEmpty() || otherVpnPackage))
    }
}
