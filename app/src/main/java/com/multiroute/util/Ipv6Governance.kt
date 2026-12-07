package com.multiroute.util

/**
 * Runtime strategy for IPv6 DNS governance on assigned channels.
 */
enum class Ipv6DnsMode {
    DNAT_L1,
    FILTER_REJECT_L2,
    RULE_UNREACHABLE_L3,
    UNAVAILABLE
}

/**
 * Probed IPv6 netfilter and policy-routing capabilities of the running kernel.
 */
data class Ipv6KernelCapabilities(
    val probed: Boolean = false,
    val ip6Rule: Boolean = false,
    val ip6RuleDport: Boolean = false,
    val ip6tablesFilter: Boolean = false,
    val ip6tablesMangle: Boolean = false,
    val ip6tablesNat: Boolean = false
) {
    val canDisableIpv6PerApp: Boolean
        get() = ip6Rule

    val canIpv6DnsDnat: Boolean
        get() = ip6Rule && ip6tablesNat && ip6tablesMangle

    val bestFallbackDnsMode: Ipv6DnsMode
        get() = when {
            ip6tablesFilter -> Ipv6DnsMode.FILTER_REJECT_L2
            ip6Rule && ip6RuleDport -> Ipv6DnsMode.RULE_UNREACHABLE_L3
            else -> Ipv6DnsMode.UNAVAILABLE
        }

    val primaryDnsMode: Ipv6DnsMode
        get() = if (canIpv6DnsDnat) Ipv6DnsMode.DNAT_L1 else bestFallbackDnsMode

    companion object {
        /**
         * Conservative unprobed defaults: assumes `ip -6 rule` and `ip6tables filter/mangle`
         * exist (standard Android 11+), while never assuming `ip6tables -t nat`.
         */
        val DEFAULT_ASSUMED = Ipv6KernelCapabilities(
            probed = false,
            ip6Rule = true,
            ip6RuleDport = false,
            ip6tablesFilter = true,
            ip6tablesMangle = true,
            ip6tablesNat = false
        )
    }
}

/**
 * Pure helper for probing IPv6 kernel capabilities and validating global/ULA IPv6 DNS addresses.
 */
object Ipv6Governance {
    const val PROBE_BEGIN = "__MR_IPV6_CAPS_BEGIN__"
    const val PROBE_END = "__MR_IPV6_CAPS_END__"

    fun buildCapabilityProbeCommand(): String = listOf(
        "echo $PROBE_BEGIN",
        "${RouteRuleBuilder.IP_BIN} -6 rule show >/dev/null 2>&1 && echo IP6_RULE=1 || echo IP6_RULE=0",
        "(${RouteRuleBuilder.IP_BIN} -6 rule help 2>&1 | /system/bin/grep -Eq 'dport|ipproto') && echo IP6_RULE_DPORT=1 || echo IP6_RULE_DPORT=0",
        "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -S OUTPUT >/dev/null 2>&1 && echo IP6T_FILTER=1 || echo IP6T_FILTER=0",
        "${RouteRuleBuilder.IP6TABLES_BIN} -t mangle -S OUTPUT >/dev/null 2>&1 && echo IP6T_MANGLE=1 || echo IP6T_MANGLE=0",
        "${RouteRuleBuilder.IP6TABLES_BIN} -t nat -S OUTPUT >/dev/null 2>&1 && echo IP6T_NAT=1 || echo IP6T_NAT=0",
        "echo $PROBE_END"
    ).joinToString("; ")

    fun parseCapabilityProbeOutput(lines: Collection<String>): Ipv6KernelCapabilities {
        val trimmed = lines.map { it.trim() }.filter { it.isNotEmpty() }
        val beginIdx = trimmed.indexOf(PROBE_BEGIN)
        val slice = if (beginIdx >= 0) {
            val endIdx = trimmed.indexOf(PROBE_END).takeIf { it > beginIdx } ?: trimmed.size
            trimmed.subList(beginIdx + 1, endIdx)
        } else {
            trimmed
        }

        val flags = mutableMapOf<String, Boolean>()
        for (line in slice) {
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()
            if (value == "1" || value == "0") {
                flags[key] = value == "1"
            }
        }

        if (flags.isEmpty()) return Ipv6KernelCapabilities()

        return Ipv6KernelCapabilities(
            probed = true,
            ip6Rule = flags["IP6_RULE"] ?: false,
            ip6RuleDport = flags["IP6_RULE_DPORT"] ?: false,
            ip6tablesFilter = flags["IP6T_FILTER"] ?: false,
            ip6tablesMangle = flags["IP6T_MANGLE"] ?: false,
            ip6tablesNat = flags["IP6T_NAT"] ?: false
        )
    }

    /**
     * Validates and normalizes a global or ULA IPv6 literal (e.g. from `LinkProperties` or `dumpsys`).
     * Rejects unspecified (`::`), loopback (`::1`), link-local (`fe80::/10`), multicast (`ff00::/8`),
     * IPv4-mapped (`::ffff:0:0/96`), and any non-hex/unsafe characters.
     */
    fun normalizeGlobalIpv6Address(raw: String): String? {
        val stripped = raw.trim()
            .removePrefix("/")
            .substringBefore('%')
            .trim()
            .lowercase()
        if (stripped.isEmpty() || !stripped.contains(':')) return null
        if (!stripped.all { it in '0'..'9' || it in 'a'..'f' || it == ':' }) return null
        if (stripped.contains(":::")) return null

        val doubleColonIdx = stripped.indexOf("::")
        val hextets = if (doubleColonIdx >= 0) {
            // Reject more than one "::"
            if (stripped.indexOf("::", doubleColonIdx + 2) >= 0) return null
            val leftPart = stripped.substring(0, doubleColonIdx)
            val rightPart = stripped.substring(doubleColonIdx + 2)
            val left = if (leftPart.isEmpty()) emptyList() else leftPart.split(':')
            val right = if (rightPart.isEmpty()) emptyList() else rightPart.split(':')
            if (left.any { it.isEmpty() || it.length > 4 } || right.any { it.isEmpty() || it.length > 4 }) {
                return null
            }
            val missing = 8 - (left.size + right.size)
            if (missing < 1) return null
            val parsed = ArrayList<Int>(8)
            for (s in left) parsed.add(s.toIntOrNull(16) ?: return null)
            repeat(missing) { parsed.add(0) }
            for (s in right) parsed.add(s.toIntOrNull(16) ?: return null)
            parsed
        } else {
            val parts = stripped.split(':')
            if (parts.size != 8 || parts.any { it.isEmpty() || it.length > 4 }) return null
            parts.map { it.toIntOrNull(16) ?: return null }
        }

        if (hextets.size != 8) return null
        val allZero = hextets.all { it == 0 }
        if (allZero) return null
        val isLoopback = hextets.subList(0, 7).all { it == 0 } && hextets[7] == 1
        if (isLoopback) return null
        val h0 = hextets[0]
        if (h0 in 0xfe80..0xfebf) return null // Link-local fe80::/10
        if (h0 in 0xff00..0xffff) return null // Multicast ff00::/8
        val isIpv4Mapped = hextets.subList(0, 5).all { it == 0 } && hextets[5] == 0xffff
        if (isIpv4Mapped) return null

        return stripped
    }
}
