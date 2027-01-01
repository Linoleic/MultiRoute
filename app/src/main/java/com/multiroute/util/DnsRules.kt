package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.DNS6_FILTER_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_NAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_SNAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_FWMARK_MASK
import com.multiroute.util.RouteRuleBuilder.DNS_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_MARK_PREF
import com.multiroute.util.RouteRuleBuilder.DNS_NAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_SNAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.IP6TABLES_BIN
import com.multiroute.util.RouteRuleBuilder.IPTABLES_BIN
import com.multiroute.util.RouteRuleBuilder.IPV6_DNS_BLOCK_PREF
import com.multiroute.util.RouteRuleBuilder.IP_BIN
import com.multiroute.util.RouteRuleBuilder.isValidInterfaceName
import com.multiroute.util.RouteRuleBuilder.isValidPrefix
import com.multiroute.util.RouteRuleBuilder.isValidUid

/** Map per-channel resolvers to UIDs and render capability-aware IPv4 and IPv6 rules. */
internal object DnsRules {
    /** Maps every assigned UID to the resolvers of the channel it was assigned to. */
    fun resolveUidResolvers(
        channelToUidsMap: Map<String, List<Int>>,
        channelResolvers: Map<String, List<String>>,
        excludedUids: Set<Int> = emptySet()
    ): Map<Int, List<String>> {
        if (channelResolvers.isEmpty()) return emptyMap()
        val result = mutableMapOf<Int, List<String>>()
        for ((iface, uids) in channelToUidsMap) {
            // Only IPv4 resolvers for now: the redirect below is an iptables (not ip6tables) rule.
            val resolvers = channelResolvers[iface].orEmpty().filter { it.isNotBlank() && !it.contains(':') }
            if (resolvers.isEmpty()) continue
            for (uid in uids) {
                if (uid in excludedUids) continue
                result[uid] = resolvers
            }
        }
        return result
    }

    /** Maps every assigned UID to the valid global/ULA IPv6 resolvers of its assigned channel. */
    fun resolveUidIpv6Resolvers(
        channelToUidsMap: Map<String, List<Int>>,
        channelResolvers: Map<String, List<String>>,
        excludedUids: Set<Int> = emptySet()
    ): Map<Int, List<String>> {
        if (channelResolvers.isEmpty()) return emptyMap()
        val result = mutableMapOf<Int, List<String>>()
        for ((iface, uids) in channelToUidsMap) {
            val resolvers = channelResolvers[iface].orEmpty()
                .mapNotNull(Ipv6Governance::normalizeGlobalIpv6Address)
                .distinct()
            if (resolvers.isEmpty()) continue
            for (uid in uids) {
                if (!isValidUid(uid) || uid in excludedUids) continue
                result[uid] = resolvers
            }
        }
        return result
    }

