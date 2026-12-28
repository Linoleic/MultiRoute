package com.multiroute.hotspot

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Pure parser and validator for tethering interfaces, neighbor/DHCP/station client records,
 * and SoftAP configuration payloads.
 */
internal object HotspotClientParser {

    data class StationMetrics(
        val signalDbm: Int? = null,
        val txBitrateMbps: Float? = null,
        val rxBitrateMbps: Float? = null
    )

    private val MAC_REGEX = Regex("""^[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}$""")
    private val IPV4_CIDR_REGEX = Regex(
        """^\d+:\s+([a-zA-Z0-9_.-]+)\s+inet\s+((?:\d{1,3}\.){3}\d{1,3})/(\d{1,2})\b"""
    )
    private val NEIGH_REGEX = Regex(
        """^(\S+)\s+lladdr\s+([0-9a-fA-F:]{17})\b.*?\b([A-Z]+)\s*$"""
    )
    private val TETHERED_STATE_REGEX = Regex("""^\s*([a-zA-Z0-9_.-]+)\s+-\s+TetheredState\b""")

    private val ONLINE_NEIGH_STATES = setOf("REACHABLE", "DELAY", "PROBE", "PERMANENT")
    private val IGNORED_NEIGH_STATES = setOf("FAILED", "INCOMPLETE")

    fun normalizeMac(raw: String?): String? {
        val trimmed = raw?.trim()?.lowercase(Locale.US) ?: return null
        if (!MAC_REGEX.matches(trimmed)) return null
        if (trimmed == "00:00:00:00:00:00" || trimmed == "ff:ff:ff:ff:ff:ff") return null
        return trimmed
    }

    /** An unreadable dump or an unclassified active interface cannot confirm a stop. */
    fun tetheringActive(lines: List<String>, type: TetherType): Boolean? {
        val active = parseTetheredInterfaces(lines)
        if (active.any { it.type == type }) return true
        if (lines.none { it.trim().startsWith("Upstream wanted:") || it.trim() == "Tether state:" }) return null
        val identified = active.map { it.iface }.toSet()
        if (lines.mapNotNull { TETHERED_STATE_REGEX.find(it)?.groupValues?.get(1) }.any { it !in identified }) {
            return null
        }
        return false
    }

    fun parseTetheredInterfaces(
        dumpsysLines: Collection<String>,
        ipAddrLines: Collection<String> = emptyList()
    ): List<TetheredInterface> {
        val wifiRegexes = extractTetherRegexes(dumpsysLines, "tetherableWifiRegexs")
        val usbRegexes = extractTetherRegexes(dumpsysLines, "tetherableUsbRegexs") +
            extractTetherRegexes(dumpsysLines, "tetherableNcmRegexs")
        val btRegexes = extractTetherRegexes(dumpsysLines, "tetherableBluetoothRegexs")
        val ethRegexes = extractTetherRegexes(dumpsysLines, "tetherableEthernetRegexs")

        val subnets = parseInterfaceIpv4Subnets(ipAddrLines)
        val result = linkedMapOf<String, TetheredInterface>()

        for (line in dumpsysLines) {
            val match = TETHERED_STATE_REGEX.find(line) ?: continue
            val iface = match.groupValues[1]
            val type = when {
                wifiRegexes.any { it.matches(iface) } -> TetherType.WIFI
                usbRegexes.any { it.matches(iface) } -> TetherType.USB
                btRegexes.any { it.matches(iface) } -> TetherType.BLUETOOTH
                ethRegexes.any { it.matches(iface) } -> TetherType.ETHERNET
                iface.startsWith("ap_br_") || iface.startsWith("softap") -> TetherType.WIFI
                iface.startsWith("rndis") || iface.startsWith("ncm") || iface.startsWith("usb") -> TetherType.USB
                iface.startsWith("bt-pan") -> TetherType.BLUETOOTH
                else -> continue
            }
            val addrPair = subnets[iface]
            result[iface] = TetheredInterface(
                iface = iface,
                type = type,
                ipv4Gateway = addrPair?.first,
                ipv4Subnet = addrPair?.second
            )
        }
        return result.values.toList()
    }

