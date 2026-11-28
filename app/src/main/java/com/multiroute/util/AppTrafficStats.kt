package com.multiroute.util

import kotlin.math.roundToInt

enum class AppEgressVerificationState {
    VERIFIED,
    MIXED,
    MISMATCH,
    NO_TRAFFIC
}

data class AppInterfaceTraffic(
    val interfaceName: String,
    val bytes: Long,
    val packets: Long,
    val sharePercent: Int
)

data class AppTrafficSnapshot(
    val uid: Int,
    val expectedInterface: String?,
    val totalBytes: Long,
    val totalPackets: Long,
    val breakdown: List<AppInterfaceTraffic>,
    val verification: AppEgressVerificationState
)

/**
 * Pure parser and verifier for kernel `iptables` / `ip6tables` `mangle POSTROUTING`
 * `MULTIROUTE_STATS` per-UID × outgoing-interface byte/packet counters.
 */
object AppTrafficStatsParser {
    const val V6_SEPARATOR = "---MULTIROUTE_V6---"
    const val OTHER_INTERFACE_KEY = "__other__"

    private val OWNER_UID_REGEX = Regex("""owner UID match (\d+)""")
    private val WHITESPACE = Regex("""\s+""")

    /**
     * Parses combined `iptables -t mangle -L MULTIROUTE_STATS -nvx` and
     * `ip6tables -t mangle -L MULTIROUTE_STATS -nvx` output into
     * `uid -> (interfaceName -> (packets, bytes))`.
     */
    fun parseChainOutput(lines: List<String>): Map<Int, Map<String, Pair<Long, Long>>> {
        val result = LinkedHashMap<Int, LinkedHashMap<String, Pair<Long, Long>>>()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() ||
                line == V6_SEPARATOR ||
                line.startsWith("Chain ") ||
                line.startsWith("pkts")
            ) {
                continue
            }

            val uidMatch = OWNER_UID_REGEX.find(line) ?: continue
            val uid = uidMatch.groupValues[1].toIntOrNull() ?: continue
            if (!RouteRuleBuilder.isValidUid(uid)) continue

            val tokens = line.split(WHITESPACE)
            if (tokens.size < 8) continue
            val pkts = tokens[0].toLongOrNull() ?: continue
            val bytes = tokens[1].toLongOrNull() ?: continue
            if (pkts < 0L || bytes < 0L) continue

            // IPv4 includes an `opt` column (`--`) before `in`/`out`; IPv6 omits `opt`.
            // Anchoring on the `0.0.0.0/0` or `::/0` source column keeps `out` at `srcIdx - 1`.
            val srcIdx = tokens.indexOfFirst { it == "0.0.0.0/0" || it == "::/0" }
            if (srcIdx < 5) continue
            val rawOut = tokens[srcIdx - 1]
            val iface = if (rawOut == "!lo" || rawOut == "*" || rawOut.startsWith("!")) {
                OTHER_INTERFACE_KEY
            } else {
                rawOut
            }

            val perIface = result.getOrPut(uid) { LinkedHashMap() }
            val prev = perIface[iface] ?: (0L to 0L)
            perIface[iface] = (prev.first + pkts) to (prev.second + bytes)
        }
        return result
    }

    fun summarize(
        rawCounters: Map<Int, Map<String, Pair<Long, Long>>>,
        expectedInterfacesByUid: Map<Int, String>
    ): Map<Int, AppTrafficSnapshot> {
        val allUids = (rawCounters.keys + expectedInterfacesByUid.keys).toSortedSet()
        val result = LinkedHashMap<Int, AppTrafficSnapshot>(allUids.size)
        for (uid in allUids) {
            val ifaceMap = rawCounters[uid].orEmpty()
            val expected = expectedInterfacesByUid[uid]
            var totalPackets = 0L
            var totalBytes = 0L
            for ((pkts, bytes) in ifaceMap.values) {
                totalPackets += pkts
                totalBytes += bytes
            }

            val denominator = if (totalBytes > 0L) totalBytes.toDouble() else totalPackets.toDouble()
            val breakdown = ifaceMap.entries
                .filter { (_, counts) -> counts.first > 0L || counts.second > 0L }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Pair<Long, Long>>> { it.value.second }
                        .thenByDescending { it.value.first }
                        .thenBy { it.key }
                )
                .map { (iface, counts) ->
                    val numerator = if (totalBytes > 0L) counts.second.toDouble() else counts.first.toDouble()
                    val share = if (denominator > 0.0) {
                        ((numerator * 100.0) / denominator).roundToInt().coerceIn(0, 100)
                    } else 0
                    AppInterfaceTraffic(
                        interfaceName = iface,
                        bytes = counts.second,
                        packets = counts.first,
                        sharePercent = share
                    )
                }

            val verification = when {
                totalPackets == 0L -> AppEgressVerificationState.NO_TRAFFIC
                expected == null -> AppEgressVerificationState.VERIFIED
                else -> {
                    val expectedPackets = ifaceMap[expected]?.first ?: 0L
                    val otherPackets = totalPackets - expectedPackets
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
                verification = verification
            )
        }
        return result
    }

    fun parseAndSummarize(
        lines: List<String>,
        expectedInterfacesByUid: Map<Int, String>
    ): Map<Int, AppTrafficSnapshot> = summarize(parseChainOutput(lines), expectedInterfacesByUid)
}
