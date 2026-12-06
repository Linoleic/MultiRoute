package com.multiroute.util

import com.multiroute.cellular.CellularTargets

/**
 * Package-scoped persistent identity for VPN tunnels (`vpn:<ownerPackage>`).
 *
 * Kernel `tunX` interface names are allocated dynamically (`tun0`, `tun1`, ...) on every
 * reconnect and are not stable across Wi-Fi/cellular switches or multi-VPN restarts.
 */
object VpnTargets {
    const val PREFIX = "vpn:"
    private const val MAX_PACKAGE_NAME_LENGTH = 192
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    fun forPackage(packageName: String?): String? {
        val trimmed = packageName?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_PACKAGE_NAME_LENGTH) return null
        if (!PACKAGE_NAME_REGEX.matches(trimmed)) return null
        return "$PREFIX$trimmed"
    }

    fun packageOf(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        if (!trimmed.startsWith(PREFIX)) return null
        val pkg = trimmed.substring(PREFIX.length)
        if (pkg.isEmpty() || pkg.length > MAX_PACKAGE_NAME_LENGTH) return null
        return pkg.takeIf { PACKAGE_NAME_REGEX.matches(it) }
    }

    fun isVpn(value: String): Boolean = packageOf(value) != null

    fun resolve(value: String, vpnInterfaces: Map<String, List<String>>): String? =
        if (isVpn(value)) vpnInterfaces[value]?.distinct()?.singleOrNull() else value

    fun resolveDynamicTarget(
        value: String,
        simInterfaces: Map<String, List<String>>,
        vpnInterfaces: Map<String, List<String>>
    ): String? = when {
        CellularTargets.isSim(value) -> CellularTargets.resolve(value, simInterfaces)
        isVpn(value) -> resolve(value, vpnInterfaces)
        else -> value
    }

    fun migrateMapValues(
        raw: Map<String, String>,
        ifaceToPersistentId: Map<String, String>
    ): Map<String, String> {
        if (raw.isEmpty() || ifaceToPersistentId.isEmpty()) return raw
        val updated = LinkedHashMap<String, String>(raw.size)
        for ((k, v) in raw) {
            val mapped = ifaceToPersistentId[v]?.takeIf(::isVpn) ?: v
            updated[k] = mapped
        }
        return updated
    }

    fun migrateBackupMap(
        raw: Map<String, String>,
        ifaceToPersistentId: Map<String, String>
    ): Map<String, String> {
        if (raw.isEmpty() || ifaceToPersistentId.isEmpty()) return raw
        val updated = LinkedHashMap<String, String>(raw.size)
        for ((k, v) in raw) {
            val newKey = ifaceToPersistentId[k]?.takeIf(::isVpn) ?: k
            val newVal = ifaceToPersistentId[v]?.takeIf(::isVpn) ?: v
            updated[newKey] = newVal
        }
        return ChannelFailoverResolver.sanitizeBackupMap(updated)
    }
}