    private fun extractTetherRegexes(lines: Collection<String>, fieldName: String): List<Regex> {
        val pattern = Regex("""${Regex.escape(fieldName)}:\s*\[([^\]]*)\]""")
        val regexes = mutableListOf<Regex>()
        for (line in lines) {
            val match = pattern.find(line) ?: continue
            match.groupValues[1].split(',').forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) {
                    runCatching { Regex(trimmed) }.getOrNull()?.let(regexes::add)
                }
            }
        }
        return regexes
    }

    fun parseBpfOffloadEnabled(dumpsysLines: Collection<String>): Boolean {
        for (line in dumpsysLines) {
            val trimmed = line.trim()
            if (trimmed.contains("mIsBpfEnabled: true", ignoreCase = true) ||
                trimmed.contains("enableBpfOffload: true", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Parses `ip -o -4 addr show` lines into `iface -> Pair(hostIp, subnetCidr)`.
     */
    fun parseInterfaceIpv4Subnets(ipAddrLines: Collection<String>): Map<String, Pair<String, String>> {
        val result = linkedMapOf<String, Pair<String, String>>()
        for (line in ipAddrLines) {
            val match = IPV4_CIDR_REGEX.find(line.trim()) ?: continue
            val iface = match.groupValues[1]
            val ip = match.groupValues[2]
            val prefixLen = match.groupValues[3].toIntOrNull() ?: continue
            if (prefixLen !in 0..32) continue
            val subnet = ipv4NetworkCidr(ip, prefixLen) ?: continue
            result.putIfAbsent(iface, ip to subnet)
        }
        return result
    }

    internal fun ipv4NetworkCidr(ip: String, prefixLen: Int): String? {
        if (prefixLen !in 0..32) return null
        val octets = ip.split('.')
        if (octets.size != 4) return null
        var addr = 0L
        for (o in octets) {
            val v = o.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            addr = (addr shl 8) or v.toLong()
        }
        val mask = if (prefixLen == 0) 0L else (0xFFFFFFFFL shl (32 - prefixLen)) and 0xFFFFFFFFL
        val net = addr and mask
        val a = (net ushr 24) and 0xFF
        val b = (net ushr 16) and 0xFF
        val c = (net ushr 8) and 0xFF
        val d = net and 0xFF
        return "$a.$b.$c.$d/$prefixLen"
    }

    /**
     * Parses DHCP leases from Android `dumpsys tethering` (`DhcpServer`/`IpServer` lease lines)
     * and legacy `dnsmasq.leases` lines into `mac -> Pair(ipv4, hostname)`.
     */
    fun parseDhcpLeases(lines: Collection<String>): Map<String, Pair<String?, String?>> {
        val result = linkedMapOf<String, Pair<String?, String?>>()
        val kvMacRegex = Regex("""mac(?:Address)?[=:]\s*([0-9a-fA-F:]{17})""", RegexOption.IGNORE_CASE)
        val kvIpRegex = Regex("""(?:ip|addr(?:ess)?)[=:]\s*/?((?:\d{1,3}\.){3}\d{1,3})""", RegexOption.IGNORE_CASE)
        val kvHostRegex = Regex("""hostname[=:]\s*([^\s,;\]\}]+)""", RegexOption.IGNORE_CASE)
        val clientInfoRegex = Regex("""client:\s*/?((?:\d{1,3}\.){3}\d{1,3})\s*\(([0-9a-fA-F:]{17})\)""", RegexOption.IGNORE_CASE)

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            // 1. Legacy dnsmasq.leases format: <expiry> <mac> <ip> <hostname> <clientid>
            val fields = line.split(Regex("""\s+"""))
            if (fields.size >= 4 && fields[0].all { it.isDigit() }) {
                val mac = normalizeMac(fields[1])
                if (mac != null) {
                    val ip = fields[2].takeIf { it.contains('.') && it != "*" }
                    val host = fields[3].takeIf { it != "*" && it.isNotBlank() }
                    result[mac] = ip to host
                    continue
                }
            }

            // 2. Android 16/17 dumpsys tethering Client Information lines: client: /10.55.250.224 (1e:e0:c9:4a:1d:b2)
            var matchedClientInfo = false
            clientInfoRegex.findAll(line).forEach { m ->
                val ip = m.groupValues[1]
                val mac = normalizeMac(m.groupValues[2]) ?: return@forEach
                val existing = result[mac]
                result[mac] = ip to existing?.second
                matchedClientInfo = true
            }
            if (matchedClientInfo) continue

            // 3. Android DhcpServer dumpsys lease format
            val mac = normalizeMac(kvMacRegex.find(line)?.groupValues?.getOrNull(1)) ?: continue
            val ip = kvIpRegex.find(line)?.groupValues?.getOrNull(1)
            val host = kvHostRegex.find(line)?.groupValues?.getOrNull(1)
                ?.takeIf { it != "*" && !it.equals("null", ignoreCase = true) }
            val existing = result[mac]
            result[mac] = (ip ?: existing?.first) to (host ?: existing?.second)
        }
        return result
    }

    /**
     * Parses `ip -4 neigh show dev <iface>` and `ip -6 neigh show dev <iface>` lines.
     */
    fun parseNeighbors(
        lines: Collection<String>,
        iface: String,
        tetherType: TetherType
    ): List<HotspotClient> {
        val byMac = linkedMapOf<String, HotspotClient>()
        for (raw in lines) {
            val line = raw.trim()
            val match = NEIGH_REGEX.find(line) ?: continue
            val ip = match.groupValues[1]
            val mac = normalizeMac(match.groupValues[2]) ?: continue
            val state = match.groupValues[3].uppercase(Locale.US)
            if (state in IGNORED_NEIGH_STATES) continue

            val isV6 = ip.contains(':')
            val isLinkLocalV6 = isV6 && ip.startsWith("fe80", ignoreCase = true)
            val isOnline = state in ONLINE_NEIGH_STATES
            val prev = byMac[mac]
            if (prev == null) {
                byMac[mac] = HotspotClient(
                    mac = mac,
                    ipv4 = if (!isV6) ip else null,
                    ipv6Addresses = if (isV6 && !isLinkLocalV6) listOf(ip) else emptyList(),
                    iface = iface,
                    tetherType = tetherType,
                    state = state,
                    isOnline = isOnline
                )
            } else {
                val nextIpv4 = prev.ipv4 ?: if (!isV6) ip else null
                val nextV6 = if (isV6 && !isLinkLocalV6 && ip !in prev.ipv6Addresses) {
                    prev.ipv6Addresses + ip
                } else {
                    prev.ipv6Addresses
                }
                val nextOnline = prev.isOnline || isOnline
                val nextState = if (isOnline && !prev.isOnline) state else prev.state
                byMac[mac] = prev.copy(
                    ipv4 = nextIpv4,
                    ipv6Addresses = nextV6,
                    state = nextState,
                    isOnline = nextOnline
                )
            }
        }
        return byMac.values.toList()
    }

    fun parseIwStationDump(lines: Collection<String>): Map<String, StationMetrics> {
        val result = linkedMapOf<String, StationMetrics>()
        var currentMac: String? = null
        var signal: Int? = null
        var tx: Float? = null
        var rx: Float? = null

        val stationRegex = Regex("""^Station\s+([0-9a-fA-F:]{17})\b""")
        val signalRegex = Regex("""^signal:\s*(-?\d+)\s+dBm""")
        val txRegex = Regex("""^tx bitrate:\s*([0-9]+(?:\.[0-9]+)?)\s*MBit/s""")
        val rxRegex = Regex("""^rx bitrate:\s*([0-9]+(?:\.[0-9]+)?)\s*MBit/s""")

        fun flush() {
            val mac = currentMac ?: return
            result[mac] = StationMetrics(signalDbm = signal, txBitrateMbps = tx, rxBitrateMbps = rx)
        }

        for (raw in lines) {
            val line = raw.trim()
            stationRegex.find(line)?.let { m ->
                flush()
                currentMac = normalizeMac(m.groupValues[1])
                signal = null
                tx = null
                rx = null
                return@let
            }
            if (currentMac == null) continue
            signalRegex.find(line)?.let { signal = it.groupValues[1].toIntOrNull() }
            txRegex.find(line)?.let { tx = it.groupValues[1].toFloatOrNull() }
            rxRegex.find(line)?.let { rx = it.groupValues[1].toFloatOrNull() }
        }
        flush()
        return result
    }

    fun mergeClients(
        neighbors: List<HotspotClient>,
        leases: Map<String, Pair<String?, String?>>,
        stations: Map<String, StationMetrics>,
        iface: String,
        tetherType: TetherType
    ): List<HotspotClient> {
        val merged = linkedMapOf<String, HotspotClient>()
        for (client in neighbors) {
            merged[client.mac] = client
        }
        for ((mac, lease) in leases) {
            val existing = merged[mac]
            if (existing != null) {
                merged[mac] = existing.copy(
                    ipv4 = existing.ipv4 ?: lease.first,
                    hostname = existing.hostname ?: lease.second
                )
            } else if (lease.first != null) {
                merged[mac] = HotspotClient(
                    mac = mac,
                    ipv4 = lease.first,
                    hostname = lease.second,
                    iface = iface,
                    tetherType = tetherType,
                    state = "LEASE",
                    isOnline = false
                )
            }
        }
        for ((mac, metrics) in stations) {
            val existing = merged[mac]
            if (existing != null) {
                merged[mac] = existing.copy(
                    signalDbm = metrics.signalDbm,
                    txBitrateMbps = metrics.txBitrateMbps,
                    rxBitrateMbps = metrics.rxBitrateMbps,
                    isOnline = true
                )
            } else {
                merged[mac] = HotspotClient(
                    mac = mac,
                    iface = iface,
                    tetherType = tetherType,
                    state = "ASSOCIATED",
                    signalDbm = metrics.signalDbm,
                    txBitrateMbps = metrics.txBitrateMbps,
                    rxBitrateMbps = metrics.rxBitrateMbps,
                    isOnline = true
                )
            }
        }
        return merged.values.sortedWith(
            compareByDescending<HotspotClient> { it.isOnline }
                .thenBy { it.hostname.orEmpty().lowercase(Locale.US) }
                .thenBy { it.ipv4.orEmpty() }
                .thenBy { it.mac }
        )
    }

    fun parseSoftApCapabilities(lines: Collection<String>): SoftApCapabilities {
        val joined = lines.joinToString("\n")
        return SoftApCapabilities(
            wpa3Supported = joined.contains("wifi_softap_wpa3_sae_supported"),
            bridgedApSupported = joined.contains("wifi_softap_bridged_ap_supported"),
            acsSupported = joined.contains("wifi_softap_acs_supported")
        )
    }

    private val channelList24gRegex = Regex("""SupportedChannelListIn24g\[([^\]]*)]""")
    private val channelList5gRegex = Regex("""SupportedChannelListIn5g\[([^\]]*)]""")
    private val channelList6gRegex = Regex("""SupportedChannelListIn6g\[([^\]]*)]""")
    private val countryCodeRegex = Regex("""mSoftApCountryCode:\s*([A-Za-z]{2})\b""")
    private val driverCountryCodeRegex = Regex("""mCountryCodeFromDriver([A-Za-z]{2})\b""")
    private val iwIfaceRegex = Regex("""^\s*Interface\s+(\S+)""")
    private val iwChannelRegex = Regex("""\bchannel\s+(\d+)\s+\((\d+)\s+MHz\)(?:,\s*width:\s*(\d+)\s+MHz)?""")
    private val dumpsysSoftApInfoRegex = Regex("""(\w+)\s*=\s*SoftApInfo\{([^}]*)\}""")
    private val dumpsysBandwidthRegex = Regex("""bandwidth\s*=\s*(\d+)""")
    private val dumpsysFrequencyRegex = Regex("""frequency\s*=\s*(\d+)""")

    private fun parseChannelInts(raw: String?): List<Int> =
        raw?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it > 0 }
            ?.distinct()
            ?.sorted()
            .orEmpty()

    fun parseSoftApCapabilityChannels(
        lines: Collection<String>,
        base: SoftApCapabilities = SoftApCapabilities()
    ): SoftApCapabilities {
        val joined = lines.joinToString("\n")
        val ch24 = channelList24gRegex.find(joined)?.groupValues?.get(1)?.let(::parseChannelInts)
            ?: base.supportedChannels24g
        val ch5 = channelList5gRegex.find(joined)?.groupValues?.get(1)?.let(::parseChannelInts)
            ?: base.supportedChannels5g
        val ch6 = channelList6gRegex.find(joined)?.groupValues?.get(1)?.let(::parseChannelInts)
            ?: base.supportedChannels6g
        val country = countryCodeRegex.find(joined)?.groupValues?.get(1)?.uppercase(Locale.US)
            ?: driverCountryCodeRegex.find(joined)?.groupValues?.get(1)?.uppercase(Locale.US)
            ?: base.countryCode
        return base.copy(
            supportedChannels24g = ch24,
            supportedChannels5g = ch5,
            supportedChannels6g = ch6,
            countryCode = country
        )
    }

    fun parseIwDevInfo(lines: Collection<String>, fallbackIface: String): List<SoftApRadioInfo> {
        val result = mutableListOf<SoftApRadioInfo>()
        var currentIface = fallbackIface
        for (line in lines) {
            iwIfaceRegex.find(line)?.let {
                currentIface = it.groupValues[1]
                return@let
            }
            val match = iwChannelRegex.find(line) ?: continue
            val channel = match.groupValues[1].toIntOrNull() ?: continue
            val freqMhz = match.groupValues[2].toIntOrNull() ?: continue
            val bwMhz = match.groupValues[3].toIntOrNull()
            val bandLabel = SoftApConfig.frequencyToBandLabel(freqMhz) ?: continue
            result.add(
                SoftApRadioInfo(
                    iface = currentIface,
                    frequencyMhz = freqMhz,
                    channel = channel,
                    bandwidthMhz = bwMhz,
                    bandLabel = bandLabel
                )
            )
        }
        return result.distinctBy { it.iface to it.frequencyMhz }
    }

    fun parseDumpsysSoftApRadioInfo(lines: Collection<String>): List<SoftApRadioInfo> {
        val joined = lines.joinToString("\n")
        val result = mutableListOf<SoftApRadioInfo>()
        for (entry in dumpsysSoftApInfoRegex.findAll(joined)) {
            val iface = entry.groupValues[1]
            val body = entry.groupValues[2]
            val freqMhz = dumpsysFrequencyRegex.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val channel = SoftApConfig.frequencyToChannel(freqMhz) ?: continue
            val bandLabel = SoftApConfig.frequencyToBandLabel(freqMhz) ?: continue
            val bwMhz = when (dumpsysBandwidthRegex.find(body)?.groupValues?.get(1)?.toIntOrNull()) {
                1, 2 -> 20
                3 -> 40
                4, 5 -> 80
                6 -> 160
                11 -> 320
                else -> null
            }
            result.add(
                SoftApRadioInfo(
                    iface = iface,
                    frequencyMhz = freqMhz,
                    channel = channel,
                    bandwidthMhz = bwMhz,
                    bandLabel = bandLabel
                )
            )
        }
        return result.distinctBy { it.iface to it.frequencyMhz }
    }

    fun parseSoftApConfigJson(jsonText: String): SoftApConfig? = runCatching {
        val obj = JSONObject(jsonText.trim())
        val bandsArr = obj.optJSONArray("bands")
        val bands = buildList {
            if (bandsArr != null) {
                for (i in 0 until bandsArr.length()) {
                    val b = bandsArr.optInt(i, -1)
                    if (b > 0) add(b)
                }
            }
        }.ifEmpty { listOf(SoftApConfig.BAND_2GHZ) }
        val channelsObj = obj.optJSONObject("channels")
        val channels = buildMap {
            if (channelsObj != null) {
                val keys = channelsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val band = rawKey.toIntOrNull() ?: continue
                    val ch = channelsObj.optInt(rawKey, -1)
                    if (band > 0 && ch >= 0) {
                        put(band, ch)
                    }
                }
            }
        }
        SoftApConfig(
            ssid = obj.optString("ssid", ""),
            passphrase = obj.optString("passphrase", ""),
            securityType = obj.optInt("securityType", SoftApConfig.SECURITY_WPA2_PSK),
            bands = bands,
            channels = channels,
            hiddenSsid = obj.optBoolean("hiddenSsid", false),
            autoShutdownEnabled = obj.optBoolean("autoShutdownEnabled", true),
            shutdownTimeoutMillis = obj.optLong("shutdownTimeoutMillis", -1L),
            maxNumberOfClients = obj.optInt("maxNumberOfClients", 0)
        )
    }.getOrNull()

    fun encodeSoftApConfigJson(config: SoftApConfig): String = JSONObject().apply {
        put("ssid", config.ssid)
        put("passphrase", if (config.securityType == SoftApConfig.SECURITY_OPEN) "" else config.passphrase)
        put("securityType", config.securityType)
        val distinctBands = config.bands.distinct()
        put("bands", JSONArray(distinctBands))
        val channelsObj = JSONObject()
        for (band in distinctBands) {
            channelsObj.put(band.toString(), (config.channels[band] ?: SoftApConfig.CHANNEL_AUTO).coerceAtLeast(0))
        }
        put("channels", channelsObj)
        put("hiddenSsid", config.hiddenSsid)
        put("autoShutdownEnabled", config.autoShutdownEnabled)
        put("shutdownTimeoutMillis", config.shutdownTimeoutMillis)
        put("maxNumberOfClients", config.maxNumberOfClients.coerceAtLeast(0))
    }.toString()

    /**
     * Validates SoftAP configuration fields; returns a machine-readable error key or `null` when valid.
     */
    fun validateSoftApConfig(config: SoftApConfig): String? {
        val ssidBytes = config.ssid.toByteArray(Charsets.UTF_8).size
        if (ssidBytes !in 1..32) return "invalid_ssid_length"
        if (config.bands.isEmpty()) return "empty_bands"
        for ((band, channel) in config.channels) {
            if (!SoftApConfig.isValidChannelForBand(band, channel)) {
                return "invalid_channel"
            }
        }
        if (config.securityType != SoftApConfig.SECURITY_OPEN) {
            val passLen = config.passphrase.length
            if (passLen !in 8..63) return "invalid_passphrase_length"
        }
        if (config.shutdownTimeoutMillis < SoftApConfig.DEFAULT_SHUTDOWN_TIMEOUT_MILLIS) {
            return "invalid_shutdown_timeout"
        }
        if (config.autoShutdownEnabled && config.shutdownTimeoutMillis > 0L) {
            val minMs = SoftApConfig.MIN_SHUTDOWN_TIMEOUT_MINUTES * 60_000L
            val maxMs = SoftApConfig.MAX_SHUTDOWN_TIMEOUT_MINUTES * 60_000L
            if (config.shutdownTimeoutMillis !in minMs..maxMs) {
                return "invalid_shutdown_timeout"
            }
        }
        return null
    }
}
