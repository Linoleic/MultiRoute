package com.multiroute.hotspot

import com.multiroute.util.RouteRuleBuilder

/**
 * Pure kernel rule builder for per-client hotspot/tethering blocking, per-client upstream routing,
 * whole-hotspot VPN sharing (with DNS DNAT), per-client traffic accounting, and optional fixed TTL.
 */
internal object HotspotPolicyRuleBuilder {

    const val TETHER_LOCAL_BYPASS_PREF = 14250
    const val TETHER_VPN_CIDR_PASSTHROUGH_PREF = 14275
    const val TETHER_CLIENT_ROUTE_PREF = 14300
    const val TETHER_VPN_SHARE_PREF = 14350
    const val BLOCK_FORWARD_CHAIN = "MULTIROUTE_TETHER_BLOCK"
    const val ISOLATION_FORWARD_CHAIN = "MULTIROUTE_TETHER_ISO"
    const val KILLSWITCH_FORWARD_CHAIN = "MULTIROUTE_TETHER_KILL"
    const val ROUTE_FORWARD_CHAIN = "MULTIROUTE_TETHER_FWD"
    const val ROUTE_NAT_CHAIN = "MULTIROUTE_TETHER_NAT"
    const val DNS_NAT_CHAIN = "MULTIROUTE_TETHER_DNS"
    const val DNS6_INPUT_CHAIN = "MULTIROUTE_TETHER_DNS6"
    const val IPMODE_INPUT_CHAIN = "MULTIROUTE_TETHER_IPMODE_IN"
    const val IPMODE_OUTPUT_CHAIN = "MULTIROUTE_TETHER_IPMODE_OUT"
    const val IPMODE_FORWARD_CHAIN = "MULTIROUTE_TETHER_IPMODE_FWD"
    const val STATS_MANGLE_CHAIN = "MULTIROUTE_TETHER_STATS"
    const val TTL_MANGLE_CHAIN = "MULTIROUTE_TETHER_TTL"
    const val V6_STATS_SEPARATOR = "---MULTIROUTE_TETHER_V6---"
    const val TC_BIN = "/system/bin/tc"
    const val TC_DHCP_FILTER_PREF = 1200

    data class ClientBlockSpec(
        val mac: String,
        val downstreamIface: String
    )

    data class ClientRouteSpec(
        val mac: String,
        val ipv4: String,
        val downstreamIface: String,
        val targetIface: String,
        val blockIpv6Leak: Boolean = true,
        val isVpnTarget: Boolean = false,
        val vpnDnsIpv4: String? = null
    )

    data class VpnShareSpec(
        val vpnIface: String,
        val vpnDnsIpv4: String? = null
    )

    data class VpnCidrPassthroughSpec(
        val vpnIface: String,
        val prefixes: List<String>
    )

