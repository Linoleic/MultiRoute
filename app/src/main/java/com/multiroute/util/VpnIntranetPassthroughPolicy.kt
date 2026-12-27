package com.multiroute.util

import com.multiroute.model.NetworkChannel
import java.net.InetAddress

/**
 * Pure JVM policy and formatting helpers for secondary-VPN intranet CIDR passthrough and
 * MagicDNS / intranet domain snippet generation.
 *
 * Kept free of Android framework APIs so every branch is unit-testable on the JVM.
 */
object VpnIntranetPassthroughPolicy {
    const val MAX_PREFIXES_PER_VPN = 64
    const val MAX_UID_RANGE = 999_999_999

    private val DOMAIN_REGEX = Regex("""^[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.[a-zA-Z]{2,}$""")

    data class CidrOverrideConfig(
        val extraCidrs: List<String> = emptyList(),
        val excludeCidrs: List<String> = emptyList()
    ) {
        val isEmpty: Boolean get() = extraCidrs.isEmpty() && excludeCidrs.isEmpty()
    }

    data class VpnRouteAssessment(
        val prefixes: List<String>,
        val hasDefaultRoute: Boolean,
        val coversBroadPublicSpace: Boolean,
        val conflictedPrefixes: List<String> = emptyList(),
        val excludedPrefixes: List<String> = emptyList(),
        val extraPrefixesApplied: List<String> = emptyList()
    ) {
        val isGlobalVpn: Boolean get() = hasDefaultRoute || coversBroadPublicSpace
        val isEligibleForPassthrough: Boolean get() = !isGlobalVpn && prefixes.isNotEmpty()
    }

    data class VpnPassthroughTarget(
        val interfaceName: String,
        val ownerPackage: String,
        val ownerUid: Int,
        val prefixes: List<String>
    )

    data class VpnDnsSnippets(
        val domains: List<String>,
        val dnsServers: List<String>,
        val clashYaml: String,
        val singBoxJson: String
    )

    fun normalizePrefix(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (RouteRuleBuilder.isValidPrefix(trimmed)) {
            return trimmed.lowercase()
        }
        val candidate = if (':' in trimmed) "$trimmed/128" else "$trimmed/32"
        return candidate.lowercase().takeIf(RouteRuleBuilder::isValidPrefix)
    }

