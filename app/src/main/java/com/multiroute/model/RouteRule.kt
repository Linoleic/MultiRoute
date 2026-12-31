package com.multiroute.model

import android.graphics.drawable.Drawable

const val CHANNEL_DEFAULT = "default"
const val CHANNEL_BLOCK = "policy:block"
const val CHANNEL_WIFI_ONLY = "policy:wifi_only"
const val CHANNEL_VPN_ONLY = "policy:vpn_only"

object PolicyTargets {
    /** Published into `rules_cache` for blocked UIDs so VPN hooks exclude them without pinning cellular. */
    const val RULE_CACHE_BLOCKED_TARGET = "blocked"

    fun isBlock(target: String?): Boolean = target == CHANNEL_BLOCK
    fun isWifiOnly(target: String?): Boolean = target == CHANNEL_WIFI_ONLY
    fun isVpnOnly(target: String?): Boolean = target == CHANNEL_VPN_ONLY
    fun isPolicyTarget(target: String?): Boolean = isBlock(target) || isWifiOnly(target) || isVpnOnly(target)

    /** Tapping an already-selected quick policy tile restores [CHANNEL_DEFAULT]. */
    fun toggleSelection(currentTarget: String?, policyTarget: String): String =
        if (currentTarget == policyTarget) CHANNEL_DEFAULT else policyTarget
}

data class NetworkChannel(
    val id: String,                // Persistent target: device-scoped SIM key when available, otherwise interfaceName
    val interfaceName: String,     // Kernel interface name (e.g. "wlan0")
    val transportType: String,
    val shortName: String,         // Short label: "wlan0" or "wlan0 (SSID)"
    val ssid: String? = null,      // Wi-Fi network SSID (e.g. "H3C_CA202C", "Hpkt")
    val frequencyMhz: Int = 0,     // Wi-Fi frequency in MHz (0 = unknown); band/channel are derived from it
    val ipAddress: String?,        // Primary IPv4/IPv6 address
    val allIpAddresses: List<String> = emptyList(), // All assigned IPv4 / IPv6 addresses
    val gateway: String? = null,   // Default gateway / route address
    val dnsServers: List<String> = emptyList(),     // DNS server IP addresses
    val domains: String? = null,   // Search domain
    val mtu: Int = 0,              // Interface MTU
    val downlinkBps: Int = 0,      // System-estimated downstream bandwidth in Kbps
    val uplinkBps: Int = 0,        // System-estimated upstream bandwidth in Kbps
    val wifiRxLinkSpeedMbps: Int = 0, // Wi-Fi negotiated PHY receive rate in Mbps
    val wifiTxLinkSpeedMbps: Int = 0, // Wi-Fi negotiated PHY transmit rate in Mbps
    val isMetered: Boolean = false,// Whether network is metered
    val isDefault: Boolean = false,
    val isValidated: Boolean = true,
    val isHotspot: Boolean = false,
    val isVpn: Boolean = false,
    val vpnOwnerUid: Int = -1,
    val vpnOwnerPackage: String? = null,
    val vpnAppLabel: String? = null,
    val underlyingIface: String? = null,
    val vpnHttpProxy: String? = null,
    val vpnRoutePrefixes: List<String> = emptyList(),
    val vpnHasDefaultRoute: Boolean = false,
    val cellularLabel: String? = null,
    val subscriptionKey: String? = null,
    val subscriptionId: Int = -1,
    val cellularSlot: Int = -1,
    val isDefaultDataSim: Boolean = false,
    val cellularRestricted: Boolean = false,
    val interfaceIndex: Int = -1   // Kernel ifindex when known (used to detect same-name VPN rebuilds)
)

data class AppItem(
    val packageName: String,
    val appName: String,
    val icon: Drawable?,
    val uid: Int = -1,
    val targetChannelId: String,   // CHANNEL_DEFAULT or NetworkChannel.id
    val isSystemApp: Boolean,
    /** 0 = primary user; other values are OEM clone spaces / work profiles (Xiaomi XSpace = 999). */
    val userId: Int = 0,
    val ipv6Disabled: Boolean = false,
    val internetBlocked: Boolean = false
) {
    /**
     * Stable identity in the rule store. A clone-space install of the same package gets its own key
     * (`pkg@999`), so the clone and the primary install can be routed to different channels.
     */
    val ruleKey: String get() = com.multiroute.util.RouteRuleBuilder.ruleKey(packageName, userId)
}