    /**
     * Builds 3-tier IPv6 DNS governance commands gated by probed [capabilities]:
     * - L1: `ip6tables -t nat` DNAT + `mangle` fwmark + `ip -6 rule` + `MASQUERADE` when supported
     * - L2: `ip6tables -t filter` `REJECT` (`icmp6-port-unreachable` / `tcp-reset`) for instant IPv4 DNS fallback
     * - L3: `ip -6 rule ... ipproto udp/tcp dport 53 unreachable` when `ip6tables -t filter` is absent
     *
     * Never invokes `ip6tables -t nat` when [Ipv6KernelCapabilities.ip6tablesNat] is false.
     */
    fun buildIpv6DnsCommands(
        uidIpv6Resolvers: Map<Int, List<String>>,
        uidIpv4FallbackUids: Collection<Int>,
        uidInterfaces: Map<Int, String> = emptyMap(),
        capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities.DEFAULT_ASSUMED,
        dnsMarkPref: Int = DNS_MARK_PREF,
        dnsBlockPref: Int = IPV6_DNS_BLOCK_PREF,
        useRestore: Boolean = false
    ): List<String> {
        val firewall = DnsFirewall(useRestore, capabilities)

        // Capability-gated cleanup so unsupported tables are never touched.
        if (capabilities.ip6tablesNat) {
            firewall.legacy("while $IP6TABLES_BIN -t nat -D OUTPUT -j $DNS6_NAT_CHAIN 2>/dev/null; do :; done;")
            firewall.legacy("$IP6TABLES_BIN -t nat -F $DNS6_NAT_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IP6TABLES_BIN -t nat -X $DNS6_NAT_CHAIN 2>/dev/null || true;")
            firewall.legacy("while $IP6TABLES_BIN -t nat -D POSTROUTING -j $DNS6_SNAT_CHAIN 2>/dev/null; do :; done;")
            firewall.legacy("$IP6TABLES_BIN -t nat -F $DNS6_SNAT_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IP6TABLES_BIN -t nat -X $DNS6_SNAT_CHAIN 2>/dev/null || true;")
        }
        if (capabilities.ip6tablesMangle) {
            firewall.legacy("while $IP6TABLES_BIN -t mangle -D OUTPUT -j $DNS6_MANGLE_CHAIN 2>/dev/null; do :; done;")
            firewall.legacy("$IP6TABLES_BIN -t mangle -F $DNS6_MANGLE_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IP6TABLES_BIN -t mangle -X $DNS6_MANGLE_CHAIN 2>/dev/null || true;")
        }
        if (capabilities.ip6tablesFilter) {
            firewall.legacy("while $IP6TABLES_BIN -t filter -D OUTPUT -j $DNS6_FILTER_CHAIN 2>/dev/null; do :; done;")
            firewall.legacy("$IP6TABLES_BIN -t filter -F $DNS6_FILTER_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IP6TABLES_BIN -t filter -X $DNS6_FILTER_CHAIN 2>/dev/null || true;")
        }

        val usableL1 = if (capabilities.canIpv6DnsDnat) {
            uidIpv6Resolvers.filterKeys(::isValidUid)
                .mapValues { (_, resolvers) ->
                    resolvers.firstNotNullOfOrNull(Ipv6Governance::normalizeGlobalIpv6Address)
                }
                .filterValues { it != null }
        } else {
            emptyMap()
        }

        if (usableL1.isNotEmpty()) {
            firewall.legacy("$IP6TABLES_BIN -t nat -N $DNS6_NAT_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IP6TABLES_BIN -t nat -F $DNS6_NAT_CHAIN;")
            firewall.legacy(
                "$IP6TABLES_BIN -t nat -C OUTPUT -j $DNS6_NAT_CHAIN 2>/dev/null || " +
                    "$IP6TABLES_BIN -t nat -A OUTPUT -j $DNS6_NAT_CHAIN;"
            )

            val referencedIfaces = usableL1.keys
                .mapNotNull { uidInterfaces[it]?.takeIf(::isValidInterfaceName) }
                .distinct()
                .sorted()
                .take(127)
            val ifaceMarks = referencedIfaces.mapIndexed { idx, iface ->
                iface to String.format(java.util.Locale.US, "0x%08x", (idx + 1) shl 24)
            }.toMap()

            if (ifaceMarks.isNotEmpty()) {
                firewall.legacy("$IP6TABLES_BIN -t mangle -N $DNS6_MANGLE_CHAIN 2>/dev/null || true;")
                firewall.legacy("$IP6TABLES_BIN -t mangle -F $DNS6_MANGLE_CHAIN;")
                firewall.legacy("$IP6TABLES_BIN -t mangle -I OUTPUT 1 -j $DNS6_MANGLE_CHAIN;")
                firewall.legacy("$IP6TABLES_BIN -t nat -N $DNS6_SNAT_CHAIN 2>/dev/null || true;")
                firewall.legacy("$IP6TABLES_BIN -t nat -F $DNS6_SNAT_CHAIN;")
                firewall.legacy(
                    "$IP6TABLES_BIN -t nat -C POSTROUTING -j $DNS6_SNAT_CHAIN 2>/dev/null || " +
                        "$IP6TABLES_BIN -t nat -A POSTROUTING -j $DNS6_SNAT_CHAIN;"
                )
                firewall.append(
                    "nat", DNS6_SNAT_CHAIN,
                    "-m mark ! --mark 0x0/$DNS_FWMARK_MASK -j MASQUERADE"
                )
                for ((iface, markHex) in ifaceMarks) {
                    firewall.policy("$IP_BIN -6 rule add fwmark $markHex/$DNS_FWMARK_MASK lookup $iface pref $dnsMarkPref;")
                }
            }

            for ((uid, resolver) in usableL1.toSortedMap()) {
                val markHex = uidInterfaces[uid]?.let { ifaceMarks[it] }
                for (proto in listOf("udp", "tcp")) {
                    if (markHex != null) {
                        firewall.append(
                            "mangle", DNS6_MANGLE_CHAIN,
                            "-m owner --uid-owner $uid " +
                                "! -d ::1/128 -p $proto --dport 53 -j MARK --set-xmark $markHex/$DNS_FWMARK_MASK"
                        )
                    }
                    firewall.append(
                        "nat", DNS6_NAT_CHAIN,
                        "-m owner --uid-owner $uid " +
                            "! -d ::1/128 -p $proto --dport 53 -j DNAT --to-destination [$resolver]:53"
                    )
                }
            }
        }

        val fallbackUids = uidIpv4FallbackUids
            .filter { isValidUid(it) && it !in usableL1 }
            .distinct()
            .sorted()

        if (fallbackUids.isNotEmpty()) {
            if (capabilities.ip6tablesFilter) {
                firewall.legacy("$IP6TABLES_BIN -t filter -N $DNS6_FILTER_CHAIN 2>/dev/null || true;")
                firewall.legacy("$IP6TABLES_BIN -t filter -F $DNS6_FILTER_CHAIN;")
                firewall.legacy(
                    "$IP6TABLES_BIN -t filter -C OUTPUT -j $DNS6_FILTER_CHAIN 2>/dev/null || " +
                        "$IP6TABLES_BIN -t filter -A OUTPUT -j $DNS6_FILTER_CHAIN;"
                )
                for (uid in fallbackUids) {
                    firewall.append(
                        "filter", DNS6_FILTER_CHAIN,
                        "-m owner --uid-owner $uid " +
                            "! -d ::1/128 -p udp --dport 53 -j REJECT --reject-with icmp6-port-unreachable"
                    )
                    firewall.append(
                        "filter", DNS6_FILTER_CHAIN,
                        "-m owner --uid-owner $uid " +
                            "! -d ::1/128 -p tcp --dport 53 -j REJECT --reject-with tcp-reset"
                    )
                }
            } else if (capabilities.ip6Rule && capabilities.ip6RuleDport) {
                for (uid in fallbackUids) {
                    firewall.policy(
                        "$IP_BIN -6 rule add uidrange $uid-$uid ipproto udp dport 53 unreachable pref $dnsBlockPref;"
                    )
                    firewall.policy(
                        "$IP_BIN -6 rule add uidrange $uid-$uid ipproto tcp dport 53 unreachable pref $dnsBlockPref;"
                    )
                }
            }
        }

        return firewall.build()
    }

