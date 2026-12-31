package com.multiroute.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import com.multiroute.cellular.CellularSubscriptions
import com.multiroute.cellular.subscriptionForNetwork
import com.multiroute.data.TestServerManager
import com.multiroute.model.ChannelEgressDetail
import com.multiroute.model.EgressStackResult
import com.multiroute.model.NetworkChannel
import com.multiroute.model.TestServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

object NetworkUtils {

    /**
     * Band label of a Wi-Fi frequency, used as-is because "2.4 GHz" / "5 GHz" / "6 GHz" read the same in
     * every language. Empty when the frequency is unknown.
     */
    fun wifiBandLabel(frequencyMhz: Int): String = when {
        frequencyMhz in 2400..2500 -> "2.4 GHz"
        frequencyMhz in 4900..5895 -> "5 GHz"
        frequencyMhz in 5925..7125 -> "6 GHz"
        else -> ""
    }

    /** Channel number of a Wi-Fi frequency, or 0 when it does not map to a known band. */
    fun wifiChannelNumber(frequencyMhz: Int): Int = when {
        frequencyMhz == 2484 -> 14 // Channel 14 is the one 2.4 GHz exception (Japan).
        frequencyMhz in 2412..2472 -> (frequencyMhz - 2407) / 5
        frequencyMhz in 5000..5895 -> (frequencyMhz - 5000) / 5
        frequencyMhz in 5925..7125 -> (frequencyMhz - 5950) / 5
        else -> 0
    }

