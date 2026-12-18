package com.multiroute.util

import kotlin.math.roundToInt

enum class AppEgressVerificationState {
    VERIFIED,
    MIXED,
    MISMATCH,
    NO_TRAFFIC
}

data class BidirectionalCounter(
    val rxBytes: Long = 0L,
    val rxPackets: Long = 0L,
    val txBytes: Long = 0L,
    val txPackets: Long = 0L
) {
    val totalBytes: Long get() = rxBytes + txBytes
    val totalPackets: Long get() = rxPackets + txPackets
}

data class AppInterfaceTraffic(
    val interfaceName: String,
    val bytes: Long,
    val packets: Long,
    val sharePercent: Int,
    val rxBytes: Long = 0L,
    val txBytes: Long = bytes,
    val rxPackets: Long = 0L,
    val txPackets: Long = packets
)

data class AppTrafficSnapshot(
    val uid: Int,
    val expectedInterface: String?,
    val totalBytes: Long,
    val totalPackets: Long,
    val breakdown: List<AppInterfaceTraffic>,
    val verification: AppEgressVerificationState,
    val rxBytes: Long = 0L,
    val txBytes: Long = totalBytes
)

/**
 * Pure parser and verifier for kernel `iptables` / `ip6tables` `mangle`
 * `MULTIROUTE_STATS` (POSTROUTING TX + CONNMARK stamping) and
 * `MULTIROUTE_STATS_IN` (INPUT RX via CONNMARK) per-UID × interface counters.
 */
object AppTrafficStatsParser {
    const val V6_SEPARATOR = "---MULTIROUTE_V6---"
    const val IN_V4_SEPARATOR = "---MULTIROUTE_IN_V4---"
    const val IN_V6_SEPARATOR = "---MULTIROUTE_IN_V6---"
    const val OTHER_INTERFACE_KEY = "__other__"

    private val OWNER_UID_REGEX = Regex("""owner UID match (\d+)""")
    private val CONNMARK_SET_REGEX = Regex("""CONNMARK\s+(?:xset|set|or)\s+(0x[0-9a-fA-F]+)""")
    private val CONNMARK_MATCH_REGEX = Regex("""connmark match\s+(0x[0-9a-fA-F]+)""")
    private val WHITESPACE = Regex("""\s+""")

    private enum class SectionKind { OUTBOUND, INBOUND }

    /**
     * Parses combined `MULTIROUTE_STATS` and `MULTIROUTE_STATS_IN` (IPv4+IPv6) output into
     * `uid -> (interfaceName -> BidirectionalCounter)`.
     * Never double-counts CONNMARK-stamping rule lines as traffic.
     */
    fun parseBidirectionalChainOutput(lines: List<String>): Map<Int, Map<String, BidirectionalCounter>> {
        val result = LinkedHashMap<Int, LinkedHashMap<String, BidirectionalCounter>>()
        val markToUid = LinkedHashMap<Long, Int>()
        var section = SectionKind.OUTBOUND

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("Chain ") || line.startsWith("pkts")) {
                continue
            }
            if (line == V6_SEPARATOR) {
                section = SectionKind.OUTBOUND
                continue
            }
            if (line == IN_V4_SEPARATOR || line == IN_V6_SEPARATOR) {
                section = SectionKind.INBOUND
                continue
            }

            val tokens = line.split(WHITESPACE)
            if (tokens.size < 8) continue
            val pkts = tokens[0].toLongOrNull() ?: continue
            val bytes = tokens[1].toLongOrNull() ?: continue
            val target = tokens[2]