    /**
     * Builds the NAT + mangle rules that send an assigned app's DNS queries to its channel's own resolver.
     *
     * Android chooses the resolver from the *default* network, independently of where the kernel routes
     * the packets, so an assigned app would otherwise query an address that may only be reachable over a
     * different link (or keep querying the resolver of a VPN tunnel). DNAT rewrites the destination,
     * which triggers `ip_route_me_harder()` with `uid=0` — so we also stamp an interface-specific fwmark
     * in `mangle OUTPUT` (and masquerade in `nat POSTROUTING` if the source address changed) so the
     * rerouted packet still hits its assigned channel's routing table.
     */
    fun buildDnsRedirectCommands(
        uidResolvers: Map<Int, List<String>>,
        uidInterfaces: Map<Int, String> = emptyMap(),
        dnsMarkPref: Int = DNS_MARK_PREF,
        useRestore: Boolean = false
    ): List<String> {
        // Every command ends with `;`: the whole sync script is joined with spaces, so a missing separator
        // makes the shell treat the next command as an argument of this one (that silently produced an
        // empty chain containing nothing but the flush).
        val firewall = DnsFirewall(useRestore)
        firewall.legacy("$IPTABLES_BIN -t nat -N $DNS_NAT_CHAIN 2>/dev/null || true;")
        firewall.legacy("$IPTABLES_BIN -t nat -F $DNS_NAT_CHAIN;")
        firewall.legacy("$IPTABLES_BIN -t mangle -N $DNS_MANGLE_CHAIN 2>/dev/null || true;")
        firewall.legacy("$IPTABLES_BIN -t mangle -F $DNS_MANGLE_CHAIN;")
        firewall.legacy("$IPTABLES_BIN -t nat -N $DNS_SNAT_CHAIN 2>/dev/null || true;")
        firewall.legacy("$IPTABLES_BIN -t nat -F $DNS_SNAT_CHAIN;")

        val usable = uidResolvers.filterKeys { isValidUid(it) }
            .mapValues { (_, resolvers) -> resolvers.firstOrNull { isValidPrefix("$it/32") } }
            .filterValues { it != null }

        if (usable.isEmpty()) {
            firewall.legacy("$IPTABLES_BIN -t nat -D OUTPUT -j $DNS_NAT_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IPTABLES_BIN -t mangle -D OUTPUT -j $DNS_MANGLE_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IPTABLES_BIN -t nat -D POSTROUTING -j $DNS_SNAT_CHAIN 2>/dev/null || true;")
            return firewall.build()
        }
        firewall.legacy(
            "$IPTABLES_BIN -t nat -C OUTPUT -j $DNS_NAT_CHAIN 2>/dev/null || " +
                    "$IPTABLES_BIN -t nat -A OUTPUT -j $DNS_NAT_CHAIN;"
        )

        val referencedIfaces = usable.keys
            .mapNotNull { uidInterfaces[it]?.takeIf(::isValidInterfaceName) }
            .distinct()
            .sorted()
            .take(127)
        val ifaceMarks = referencedIfaces.mapIndexed { idx, iface ->
            iface to String.format(java.util.Locale.US, "0x%08x", (idx + 1) shl 24)
        }.toMap()

        if (ifaceMarks.isNotEmpty()) {
            firewall.legacy("while $IPTABLES_BIN -t mangle -D OUTPUT -j $DNS_MANGLE_CHAIN 2>/dev/null; do :; done;")
            firewall.legacy("$IPTABLES_BIN -t mangle -I OUTPUT 1 -j $DNS_MANGLE_CHAIN;")
            firewall.legacy(
                "$IPTABLES_BIN -t nat -C POSTROUTING -j $DNS_SNAT_CHAIN 2>/dev/null || " +
                        "$IPTABLES_BIN -t nat -A POSTROUTING -j $DNS_SNAT_CHAIN;"
            )
            firewall.append(
                "nat", DNS_SNAT_CHAIN,
                "-m mark ! --mark 0x0/$DNS_FWMARK_MASK -j MASQUERADE"
            )
            for ((iface, markHex) in ifaceMarks) {
                firewall.policy("$IP_BIN rule add fwmark $markHex/$DNS_FWMARK_MASK lookup $iface pref $dnsMarkPref;")
            }
        } else {
            firewall.legacy("$IPTABLES_BIN -t mangle -D OUTPUT -j $DNS_MANGLE_CHAIN 2>/dev/null || true;")
            firewall.legacy("$IPTABLES_BIN -t nat -D POSTROUTING -j $DNS_SNAT_CHAIN 2>/dev/null || true;")
        }

        for ((uid, resolver) in usable.toSortedMap()) {
            val markHex = uidInterfaces[uid]?.let { ifaceMarks[it] }
            for (proto in listOf("udp", "tcp")) {
                if (markHex != null) {
                    firewall.append(
                        "mangle", DNS_MANGLE_CHAIN,
                        "-m owner --uid-owner $uid " +
                                "-p $proto --dport 53 -j MARK --set-xmark $markHex/$DNS_FWMARK_MASK"
                    )
                }
                firewall.append(
                    "nat", DNS_NAT_CHAIN,
                    "-m owner --uid-owner $uid " +
                            "-p $proto --dport 53 -j DNAT --to-destination $resolver:53"
                )
            }
        }
        return firewall.build()
    }
}