    /**
     * Frequencies of the connected Wi-Fi interfaces, parsed from `dumpsys connectivity`.
     *
     * Only used to fill gaps: `WifiInfo.frequency` is the primary source, but this app holds no location
     * permission, so on some ROMs the transport info is redacted. The dump carries the same LinkProperties
     * the platform uses and needs nothing beyond root, which the app already has.
     */
    fun getWifiFrequencies(): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        try {
            val text = SuHelper.executeShellWithOutput(
                "dumpsys connectivity 2>/dev/null | grep -E 'InterfaceName|Frequency'",
                timeoutSeconds = 6
            ).joinToString("\n")
            var iface: String? = null
            for (line in text.split("InterfaceName: ").drop(1)) {
                iface = line.substringBefore(' ').trim().ifEmpty { null } ?: continue
                val mhz = Regex("""Frequency:\s*(\d+)\s*MHz""").find(line)?.groupValues?.get(1)?.toIntOrNull()
                if (mhz != null && mhz > 0) result[iface] = mhz
            }
        } catch (_: Exception) {
        }
        return result
    }

    /**
     * Detailed information about a connected Wi-Fi interface.
     */
    data class WifiConnectionDetails(
        val ssid: String,
        val bssid: String? = null,
        val frequencyMhz: Int = 0,
        val rssi: Int = 0,
        val iface: String? = null,
        val ip: String? = null,
        val isPrimary: Boolean = false,
        val rxLinkSpeedMbps: Int = 0,
        val txLinkSpeedMbps: Int = 0
    )

    private val WIFI_BSSID_REGEX = Regex("""BSSID:\s*([0-9a-fA-F:]{17})""")
    private val WIFI_FREQ_REGEX = Regex("""Frequency:\s*(\d+)\s*MHz""")
    private val WIFI_RSSI_REGEX = Regex("""(?:RSSI|SignalStrength):\s*(-?\d+)""")
    private val WIFI_IP_REGEX = Regex("""IP:\s*/?([0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3})""")
    private val WIFI_PRIMARY_REGEX = Regex("""IsPrimary:\s*(\d+)""")
    private val WIFI_TX_SPEED_REGEX = Regex("""(?:^|,\s*)Tx Link speed:\s*(\d+)\s*Mbps""")
    private val WIFI_RX_SPEED_REGEX = Regex("""(?:^|,\s*)Rx Link speed:\s*(\d+)\s*Mbps""")
    private val WIFI_LEGACY_SPEED_REGEX = Regex("""(?:^|,\s*)Link speed:\s*(\d+)\s*Mbps""")

    /**
     * Resolves currently connected Wi-Fi details (SSID, BSSID, frequency, RSSI, IP, PHY link speed,
     * and role) per interface (wlan0, wlan1) using cmd wifi status with dumpsys wifi fallback.
     */
    fun getConnectedWifiDetails(): Map<String, WifiConnectionDetails> {
        val statusLines = try {
            SuHelper.executeShellWithOutput("cmd wifi status", timeoutSeconds = 4)
        } catch (_: Exception) {
            emptyList()
        }
        val result = try {
            parseWifiStatusDetails(statusLines).toMutableMap()
        } catch (_: Exception) {
            mutableMapOf()
        }

        if (result.isNotEmpty() || isAuthoritativeWifiStatusOutput(statusLines)) {
            return result
        }

        // 2. Fallback: dumpsys wifi (may retain historical current SSID(s) entries)
        try {
            val lines = SuHelper.executeShellWithOutput("dumpsys wifi | grep 'current SSID(s)'", timeoutSeconds = 4)
            for (line in lines) {
                if (line.isNotEmpty()) {
                    val regex = Regex("""\{iface=([^,]+),ssid="([^"]+)"\}""")
                    regex.findAll(line).forEach { match ->
                        val iface = match.groupValues[1].trim()
                        val ssid = match.groupValues[2].trim()
                        if (iface.isNotEmpty() && ssid.isNotEmpty() && ssid != "<unknown ssid>") {
                            result[iface] = WifiConnectionDetails(
                                ssid = ssid,
                                iface = iface,
                                isPrimary = (iface == "wlan0")
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        return result
    }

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

    /**
     * Resolves currently connected Wi-Fi SSIDs per interface (wlan0, wlan1)
     * using dumpsys / shell status with fallback.
     */
    fun getConnectedWifiSsids(): Map<String, String> {
        return getConnectedWifiDetails().mapValues { it.value.ssid }
    }

    /**
     * Detailed information about a connected VPN interface.
     */
    data class VpnConnectionDetails(
        val ownerUid: Int = -1,
        val underlyingIface: String? = null,
        val ownerPackage: String? = null
    )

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

    /**
     * Resolves active VPN connection details (ownerUid, underlying network interface, owner package)
     * from dumpsys connectivity.
     */
    fun getVpnDetailsFromDumpsys(): Map<String, VpnConnectionDetails> {
        return try {
            val text = SuHelper.executeShellWithOutput("dumpsys connectivity 2>/dev/null", timeoutSeconds = 6)
                .joinToString("\n")
            parseVpnDetailsFromDumpsys(text)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Dynamically discovers all active network channels present on the device
     * (WLAN0, WLAN1, Cellular 5G/4G, Ethernet, USB tethering, VPN, etc.).
     */
    suspend fun getActiveChannels(context: Context): List<NetworkChannel> =
        channelSnapshot(context, forRouting = false).channels

    internal data class ChannelSnapshot(
        val channels: List<NetworkChannel>,
        val hotspot: com.multiroute.wifi.HotspotInfo?
    )

    @Suppress("DEPRECATION") // Include non-default links.
    internal suspend fun channelSnapshot(context: Context, forRouting: Boolean): ChannelSnapshot = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val inventory = async { CellularSubscriptions.read(context, useLastConfirmed = true) }
        val result = mutableListOf<NetworkChannel>()
        val wifiDetails = getConnectedWifiDetails()
        val hotspotInfo = runCatching { com.multiroute.wifi.HotspotDetector.probeHotspotState(context) }.getOrNull()
        val subscriptions = inventory.await()
        val activeDefault = cm.activeNetwork

        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            val link = cm.getLinkProperties(network) ?: continue
            val iface = link.interfaceName ?: continue
            if (iface.isEmpty() || iface == "lo" || iface.startsWith("dummy") || iface.startsWith("ifb")) continue

            val isHotspot = isHotspotNetwork(iface, caps, hotspotInfo)
            val isVpn = !isHotspot && (
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                iface.startsWith("tun") || iface.startsWith("wg") || iface.startsWith("ppp") || iface.startsWith("tap")
            )
            val directOwnerUid = if (isVpn) runCatching { caps.ownerUid }.getOrDefault(-1) else -1
            val vpnIfIndex = if (isVpn) {
                runCatching { java.net.NetworkInterface.getByName(iface)?.index ?: -1 }.getOrDefault(-1)
            } else -1
            val directUnderlyingIface = if (isVpn) {
                runCatching {
                    val method = caps.javaClass.getMethod("getUnderlyingNetworks")
                    @Suppress("UNCHECKED_CAST")
                    val list = method.invoke(caps) as? List<Network>
                    list?.firstOrNull()?.let { underlyingNet ->
                        cm.getLinkProperties(underlyingNet)?.interfaceName
                    }
                }.getOrNull()
            } else null

            val transportType: String
            val shortName: String
            var wifiSsid: String? = null
            var wifiFrequency = 0
            var wifiRxLinkSpeedMbps = 0
            var wifiTxLinkSpeedMbps = 0

            when {
                isHotspot -> {
                    transportType = "hotspot"
                    wifiFrequency = hotspotInfo?.frequencyMhz ?: 0
                    shortName = context.getString(com.multiroute.R.string.channel_hotspot_short, iface)
                }
                isVpn -> {
                    transportType = "vpn"
                    shortName = context.getString(com.multiroute.R.string.channel_vpn_short, iface)
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    transportType = "WLAN"
                    val wifiInfo = caps.transportInfo as? WifiInfo
                    val detail = wifiDetails[iface]
                    val directSsid = wifiInfo?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
                    val detectedSsid = directSsid ?: detail?.ssid
                    wifiSsid = detectedSsid
                    // Prefer unredacted shell details when available; fall back to WifiInfo API.
                    wifiFrequency = (wifiInfo?.frequency?.takeIf { it > 0 } ?: detail?.frequencyMhz) ?: 0
                    wifiRxLinkSpeedMbps = detail?.rxLinkSpeedMbps?.takeIf { it > 0 }
                        ?: wifiInfo?.rxLinkSpeedMbps?.takeIf { it > 0 }
                        ?: wifiInfo?.linkSpeed?.takeIf { it > 0 }
                        ?: 0
                    wifiTxLinkSpeedMbps = detail?.txLinkSpeedMbps?.takeIf { it > 0 }
                        ?: wifiInfo?.txLinkSpeedMbps?.takeIf { it > 0 }
                        ?: wifiInfo?.linkSpeed?.takeIf { it > 0 }
                        ?: 0
                    shortName = if (detectedSsid != null) "$iface ($detectedSsid)" else iface
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    val isInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    if (!isInternet) continue // Ignore internal IMS bearer
                    transportType = "cellular"
                    shortName = iface
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                    transportType = "ethernet"
                    shortName = iface
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> {
                    transportType = "bluetooth"
                    shortName = iface
                }
                else -> {
                    transportType = "other"
                    shortName = iface
                }
            }

            val subscription = if (transportType == "cellular") {
                subscriptions.subscriptionForNetwork(network.toString(), iface)
            } else null
            val simLabel = subscription?.let {
                context.getString(com.multiroute.R.string.cellular_sim_label, it.slot, it.carrier) +
                    if (it.isDefault) context.getString(com.multiroute.R.string.cellular_default_suffix) else ""
            }
            val allAddrs = link.linkAddresses.map { it.toString() }
            val primaryIp = link.linkAddresses
                .firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress
                ?: link.linkAddresses.firstOrNull()?.address?.hostAddress
            val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.hasGateway() }?.gateway?.hostAddress
            val dns = link.dnsServers.mapNotNull { it.hostAddress }
            val domains = link.domains
            val mtu = link.mtu
            val downBandwidth = caps.linkDownstreamBandwidthKbps
            val upBandwidth = caps.linkUpstreamBandwidthKbps
            val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isDefault = (network == activeDefault)
            val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

            val vpnRoutes = if (isVpn) {
                link.routes.mapNotNull { route ->
                    val nonUnicast = android.os.Build.VERSION.SDK_INT >= 33 &&
                        route.type != android.net.RouteInfo.RTN_UNICAST
                    val desc = route.toString()
                    if (nonUnicast ||
                        desc.contains("unreachable", ignoreCase = true) ||
                        desc.contains("throw", ignoreCase = true) ||
                        desc.contains("prohibit", ignoreCase = true) ||
                        desc.contains("blackhole", ignoreCase = true)
                    ) {
                        null
                    } else {
                        route.destination.toString()
                    }
                }.distinct()
            } else {
                emptyList()
            }
            val vpnHasDefault = vpnRoutes.any { it == "0.0.0.0/0" || it == "::/0" }

            result.add(
                NetworkChannel(
                    id = iface,
                    interfaceName = iface,
                    interfaceIndex = vpnIfIndex,
                    cellularLabel = simLabel,
                    subscriptionKey = subscription?.key,
                    subscriptionId = subscription?.subId ?: -1,
                    cellularSlot = subscription?.slot ?: -1,
                    isDefaultDataSim = subscription?.isDefault == true,
                    cellularRestricted = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
                    transportType = transportType,
                    shortName = shortName,
                    ssid = wifiSsid,
                    frequencyMhz = wifiFrequency,
                    ipAddress = primaryIp,
                    allIpAddresses = allAddrs,
                    gateway = gateway,
                    dnsServers = dns,
                    domains = domains,
                    mtu = mtu,
                    downlinkBps = downBandwidth,
                    uplinkBps = upBandwidth,
                    wifiRxLinkSpeedMbps = wifiRxLinkSpeedMbps,
                    wifiTxLinkSpeedMbps = wifiTxLinkSpeedMbps,
                    isMetered = isMetered,
                    isDefault = isDefault,
                    isValidated = isValidated,
                    isHotspot = isHotspot,
                    isVpn = isVpn,
                    vpnOwnerUid = directOwnerUid,
                    underlyingIface = directUnderlyingIface,
                    vpnHttpProxy = if (isVpn) {
                        link.httpProxy?.let { proxy ->
                            val host = proxy.host?.trim().orEmpty()
                            if (host.isNotEmpty() && proxy.port > 0) "$host:${proxy.port}" else null
                        }
                    } else {
                        null
                    },
                    vpnRoutePrefixes = vpnRoutes,
                    vpnHasDefaultRoute = vpnHasDefault
                )
            )
        }

        for ((key, links) in result.filter { it.subscriptionKey != null }.groupBy { it.subscriptionKey!! }) {
            val chosen = links.sortedWith(
                compareByDescending<NetworkChannel> { it.isDefault }
                    .thenByDescending { it.isValidated }
                    .thenBy { it.cellularRestricted }
                    .thenBy { it.interfaceName }
            ).first()
            val index = result.indexOf(chosen)
            result[index] = chosen.copy(id = key)
        }

        // Fill missing Wi-Fi frequencies from the shell dump, but only when needed: `dumpsys` costs a
        // process spawn, and the platform usually reports the frequency itself.
        if (!forRouting && result.any { it.transportType == "WLAN" && it.frequencyMhz <= 0 }) {
            val fromShell = getWifiFrequencies()
            for (i in result.indices) {
                val ch = result[i]
                val mhz = fromShell[ch.interfaceName] ?: continue
                if (ch.transportType == "WLAN" && ch.frequencyMhz <= 0) {
                    result[i] = ch.copy(frequencyMhz = mhz)
                }
            }
        }

        // Fill missing VPN details (ownerUid and underlyingIface) from dumpsys connectivity if needed
        var vpnMap: Map<String, VpnConnectionDetails> = emptyMap()
        if (result.any { it.isVpn && (it.vpnOwnerUid <= 0 || it.underlyingIface == null) }) {
            vpnMap = getVpnDetailsFromDumpsys()
            for (i in result.indices) {
                val ch = result[i]
                if (ch.isVpn) {
                    val details = vpnMap[ch.interfaceName] ?: continue
                    result[i] = ch.copy(
                        vpnOwnerUid = if (ch.vpnOwnerUid > 0) ch.vpnOwnerUid else details.ownerUid,
                        underlyingIface = ch.underlyingIface ?: details.underlyingIface
                    )
                }
            }
        }

        // Disambiguate multiple concurrent VPNs by including the owning app's label.
        val pm = context.packageManager
        for (i in result.indices) {
            val ch = result[i]
            if (!ch.isVpn) continue
            val ownerPkg = if (ch.vpnOwnerUid > 0) {
                runCatching { pm.getPackagesForUid(ch.vpnOwnerUid)?.singleOrNull() }.getOrNull()
            } else {
                null
            } ?: vpnMap[ch.interfaceName]?.ownerPackage ?: continue
            val label = if (forRouting) null else runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(ownerPkg, 0)).toString().trim()
            }.getOrNull()?.takeIf { it.isNotEmpty() }
            result[i] = if (label != null) {
                ch.copy(
                    vpnOwnerPackage = ownerPkg,
                    vpnAppLabel = label,
                    shortName = context.getString(com.multiroute.R.string.transport_vpn_named, label, ch.interfaceName)
                )
            } else {
                ch.copy(vpnOwnerPackage = ownerPkg)
            }
        }
        val vpnIdCounts = result.asSequence()
            .filter { it.isVpn }
            .mapNotNull { VpnTargets.forPackage(it.vpnOwnerPackage) }
            .groupingBy { it }
            .eachCount()
        for (i in result.indices) {
            val ch = result[i]
            if (!ch.isVpn) continue
            val persistentId = VpnTargets.forPackage(ch.vpnOwnerPackage) ?: continue
            if (vpnIdCounts[persistentId] == 1) {
                result[i] = ch.copy(id = persistentId)
            }
        }

        val synced = ensureHotspotChannel(result, hotspotInfo) { info ->
            syntheticHotspotChannel(context, info)
        }

        ChannelSnapshot(sortChannels(synced), hotspotInfo)
    }

    internal fun sortChannels(channels: List<NetworkChannel>): List<NetworkChannel> =
        channels.sortedWith(
            compareByDescending<NetworkChannel> { it.isDefault }
                .thenBy { it.isHotspot }
                .thenBy { it.isVpn }
                .thenBy { it.transportType }
                .thenByDescending { it.isDefaultDataSim }
                .thenBy { if (it.cellularSlot > 0) it.cellularSlot else Int.MAX_VALUE }
                .thenBy { it.interfaceName }
        )

    internal fun ensureHotspotChannel(
        channels: List<NetworkChannel>,
        hotspotInfo: com.multiroute.wifi.HotspotInfo?,
        buildSynthetic: (com.multiroute.wifi.HotspotInfo) -> NetworkChannel
    ): List<NetworkChannel> {
        if (hotspotInfo == null || !hotspotInfo.isEnabled || channels.any { it.isHotspot }) {
            return channels
        }
        return channels + buildSynthetic(hotspotInfo)
    }

    internal fun syntheticHotspotChannel(
        context: Context,
        hotspotInfo: com.multiroute.wifi.HotspotInfo
    ): NetworkChannel {
        val iface = hotspotInfo.iface?.takeIf { it.isNotBlank() } ?: "hotspot"
        val netIf = runCatching { java.net.NetworkInterface.getByName(iface) }.getOrNull()
        val addrs = runCatching {
            netIf?.interfaceAddresses
                ?.mapNotNull { addr ->
                    val host = addr.address?.hostAddress ?: return@mapNotNull null
                    "$host/${addr.networkPrefixLength}"
                }
                .orEmpty()
        }.getOrDefault(emptyList())
        val primaryIp = runCatching {
            val list = netIf?.interfaceAddresses.orEmpty()
            list.firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress
                ?: list.firstOrNull()?.address?.hostAddress
        }.getOrNull()
        val mtu = runCatching { netIf?.mtu ?: 0 }.getOrDefault(0)
        return NetworkChannel(
            id = iface,
            interfaceName = iface,
            transportType = "hotspot",
            shortName = context.getString(com.multiroute.R.string.channel_hotspot_short, iface),
            frequencyMhz = hotspotInfo.frequencyMhz,
            ipAddress = primaryIp,
            allIpAddresses = addrs,
            mtu = mtu,
            isHotspot = true
        )
    }

    data class ParsedEgressFields(
        val ip: String,
        val location: String = "",
        val asnOrg: String = ""
    )

    fun parseStructuredEgressResponse(url: String, rawBody: String): ParsedEgressFields? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null

        // 1. myip.ipip.net
        if (trimmed.contains("当前 IP：")) {
            val ip = trimmed.substringAfter("当前 IP：", "").substringBefore(" ").trim()
            val loc = trimmed.substringAfter("来自于：", "").trim()
            if (ip.isNotEmpty()) return ParsedEgressFields(ip = ip, location = loc)
        }

        // 2. cip.cc
        if (trimmed.contains("IP\t:") || trimmed.contains("IP :") || trimmed.contains("IP:")) {
            val lines = trimmed.lines()
            val ip = lines.firstOrNull { it.contains("IP") }?.substringAfter(":")?.trim()
            val addr = lines.firstOrNull { it.contains("地址") }?.substringAfter(":")?.trim().orEmpty()
            val isp = lines.firstOrNull { it.contains("数据二") }?.substringAfter(":")?.trim().orEmpty()
            if (!ip.isNullOrEmpty()) {
                return ParsedEgressFields(ip = ip, location = addr, asnOrg = isp)
            }
        }

        // 3. JSON: ipwho.is / ip.sb / ipinfo.io / generic
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val ip = extractJsonString(trimmed, "ip", "origin", "query", "client_ip")
            if (ip != null) {
                val country = extractJsonString(trimmed, "country", "country_code").orEmpty()
                val city = extractJsonString(trimmed, "city")
                    ?.takeUnless { it.equals(country, ignoreCase = true) }.orEmpty()
                val loc = listOf(country, city).filter { it.isNotEmpty() }.joinToString(" · ")
                val org = extractJsonString(trimmed, "isp", "asn_organization", "organization", "org").orEmpty()
                return ParsedEgressFields(ip = ip, location = loc, asnOrg = org)
            }
        }

        // 4. Cloudflare cdn-cgi/trace
        if (trimmed.contains("ip=") && trimmed.contains("loc=")) {
            val traceFields = trimmed.lines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }.toMap()
            val ip = traceFields["ip"]?.takeIf { it.isNotEmpty() }
            if (ip != null) {
                val loc = traceFields["loc"]?.takeIf { it.isNotEmpty() && !it.equals("XX", ignoreCase = true) }.orEmpty()
                val colo = traceFields["colo"]?.takeIf { it.isNotEmpty() }?.let { "CF $it" }.orEmpty()
                return ParsedEgressFields(ip = ip, location = loc, asnOrg = colo)
            }
        }

        val ipRegex = Regex("""\b(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\b""")
        val ipv4Match = ipRegex.find(trimmed)
        if (ipv4Match != null) {
            return ParsedEgressFields(ip = ipv4Match.value)
        }

        val ipv6CandidateRegex = Regex("""(?<![0-9a-fA-F:])([0-9a-fA-F:]{2,39})(?![0-9a-fA-F:])""")
        val ipv6Match = ipv6CandidateRegex.findAll(trimmed)
            .map { it.groupValues[1] }
            .firstOrNull { isValidIpv6Literal(it) }
        if (ipv6Match != null) {
            return ParsedEgressFields(ip = ipv6Match)
        }
        return null
    }

    /**
     * Parses the response from public IP query servers (ipip, cip.cc, ipify, ifconfig, json, custom).
     */
    fun parseServerResponse(url: String, rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ERR_EMPTY_BODY
        val structured = parseStructuredEgressResponse(url, trimmed)
        if (structured != null) {
            val suffix = listOf(structured.location, structured.asnOrg)
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" · ")
            return if (suffix.isNotEmpty()) "${structured.ip} ($suffix)" else structured.ip
        }
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size == 1 && lines[0].length <= 80) {
            return lines[0]
        }
        return trimmed.take(80)
    }

    internal fun isValidIpv6Literal(candidate: String): Boolean {
        if (candidate.count { it == ':' } < 2) return false
        if (candidate.contains(":::")) return false
        if (candidate.startsWith(':') && !candidate.startsWith("::")) return false
        if (candidate.endsWith(':') && !candidate.endsWith("::")) return false

        val hextetRegex = Regex("""^[0-9a-fA-F]{1,4}$""")
        val doubleColonCount = Regex("::").findAll(candidate).count()
        if (doubleColonCount > 1) return false

        return if (doubleColonCount == 0) {
            val parts = candidate.split(':')
            parts.size == 8 && parts.all { hextetRegex.matches(it) }
        } else {
            val halves = candidate.split("::")
            val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
            val right = if (halves[1].isEmpty()) emptyList() else halves[1].split(':')
            val total = left.size + right.size
            total in 1..7 &&
                left.all { hextetRegex.matches(it) } &&
                right.all { hextetRegex.matches(it) }
        }
    }

    private fun extractJsonString(json: String, vararg keys: String): String? {
        for (key in keys) {
            val escapedKey = Regex.escape(key)
            val match = Regex(""""$escapedKey"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: continue
            val value = match.groupValues[1]
                .replace("\\/", "/")
                .replace("\\\"", "\"")
                .trim()
            if (value.isNotEmpty()) return value
        }
        return null
    }

    data class InternetProbeResult(
        val reachable: Boolean,
        val rttMs: Long?
    )

    val PROBE_URL_MIUI: String = CaptivePortalPolicy.Preset.MIUI.httpUrl!!
    val PROBE_URL_HUAWEI: String = CaptivePortalPolicy.Preset.HUAWEI.httpUrl!!
    val PROBE_URL_CLOUDFLARE: String = CaptivePortalPolicy.Preset.CLOUDFLARE.httpUrl!!
    val PROBE_URL_GSTATIC: String = CaptivePortalPolicy.Preset.GOOGLE.httpUrl!!

    internal const val PROBE_DNS_TIMEOUT_MS = 1200L
    internal const val PROBE_CONNECT_TIMEOUT_MS = 1500
    internal const val PROBE_READ_TIMEOUT_MS = 1500
    internal const val PROBE_STABILIZE_CONNECT_TIMEOUT_MS = 1000
    internal const val PROBE_CHANNEL_HARD_TIMEOUT_MS = 3000L
    internal const val PROBE_PER_URL_CAP_MS = 2000L
    internal const val PROBE_CONCURRENT_HARD_TIMEOUT_MS = 3500L
    internal const val PROBE_RTT_HARD_TIMEOUT_MS = 4500L

    fun isValidProbeUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 256) return false
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.host.isNullOrBlank()) return false
        return runCatching { URL(trimmed) }.isSuccess
    }

    internal fun resolveProbeUrls(customUrl: String?): List<String> {
        val trimmed = customUrl?.trim()
        return if (!trimmed.isNullOrEmpty() && isValidProbeUrl(trimmed)) {
            listOf(trimmed)
        } else {
            CaptivePortalPolicy.DEFAULT_APP_PROBE_URLS
        }
    }

    fun resolveActiveAppProbeUrl(context: Context): String? {
        val saved = com.multiroute.data.RouteConfigProvider.getFailoverProbeUrl(context)
        if (saved.isBlank()) return null
        if (saved == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP) {
            val sysState = CaptivePortalPolicy.readSystemState(context, includeDeviceConfig = false)
            return CaptivePortalPolicy.resolveEffectiveAppProbeUrl(saved, sysState)
        }
        return saved.takeIf { isValidProbeUrl(it) }
    }

    internal fun raceProbes(timeoutMs: Long, tasks: List<() -> Boolean>): Boolean {
        if (tasks.isEmpty()) return false
        val completion = ExecutorCompletionService<Boolean>(dnsExecutor)
        val futures = ArrayList<Future<Boolean>>(tasks.size)
        val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(1L) * 1_000_000L
        try {
            for (task in tasks) {
                futures.add(completion.submit(Callable { runCatching { task() }.getOrDefault(false) }))
            }
            repeat(futures.size) {
                val remainNs = (deadlineNs - System.nanoTime()).coerceAtLeast(0L)
                if (remainNs <= 0L) return false
                val done = runCatching { completion.poll(remainNs, TimeUnit.NANOSECONDS) }.getOrNull()
                    ?: return false
                if (runCatching { done.get() }.getOrDefault(false)) {
                    return true
                }
            }
            return false
        } finally {
            for (future in futures) {
                future.cancel(true)
            }
        }
    }

    internal const val EGRESS_DNS_TIMEOUT_MS = 1500L
    internal const val EGRESS_PRIMARY_CONNECT_TIMEOUT_MS = 2500
    internal const val EGRESS_PRIMARY_READ_TIMEOUT_MS = 2500
    internal const val EGRESS_FALLBACK_CONNECT_TIMEOUT_MS = 2000
    internal const val EGRESS_FALLBACK_READ_TIMEOUT_MS = 2000
    internal const val EGRESS_CHANNEL_HARD_TIMEOUT_MS = 6000L
    internal const val EGRESS_CUSTOM_HARD_TIMEOUT_MS = 5000L
    internal const val MIN_ATTEMPT_BUDGET_MS = 250L

    private val dnsExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "multiroute-dns").apply { isDaemon = true }
    }

    internal fun remainingBudgetMs(deadlineNs: Long, nowNs: Long = System.nanoTime()): Long =
        ((deadlineNs - nowNs) / 1_000_000L).coerceAtLeast(0L)

    internal fun boundedStepTimeoutMs(
        deadlineNs: Long,
        maxStepMs: Int,
        nowNs: Long = System.nanoTime()
    ): Int = remainingBudgetMs(deadlineNs, nowNs)
        .coerceAtMost(maxStepMs.toLong())
        .toInt()
        .coerceAtLeast(0)

    internal fun selectRepresentativeRtt(firstRttMs: Long, secondRttMs: Long?): Long {
        val first = firstRttMs.coerceAtLeast(1L)
        return if (secondRttMs != null && secondRttMs > 0L) {
            minOf(first, secondRttMs)
        } else {
            first
        }
    }

    private fun resolveHostWithTimeout(
        network: Network,
        host: String,
        timeoutMs: Long
    ): InetAddress? {
        if (timeoutMs <= 0L) return null
        val future = dnsExecutor.submit<InetAddress> { network.getByName(host) }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    internal fun parseHttpStatusCode(statusLine: String?): Int? {
        val trimmed = statusLine?.trim()?.takeIf { it.startsWith("HTTP/") } ?: return null
        val parts = trimmed.split(Regex("\\s+"))
        return parts.getOrNull(1)?.toIntOrNull()
    }

    /**
     * Rapidly probes whether [network] has working public Internet access via lightweight HTTP 204
     * and measures the pure TCP handshake 1-RTT in milliseconds (excluding DNS resolution and HTTP
     * body round-trips) for HTTP endpoints. When [stabilizeRtt] is true, performs an immediate second
     * TCP handshake to the resolved IP and picks the minimum to filter radio wake-up spikes.
     */
    fun probeNetworkRtt(
        network: Network,
        customUrl: String? = null,
        stabilizeRtt: Boolean = true
    ): InternetProbeResult {
        val probeUrls = resolveProbeUrls(customUrl)
        val totalDeadlineNs = System.nanoTime() + PROBE_RTT_HARD_TIMEOUT_MS * 1_000_000L

        for (probeUrl in probeUrls) {
            if (remainingBudgetMs(totalDeadlineNs) < MIN_ATTEMPT_BUDGET_MS) break
            val attemptDeadlineNs = if (probeUrls.size > 1) {
                minOf(totalDeadlineNs, System.nanoTime() + PROBE_PER_URL_CAP_MS * 1_000_000L)
            } else {
                totalDeadlineNs
            }
            val (result, hardRouteFail) = probeSingleUrl(network, probeUrl, attemptDeadlineNs, stabilizeRtt)
            if (result.reachable) return result
            if (hardRouteFail) break
        }
        return InternetProbeResult(reachable = false, rttMs = null)
    }

    private fun probeSingleUrl(
        network: Network,
        probeUrl: String,
        deadlineNs: Long,
        stabilizeRtt: Boolean
    ): Pair<InternetProbeResult, Boolean> {
        val url = runCatching { URL(probeUrl) }.getOrNull()
            ?: return InternetProbeResult(false, null) to false
        if (url.protocol.equals("http", ignoreCase = true)) {
            var socket: Socket? = null
            try {
                val host = url.host
                val port = if (url.port > 0) url.port else 80
                val dnsTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_DNS_TIMEOUT_MS.toInt()).toLong()
                val addr = resolveHostWithTimeout(network, host, dnsTimeout)
                    ?: return InternetProbeResult(false, null) to false
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_READ_TIMEOUT_MS)
                if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) {
                    return InternetProbeResult(false, null) to false
                }

                socket = network.socketFactory.createSocket()
                socket.soTimeout = readTimeout
                val startedNs = System.nanoTime()
                socket.connect(InetSocketAddress(addr, port), connectTimeout)
                val firstRttMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)

                val path = buildString {
                    append(url.path.ifEmpty { "/" })
                    url.query?.let { append('?').append(it) }
                }
                val hostHeader = if (url.port > 0 && url.port != 80) "$host:${url.port}" else host
                val request = "GET $path HTTP/1.1\r\n" +
                    "Host: $hostHeader\r\n" +
                    "User-Agent: Mozilla/5.0 (Android; Mobile)\r\n" +
                    "Connection: close\r\n\r\n"
                val out = socket.getOutputStream()
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()

                val statusLine = socket.getInputStream().bufferedReader().readLine()
                val code = parseHttpStatusCode(statusLine)
                if (InternetProbePolicy.isSuccessStatus(code)) {
                    try { socket.close() } catch (_: Exception) {}
                    socket = null

                    val secondRttMs = if (stabilizeRtt && remainingBudgetMs(deadlineNs) >= 500L) {
                        runCatching {
                            val stepTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_STABILIZE_CONNECT_TIMEOUT_MS)
                            if (stepTimeout < MIN_ATTEMPT_BUDGET_MS) return@runCatching null
                            network.socketFactory.createSocket().use { s2 ->
                                val t0 = System.nanoTime()
                                s2.connect(InetSocketAddress(addr, port), stepTimeout)
                                ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                            }
                        }.getOrNull()
                    } else null

                    return InternetProbeResult(
                        reachable = true,
                        rttMs = selectRepresentativeRtt(firstRttMs, secondRttMs)
                    ) to false
                }
            } catch (_: NoRouteToHostException) {
                return InternetProbeResult(false, null) to true
            } catch (_: BindException) {
                return InternetProbeResult(false, null) to true
            } catch (_: Exception) {
                // Try fallback probe URL
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        } else {
            var conn: HttpURLConnection? = null
            try {
                val dnsTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_DNS_TIMEOUT_MS.toInt()).toLong()
                resolveHostWithTimeout(network, url.host, dnsTimeout)
                    ?: return InternetProbeResult(false, null) to false
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_READ_TIMEOUT_MS)
                if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) {
                    return InternetProbeResult(false, null) to false
                }

                val startedNs = System.nanoTime()
                conn = network.openConnection(url) as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeout
                conn.readTimeout = readTimeout
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                val code = conn.responseCode
                if (InternetProbePolicy.isSuccessStatus(code)) {
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    return InternetProbeResult(reachable = true, rttMs = elapsedMs) to false
                }
            } catch (_: NoRouteToHostException) {
                return InternetProbeResult(false, null) to true
            } catch (_: BindException) {
                return InternetProbeResult(false, null) to true
            } catch (_: Exception) {
                // Try fallback probe URL
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        return InternetProbeResult(reachable = false, rttMs = null) to false
    }

    /**
     * Rapidly probes whether [network] has working public Internet access via lightweight HTTP 204.
     * Races all built-in endpoints concurrently (or probes [customUrl] with one quick retry) to
     * prevent single-endpoint timeouts or cellular wake-up hiccups from causing false offline reports.
     */
    fun checkNetworkInternet(network: Network, customUrl: String? = null): Boolean {
        val urls = resolveProbeUrls(customUrl)
        val deadlineNs = System.nanoTime() + PROBE_CONCURRENT_HARD_TIMEOUT_MS * 1_000_000L
        if (urls.size == 1) {
            val (first, hardFail) = probeSingleUrl(network, urls[0], deadlineNs, stabilizeRtt = false)
            if (first.reachable) return true
            if (hardFail || remainingBudgetMs(deadlineNs) < 700L) return false
            runCatching { Thread.sleep(200L) }
            return probeSingleUrl(network, urls[0], deadlineNs, stabilizeRtt = false).first.reachable
        }
        return raceProbes(
            timeoutMs = PROBE_CONCURRENT_HARD_TIMEOUT_MS,
            tasks = urls.map { url ->
                { probeSingleUrl(network, url, deadlineNs, stabilizeRtt = false).first.reachable }
            }
        )
    }

    @Suppress("DEPRECATION")
    suspend fun probeSingleChannelHealth(
        context: Context,
        channel: NetworkChannel
    ): InternetProbeResult = withContext(Dispatchers.IO) {
        if (channel.isHotspot) {
            return@withContext InternetProbeResult(reachable = false, rttMs = null)
        }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext InternetProbeResult(reachable = false, rttMs = null)
        val network = cm.allNetworks.firstOrNull { net ->
            cm.getLinkProperties(net)?.interfaceName == channel.interfaceName
        } ?: return@withContext InternetProbeResult(reachable = false, rttMs = null)
        val customUrl = resolveActiveAppProbeUrl(context)
        probeNetworkRtt(network, customUrl = customUrl, stabilizeRtt = true)
    }

    @Suppress("DEPRECATION")
    suspend fun probeChannelsHealth(
        context: Context,
        channels: List<NetworkChannel>,
        onChannelResult: (channelId: String, interfaceName: String, result: InternetProbeResult) -> Unit = { _, _, _ -> }
    ): Map<String, Pair<String, InternetProbeResult>> = withContext(Dispatchers.IO) {
        val probeable = channels.filterNot { it.isHotspot }
        if (probeable.isEmpty()) return@withContext emptyMap()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext emptyMap()
        val customUrl = resolveActiveAppProbeUrl(context)
        val ifaceToNetworkMap = mutableMapOf<String, Network>()
        for (network in cm.allNetworks) {
            val iface = cm.getLinkProperties(network)?.interfaceName
            if (iface != null) ifaceToNetworkMap[iface] = network
        }
        probeable.map { channel ->
            async {
                val net = ifaceToNetworkMap[channel.interfaceName]
                val result = if (net != null) {
                    probeNetworkRtt(net, customUrl = customUrl, stabilizeRtt = true)
                } else {
                    InternetProbeResult(false, null)
                }
                onChannelResult(channel.id, channel.interfaceName, result)
                channel.id to (channel.interfaceName to result)
            }
        }.awaitAll().toMap()
    }

    internal fun hasGlobalIpv6Address(
        allIpAddresses: List<String>,
        isVpn: Boolean = false,
        vpnHasDefaultRoute: Boolean = false
    ): Boolean = allIpAddresses.any { raw ->
        val ip = raw.substringBefore('%').trim().lowercase()
        if (':' !in ip) return@any false
        if (ip == "::" || ip == "::1") return@any false
        if (ip.startsWith("fe8") || ip.startsWith("fe9") || ip.startsWith("fea") || ip.startsWith("feb")) {
            return@any false
        }
        if ((ip.startsWith("fc") || ip.startsWith("fd")) && !(isVpn && vpnHasDefaultRoute)) {
            return@any false
        }
        true
    }

    /**
     * Tests public internet connectivity on a single specific network channel, returning structured
     * dual-stack IPv4/IPv6 egress details.
     */
    @Suppress("DEPRECATION")
    suspend fun testSingleChannelEgress(
        context: Context,
        channel: NetworkChannel,
        config: TestServerConfig? = null
    ): ChannelEgressDetail = withContext(Dispatchers.IO) {
        if (channel.isHotspot) {
            return@withContext ChannelEgressDetail(isHotspotInfo = true)
        }
        val serverConfig = config ?: TestServerManager.getConfig(context)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val targetNetwork = cm.allNetworks.firstOrNull { net ->
            cm.getLinkProperties(net)?.interfaceName == channel.interfaceName
        }
        if (targetNetwork == null) {
            ChannelEgressDetail(ipv4Error = ERR_IFACE_OFFLINE)
        } else {
            val hasV6 = hasGlobalIpv6Address(
                allIpAddresses = channel.allIpAddresses,
                isVpn = channel.isVpn,
                vpnHasDefaultRoute = channel.vpnHasDefaultRoute
            )
            fetchDualStackEgressViaNetwork(
                network = targetNetwork,
                config = serverConfig,
                isVpn = channel.isVpn,
                hasGlobalIpv6 = hasV6
            )
        }
    }

    /**
     * Tests public internet connectivity on a single specific network channel.
     */
    @Suppress("DEPRECATION") // Resolve the selected interface against a fresh network snapshot.
    suspend fun testSingleChannelPublicIp(
        context: Context,
        channel: NetworkChannel,
        config: TestServerConfig? = null
    ): String = testSingleChannelEgress(context, channel, config).toLegacySummaryString()

    /**
     * Concurrently tests public internet connectivity on all dynamically detected channels,
     * streaming per-channel egress results and TCP 1-RTT health samples as each finishes.
     */
    @Suppress("DEPRECATION") // Resolve all selected interfaces from the same network snapshot.
    suspend fun testChannelsConcurrently(
        context: Context,
        channels: List<NetworkChannel>,
        config: TestServerConfig? = null,
        onChannelResult: (channelId: String, result: String) -> Unit = { _, _ -> },
        onChannelDetail: (channelId: String, detail: ChannelEgressDetail) -> Unit = { _, _ -> },
        onChannelHealth: (channelId: String, interfaceName: String, result: InternetProbeResult) -> Unit = { _, _, _ -> }
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val serverConfig = config ?: TestServerManager.getConfig(context)
        val customProbeUrl = resolveActiveAppProbeUrl(context)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val ifaceToNetworkMap = mutableMapOf<String, Network>()

        for (network in cm.allNetworks) {
            val link = cm.getLinkProperties(network)
            val iface = link?.interfaceName
            if (iface != null) {
                ifaceToNetworkMap[iface] = network
            }
        }

        val deferredList = channels.map { channel ->
            async {
                if (channel.isHotspot) {
                    val hotspotDetail = ChannelEgressDetail(isHotspotInfo = true)
                    onChannelDetail(channel.id, hotspotDetail)
                    onChannelResult(channel.id, INFO_HOTSPOT_DOWNLINK)
                    channel.id to INFO_HOTSPOT_DOWNLINK
                } else {
                    val net = ifaceToNetworkMap[channel.interfaceName]
                    if (net == null) {
                        val offlineDetail = ChannelEgressDetail(ipv4Error = ERR_IFACE_OFFLINE)
                        onChannelHealth(channel.id, channel.interfaceName, InternetProbeResult(false, null))
                        onChannelDetail(channel.id, offlineDetail)
                        onChannelResult(channel.id, ERR_IFACE_OFFLINE)
                        channel.id to ERR_IFACE_OFFLINE
                    } else {
                        coroutineScope {
                            val healthDeferred = async { probeNetworkRtt(net, customUrl = customProbeUrl, stabilizeRtt = true) }
                            val hasV6 = hasGlobalIpv6Address(
                                allIpAddresses = channel.allIpAddresses,
                                isVpn = channel.isVpn,
                                vpnHasDefaultRoute = channel.vpnHasDefaultRoute
                            )
                            val egressDeferred = async {
                                fetchDualStackEgressViaNetwork(
                                    network = net,
                                    config = serverConfig,
                                    isVpn = channel.isVpn,
                                    hasGlobalIpv6 = hasV6
                                )
                            }
                            val healthResult = healthDeferred.await()
                            if (healthResult.reachable) {
                                onChannelHealth(channel.id, channel.interfaceName, healthResult)
                            }
                            val egressDetail = egressDeferred.await()
                            val egressResult = egressDetail.toLegacySummaryString()
                            onChannelDetail(channel.id, egressDetail)
                            onChannelResult(channel.id, egressResult)
                            if (!healthResult.reachable && isFailure(egressResult)) {
                                onChannelHealth(channel.id, channel.interfaceName, healthResult)
                            }
                            channel.id to egressResult
                        }
                    }
                }
            }
        }

        deferredList.awaitAll().toMap()
    }

    @Suppress("DEPRECATION")
    suspend fun probeCaptivePortalEndpoints(
        context: Context,
        channelInterfaceName: String?,
        targets: List<CaptivePortalPolicy.CaptivePortalProbeTarget>,
        onEachResult: (CaptivePortalPolicy.CaptivePortalProbeResult) -> Unit = {}
    ): Map<String, CaptivePortalPolicy.CaptivePortalProbeResult> = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext emptyMap()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext emptyMap()
        val network = if (!channelInterfaceName.isNullOrBlank()) {
            cm.allNetworks.firstOrNull { net ->
                cm.getLinkProperties(net)?.interfaceName == channelInterfaceName
            }
        } else {
            cm.activeNetwork?.takeIf { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false
            } ?: cm.allNetworks.firstOrNull { net ->
                val nc = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } ?: cm.activeNetwork
        } ?: return@withContext emptyMap()

        targets.map { target ->
            async {
                val (httpRes, httpsRes) = coroutineScope {
                    val httpDeferred = target.httpUrl?.takeIf { isValidProbeUrl(it) }?.let { url ->
                        async { probeCaptivePortalSingleEndpoint(network, url) }
                    }
                    val httpsDeferred = target.httpsUrl?.takeIf { isValidProbeUrl(it) }?.let { url ->
                        async { probeCaptivePortalSingleEndpoint(network, url) }
                    }
                    httpDeferred?.await() to httpsDeferred?.await()
                }
                val result = CaptivePortalPolicy.CaptivePortalProbeResult(
                    targetId = target.id,
                    http = httpRes,
                    https = httpsRes
                )
                onEachResult(result)
                target.id to result
            }
        }.awaitAll().toMap()
    }

    private fun probeCaptivePortalSingleEndpoint(
        network: Network,
        rawUrl: String
    ): CaptivePortalPolicy.SingleEndpointProbeResult {
        val url = runCatching { URL(rawUrl) }.getOrNull()
            ?: return CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.UNREACHABLE)
        val deadlineNs = System.nanoTime() + 2500L * 1_000_000L
        val dnsTimeout = boundedStepTimeoutMs(deadlineNs, 1200).toLong()
        if (resolveHostWithTimeout(network, url.host, dnsTimeout) == null) {
            return CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.DNS_FAILED)
        }
        val connectTimeout = boundedStepTimeoutMs(deadlineNs, 1500)
        val readTimeout = boundedStepTimeoutMs(deadlineNs, 1500)
        if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) {
            return CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT)
        }
        var conn: HttpURLConnection? = null
        return try {
            val startedNs = System.nanoTime()
            conn = (network.openConnection(url) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                this.connectTimeout = connectTimeout
                this.readTimeout = readTimeout
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            val rttMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            CaptivePortalPolicy.SingleEndpointProbeResult(
                outcome = CaptivePortalPolicy.classifyHttpCode(code),
                httpCode = code,
                rttMs = rttMs
            )
        } catch (_: NoRouteToHostException) {
            CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.UNREACHABLE)
        } catch (_: BindException) {
            CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.UNREACHABLE)
        } catch (_: java.net.SocketTimeoutException) {
            CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT)
        } catch (_: Exception) {
            CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    data class TestServerProbeResult(
        val ok: Boolean,
        val httpCode: Int? = null,
        val elapsedMs: Long? = null,
        val parsed: String? = null,
        val error: String? = null,
        val viaVpn: Boolean = false
    )

    @Suppress("DEPRECATION")
    suspend fun probeTestServerEndpoint(
        context: Context,
        targetUrl: String,
        preferVpn: Boolean
    ): TestServerProbeResult = withContext(Dispatchers.IO) {
        val trimmed = targetUrl.trim()
        if (!TestServerConfig.isValidCustomUrl(trimmed)) {
            return@withContext TestServerProbeResult(ok = false, error = "Invalid URL")
        }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val allNets = cm.allNetworks.toList()
        val vpnNet = allNets.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        val physicalNet = allNets
            .filter { net ->
                val nc = cm.getNetworkCapabilities(net) ?: return@filter false
                !nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            }
            .maxByOrNull { net ->
                val nc = cm.getNetworkCapabilities(net)
                val validated = nc?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                if (validated) 1 else 0
            }
        val selectedNet = if (preferVpn) {
            vpnNet ?: cm.activeNetwork
        } else {
            physicalNet ?: cm.activeNetwork
        } ?: return@withContext TestServerProbeResult(ok = false, error = "No active network")
        val viaVpn = cm.getNetworkCapabilities(selectedNet)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        var conn: HttpURLConnection? = null
        try {
            val url = URL(trimmed)
            if (resolveHostWithTimeout(selectedNet, url.host, EGRESS_DNS_TIMEOUT_MS) == null) {
                return@withContext TestServerProbeResult(ok = false, error = "DNS timeout", viaVpn = viaVpn)
            }
            val startedNs = System.nanoTime()
            conn = (selectedNet.openConnection(url) as HttpURLConnection).apply {
                connectTimeout = EGRESS_PRIMARY_CONNECT_TIMEOUT_MS
                readTimeout = EGRESS_PRIMARY_READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "curl/7.88.1")
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            if (code != 200) {
                return@withContext TestServerProbeResult(
                    ok = false,
                    httpCode = code,
                    elapsedMs = elapsedMs,
                    error = "HTTP $code",
                    viaVpn = viaVpn
                )
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val parsed = parseServerResponse(trimmed, text)
            if (parsed.isEmpty()) {
                return@withContext TestServerProbeResult(
                    ok = false,
                    httpCode = code,
                    elapsedMs = elapsedMs,
                    error = "Empty/unrecognized response",
                    viaVpn = viaVpn
                )
            }
            TestServerProbeResult(
                ok = true,
                httpCode = code,
                elapsedMs = elapsedMs,
                parsed = parsed,
                viaVpn = viaVpn
            )
        } catch (e: Exception) {
            TestServerProbeResult(
                ok = false,
                error = e.localizedMessage ?: e.message ?: e.javaClass.simpleName,
                viaVpn = viaVpn
            )
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    internal fun fallbackUrlsForChannel(targetUrl: String, isVpn: Boolean): List<String> =
        (if (isVpn) TestServerConfig.OVERSEAS_FALLBACK_URLS else TestServerConfig.DOMESTIC_FALLBACK_URLS)
            .filter { it != targetUrl }

    private suspend fun fetchDualStackEgressViaNetwork(
        network: Network,
        config: TestServerConfig,
        isVpn: Boolean,
        hasGlobalIpv6: Boolean
    ): ChannelEgressDetail = coroutineScope {
        val effectiveConfig = config.effectiveForChannel(isVpn)
        val preset = if (!effectiveConfig.isCustom) TestServerConfig.presetById(effectiveConfig.selectedPresetId) else null
        val primaryUrl = preset?.ipv4Url ?: effectiveConfig.activeUrl

        val primaryDeferred = async {
            fetchSingleStackViaNetwork(
                network = network,
                primaryUrl = primaryUrl,
                isCustom = effectiveConfig.isCustom,
                fallbackUrls = if (effectiveConfig.isCustom) emptyList() else fallbackUrlsForChannel(primaryUrl, isVpn)
            )
        }
        val ipv6Deferred = if (hasGlobalIpv6 && !effectiveConfig.isCustom) {
            val v6Candidates = buildList {
                preset?.ipv6Url?.let { add(it) }
                val pool = if (preset?.isDomestic == true && !isVpn) {
                    TestServerConfig.DOMESTIC_IPV6_URLS
                } else {
                    TestServerConfig.OVERSEAS_IPV6_URLS
                }
                pool.forEach { if (it !in this) add(it) }
            }
            async {
                val firstUrl = v6Candidates.firstOrNull() ?: return@async (null to ERR_TIMEOUT)
                fetchSingleStackViaNetwork(
                    network = network,
                    primaryUrl = firstUrl,
                    isCustom = false,
                    fallbackUrls = v6Candidates.drop(1)
                )
            }
        } else null

        val (primaryStack, primaryErr) = primaryDeferred.await()
        val v6Pair = ipv6Deferred?.await()
        val primaryIsIpv6 = primaryStack != null && isValidIpv6Literal(primaryStack.ip)

        if (primaryIsIpv6) {
            ChannelEgressDetail(
                ipv4 = null,
                ipv6 = primaryStack,
                ipv4Error = null,
                ipv6Error = null,
                hasLocalIpv6 = true
            )
        } else {
            ChannelEgressDetail(
                ipv4 = primaryStack,
                ipv6 = v6Pair?.first,
                ipv4Error = primaryErr,
                ipv6Error = v6Pair?.second,
                hasLocalIpv6 = hasGlobalIpv6
            )
        }
    }

    private fun fetchSingleStackViaNetwork(
        network: Network,
        primaryUrl: String,
        isCustom: Boolean,
        fallbackUrls: List<String>
    ): Pair<EgressStackResult?, String?> {
        val hardTimeoutMs = if (isCustom) EGRESS_CUSTOM_HARD_TIMEOUT_MS else EGRESS_CHANNEL_HARD_TIMEOUT_MS
        val deadlineNs = System.nanoTime() + hardTimeoutMs * 1_000_000L

        var primaryConn: HttpURLConnection? = null
        try {
            val url = URL(primaryUrl)
            val dnsTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_DNS_TIMEOUT_MS.toInt()).toLong()
            val resolved = resolveHostWithTimeout(network, url.host, dnsTimeout)
            if (resolved == null) {
                if (isCustom) return null to (ERR_CUSTOM_CONNECT + "DNS timeout")
            } else {
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_PRIMARY_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_PRIMARY_READ_TIMEOUT_MS)
                if (connectTimeout >= MIN_ATTEMPT_BUDGET_MS && readTimeout >= MIN_ATTEMPT_BUDGET_MS) {
                    val startedNs = System.nanoTime()
                    primaryConn = (network.openConnection(url) as HttpURLConnection).apply {
                        this.connectTimeout = connectTimeout
                        this.readTimeout = readTimeout
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "curl/7.88.1")
                        setRequestProperty("Accept", "*/*")
                    }
                    val code = primaryConn.responseCode
                    if (code == 200) {
                        val text = primaryConn.inputStream.bufferedReader().use { it.readText() }
                        val parsed = parseStructuredEgressResponse(primaryUrl, text)
                        if (parsed != null) {
                            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                            return EgressStackResult(
                                ip = parsed.ip,
                                location = parsed.location,
                                asnOrg = parsed.asnOrg,
                                latencyMs = elapsedMs,
                                serverName = TestServerConfig.serverShortLabelForUrl(primaryUrl),
                                usedFallback = false
                            ) to null
                        }
                    } else if (isCustom) {
                        return null to (ERR_CUSTOM_HTTP + code)
                    }
                }
            }
        } catch (e: NoRouteToHostException) {
            if (isCustom) return null to (ERR_CUSTOM_CONNECT + (e.localizedMessage ?: e.message ?: ""))
            return null to ERR_TIMEOUT
        } catch (e: Exception) {
            if (isCustom) return null to (ERR_CUSTOM_CONNECT + (e.localizedMessage ?: e.message ?: ""))
        } finally {
            try { primaryConn?.disconnect() } catch (_: Exception) {}
        }

        if (isCustom) return null to ERR_TIMEOUT

        for (fallbackUrl in fallbackUrls) {
            if (remainingBudgetMs(deadlineNs) < MIN_ATTEMPT_BUDGET_MS) break
            var fallbackConn: HttpURLConnection? = null
            try {
                val url = URL(fallbackUrl)
                val dnsTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_DNS_TIMEOUT_MS.toInt()).toLong()
                resolveHostWithTimeout(network, url.host, dnsTimeout) ?: continue
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_FALLBACK_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, EGRESS_FALLBACK_READ_TIMEOUT_MS)
                if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) break

                val startedNs = System.nanoTime()
                fallbackConn = (network.openConnection(url) as HttpURLConnection).apply {
                    this.connectTimeout = connectTimeout
                    this.readTimeout = readTimeout
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "curl/7.88.1")
                }
                if (fallbackConn.responseCode == 200) {
                    val text = fallbackConn.inputStream.bufferedReader().use { it.readText() }
                    val parsed = parseStructuredEgressResponse(fallbackUrl, text)
                    if (parsed != null) {
                        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                        return EgressStackResult(
                            ip = parsed.ip,
                            location = parsed.location,
                            asnOrg = parsed.asnOrg,
                            latencyMs = elapsedMs,
                            serverName = TestServerConfig.serverShortLabelForUrl(fallbackUrl),
                            usedFallback = true
                        ) to null
                    }
                }
            } catch (_: NoRouteToHostException) {
                break
            } catch (_: Exception) {
            } finally {
                try { fallbackConn?.disconnect() } catch (_: Exception) {}
            }
        }

        return null to ERR_TIMEOUT
    }

    /**
     * Identifies whether [iface] is one of the currently active SoftAP/hotspot interfaces
     * reported by [hotspotInfo] (no hardcoded interface name heuristics).
     */
    internal fun isHotspotInterface(iface: String, hotspotInfo: com.multiroute.wifi.HotspotInfo?): Boolean =
        hotspotInfo != null && hotspotInfo.isEnabled && iface in hotspotInfo.activeIfaces

    /**
     * Identifies whether a given network interface is an active personal hotspot (SoftAP) downlink interface.
     */
    fun isHotspotNetwork(
        iface: String,
        caps: NetworkCapabilities,
        hotspotInfo: com.multiroute.wifi.HotspotInfo?
    ): Boolean {
        if (isHotspotInterface(iface, hotspotInfo)) return true
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        if (!isWifi) return false
        val isLocalNetwork = if (Build.VERSION.SDK_INT >= 34) {
            caps.hasCapability(36 /* NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK */)
        } else {
            false
        }
        if (isLocalNetwork) return true
        val hasNoInternet = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        return hasNoInternet && hotspotInfo?.isEnabled == true && hotspotInfo.activeIfaces.isEmpty()
    }

    /**
     * Display label of a channel.
     *
     * The transport values above are a contract with the code that compares them (icons, sorting), so
     * they stay language-neutral and the label is built here instead, following the app language.
     */
    fun channelLabel(context: Context, channel: NetworkChannel): String = channel.cellularLabel
        ?: channel.vpnAppLabel?.takeIf { channel.isVpn && it.isNotBlank() }?.let { appLabel ->
            context.getString(com.multiroute.R.string.transport_vpn_named, appLabel, channel.interfaceName)
        }
        ?: channelLabel(context, channel.transportType, channel.interfaceName, channel.ssid)

    fun savedTargetLabel(context: Context, target: String): String = when {
        com.multiroute.model.PolicyTargets.isBlock(target) ->
            context.getString(com.multiroute.R.string.policy_block_internet)
        com.multiroute.model.PolicyTargets.isWifiOnly(target) ->
            context.getString(com.multiroute.R.string.policy_wifi_only)
        com.multiroute.model.PolicyTargets.isVpnOnly(target) ->
            context.getString(com.multiroute.R.string.policy_vpn_only)
        com.multiroute.cellular.CellularTargets.isSim(target) ->
            context.getString(com.multiroute.R.string.cellular_saved_unavailable)
        else -> VpnTargets.packageOf(target)?.let { pkg ->
            val appLabel = runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
            }.getOrNull()?.takeIf { it.isNotEmpty() }
            context.getString(com.multiroute.R.string.vpn_saved_target_label, appLabel ?: pkg)
        } ?: target
    }

    fun channelLabel(
        context: Context,
        transportType: String,
        iface: String,
        ssid: String? = null
    ): String {
        val base = when (transportType) {
            "WLAN" -> context.getString(com.multiroute.R.string.transport_wlan, iface)
            "hotspot" -> context.getString(com.multiroute.R.string.transport_hotspot, iface)
            "cellular" -> context.getString(com.multiroute.R.string.transport_cellular, iface)
            "ethernet" -> context.getString(com.multiroute.R.string.transport_ethernet, iface)
            "vpn" -> context.getString(com.multiroute.R.string.transport_vpn, iface)
            "bluetooth" -> context.getString(com.multiroute.R.string.transport_bluetooth, iface)
            else -> context.getString(com.multiroute.R.string.transport_other, iface)
        }
        return if (ssid.isNullOrEmpty()) base else "$base · $ssid"
    }

    // Egress test results are language-neutral codes so the UI can colour and translate them; anything
    // that is not a code is a real result (an IP, possibly with a location).
    const val INFO_PREFIX = "INFO_"
    const val INFO_HOTSPOT_DOWNLINK = "INFO_HOTSPOT_DOWNLINK"
    const val ERR_PREFIX = "ERR_"
    const val ERR_EMPTY_BODY = "ERR_EMPTY_BODY"
    const val ERR_IFACE_OFFLINE = "ERR_IFACE_OFFLINE"
    const val ERR_TIMEOUT = "ERR_TIMEOUT"
    const val ERR_CUSTOM_HTTP = "ERR_CUSTOM_HTTP:"
    const val ERR_CUSTOM_CONNECT = "ERR_CUSTOM_CONNECT:"
    const val ERR_EXCEPTION = "ERR_EXCEPTION:"

    data class EgressSummary(val detail: String, val latencyMs: Long?)

    private val EGRESS_LATENCY_SUFFIX_REGEX = Regex("""^(.*)\s·\s(\d+)\sms$""")

    fun formatEgressResult(detail: String, latencyMs: Long): String =
        "$detail · ${latencyMs.coerceAtLeast(1L)} ms"

    fun splitEgressLatency(result: String): EgressSummary {
        if (isFailure(result) || result.startsWith(INFO_PREFIX)) return EgressSummary(result, null)
        val match = EGRESS_LATENCY_SUFFIX_REGEX.matchEntire(result) ?: return EgressSummary(result, null)
        val detail = match.groupValues[1]
        if (detail.isBlank()) return EgressSummary(result, null)
        return EgressSummary(detail, match.groupValues[2].toLongOrNull())
    }

    fun compactEgressWithLatencyFirst(result: String): String {
        val split = splitEgressLatency(result)
        return if (split.latencyMs != null) "${split.latencyMs} ms · ${split.detail}" else result
    }

    fun isFailure(result: String?): Boolean = result != null && result.startsWith(ERR_PREFIX)

    /** Renders a result for display: codes become a translated message, anything else is shown as is. */
    fun egressResultLabel(context: Context, result: String): String = when {
        result == INFO_HOTSPOT_DOWNLINK -> context.getString(com.multiroute.R.string.channel_hotspot_downlink_note)
        result == ERR_EMPTY_BODY -> context.getString(com.multiroute.R.string.egress_err_empty)
        result == ERR_IFACE_OFFLINE -> context.getString(com.multiroute.R.string.egress_err_iface_offline)
        result == ERR_TIMEOUT -> context.getString(com.multiroute.R.string.egress_err_timeout)
        result.startsWith(ERR_CUSTOM_HTTP) ->
            context.getString(com.multiroute.R.string.egress_err_custom_http, result.removePrefix(ERR_CUSTOM_HTTP))
        result.startsWith(ERR_CUSTOM_CONNECT) -> {
            val detail = result.removePrefix(ERR_CUSTOM_CONNECT)
            context.getString(
                com.multiroute.R.string.egress_err_custom_connect,
                detail.ifEmpty { context.getString(com.multiroute.R.string.egress_err_unknown) }
            )
        }
        result.startsWith(ERR_EXCEPTION) -> {
            val detail = result.removePrefix(ERR_EXCEPTION)
            context.getString(
                com.multiroute.R.string.egress_err_failed,
                detail.ifEmpty { context.getString(com.multiroute.R.string.egress_err_unknown) }
            )
        }
        else -> result
    }
}
