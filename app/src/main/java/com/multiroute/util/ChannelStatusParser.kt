package com.multiroute.util

import com.multiroute.util.NetworkUtils.VpnConnectionDetails
import com.multiroute.util.NetworkUtils.WifiConnectionDetails

/** Parses Android status output without starting a shell or querying live services. */
internal object ChannelStatusParser {
    private val WIFI_BSSID_REGEX = Regex("""BSSID:\s*([0-9a-fA-F:]{17})""")
    private val WIFI_FREQ_REGEX = Regex("""Frequency:\s*(\d+)\s*MHz""")
    private val WIFI_RSSI_REGEX = Regex("""(?:RSSI|SignalStrength):\s*(-?\d+)""")
    private val WIFI_IP_REGEX = Regex("""IP:\s*/?([0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3})""")
    private val WIFI_PRIMARY_REGEX = Regex("""IsPrimary:\s*(\d+)""")
    private val WIFI_TX_SPEED_REGEX = Regex("""(?:^|,\s*)Tx Link speed:\s*(\d+)\s*Mbps""")
    private val WIFI_RX_SPEED_REGEX = Regex("""(?:^|,\s*)Rx Link speed:\s*(\d+)\s*Mbps""")
    private val WIFI_LEGACY_SPEED_REGEX = Regex("""(?:^|,\s*)Link speed:\s*(\d+)\s*Mbps""")

    internal fun isAuthoritativeWifiStatusOutput(lines: List<String>): Boolean = lines.any { line ->
        line.contains("Wifi is enabled", ignoreCase = true) ||
            line.contains("Wifi is disabled", ignoreCase = true) ||
            line.contains("Wifi is not connected", ignoreCase = true) ||
            line.contains("Wifi is connected", ignoreCase = true) ||
            line.contains("ClientModeManager", ignoreCase = true)
    }

    internal fun parseWifiStatusDetails(lines: List<String>): Map<String, WifiConnectionDetails> {
        val result = mutableMapOf<String, WifiConnectionDetails>()
        var currentIface: String? = null
        var currentSsid: String? = null
        var currentBssid: String? = null
        var currentFreq = 0
        var currentRssi = 0
        var currentIp: String? = null
        var currentIsPrimary = false
        var currentHasExplicitRole = false
        var currentIsLocalOnly = false
        var currentRxLinkSpeedMbps = 0
        var currentTxLinkSpeedMbps = 0

        fun saveCurrent() {
            val iface = currentIface
            val ssid = currentSsid
            if (iface != null && ssid != null && !currentIsLocalOnly) {
                result[iface] = WifiConnectionDetails(
                    ssid = ssid,
                    bssid = currentBssid,
                    frequencyMhz = currentFreq,
                    rssi = currentRssi,
                    iface = iface,
                    ip = currentIp,
                    isPrimary = if (currentHasExplicitRole) currentIsPrimary else (iface == "wlan0"),
                    rxLinkSpeedMbps = currentRxLinkSpeedMbps,
                    txLinkSpeedMbps = currentTxLinkSpeedMbps
                )
            }
        }

        lines.forEach { line ->
            if (line.contains("iface=")) {
                saveCurrent()
                val iface = line.substringAfter("iface=").substringBefore(" ").substringBefore("}")
                val role = line.substringAfter("role=", "").substringBefore(" ").substringBefore("}")
                currentIface = iface
                currentSsid = null
                currentBssid = null
                currentFreq = 0
                currentRssi = 0
                currentIp = null
                currentHasExplicitRole = role.isNotEmpty()
                currentIsLocalOnly = role.contains("LOCAL_ONLY", ignoreCase = true)
                currentIsPrimary = role.contains("PRIMARY", ignoreCase = true)
                currentRxLinkSpeedMbps = 0
                currentTxLinkSpeedMbps = 0
            } else if (line.contains("Wifi is connected to \"")) {
                val ssid = line.substringAfter("Wifi is connected to \"").substringBefore("\"")
                if (ssid.isNotEmpty() && ssid != "<unknown ssid>") {
                    currentSsid = ssid
                }
            } else if (line.contains("WifiInfo:") && currentIface != null) {
                val bssidMatch = WIFI_BSSID_REGEX.find(line)
                if (bssidMatch != null && bssidMatch.groupValues[1] != "02:00:00:00:00:00") {
                    currentBssid = bssidMatch.groupValues[1].lowercase()
                }
                WIFI_FREQ_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let {
                    currentFreq = it
                }
                WIFI_RSSI_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let {
                    currentRssi = it
                }
                WIFI_IP_REGEX.find(line)?.groupValues?.get(1)?.let {
                    currentIp = it
                }
                when (WIFI_PRIMARY_REGEX.find(line)?.groupValues?.get(1)) {
                    "1" -> {
                        currentHasExplicitRole = true
                        currentIsPrimary = true
                    }
                    "0" -> {
                        currentHasExplicitRole = true
                        currentIsPrimary = false
                    }
                }
                val rxMbps = WIFI_RX_SPEED_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
                val txMbps = WIFI_TX_SPEED_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
                val legacyMbps = WIFI_LEGACY_SPEED_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
                currentRxLinkSpeedMbps = if (rxMbps > 0) rxMbps else legacyMbps
                currentTxLinkSpeedMbps = if (txMbps > 0) txMbps else legacyMbps
            }
        }
        saveCurrent()
        return result
    }

