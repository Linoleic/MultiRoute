package com.multiroute.hook

/**
 * Pure policy, config serialization, and network-view filtering helpers for zero-injection
 * per-app Android VPN hiding in `system_server`.
 *
 * Kept free of Android / LibXposed framework APIs so every branch is unit-testable on the JVM.
 */
internal object VpnHidePolicy {
    const val CONFIG_PATH = "/data/system/multiroute_vpn_hide"

    data class VpnHideConfig(
        val enabled: Boolean = false,
        val packages: Set<String> = emptySet(),
        val uids: Set<Int> = emptySet()
    )

    fun isValidPackageName(pkg: String): Boolean = MultiVpnPolicy.isValidPackageName(pkg)

    /**
     * Only regular app UIDs (including secondary / XSpace users such as 999xxxx) may hide VPN state.
     * Root, system, shell, and network_stack UIDs (< 10000 within any user) are always protected.
     */
    fun isAppUid(uid: Int): Boolean = uid >= 10_000 && (uid % 100_000) >= 10_000

    fun parseConfig(raw: String?): VpnHideConfig {
        if (raw.isNullOrBlank()) return VpnHideConfig()
        var enabled = false
        val packages = sortedSetOf<String>()
        val uids = sortedSetOf<Int>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val idx = trimmed.indexOf('=')
            if (idx <= 0) continue
            val key = trimmed.substring(0, idx).trim()
            val value = trimmed.substring(idx + 1).trim()
            when (key) {
                "enabled" -> enabled = value == "1" || value.equals("true", ignoreCase = true)
                "packages" -> {
                    for (token in value.split(',')) {
                        val pkg = token.trim()
                        if (isValidPackageName(pkg)) {
                            packages.add(pkg)
                        }
                    }
                }
                "uids" -> {
                    for (token in value.split(',')) {
                        val uid = token.trim().toIntOrNull()
                        if (uid != null && isAppUid(uid)) {
                            uids.add(uid)
                        }
                    }
                }
            }
        }
        return VpnHideConfig(
            enabled = enabled,
            packages = packages,
            uids = uids
        )
    }

    fun encodeConfig(config: VpnHideConfig): String {
        val validPackages = config.packages
            .map { it.trim() }
            .filter(::isValidPackageName)
            .distinct()
            .sorted()
        val validUids = config.uids
            .filter(::isAppUid)
            .distinct()
            .sorted()
        val enabledFlag = if (config.enabled) "1" else "0"
        return "enabled=$enabledFlag\npackages=${validPackages.joinToString(",")}\nuids=${validUids.joinToString(",")}\n"
    }

    fun shouldHideForUid(
        config: VpnHideConfig,
        uid: Int,
        selfPackage: String,
        vpnOwnerUids: Set<Int>,
        packagesForUid: () -> Array<String>?
    ): Boolean {
        if (!config.enabled || !isAppUid(uid)) return false
        if (uid in vpnOwnerUids) return false
        if (config.packages.isEmpty() && config.uids.isEmpty()) return false

        val pkgs = packagesForUid().orEmpty()
        if (selfPackage.isNotBlank() && pkgs.any { it == selfPackage }) {
            return false
        }
        if (uid in config.uids) return true
        return pkgs.any { it in config.packages }
    }

    /**
     * Explicit non-default requests targeting VPN (or omitting `NET_CAPABILITY_NOT_VPN`) are
     * suppressed for hidden UIDs so VPN-detection NetworkCallbacks never fire.
     */
    fun shouldSuppressVpnCallback(
        isDefaultRequest: Boolean,
        requestHasVpnTransport: Boolean,
        requestHasNotVpnCapability: Boolean
    ): Boolean = !isDefaultRequest && (requestHasVpnTransport || !requestHasNotVpnCapability)

    /**
     * Filters `ConnectivityService.getAllNetworks()` for a hidden UID:
     * - If the UID's active network is a VPN, keep that active VPN network (its Capabilities and
     *   LinkProperties are masked to physical) while dropping other VPNs and its underlying physical
     *   networks so `activeNetwork` remains inside `allNetworks` without duplicate entries and
     *   `Network.bindSocket()` cannot accidentally bypass the VPN.
     * - Otherwise (e.g. bypassed app), drop all VPN networks.
     */
    fun filterAllNetworkIds(
        allNetIds: List<Int>,
        vpnNetIds: Set<Int>,
        activeNetId: Int?,
        underlyingNetIds: Set<Int>
    ): List<Int> {
        if (vpnNetIds.isEmpty()) return allNetIds
        return if (activeNetId != null && activeNetId in vpnNetIds) {
            allNetIds.filter { netId ->
                when (netId) {
                    activeNetId -> true
                    in vpnNetIds -> false
                    in underlyingNetIds -> false
                    else -> true
                }
            }
        } else {
            allNetIds.filter { it !in vpnNetIds }
        }
    }
}
