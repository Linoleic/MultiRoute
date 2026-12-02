package com.multiroute.hotspot

/**
 * Pure parsers for hotspot total interface traffic (`/proc/net/dev`),
 * per-client `MULTIROUTE_TETHER_STATS` byte counters, and kernel `TTL` target support.
 */
internal object HotspotTrafficParser {

    private val MAC_MATCH_REGEX = Regex("""\bMAC\s+([0-9a-fA-F:]{17})\b""", RegexOption.IGNORE_CASE)

    /**
     * Parses `iptables` / `ip6tables` `-t mangle -L MULTIROUTE_TETHER_STATS -nvx` output
     * into `mac -> Pair(rxBytes, txBytes)` (client download, client upload).
     */
    fun parseClientStats(
        lines: Collection<String>,
        ipToMac: Map<String, String>
    ): Map<String, Pair<Long, Long>> {
        val result = linkedMapOf<String, Pair<Long, Long>>()
        var isV6 = false

        for (raw in lines) {
            val line = raw.trim()
            if (line == HotspotPolicyRuleBuilder.V6_STATS_SEPARATOR) {
                isV6 = true
                continue
            }
            if (line.isEmpty() || line.startsWith("Chain ") || line.startsWith("pkts")) continue

            val parts = line.split(Regex("""\s+"""))
            if (parts.size < (if (isV6) 8 else 9)) continue
            val bytes = parts[1].toLongOrNull() ?: continue

            val macMatch = MAC_MATCH_REGEX.find(line)
            if (macMatch != null) {
                val mac = HotspotClientParser.normalizeMac(macMatch.groupValues[1]) ?: continue
                val prev = result[mac] ?: (0L to 0L)
                result[mac] = prev.first to (prev.second + bytes)
                continue
            }

            // IPv4 has `opt` (`--`) at index 4, dst at index 8; IPv6 omits `opt`, dst is at index 7.
            val dstCol = if (isV6) parts[7] else parts[8]
            val cleanIp = dstCol.substringBefore('/')
            val mac = ipToMac[cleanIp] ?: continue
            val prev = result[mac] ?: (0L to 0L)
            result[mac] = (prev.first + bytes) to prev.second
        }
        return result
    }

    /**
     * Parses `/proc/net/dev` for active tethered downstream interfaces into `Pair(clientRxBytes, clientTxBytes)`.
     * On a downstream AP/RNDIS interface, kernel TX bytes are bytes sent to clients (client download),
     * and kernel RX bytes are bytes received from clients (client upload).
     */
    fun parseInterfaceTraffic(
        procNetDevLines: Collection<String>,
        ifaces: Set<String>
    ): Pair<Long, Long> {
        if (ifaces.isEmpty()) return 0L to 0L
        var totalClientRx = 0L
        var totalClientTx = 0L

        for (raw in procNetDevLines) {
            val colonIdx = raw.indexOf(':')
            if (colonIdx <= 0) continue
            val iface = raw.substring(0, colonIdx).trim()
            if (iface !in ifaces) continue
            val fields = raw.substring(colonIdx + 1).trim().split(Regex("""\s+"""))
            if (fields.size < 10) continue
            val ifaceRx = fields[0].toLongOrNull() ?: 0L
            val ifaceTx = fields[8].toLongOrNull() ?: 0L
            totalClientRx += ifaceTx
            totalClientTx += ifaceRx
        }
        return totalClientRx to totalClientTx
    }

    fun parseTtlTargetSupported(lines: Collection<String>): Boolean =
        lines.any { it.trim() == "TTL" }
}