    private val NET_ID_TO_IFACE_REGEX =
        Regex("""NetworkAgentInfo\{network\{(\d+)\}.*?InterfaceName:\s*([a-zA-Z0-9_.-]+)""")
    private val VPN_TRANSPORT_REGEX =
        Regex("""Transports:\s*[A-Z0-9_|]*VPN\b""")
    private val IFACE_NAME_REGEX =
        Regex("""InterfaceName:\s*([a-zA-Z0-9_.-]+)""")
    private val OWNER_UID_REGEX =
        Regex("""OwnerUid:\s*(\d+)""")
    private val ADMIN_UID_REGEX =
        Regex("""AdminUids:\s*\[(\d+)""")
    private val VPN_EXTRA_PKG_REGEX =
        Regex("""extra:\s*VPN:([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)""")
    private val UNDERLYING_NET_REGEX =
        Regex("""UnderlyingNetworks:\s*\[(\d+)""")

    /**
     * Parses VPN connection details line-by-line from `dumpsys connectivity` output so multiple
     * concurrent VPNs never match across adjacent `NetworkAgentInfo` entries.
     */
    internal fun parseVpnDetailsFromDumpsys(text: String): Map<String, VpnConnectionDetails> {
        val result = mutableMapOf<String, VpnConnectionDetails>()
        val agentLines = text.lineSequence()
            .filter { it.contains("NetworkAgentInfo{") }
            .toList()
        val netIdToIface = mutableMapOf<String, String>()
        for (line in agentLines) {
            val m = NET_ID_TO_IFACE_REGEX.find(line) ?: continue
            netIdToIface[m.groupValues[1]] = m.groupValues[2]
        }
        for (line in agentLines) {
            val isVpnLine = line.contains("ni{VPN") || VPN_TRANSPORT_REGEX.containsMatchIn(line)
            if (!isVpnLine) continue
            val vpnIface = IFACE_NAME_REGEX.find(line)?.groupValues?.get(1) ?: continue
            val ownerUid = OWNER_UID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                ?: ADMIN_UID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                ?: -1
            val ownerPackage = VPN_EXTRA_PKG_REGEX.find(line)?.groupValues?.get(1)
            val underlyingNetId = UNDERLYING_NET_REGEX.find(line)?.groupValues?.get(1)
            val underlyingIface = underlyingNetId?.let { netIdToIface[it] }
            result[vpnIface] = VpnConnectionDetails(
                ownerUid = ownerUid,
                underlyingIface = underlyingIface,
                ownerPackage = ownerPackage
            )
        }
        return result
    }
}
