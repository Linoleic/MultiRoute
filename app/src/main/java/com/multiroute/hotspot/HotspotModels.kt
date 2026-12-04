package com.multiroute.hotspot

/**
 * Tethering downstream transport types mapped to Android's `TetheringManager` integer constants.
 */
enum class TetherType(val wireName: String, val androidType: Int) {
    WIFI("wifi", 0),
    USB("usb", 1),
    BLUETOOTH("bluetooth", 2),
    ETHERNET("ethernet", 5)
}

/**
 * One active downstream tethered interface with optional IPv4 gateway & CIDR subnet.
 */
data class TetheredInterface(
    val iface: String,
    val type: TetherType,
    val ipv4Gateway: String? = null,
    val ipv4Subnet: String? = null
)

/**
 * SoftAP configuration matching `android.net.wifi.SoftApConfiguration` fields.
 */
data class SoftApConfig(
    val ssid: String,
    val passphrase: String,
    val securityType: Int,
    val bands: List<Int>,
    val hiddenSsid: Boolean = false,
    val autoShutdownEnabled: Boolean = true,
    val shutdownTimeoutMillis: Long = -1L,
    val maxNumberOfClients: Int = 0
) {
    companion object {
        const val SECURITY_OPEN = 0
        const val SECURITY_WPA2_PSK = 1
        const val SECURITY_WPA3_SAE_TRANSITION = 2
        const val SECURITY_WPA3_SAE = 3

        const val BAND_2GHZ = 1
        const val BAND_5GHZ = 2
        const val BAND_ANY_2_5 = BAND_2GHZ or BAND_5GHZ
        const val BAND_6GHZ = 4

        const val DEFAULT_SHUTDOWN_TIMEOUT_MILLIS = -1L
        const val MIN_SHUTDOWN_TIMEOUT_MINUTES = 1
        const val MAX_SHUTDOWN_TIMEOUT_MINUTES = 1440

        fun isValidSsid(ssid: String): Boolean =
            ssid.isNotBlank() && ssid.toByteArray(Charsets.UTF_8).size in 1..32

        fun isValidPassphrase(securityType: Int, passphrase: String): Boolean =
            securityType == SECURITY_OPEN || passphrase.length in 8..63
    }
}

/**
 * Hardware/platform SoftAP capabilities reported by `cmd wifi get-softap-supported-features`.
 */
data class SoftApCapabilities(
    val wpa3Supported: Boolean = false,
    val bridgedApSupported: Boolean = false,
    val acsSupported: Boolean = false
)

/**
 * A client device observed on an active tethered downstream interface.
 */
data class HotspotClient(
    val mac: String,
    val ipv4: String? = null,
    val ipv6Addresses: List<String> = emptyList(),
    val hostname: String? = null,
    val iface: String,
    val tetherType: TetherType = TetherType.WIFI,
    val state: String = "REACHABLE",
    val signalDbm: Int? = null,
    val txBitrateMbps: Float? = null,
    val rxBitrateMbps: Float? = null,
    val isOnline: Boolean = true
)

/**
 * Persisted per-client policy keyed by normalized MAC address.
 */
data class HotspotClientPolicy(
    val mac: String,
    val blocked: Boolean = false,
    val routeTarget: String = "default",
    val alias: String = ""
) {
    fun isMeaningful(): Boolean =
        blocked || (routeTarget.isNotBlank() && routeTarget != "default") || alias.isNotBlank()
}

/**
 * Per-client traffic counters and instantaneous speeds (client perspective: rx = download, tx = upload).
 */
data class HotspotClientTraffic(
    val mac: String,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val rxSpeedBps: Long = 0L,
    val txSpeedBps: Long = 0L
)

/**
 * Persisted Phase 2 hotspot settings (whole-hotspot VPN sharing, per-client stats, fixed TTL).
 */
data class HotspotSettings(
    val vpnShareTarget: String = "",
    val vpnKillSwitchEnabled: Boolean = false,
    val clientStatsEnabled: Boolean = false,
    val fixedTtlEnabled: Boolean = false,
    val fixedTtlValue: Int = 64,
    val clientIsolationEnabled: Boolean = false
) {
    fun hasActivePolicy(): Boolean =
        vpnShareTarget.isNotBlank() || clientStatsEnabled || fixedTtlEnabled || clientIsolationEnabled
}

/**
 * Aggregate UI state for the Hotspot Management panel.
 */
data class HotspotManagementState(
    val tetheredInterfaces: List<TetheredInterface> = emptyList(),
    val wifiTetheringActive: Boolean = false,
    val usbTetheringActive: Boolean = false,
    val bpfOffloadEnabled: Boolean = false,
    val softApConfig: SoftApConfig? = null,
    val softApCapabilities: SoftApCapabilities = SoftApCapabilities(),
    val clients: List<HotspotClient> = emptyList(),
    val savedPolicies: Map<String, HotspotClientPolicy> = emptyMap(),
    val settings: HotspotSettings = HotspotSettings(),
    val ttlTargetSupported: Boolean = false,
    val clientTraffic: Map<String, HotspotClientTraffic> = emptyMap(),
    val totalRxBytes: Long = 0L,
    val totalTxBytes: Long = 0L,
    val totalRxSpeedBps: Long = 0L,
    val totalTxSpeedBps: Long = 0L,
    val vpnShareActiveIface: String? = null,
    val vpnKillSwitchActive: Boolean = false,
    val isRefreshing: Boolean = false,
    val isTogglingWifi: Boolean = false,
    val isTogglingUsb: Boolean = false,
    val isSavingConfig: Boolean = false,
    val isApplyingPolicies: Boolean = false,
    val activePolicyCount: Int = 0,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)