    fun isPrivateOrIntranetAddress(ip: String): Boolean {
        val host = ip.trim().substringBefore('/').lowercase()
        if (host.isEmpty()) return false
        if (':' in host) {
            val firstHextet = host.substringBefore(':').toIntOrNull(16) ?: return false
            // IPv6 ULA fc00::/7
            return (firstHextet and 0xfe00) == 0xfc00
        }
        val octets = parseIpv4Octets(host) ?: return false
        val a = octets[0]
        val b = octets[1]
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 100 && b in 64..127)
    }

    fun cidrsOverlap(a: String, b: String): Boolean {
        val normA = normalizePrefix(a) ?: return false
        val normB = normalizePrefix(b) ?: return false
        val isV6A = ':' in normA
        val isV6B = ':' in normB
        if (isV6A != isV6B) return false

        val lenA = normA.substringAfter('/').toIntOrNull() ?: return false
        val lenB = normB.substringAfter('/').toIntOrNull() ?: return false
        val commonLen = minOf(lenA, lenB)
        if (commonLen == 0) return true

        val hostA = normA.substringBefore('/')
        val hostB = normB.substringBefore('/')
        return if (!isV6A) {
            val valA = ipv4ToLong(hostA) ?: return false
            val valB = ipv4ToLong(hostB) ?: return false
            val mask = (0xFFFFFFFFL shl (32 - commonLen)) and 0xFFFFFFFFL
            (valA and mask) == (valB and mask)
        } else {
            val bytesA = runCatching { InetAddress.getByName(hostA).address }.getOrNull() ?: return false
            val bytesB = runCatching { InetAddress.getByName(hostB).address }.getOrNull() ?: return false
            if (bytesA.size != 16 || bytesB.size != 16) return false
            val fullBytes = commonLen / 8
            for (i in 0 until fullBytes) {
                if (bytesA[i] != bytesB[i]) return false
            }
            val remBits = commonLen % 8
            if (remBits > 0) {
                val mask = (0xFF shl (8 - remBits)) and 0xFF
                if ((bytesA[fullBytes].toInt() and mask) != (bytesB[fullBytes].toInt() and mask)) {
                    return false
                }
            }
            true
        }
    }

    fun networkPrefixOf(cidr: String): String? {
        val normalized = normalizePrefix(cidr) ?: return null
        if (isFilteredPrefix(normalized)) return null
        val prefixLen = normalized.substringAfter('/').toIntOrNull() ?: return null
        val host = normalized.substringBefore('/')
        return if (':' in normalized) {
            if (prefixLen !in 1..126) return null
            val bytes = runCatching { InetAddress.getByName(host).address }.getOrNull() ?: return null
            if (bytes.size != 16) return null
            val out = bytes.copyOf()
            val fullBytes = prefixLen / 8
            val remBits = prefixLen % 8
            if (fullBytes < 16) {
                if (remBits > 0) {
                    val mask = (0xFF shl (8 - remBits)) and 0xFF
                    out[fullBytes] = (out[fullBytes].toInt() and mask).toByte()
                    for (i in (fullBytes + 1) until 16) out[i] = 0
                } else {
                    for (i in fullBytes until 16) out[i] = 0
                }
            }
            val addrText = runCatching { InetAddress.getByAddress(out).hostAddress }.getOrNull() ?: return null
            "$addrText/$prefixLen".lowercase().takeIf(RouteRuleBuilder::isValidPrefix)
        } else {
            if (prefixLen !in 1..31) return null
            val ipLong = ipv4ToLong(host) ?: return null
            val mask = (0xFFFFFFFFL shl (32 - prefixLen)) and 0xFFFFFFFFL
            val net = ipLong and mask
            "${(net ushr 24) and 0xFF}.${(net ushr 16) and 0xFF}.${(net ushr 8) and 0xFF}.${net and 0xFF}/$prefixLen"
        }
    }

    fun extractLocalLanPrefixes(channels: Collection<NetworkChannel>): List<String> =
        channels.asSequence()
            .filter { !it.isVpn && !it.isHotspot && (it.transportType == "WLAN" || it.transportType == "ethernet") }
            .flatMap { it.allIpAddresses.asSequence() }
            .mapNotNull(::networkPrefixOf)
            .distinct()
            .sortedWith(compareBy<String>({ ':' in it }, { it }))
            .toList()

    fun parseCidrList(raw: String): Pair<List<String>, List<String>> {
        val valid = linkedSetOf<String>()
        val invalid = mutableListOf<String>()
        for (token in raw.split('\n', '\r', ',', ';', ' ', '\t')) {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) continue
            val normalized = normalizePrefix(trimmed)
            if (normalized == null || isFilteredPrefix(normalized)) {
                invalid.add(trimmed)
            } else {
                valid.add(normalized)
            }
        }
        return valid.toList() to invalid
    }

    fun assessRoutes(
        routes: Collection<String>,
        dnsServers: Collection<String> = emptyList(),
        linkAddresses: Collection<String> = emptyList(),
        localLanPrefixes: Collection<String> = emptyList(),
        extraCidrs: Collection<String> = emptyList(),
        excludeCidrs: Collection<String> = emptyList()
    ): VpnRouteAssessment {
        var hasDefaultRoute = false
        var coversBroadPublicSpace = false
        var publicIpv4Space = 0L

        val ownHostPrefixes = linkAddresses
            .mapNotNull { addr ->
                val host = addr.trim().substringBefore('/')
                if (host.isEmpty()) null else normalizePrefix(host)
            }
            .toSet()

        val candidates = linkedSetOf<String>()
        for (raw in routes) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed == "default" || trimmed == "0.0.0.0/0" || trimmed == "::/0") {
                hasDefaultRoute = true
                continue
            }
            val normalized = normalizePrefix(trimmed) ?: continue
            val prefixLen = normalized.substringAfter('/').toIntOrNull() ?: continue
            if (':' in normalized) {
                if (prefixLen <= 4) {
                    coversBroadPublicSpace = true
                }
            } else {
                if (prefixLen <= 5) {
                    coversBroadPublicSpace = true
                } else if (!isPrivateOrIntranetAddress(normalized)) {
                    publicIpv4Space += 1L shl (32 - prefixLen)
                }
            }

            if (isFilteredPrefix(normalized) || normalized in ownHostPrefixes) {
                continue
            }
            candidates.add(normalized)
        }

        if (publicIpv4Space >= (1L shl 30)) {
            coversBroadPublicSpace = true
        }

        if (hasDefaultRoute || coversBroadPublicSpace) {
            return VpnRouteAssessment(
                prefixes = emptyList(),
                hasDefaultRoute = hasDefaultRoute,
                coversBroadPublicSpace = coversBroadPublicSpace
            )
        }

        for (dns in dnsServers) {
            val host = dns.trim().substringBefore('/')
            if (!isPrivateOrIntranetAddress(host)) continue
            val normalizedDns = normalizePrefix(host) ?: continue
            if (!isFilteredPrefix(normalizedDns) && normalizedDns !in ownHostPrefixes) {
                candidates.add(normalizedDns)
            }
        }

        val extraApplied = mutableListOf<String>()
        for (rawExtra in extraCidrs) {
            val normalized = normalizePrefix(rawExtra) ?: continue
            if (isFilteredPrefix(normalized) || normalized in ownHostPrefixes) continue
            if (candidates.add(normalized)) {
                extraApplied.add(normalized)
            }
        }

        val normalizedExcludes = excludeCidrs
            .mapNotNull(::normalizePrefix)
            .filterNot(::isFilteredPrefix)
        val normalizedLans = localLanPrefixes
            .mapNotNull(::normalizePrefix)
            .filterNot(::isFilteredPrefix)

        val excluded = mutableListOf<String>()
        val conflicted = mutableListOf<String>()
        val kept = mutableListOf<String>()

        for (prefix in candidates) {
            when {
                normalizedExcludes.any { cidrsOverlap(prefix, it) } -> excluded.add(prefix)
                normalizedLans.any { cidrsOverlap(prefix, it) } -> conflicted.add(prefix)
                else -> kept.add(prefix)
            }
        }

        val sorted = kept
            .sortedWith(compareBy<String>({ ':' in it }, { it }))
            .take(MAX_PREFIXES_PER_VPN)

        return VpnRouteAssessment(
            prefixes = sorted,
            hasDefaultRoute = false,
            coversBroadPublicSpace = false,
            conflictedPrefixes = conflicted.sortedWith(compareBy<String>({ ':' in it }, { it })),
            excludedPrefixes = excluded.sortedWith(compareBy<String>({ ':' in it }, { it })),
            extraPrefixesApplied = extraApplied.filter { it in sorted }.sortedWith(compareBy<String>({ ':' in it }, { it }))
        )
    }

    fun parseShellRouteTable(lines: List<String>, ipv6: Boolean): List<String> {
        val prefixes = linkedSetOf<String>()
        val skipStarts = listOf("unreachable", "throw", "prohibit", "blackhole", "local", "broadcast", "multicast", "fe80::")
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val firstToken = line.split(' ', '\t').firstOrNull { it.isNotEmpty() } ?: continue
            if (skipStarts.any { firstToken.startsWith(it, ignoreCase = true) }) continue
            if (firstToken == "default") {
                prefixes.add(if (ipv6) "::/0" else "0.0.0.0/0")
                continue
            }
            normalizePrefix(firstToken)?.let(prefixes::add)
        }
        return prefixes.toList()
    }

    fun buildExcludedOwnerUidRanges(ownerUid: Int, blocked: Set<Int> = emptySet()): List<IntRange> {
        if (!RouteRuleBuilder.isValidUid(ownerUid)) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var start = 0
        for (uid in (blocked + ownerUid).sorted()) {
            if (uid !in start..MAX_UID_RANGE) continue
            if (start < uid) ranges.add(start until uid)
            start = uid + 1
        }
        if (start <= MAX_UID_RANGE) ranges.add(start..MAX_UID_RANGE)
        return ranges
    }

    fun buildDnsSnippets(domainsRaw: String?, dnsServers: List<String>): VpnDnsSnippets? {
        if (domainsRaw.isNullOrBlank()) return null
        val domains = domainsRaw.split(',', ';', ' ', '\t', '\n')
            .asSequence()
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() && DOMAIN_REGEX.matches(it) }
            .distinct()
            .toList()
        if (domains.isEmpty()) return null

        val validDns = dnsServers
            .asSequence()
            .map { it.trim().substringBefore('/') }
            .filter { ip ->
                val normalized = normalizePrefix(ip)
                normalized != null && !isFilteredPrefix(normalized)
            }
            .distinct()
            .toList()
        if (validDns.isEmpty()) return null

        val orderedDns = validDns.sortedWith(
            compareByDescending<String> { isPrivateOrIntranetAddress(it) }
                .thenBy { ':' in it }
                .thenBy { it }
        )
        val primaryDns = orderedDns.first()
        val clashFilterLines = domains.joinToString("\n") { "    - '+.$it'" }
        val clashPolicyDns = orderedDns.joinToString(", ") { "'$it'" }
        val clashPolicyLines = domains.joinToString("\n") { "    '+.$it': [$clashPolicyDns]" }
        val clashYaml = buildString {
            appendLine("dns:")
            appendLine("  fake-ip-filter:")
            appendLine(clashFilterLines)
            appendLine("  nameserver-policy:")
            append(clashPolicyLines)
        }

        val quotedDomains = domains.joinToString(", ") { "\"$it\"" }
        val singBoxJson = buildString {
            appendLine("{")
            appendLine("  \"dns\": {")
            appendLine("    \"servers\": [")
            appendLine("      { \"tag\": \"intranet-dns\", \"address\": \"$primaryDns\", \"detour\": \"direct\" }")
            appendLine("    ],")
            appendLine("    \"rules\": [")
            appendLine("      { \"domain_suffix\": [$quotedDomains], \"server\": \"intranet-dns\" }")
            appendLine("    ]")
            appendLine("  }")
            append("}")
        }

        return VpnDnsSnippets(
            domains = domains,
            dnsServers = orderedDns,
            clashYaml = clashYaml,
            singBoxJson = singBoxJson
        )
    }

    private fun isFilteredPrefix(normalized: String): Boolean {
        if (':' in normalized) {
            return normalized == "::/0" ||
                normalized == "::1/128" ||
                RouteRuleBuilder.isLinkLocalIpv6Prefix(normalized) ||
                normalized.startsWith("ff")
        }
        val octets = parseIpv4Octets(normalized.substringBefore('/')) ?: return true
        val a = octets[0]
        val b = octets[1]
        return normalized == "0.0.0.0/0" ||
            a == 127 ||
            (a == 169 && b == 254) ||
            a in 224..239
    }

    private fun ipv4ToLong(ip: String): Long? {
        val octets = parseIpv4Octets(ip) ?: return null
        return ((octets[0].toLong() shl 24) or
            (octets[1].toLong() shl 16) or
            (octets[2].toLong() shl 8) or
            octets[3].toLong()) and 0xFFFFFFFFL
    }

    private fun parseIpv4Octets(ip: String): IntArray? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0..3) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v
        }
        return out
    }
}
