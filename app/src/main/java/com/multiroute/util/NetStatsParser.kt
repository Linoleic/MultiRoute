package com.multiroute.util

import java.util.Locale

enum class NetStatsTransport {
    WIFI,
    MOBILE,
    ETHERNET,
    BLUETOOTH,
    OTHER
}

data class NetStatsNetworkIdentity(
    val transport: NetStatsTransport,
    val wifiSsid: String? = null,
    val subId: Int = -1,
    val activeInterface: String? = null
) {
    fun identityKey(): String = when (transport) {
        NetStatsTransport.WIFI -> "wifi:${wifiSsid.orEmpty()}"
        NetStatsTransport.MOBILE -> "mobile:$subId"
        NetStatsTransport.ETHERNET -> "eth:${activeInterface.orEmpty()}"
        NetStatsTransport.BLUETOOTH -> "bt:${activeInterface.orEmpty()}"
        NetStatsTransport.OTHER -> "other:${activeInterface.orEmpty()}"
    }
}

data class NetStatsUidBucket(
    val uid: Int,
    val identity: NetStatsNetworkIdentity,
    val isForeground: Boolean,
    val startEpochSec: Long,
    val rxBytes: Long,
    val rxPackets: Long,
    val txBytes: Long,
    val txPackets: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

data class NetStatsParseResult(
    val activeInterfaceByIdentityKey: Map<String, String> = emptyMap(),
    val buckets: List<NetStatsUidBucket> = emptyList()
)

/**
 * Pure parser for Android `dumpsys netstats --uid` output across Android 10–16+.
 * Captures per-UID bidirectional (RX+TX), foreground/background, and hourly bucket stats
 * per physical network identity (`WIFI` SSID / `MOBILE` subId / `ETHERNET`).
 */
object NetStatsParser {
    private val ACTIVE_IFACE_REGEX = Regex("""^\s*iface=(\S+)\s+ident=\[(.*)]\s*$""")
    private val IDENT_HEADER_REGEX = Regex("""^\s*ident=\[(.*)]\s+uid=(-?\d+)\s+set=(\S+)\s+tag=(0x[0-9a-fA-F]+|\d+)""")
    private val TYPE_REGEX = Regex("""\btype=([A-Za-z0-9_]+)""")
    private val SUB_ID_REGEX = Regex("""\bsubId=(-?\d+)""")
    private val WIFI_KEY_REGEX = Regex("""\bwifiNetworkKey="((?:[^"\\]|\\.)*)"""")
    private val NETWORK_ID_REGEX = Regex("""\bnetworkId="((?:[^"\\]|\\.)*)"""")
    private val BUCKET_ST_REGEX = Regex("""\bst=(\d+)""")
    private val BUCKET_RB_REGEX = Regex("""\brb=(-?\d+)""")
    private val BUCKET_RP_REGEX = Regex("""\brp=(-?\d+)""")
    private val BUCKET_TB_REGEX = Regex("""\btb=(-?\d+)""")
    private val BUCKET_TP_REGEX = Regex("""\btp=(-?\d+)""")

    fun parse(lines: List<String>): NetStatsParseResult {
        if (lines.isEmpty()) return NetStatsParseResult()

        val activeIfaceByKey = LinkedHashMap<String, String>()
        val buckets = ArrayList<NetStatsUidBucket>()

        var inUidStats = false
        var currentUid = -1
        var currentForeground = false
        var currentTagValid = false
        var currentIdentity: NetStatsNetworkIdentity? = null

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            if (!inUidStats) {
                val activeMatch = ACTIVE_IFACE_REGEX.matchEntire(rawLine)
                if (activeMatch != null) {
                    val iface = activeMatch.groupValues[1]
                    val identRaw = activeMatch.groupValues[2]
                    val identity = parseIdentity(identRaw, iface)
                    activeIfaceByKey[identity.identityKey()] = iface
                    continue
                }
                if (trimmed == "UID stats:") {
                    inUidStats = true
                }
                continue
            }

            // Stop as soon as we leave `UID stats:` into `UID tag stats:` or another top-level section.
            if (!rawLine.startsWith(" ") && !rawLine.startsWith("\t") && trimmed.endsWith(":")) {
                break
            }

            val headerMatch = IDENT_HEADER_REGEX.find(rawLine)
            if (headerMatch != null) {
                val identRaw = headerMatch.groupValues[1]
                val uid = headerMatch.groupValues[2].toIntOrNull() ?: -1
                val set = headerMatch.groupValues[3].uppercase(Locale.ROOT)
                val tag = headerMatch.groupValues[4].lowercase(Locale.ROOT)

                currentUid = uid
                currentForeground = set == "FOREGROUND"
                currentTagValid = uid >= 0 && (tag == "0x0" || tag == "0")
                if (currentTagValid) {
                    val parsed = parseIdentity(identRaw, null)
                    val activeIface = activeIfaceByKey[parsed.identityKey()]
                    currentIdentity = if (activeIface != null && parsed.activeInterface == null) {
                        parsed.copy(activeInterface = activeIface)
                    } else {
                        parsed
                    }
                } else {
                    currentIdentity = null
                }
                continue
            }

            if (!currentTagValid || currentUid < 0) continue
            val identity = currentIdentity ?: continue

            val st = BUCKET_ST_REGEX.find(trimmed)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            val rb = BUCKET_RB_REGEX.find(trimmed)?.groupValues?.get(1)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val rp = BUCKET_RP_REGEX.find(trimmed)?.groupValues?.get(1)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val tb = BUCKET_TB_REGEX.find(trimmed)?.groupValues?.get(1)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val tp = BUCKET_TP_REGEX.find(trimmed)?.groupValues?.get(1)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            if (rb == 0L && rp == 0L && tb == 0L && tp == 0L) continue

            buckets.add(
                NetStatsUidBucket(
                    uid = currentUid,
                    identity = identity,
                    isForeground = currentForeground,
                    startEpochSec = st,
                    rxBytes = rb,
                    rxPackets = rp,
                    txBytes = tb,
                    txPackets = tp
                )
            )
        }

        return NetStatsParseResult(
            activeInterfaceByIdentityKey = activeIfaceByKey,
            buckets = buckets
        )
    }

    internal fun parseIdentity(identRaw: String, activeInterface: String?): NetStatsNetworkIdentity {
        val typeToken = TYPE_REGEX.find(identRaw)?.groupValues?.get(1)?.uppercase(Locale.ROOT) ?: ""
        val transport = when (typeToken) {
            "0", "MOBILE", "CELLULAR" -> NetStatsTransport.MOBILE
            "1", "WIFI", "WLAN" -> NetStatsTransport.WIFI
            "7", "BLUETOOTH" -> NetStatsTransport.BLUETOOTH
            "9", "ETHERNET" -> NetStatsTransport.ETHERNET
            else -> NetStatsTransport.OTHER
        }

        val rawWifiKey = WIFI_KEY_REGEX.find(identRaw)?.groupValues?.get(1)
            ?: NETWORK_ID_REGEX.find(identRaw)?.groupValues?.get(1)
        val ssid = cleanWifiSsid(rawWifiKey)
        val subId = SUB_ID_REGEX.find(identRaw)?.groupValues?.get(1)?.toIntOrNull() ?: -1

        return NetStatsNetworkIdentity(
            transport = transport,
            wifiSsid = ssid,
            subId = subId,
            activeInterface = activeInterface
        )
    }

    private fun cleanWifiSsid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val unescaped = raw.replace("\\\"", "\"")
        val quotedMatch = Regex("""^"(.*)"(?:wpa2-psk|wpa3-sae|sae|open|owe|wep|eap)?$""", RegexOption.IGNORE_CASE)
            .matchEntire(unescaped)
        if (quotedMatch != null) {
            return quotedMatch.groupValues[1].trim().ifBlank { null }
        }
        return unescaped.trim().removeSurrounding("\"").ifBlank { null }
    }
}