            if (section == SectionKind.OUTBOUND) {
                val uid = OWNER_UID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                if (!RouteRuleBuilder.isValidUid(uid)) continue

                if (target == "CONNMARK") {
                    val markHex = CONNMARK_SET_REGEX.find(line)?.groupValues?.get(1) ?: continue
                    val markVal = parseHexMark(markHex) ?: continue
                    markToUid[markVal] = uid
                    continue
                }
                if (target != "RETURN") continue
                if (pkts < 0L || bytes < 0L) continue

                val srcIdx = tokens.indexOfFirst { it == "0.0.0.0/0" || it == "::/0" }
                if (srcIdx < 5) continue
                val outToken = tokens[srcIdx - 1]
                val dstToken = tokens.getOrNull(srcIdx + 1)
                if (outToken == "*" || (dstToken != "0.0.0.0/0" && dstToken != "::/0")) continue
                val iface = normalizeInterface(outToken)
                val perIface = result.getOrPut(uid) { LinkedHashMap() }
                val prev = perIface[iface] ?: BidirectionalCounter()
                perIface[iface] = prev.copy(
                    txBytes = prev.txBytes + bytes,
                    txPackets = prev.txPackets + pkts
                )
            } else {
                if (target != "RETURN") continue
                if (pkts < 0L || bytes < 0L) continue
                val markHex = CONNMARK_MATCH_REGEX.find(line)?.groupValues?.get(1) ?: continue
                val markVal = parseHexMark(markHex) ?: continue
                val uid = markToUid[markVal] ?: continue

                val srcIdx = tokens.indexOfFirst { it == "0.0.0.0/0" || it == "::/0" }
                if (srcIdx < 5) continue
                val inToken = tokens[srcIdx - 2]
                val dstToken = tokens.getOrNull(srcIdx + 1)
                if (inToken == "*" || (dstToken != "0.0.0.0/0" && dstToken != "::/0")) continue
                val iface = normalizeInterface(inToken)
                val perIface = result.getOrPut(uid) { LinkedHashMap() }
                val prev = perIface[iface] ?: BidirectionalCounter()
                perIface[iface] = prev.copy(
                    rxBytes = prev.rxBytes + bytes,
                    rxPackets = prev.rxPackets + pkts
                )
            }
        }
        return result
    }

    /**
     * Legacy TX-only parser returning `uid -> (interfaceName -> (packets, bytes))`.
     */
    fun parseChainOutput(lines: List<String>): Map<Int, Map<String, Pair<Long, Long>>> {
        val bidir = parseBidirectionalChainOutput(lines)
        val out = LinkedHashMap<Int, Map<String, Pair<Long, Long>>>(bidir.size)
        for ((uid, ifaceMap) in bidir) {
            val mapped = LinkedHashMap<String, Pair<Long, Long>>(ifaceMap.size)
            for ((iface, c) in ifaceMap) {
                if (c.txPackets > 0L || c.txBytes > 0L || (c.rxPackets == 0L && c.rxBytes == 0L)) {
                    mapped[iface] = c.txPackets to c.txBytes
                }
            }
            if (mapped.isNotEmpty()) out[uid] = mapped
        }
        return out
    }

    fun summarizeBidirectional(
        rawCounters: Map<Int, Map<String, BidirectionalCounter>>,
        expectedInterfacesByUid: Map<Int, String>
    ): Map<Int, AppTrafficSnapshot> {
        val allUids = (rawCounters.keys + expectedInterfacesByUid.keys).toSortedSet()
        val result = LinkedHashMap<Int, AppTrafficSnapshot>(allUids.size)
        for (uid in allUids) {
            val ifaceMap = rawCounters[uid].orEmpty()
            val expected = expectedInterfacesByUid[uid]
            var totalPackets = 0L
            var totalBytes = 0L
            var totalRxBytes = 0L
            var totalTxBytes = 0L
            var totalTxPackets = 0L
            for (c in ifaceMap.values) {
                totalPackets += c.totalPackets
                totalBytes += c.totalBytes
                totalRxBytes += c.rxBytes
                totalTxBytes += c.txBytes
                totalTxPackets += c.txPackets
            }

            val denominator = if (totalBytes > 0L) totalBytes.toDouble() else totalPackets.toDouble()
            val breakdown = ifaceMap.entries
                .filter { (_, c) -> c.totalPackets > 0L || c.totalBytes > 0L }
                .sortedWith(
                    compareByDescending<Map.Entry<String, BidirectionalCounter>> { it.value.totalBytes }
                        .thenByDescending { it.value.totalPackets }
                        .thenBy { it.key }
                )
                .map { (iface, c) ->
                    val numerator = if (totalBytes > 0L) c.totalBytes.toDouble() else c.totalPackets.toDouble()
                    val share = if (denominator > 0.0) {
                        ((numerator * 100.0) / denominator).roundToInt().coerceIn(0, 100)
                    } else 0
                    AppInterfaceTraffic(
                        interfaceName = iface,
                        bytes = c.totalBytes,
                        packets = c.totalPackets,
                        sharePercent = share,
                        rxBytes = c.rxBytes,
                        txBytes = c.txBytes,
                        rxPackets = c.rxPackets,
                        txPackets = c.txPackets
                    )
                }

            val verification = when {
                totalPackets == 0L -> AppEgressVerificationState.NO_TRAFFIC
                expected == null -> AppEgressVerificationState.VERIFIED
                else -> {
                    val useTxOnly = totalTxPackets > 0L
                    val expectedPackets = if (useTxOnly) {
                        ifaceMap[expected]?.txPackets ?: 0L
                    } else {
                        ifaceMap[expected]?.totalPackets ?: 0L
                    }
                    val totalForVerify = if (useTxOnly) totalTxPackets else totalPackets
                    val otherPackets = totalForVerify - expectedPackets
                    when {
                        expectedPackets > 0L && otherPackets == 0L -> AppEgressVerificationState.VERIFIED
                        expectedPackets > 0L && otherPackets > 0L -> AppEgressVerificationState.MIXED
                        else -> AppEgressVerificationState.MISMATCH
                    }
                }
            }

            result[uid] = AppTrafficSnapshot(
                uid = uid,
                expectedInterface = expected,
                totalBytes = totalBytes,
                totalPackets = totalPackets,
                breakdown = breakdown,
                verification = verification,
                rxBytes = totalRxBytes,
                txBytes = totalTxBytes
            )
        }
        return result
    }

    fun summarize(
        rawCounters: Map<Int, Map<String, Pair<Long, Long>>>,
        expectedInterfacesByUid: Map<Int, String>
    ): Map<Int, AppTrafficSnapshot> {
        val converted = LinkedHashMap<Int, Map<String, BidirectionalCounter>>(rawCounters.size)
        for ((uid, ifaceMap) in rawCounters) {
            converted[uid] = ifaceMap.mapValues { (_, counts) ->
                BidirectionalCounter(txPackets = counts.first, txBytes = counts.second)
            }
        }
        return summarizeBidirectional(converted, expectedInterfacesByUid)
    }

    fun parseAndSummarize(
        lines: List<String>,
        expectedInterfacesByUid: Map<Int, String>
    ): Map<Int, AppTrafficSnapshot> = summarizeBidirectional(parseBidirectionalChainOutput(lines), expectedInterfacesByUid)

    private fun normalizeInterface(raw: String): String =
        if (raw == "!lo" || raw == "*" || raw.startsWith("!")) OTHER_INTERFACE_KEY else raw

    private fun parseHexMark(hex: String): Long? =
        hex.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
}