    fun buildCleanupCommands(tetheredInterfaces: List<TetheredInterface> = emptyList()): List<String> {
        val commands = mutableListOf<String>()
        for (pref in listOf(
            TETHER_LOCAL_BYPASS_PREF,
            TETHER_VPN_CIDR_PASSTHROUGH_PREF,
            TETHER_CLIENT_ROUTE_PREF,
            TETHER_VPN_SHARE_PREF
        )) {
            commands.add("while ${RouteRuleBuilder.IP_BIN} rule del pref $pref 2>/dev/null; do :; done;")
            commands.add("while ${RouteRuleBuilder.IP_BIN} -6 rule del pref $pref 2>/dev/null; do :; done;")
        }
        for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
            for (chain in listOf(
                BLOCK_FORWARD_CHAIN,
                ISOLATION_FORWARD_CHAIN,
                KILLSWITCH_FORWARD_CHAIN,
                IPMODE_FORWARD_CHAIN,
                ROUTE_FORWARD_CHAIN
            )) {
                commands.add("while $bin -t filter -D FORWARD -j $chain 2>/dev/null; do :; done;")
                commands.add("$bin -t filter -F $chain 2>/dev/null || true;")
                commands.add("$bin -t filter -X $chain 2>/dev/null || true;")
            }
            commands.add("while $bin -t filter -D INPUT -j $IPMODE_INPUT_CHAIN 2>/dev/null; do :; done;")
            commands.add("$bin -t filter -F $IPMODE_INPUT_CHAIN 2>/dev/null || true;")
            commands.add("$bin -t filter -X $IPMODE_INPUT_CHAIN 2>/dev/null || true;")
            commands.add("while $bin -t filter -D OUTPUT -j $IPMODE_OUTPUT_CHAIN 2>/dev/null; do :; done;")
            commands.add("$bin -t filter -F $IPMODE_OUTPUT_CHAIN 2>/dev/null || true;")
            commands.add("$bin -t filter -X $IPMODE_OUTPUT_CHAIN 2>/dev/null || true;")
        }
        commands.add(
            "for p in /sys/class/net/ap_br_*/brif/*/isolated /sys/class/net/wlan*/brif/*/isolated; do " +
                "[ -w \"\$p\" ] && echo 0 > \"\$p\" 2>/dev/null; done || true;"
        )
        commands.add("while ${RouteRuleBuilder.IPTABLES_BIN} -t nat -D POSTROUTING -j $ROUTE_NAT_CHAIN 2>/dev/null; do :; done;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $ROUTE_NAT_CHAIN 2>/dev/null || true;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -X $ROUTE_NAT_CHAIN 2>/dev/null || true;")
        commands.add("while ${RouteRuleBuilder.IPTABLES_BIN} -t nat -D PREROUTING -j $DNS_NAT_CHAIN 2>/dev/null; do :; done;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $DNS_NAT_CHAIN 2>/dev/null || true;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -X $DNS_NAT_CHAIN 2>/dev/null || true;")
        commands.add("while ${RouteRuleBuilder.IP6TABLES_BIN} -t filter -D INPUT -j $DNS6_INPUT_CHAIN 2>/dev/null; do :; done;")
        commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $DNS6_INPUT_CHAIN 2>/dev/null || true;")
        commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -X $DNS6_INPUT_CHAIN 2>/dev/null || true;")
        commands.add("while ${RouteRuleBuilder.IPTABLES_BIN} -t mangle -D FORWARD -j $TTL_MANGLE_CHAIN 2>/dev/null; do :; done;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t mangle -F $TTL_MANGLE_CHAIN 2>/dev/null || true;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t mangle -X $TTL_MANGLE_CHAIN 2>/dev/null || true;")
        for (iface in tetheredInterfaces.map { it.iface }.filter(RouteRuleBuilder::isValidInterfaceName).distinct().sorted()) {
            commands.add("$TC_BIN filter del dev $iface ingress pref $TC_DHCP_FILTER_PREF 2>/dev/null || true;")
            commands.add("$TC_BIN filter del dev $iface egress pref $TC_DHCP_FILTER_PREF 2>/dev/null || true;")
        }
        return commands
    }

    fun buildClientPolicyScript(
        tetheredInterfaces: List<TetheredInterface>,
        blocks: List<ClientBlockSpec>,
        routes: List<ClientRouteSpec>,
        disableBpfOffloadOnDownstreams: Boolean = true,
        vpnShare: VpnShareSpec? = null,
        fixedTtlValue: Int? = null,
        keepBpfOffloadDisabled: Boolean = false,
        clientIsolationEnabled: Boolean = false,
        vpnKillSwitchActive: Boolean = false,
        vpnCidrPassthroughs: List<VpnCidrPassthroughSpec> = emptyList(),
        ipMode: HotspotIpMode = HotspotIpMode.DUAL_STACK
    ): String {
        val commands = mutableListOf<String>()
        commands.addAll(buildCleanupCommands(tetheredInterfaces))

        val validTethered = tetheredInterfaces.filter { RouteRuleBuilder.isValidInterfaceName(it.iface) }
        val isIpv6Only = ipMode == HotspotIpMode.IPV6_ONLY
        val validBlocks = blocks.mapNotNull { spec ->
            val mac = HotspotClientParser.normalizeMac(spec.mac) ?: return@mapNotNull null
            if (!RouteRuleBuilder.isValidInterfaceName(spec.downstreamIface)) return@mapNotNull null
            ClientBlockSpec(mac = mac, downstreamIface = spec.downstreamIface)
        }.distinctBy { it.mac to it.downstreamIface }
            .sortedWith(compareBy<ClientBlockSpec> { it.downstreamIface }.thenBy { it.mac })

        val validRoutes = if (isIpv6Only) {
            emptyList()
        } else {
            routes.mapNotNull { spec ->
                val mac = HotspotClientParser.normalizeMac(spec.mac) ?: return@mapNotNull null
                if (!RouteRuleBuilder.isValidInterfaceName(spec.downstreamIface)) return@mapNotNull null
                if (!RouteRuleBuilder.isValidInterfaceName(spec.targetIface)) return@mapNotNull null
                if (spec.downstreamIface == spec.targetIface) return@mapNotNull null
                if (!RouteRuleBuilder.isValidPrefix("${spec.ipv4}/32")) return@mapNotNull null
                val safeDns = spec.vpnDnsIpv4?.takeIf { RouteRuleBuilder.isValidPrefix("$it/32") }
                spec.copy(mac = mac, vpnDnsIpv4 = safeDns)
            }.distinctBy { it.ipv4 to it.downstreamIface }
                .sortedWith(compareBy<ClientRouteSpec> { it.downstreamIface }.thenBy { it.ipv4 })
        }

        val validVpnShare = if (isIpv6Only) {
            null
        } else {
            vpnShare?.takeIf {
                validTethered.isNotEmpty() &&
                    RouteRuleBuilder.isValidInterfaceName(it.vpnIface) &&
                    validTethered.none { t -> t.iface == it.vpnIface }
            }?.let { spec ->
                spec.copy(vpnDnsIpv4 = spec.vpnDnsIpv4?.takeIf { RouteRuleBuilder.isValidPrefix("$it/32") })
            }
        }

        val validTtl = if (isIpv6Only) null else fixedTtlValue?.takeIf { it in 1..255 && validTethered.isNotEmpty() }
        val effectiveIsolation = clientIsolationEnabled && validTethered.isNotEmpty()
        val effectiveKillSwitch = !isIpv6Only && vpnKillSwitchActive && validVpnShare == null && validTethered.isNotEmpty()
        val validVpnCidrPassthroughs = if (isIpv6Only || validTethered.isEmpty()) {
            emptyList()
        } else {
            vpnCidrPassthroughs.mapNotNull { spec ->
                if (!RouteRuleBuilder.isValidInterfaceName(spec.vpnIface)) return@mapNotNull null
                if (validTethered.any { t -> t.iface == spec.vpnIface }) return@mapNotNull null
                if (spec.vpnIface == validVpnShare?.vpnIface) return@mapNotNull null
                val ipv4Prefixes = spec.prefixes
                    .asSequence()
                    .mapNotNull(com.multiroute.util.VpnIntranetPassthroughPolicy::normalizePrefix)
                    .filter { !it.contains(':') && RouteRuleBuilder.isValidPrefix(it) }
                    .distinct()
                    .sorted()
                    .toList()
                if (ipv4Prefixes.isEmpty()) null else VpnCidrPassthroughSpec(spec.vpnIface, ipv4Prefixes)
            }.sortedBy { it.vpnIface }
        }

        val hasIpModePolicy = ipMode != HotspotIpMode.DUAL_STACK && validTethered.isNotEmpty()
        val suppressIpv6RaRs = validTethered.isNotEmpty() && (
            ipMode == HotspotIpMode.IPV4_ONLY ||
                (ipMode == HotspotIpMode.DUAL_STACK && validVpnShare != null && validRoutes.none { !it.blockIpv6Leak })
            )

        val affectedDownstreams = if (
            validVpnShare != null ||
            validVpnCidrPassthroughs.isNotEmpty() ||
            keepBpfOffloadDisabled ||
            validTtl != null ||
            effectiveIsolation ||
            effectiveKillSwitch ||
            hasIpModePolicy
        ) {
            validTethered.map { it.iface }.distinct().sorted()
        } else {
            (validBlocks.map { it.downstreamIface } + validRoutes.map { it.downstreamIface })
                .distinct()
                .sorted()
        }

        if (
            validBlocks.isEmpty() &&
            validRoutes.isEmpty() &&
            validVpnShare == null &&
            validVpnCidrPassthroughs.isEmpty() &&
            validTtl == null &&
            !effectiveIsolation &&
            !effectiveKillSwitch &&
            !hasIpModePolicy
        ) {
            if (keepBpfOffloadDisabled && affectedDownstreams.isNotEmpty() && disableBpfOffloadOnDownstreams) {
                for (iface in affectedDownstreams) {
                    commands.add("$TC_BIN filter del dev $iface ingress 2>/dev/null || true;")
                }
            }
            return commands.joinToString(" ")
        }

        // Clear system eBPF offload BEFORE installing any custom tc u32 filters.
        if (disableBpfOffloadOnDownstreams && affectedDownstreams.isNotEmpty()) {
            for (iface in affectedDownstreams) {
                commands.add("$TC_BIN filter del dev $iface ingress 2>/dev/null || true;")
            }
        }

        var nextForwardPos = 1
        if (validBlocks.isNotEmpty()) {
            for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
                commands.add("$bin -t filter -N $BLOCK_FORWARD_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t filter -F $BLOCK_FORWARD_CHAIN;")
                for (spec in validBlocks) {
                    commands.add(
                        "$bin -t filter -A $BLOCK_FORWARD_CHAIN -i ${spec.downstreamIface} " +
                            "-m mac --mac-source ${spec.mac} -j DROP;"
                    )
                }
                commands.add("$bin -t filter -I FORWARD $nextForwardPos -j $BLOCK_FORWARD_CHAIN;")
            }
            nextForwardPos++
        }

        if (effectiveIsolation) {
            val tetheredIfaces = validTethered.map { it.iface }.distinct().sorted()
            for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
                commands.add("$bin -t filter -N $ISOLATION_FORWARD_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t filter -F $ISOLATION_FORWARD_CHAIN;")
                for (srcIface in tetheredIfaces) {
                    for (dstIface in tetheredIfaces) {
                        commands.add(
                            "$bin -t filter -A $ISOLATION_FORWARD_CHAIN -i $srcIface -o $dstIface -j DROP;"
                        )
                    }
                }
                commands.add("$bin -t filter -I FORWARD $nextForwardPos -j $ISOLATION_FORWARD_CHAIN;")
            }
            for (iface in tetheredIfaces) {
                commands.add(
                    "for p in /sys/class/net/$iface/brif/*/isolated; do " +
                        "[ -w \"\$p\" ] && echo 1 > \"\$p\" 2>/dev/null; done || true;"
                )
            }
            nextForwardPos++
        }

        if (effectiveKillSwitch) {
            val tetheredIfaces = validTethered.map { it.iface }.distinct().sorted()
            for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
                commands.add("$bin -t filter -N $KILLSWITCH_FORWARD_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t filter -F $KILLSWITCH_FORWARD_CHAIN;")
                for (spec in validRoutes) {
                    if (!spec.isVpnTarget) {
                        commands.add(
                            "$bin -t filter -A $KILLSWITCH_FORWARD_CHAIN -i ${spec.downstreamIface} " +
                                "-m mac --mac-source ${spec.mac} -j RETURN;"
                        )
                    }
                }
            }
            for (iface in tetheredIfaces) {
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $KILLSWITCH_FORWARD_CHAIN " +
                        "-i $iface -j REJECT --reject-with icmp-admin-prohibited;"
                )
                commands.add(
                    "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $KILLSWITCH_FORWARD_CHAIN " +
                        "-i $iface -j REJECT --reject-with icmp6-adm-prohibited;"
                )
            }
            for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
                commands.add("$bin -t filter -I FORWARD $nextForwardPos -j $KILLSWITCH_FORWARD_CHAIN;")
            }
            nextForwardPos++
        }

        val needsRoutingOrVpn = validRoutes.isNotEmpty() || validVpnShare != null || validVpnCidrPassthroughs.isNotEmpty()
        if (needsRoutingOrVpn) {
            val subnetByIface = validTethered.associate { it.iface to it.ipv4Subnet }
            val bypassDownstreams = if (validVpnShare != null || validVpnCidrPassthroughs.isNotEmpty()) {
                validTethered.map { it.iface }.distinct().sorted()
            } else {
                validRoutes.map { it.downstreamIface }.distinct().sorted()
            }
            for (downstream in bypassDownstreams) {
                val subnet = subnetByIface[downstream]
                if (subnet != null && RouteRuleBuilder.isValidPrefix(subnet)) {
                    commands.add(
                        "${RouteRuleBuilder.IP_BIN} rule add iif $downstream to $subnet " +
                            "lookup $downstream pref $TETHER_LOCAL_BYPASS_PREF;"
                    )
                }
            }

            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -N $ROUTE_FORWARD_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -F $ROUTE_FORWARD_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -N $ROUTE_NAT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $ROUTE_NAT_CHAIN;")

            val needsV6Guard = validVpnShare != null || validRoutes.any { it.blockIpv6Leak }
            if (needsV6Guard) {
                commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -N $ROUTE_FORWARD_CHAIN 2>/dev/null || true;")
                commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $ROUTE_FORWARD_CHAIN;")
            }

            for (spec in validRoutes) {
                commands.add(
                    "${RouteRuleBuilder.IP_BIN} rule add iif ${spec.downstreamIface} " +
                        "from ${spec.ipv4}/32 lookup ${spec.targetIface} pref $TETHER_CLIENT_ROUTE_PREF;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                        "-i ${spec.downstreamIface} -s ${spec.ipv4}/32 -o ${spec.targetIface} -j ACCEPT;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                        "-i ${spec.targetIface} -d ${spec.ipv4}/32 -o ${spec.downstreamIface} " +
                        "-m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $ROUTE_NAT_CHAIN " +
                        "-s ${spec.ipv4}/32 -o ${spec.targetIface} -j MASQUERADE;"
                )
                if (spec.blockIpv6Leak) {
                    commands.add(
                        "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                            "-i ${spec.downstreamIface} -m mac --mac-source ${spec.mac} " +
                            "-j REJECT --reject-with icmp6-adm-prohibited;"
                    )
                } else if (validVpnShare != null) {
                    commands.add(
                        "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                            "-i ${spec.downstreamIface} -m mac --mac-source ${spec.mac} -j RETURN;"
                    )
                }
            }

            for (spec in validVpnCidrPassthroughs) {
                for (entry in validTethered.sortedBy { it.iface }) {
                    val downstream = entry.iface
                    val subnetPrefix = entry.ipv4Subnet?.takeIf { RouteRuleBuilder.isValidPrefix(it) }
                    val natSrc = if (subnetPrefix != null) "-s $subnetPrefix " else ""
                    for (prefix in spec.prefixes) {
                        commands.add(
                            "${RouteRuleBuilder.IP_BIN} rule add iif $downstream to $prefix " +
                                "lookup ${spec.vpnIface} pref $TETHER_VPN_CIDR_PASSTHROUGH_PREF;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                                "-i $downstream -d $prefix -o ${spec.vpnIface} -j ACCEPT;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                                "-i ${spec.vpnIface} -s $prefix -o $downstream " +
                                "-m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $ROUTE_NAT_CHAIN " +
                                "$natSrc-d $prefix -o ${spec.vpnIface} -j MASQUERADE;"
                        )
                    }
                }
            }

            if (validVpnShare != null) {
                for (entry in validTethered.sortedBy { it.iface }) {
                    val downstream = entry.iface
                    commands.add(
                        "${RouteRuleBuilder.IP_BIN} rule add iif $downstream " +
                            "lookup ${validVpnShare.vpnIface} pref $TETHER_VPN_SHARE_PREF;"
                    )
                    commands.add(
                        "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                            "-i $downstream -o ${validVpnShare.vpnIface} -j ACCEPT;"
                    )
                    commands.add(
                        "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                            "-i ${validVpnShare.vpnIface} -o $downstream " +
                            "-m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT;"
                    )
                    val subnetPrefix = entry.ipv4Subnet?.takeIf { RouteRuleBuilder.isValidPrefix(it) }
                    val natSrc = if (subnetPrefix != null) "-s $subnetPrefix " else ""
                    commands.add(
                        "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $ROUTE_NAT_CHAIN " +
                            "$natSrc-o ${validVpnShare.vpnIface} -j MASQUERADE;"
                    )
                    commands.add(
                        "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $ROUTE_FORWARD_CHAIN " +
                            "-i $downstream -j REJECT --reject-with icmp6-adm-prohibited;"
                    )
                }
            }

            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $ROUTE_FORWARD_CHAIN;")
            if (needsV6Guard) {
                commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $ROUTE_FORWARD_CHAIN;")
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -I POSTROUTING 1 -j $ROUTE_NAT_CHAIN;")
        }

        val hasVpnDns = (validVpnShare?.vpnDnsIpv4 != null) ||
            validRoutes.any { it.isVpnTarget && it.vpnDnsIpv4 != null }
        if (hasVpnDns) {
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -N $DNS_NAT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $DNS_NAT_CHAIN;")
            for (spec in validRoutes) {
                if (!spec.isVpnTarget) {
                    commands.add(
                        "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $DNS_NAT_CHAIN " +
                            "-i ${spec.downstreamIface} -s ${spec.ipv4}/32 -j RETURN;"
                    )
                } else {
                    val dns = spec.vpnDnsIpv4 ?: continue
                    for (proto in listOf("udp", "tcp")) {
                        commands.add(
                            "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $DNS_NAT_CHAIN " +
                                "-i ${spec.downstreamIface} -s ${spec.ipv4}/32 -p $proto --dport 53 " +
                                "-j DNAT --to-destination $dns:53;"
                        )
                    }
                }
            }
            val wholeDns = validVpnShare?.vpnDnsIpv4
            if (wholeDns != null) {
                for (entry in validTethered.sortedBy { it.iface }) {
                    for (proto in listOf("udp", "tcp")) {
                        commands.add(
                            "${RouteRuleBuilder.IPTABLES_BIN} -t nat -A $DNS_NAT_CHAIN " +
                                "-i ${entry.iface} -p $proto --dport 53 -j DNAT --to-destination $wholeDns:53;"
                        )
                    }
                }
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -I PREROUTING 1 -j $DNS_NAT_CHAIN;")

            // Fast-reject IPv6 DNS (53/853) on hotspot INPUT so dual-stack clients fall back
            // immediately to IPv4 DNS and hit MULTIROUTE_TETHER_DNS instead of leaking to dnsmasq.
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -N $DNS6_INPUT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $DNS6_INPUT_CHAIN;")
            for (spec in validRoutes) {
                if (!spec.isVpnTarget) {
                    commands.add(
                        "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $DNS6_INPUT_CHAIN " +
                            "-i ${spec.downstreamIface} -m mac --mac-source ${spec.mac} -j RETURN;"
                    )
                } else if (spec.vpnDnsIpv4 != null) {
                    for (port in listOf(53, 853)) {
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $DNS6_INPUT_CHAIN " +
                                "-i ${spec.downstreamIface} -m mac --mac-source ${spec.mac} " +
                                "-p udp --dport $port -j REJECT --reject-with icmp6-port-unreachable;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $DNS6_INPUT_CHAIN " +
                                "-i ${spec.downstreamIface} -m mac --mac-source ${spec.mac} " +
                                "-p tcp --dport $port -j REJECT --reject-with tcp-reset;"
                        )
                    }
                }
            }
            if (wholeDns != null) {
                for (entry in validTethered.sortedBy { it.iface }) {
                    for (port in listOf(53, 853)) {
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $DNS6_INPUT_CHAIN " +
                                "-i ${entry.iface} -p udp --dport $port " +
                                "-j REJECT --reject-with icmp6-port-unreachable;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $DNS6_INPUT_CHAIN " +
                                "-i ${entry.iface} -p tcp --dport $port " +
                                "-j REJECT --reject-with tcp-reset;"
                        )
                    }
                }
            }
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I INPUT 1 -j $DNS6_INPUT_CHAIN;")
        }

        if (validTtl != null) {
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t mangle -N $TTL_MANGLE_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t mangle -F $TTL_MANGLE_CHAIN;")
            for (entry in validTethered.sortedBy { it.iface }) {
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t mangle -A $TTL_MANGLE_CHAIN " +
                        "-i ${entry.iface} -j TTL --ttl-set $validTtl;"
                )
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t mangle -I FORWARD 1 -j $TTL_MANGLE_CHAIN;")
        }

        val sortedIfaces = validTethered.map { it.iface }.distinct().sorted()
        if (suppressIpv6RaRs) {
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -N $IPMODE_OUTPUT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $IPMODE_OUTPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -N $IPMODE_INPUT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $IPMODE_INPUT_CHAIN;")
            for (iface in sortedIfaces) {
                commands.add(
                    "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $IPMODE_OUTPUT_CHAIN " +
                        "-o $iface -p icmpv6 --icmpv6-type router-advertisement -j DROP;"
                )
                commands.add(
                    "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                        "-i $iface -p icmpv6 --icmpv6-type router-solicitation -j DROP;"
                )
                if (ipMode == HotspotIpMode.IPV4_ONLY) {
                    for (port in listOf(53, 853)) {
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                                "-i $iface -p udp --dport $port -j REJECT --reject-with icmp6-port-unreachable;"
                        )
                        commands.add(
                            "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                                "-i $iface -p tcp --dport $port -j REJECT --reject-with tcp-reset;"
                        )
                    }
                }
            }
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I OUTPUT 1 -j $IPMODE_OUTPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I INPUT 1 -j $IPMODE_INPUT_CHAIN;")
        }

        if (ipMode == HotspotIpMode.IPV4_ONLY && sortedIfaces.isNotEmpty()) {
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -N $IPMODE_FORWARD_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -F $IPMODE_FORWARD_CHAIN;")
            for (iface in sortedIfaces) {
                commands.add(
                    "${RouteRuleBuilder.IP6TABLES_BIN} -t filter -A $IPMODE_FORWARD_CHAIN " +
                        "-i $iface -j REJECT --reject-with icmp6-adm-prohibited;"
                )
            }
            commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $IPMODE_FORWARD_CHAIN;")
        }

        if (ipMode == HotspotIpMode.IPV6_ONLY && sortedIfaces.isNotEmpty()) {
            for (iface in sortedIfaces) {
                commands.add("$TC_BIN qdisc add dev $iface clsact 2>/dev/null || true;")
                commands.add(
                    "$TC_BIN filter add dev $iface ingress pref $TC_DHCP_FILTER_PREF protocol ip u32 " +
                        "match ip protocol 17 0xff match ip dport 67 0xffff police rate 1bps burst 1 drop 2>/dev/null || true;"
                )
                commands.add(
                    "$TC_BIN filter add dev $iface egress pref $TC_DHCP_FILTER_PREF protocol ip u32 " +
                        "match ip protocol 17 0xff match ip sport 67 0xffff police rate 1bps burst 1 drop 2>/dev/null || true;"
                )
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -N $IPMODE_INPUT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -F $IPMODE_INPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -N $IPMODE_OUTPUT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -F $IPMODE_OUTPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -N $IPMODE_FORWARD_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -F $IPMODE_FORWARD_CHAIN;")
            for (iface in sortedIfaces) {
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                        "-i $iface -p udp --dport 67 -j DROP;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                        "-i $iface -p udp --dport 53 -j REJECT --reject-with icmp-port-unreachable;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $IPMODE_INPUT_CHAIN " +
                        "-i $iface -p tcp --dport 53 -j REJECT --reject-with tcp-reset;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $IPMODE_OUTPUT_CHAIN " +
                        "-o $iface -p udp --sport 67 -j DROP;"
                )
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t filter -A $IPMODE_FORWARD_CHAIN " +
                        "-i $iface -j REJECT --reject-with icmp-admin-prohibited;"
                )
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -I INPUT 1 -j $IPMODE_INPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -I OUTPUT 1 -j $IPMODE_OUTPUT_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $IPMODE_FORWARD_CHAIN;")
        }

        return commands.joinToString(" ")
    }

    fun buildStatsAccountingCommands(
        clients: Collection<HotspotClient>,
        enabled: Boolean
    ): List<String> {
        val validClients = if (!enabled) emptyList() else clients.mapNotNull { client ->
            val mac = HotspotClientParser.normalizeMac(client.mac) ?: return@mapNotNull null
            if (!RouteRuleBuilder.isValidInterfaceName(client.iface)) return@mapNotNull null
            client.copy(
                mac = mac,
                ipv4 = client.ipv4?.takeIf { RouteRuleBuilder.isValidPrefix("$it/32") },
                ipv6Addresses = client.ipv6Addresses.filter { RouteRuleBuilder.isValidPrefix("$it/128") }
            )
        }.distinctBy { it.mac to it.iface }
            .sortedWith(compareBy<HotspotClient> { it.iface }.thenBy { it.mac })

        val commands = mutableListOf<String>()
        for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
            if (validClients.isEmpty()) {
                commands.add("while $bin -t mangle -D FORWARD -j $STATS_MANGLE_CHAIN 2>/dev/null; do :; done;")
                commands.add("$bin -t mangle -F $STATS_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -X $STATS_MANGLE_CHAIN 2>/dev/null || true;")
            } else {
                commands.add("$bin -t mangle -N $STATS_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -F $STATS_MANGLE_CHAIN;")
                commands.add(
                    "$bin -t mangle -C FORWARD -j $STATS_MANGLE_CHAIN 2>/dev/null || " +
                        "$bin -t mangle -I FORWARD 1 -j $STATS_MANGLE_CHAIN;"
                )
            }
        }
        if (validClients.isEmpty()) return commands

        for (client in validClients) {
            for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
                commands.add(
                    "$bin -t mangle -A $STATS_MANGLE_CHAIN -i ${client.iface} " +
                        "-m mac --mac-source ${client.mac} -j RETURN;"
                )
            }
            client.ipv4?.let { ipv4 ->
                commands.add(
                    "${RouteRuleBuilder.IPTABLES_BIN} -t mangle -A $STATS_MANGLE_CHAIN " +
                        "-o ${client.iface} -d $ipv4/32 -j RETURN;"
                )
            }
            for (ipv6 in client.ipv6Addresses) {
                commands.add(
                    "${RouteRuleBuilder.IP6TABLES_BIN} -t mangle -A $STATS_MANGLE_CHAIN " +
                        "-o ${client.iface} -d $ipv6/128 -j RETURN;"
                )
            }
        }
        return commands
    }

    fun buildStatsReadCommand(): String =
        "${RouteRuleBuilder.IPTABLES_BIN} -t mangle -L $STATS_MANGLE_CHAIN -nvx 2>/dev/null; " +
            "echo '$V6_STATS_SEPARATOR'; " +
            "${RouteRuleBuilder.IP6TABLES_BIN} -t mangle -L $STATS_MANGLE_CHAIN -nvx 2>/dev/null"

    fun buildStatsResetCommand(): String =
        "${RouteRuleBuilder.IPTABLES_BIN} -t mangle -Z $STATS_MANGLE_CHAIN 2>/dev/null || true; " +
            "${RouteRuleBuilder.IP6TABLES_BIN} -t mangle -Z $STATS_MANGLE_CHAIN 2>/dev/null || true;"
}
