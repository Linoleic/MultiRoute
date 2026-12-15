package com.multiroute.model

import com.multiroute.util.NetworkUtils

data class EgressStackResult(
    val ip: String,
    val location: String = "",
    val asnOrg: String = "",
    val latencyMs: Long,
    val serverName: String = "",
    val usedFallback: Boolean = false
) {
    fun geoAndAsnSummary(): String = listOf(location.trim(), asnOrg.trim())
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" · ")
}

data class ChannelEgressDetail(
    val ipv4: EgressStackResult? = null,
    val ipv6: EgressStackResult? = null,
    val ipv4Error: String? = null,
    val ipv6Error: String? = null,
    val hasLocalIpv6: Boolean = false,
    val isHotspotInfo: Boolean = false
) {
    val isAllFailed: Boolean
        get() = !isHotspotInfo && ipv4 == null && ipv6 == null

    fun toLegacySummaryString(): String {
        if (isHotspotInfo) return NetworkUtils.INFO_HOTSPOT_DOWNLINK
        val primary = ipv4 ?: ipv6
        if (primary != null) {
            val geo = primary.geoAndAsnSummary()
            val detail = if (geo.isNotEmpty()) "${primary.ip} ($geo)" else primary.ip
            return NetworkUtils.formatEgressResult(detail, primary.latencyMs)
        }
        return ipv4Error ?: ipv6Error ?: NetworkUtils.ERR_TIMEOUT
    }

    fun formatCopyText(): String = buildString {
        ipv4?.let { v4 ->
            append("IPv4: ").append(v4.ip)
            val geo = v4.geoAndAsnSummary()
            if (geo.isNotEmpty()) append(" (").append(geo).append(')')
            append(" · ").append(v4.latencyMs).append(" ms")
            if (v4.serverName.isNotEmpty()) {
                append(" [").append(v4.serverName)
                if (v4.usedFallback) append(" fallback")
                append(']')
            }
        }
        ipv6?.let { v6 ->
            if (isNotEmpty()) append('\n')
            append("IPv6: ").append(v6.ip)
            val geo = v6.geoAndAsnSummary()
            if (geo.isNotEmpty()) append(" (").append(geo).append(')')
            append(" · ").append(v6.latencyMs).append(" ms")
            if (v6.serverName.isNotEmpty()) {
                append(" [").append(v6.serverName)
                if (v6.usedFallback) append(" fallback")
                append(']')
            }
        }
        if (isEmpty()) {
            append(ipv4Error ?: ipv6Error ?: NetworkUtils.ERR_TIMEOUT)
        }
    }
}
