package com.multiroute.util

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

    data class VpnRouteAssessment(
        val prefixes: List<String>,
        val hasDefaultRoute: Boolean,
        val coversBroadPublicSpace: Boolean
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

    fun assessRoutes(
        routes: Collection<String>,
        dnsServers: Collection<String> = emptyList(),
        linkAddresses: Collection<String> = emptyList()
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

        val sorted = candidates
            .sortedWith(compareBy<String>({ ':' in it }, { it }))
            .take(MAX_PREFIXES_PER_VPN)

        return VpnRouteAssessment(
            prefixes = sorted,
            hasDefaultRoute = false,
            coversBroadPublicSpace = false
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

    fun buildExcludedOwnerUidRanges(ownerUid: Int): List<IntRange> {
        if (!RouteRuleBuilder.isValidUid(ownerUid)) return emptyList()
        return listOf(0..(ownerUid - 1), (ownerUid + 1)..MAX_UID_RANGE)
            .filter { !it.isEmpty() }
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
