package com.multiroute.hotspot

import com.multiroute.util.RouteRuleBuilder

/**
 * Pure kernel rule builder for per-client hotspot/tethering blocking and per-client upstream routing.
 */
internal object HotspotPolicyRuleBuilder {

    const val TETHER_LOCAL_BYPASS_PREF = 14250
    const val TETHER_CLIENT_ROUTE_PREF = 14300
    const val BLOCK_FORWARD_CHAIN = "MULTIROUTE_TETHER_BLOCK"
    const val ROUTE_FORWARD_CHAIN = "MULTIROUTE_TETHER_FWD"
    const val ROUTE_NAT_CHAIN = "MULTIROUTE_TETHER_NAT"
    const val TC_BIN = "/system/bin/tc"

    data class ClientBlockSpec(
        val mac: String,
        val downstreamIface: String
    )

    data class ClientRouteSpec(
        val mac: String,
        val ipv4: String,
        val downstreamIface: String,
        val targetIface: String,
        val blockIpv6Leak: Boolean = true
    )

    fun buildCleanupCommands(): List<String> {
        val commands = mutableListOf<String>()
        for (pref in listOf(TETHER_LOCAL_BYPASS_PREF, TETHER_CLIENT_ROUTE_PREF)) {
            commands.add("while ${RouteRuleBuilder.IP_BIN} rule del pref $pref 2>/dev/null; do :; done;")
            commands.add("while ${RouteRuleBuilder.IP_BIN} -6 rule del pref $pref 2>/dev/null; do :; done;")
        }
        for (bin in listOf(RouteRuleBuilder.IPTABLES_BIN, RouteRuleBuilder.IP6TABLES_BIN)) {
            for (chain in listOf(BLOCK_FORWARD_CHAIN, ROUTE_FORWARD_CHAIN)) {
                commands.add("while $bin -t filter -D FORWARD -j $chain 2>/dev/null; do :; done;")
                commands.add("$bin -t filter -F $chain 2>/dev/null || true;")
                commands.add("$bin -t filter -X $chain 2>/dev/null || true;")
            }
        }
        commands.add("while ${RouteRuleBuilder.IPTABLES_BIN} -t nat -D POSTROUTING -j $ROUTE_NAT_CHAIN 2>/dev/null; do :; done;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $ROUTE_NAT_CHAIN 2>/dev/null || true;")
        commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -X $ROUTE_NAT_CHAIN 2>/dev/null || true;")
        return commands
    }

    fun buildClientPolicyScript(
        tetheredInterfaces: List<TetheredInterface>,
        blocks: List<ClientBlockSpec>,
        routes: List<ClientRouteSpec>,
        disableBpfOffloadOnDownstreams: Boolean = true
    ): String {
        val commands = mutableListOf<String>()
        commands.addAll(buildCleanupCommands())

        val validBlocks = blocks.mapNotNull { spec ->
            val mac = HotspotClientParser.normalizeMac(spec.mac) ?: return@mapNotNull null
            if (!RouteRuleBuilder.isValidInterfaceName(spec.downstreamIface)) return@mapNotNull null
            ClientBlockSpec(mac = mac, downstreamIface = spec.downstreamIface)
        }.distinctBy { it.mac to it.downstreamIface }
            .sortedWith(compareBy<ClientBlockSpec> { it.downstreamIface }.thenBy { it.mac })

        val validRoutes = routes.mapNotNull { spec ->
            val mac = HotspotClientParser.normalizeMac(spec.mac) ?: return@mapNotNull null
            if (!RouteRuleBuilder.isValidInterfaceName(spec.downstreamIface)) return@mapNotNull null
            if (!RouteRuleBuilder.isValidInterfaceName(spec.targetIface)) return@mapNotNull null
            if (spec.downstreamIface == spec.targetIface) return@mapNotNull null
            if (!RouteRuleBuilder.isValidPrefix("${spec.ipv4}/32")) return@mapNotNull null
            spec.copy(mac = mac)
        }.distinctBy { it.ipv4 to it.downstreamIface }
            .sortedWith(compareBy<ClientRouteSpec> { it.downstreamIface }.thenBy { it.ipv4 })

        if (validBlocks.isEmpty() && validRoutes.isEmpty()) {
            return commands.joinToString(" ")
        }

        val affectedDownstreams = (validBlocks.map { it.downstreamIface } + validRoutes.map { it.downstreamIface })
            .distinct()
            .sorted()
        if (disableBpfOffloadOnDownstreams) {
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

        if (validRoutes.isNotEmpty()) {
            val subnetByIface = tetheredInterfaces.associate { it.iface to it.ipv4Subnet }
            for (downstream in validRoutes.map { it.downstreamIface }.distinct().sorted()) {
                val subnet = subnetByIface[downstream]
                if (subnet != null && RouteRuleBuilder.isValidPrefix(subnet)) {
                    commands.add(
                        "${RouteRuleBuilder.IP_BIN} rule add iif $downstream to $subnet " +
                            "lookup local_network pref $TETHER_LOCAL_BYPASS_PREF;"
                    )
                }
            }

            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -N $ROUTE_FORWARD_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -F $ROUTE_FORWARD_CHAIN;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -N $ROUTE_NAT_CHAIN 2>/dev/null || true;")
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -F $ROUTE_NAT_CHAIN;")

            val needsV6Guard = validRoutes.any { it.blockIpv6Leak }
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
                }
            }

            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $ROUTE_FORWARD_CHAIN;")
            if (needsV6Guard) {
                commands.add("${RouteRuleBuilder.IP6TABLES_BIN} -t filter -I FORWARD $nextForwardPos -j $ROUTE_FORWARD_CHAIN;")
            }
            commands.add("${RouteRuleBuilder.IPTABLES_BIN} -t nat -I POSTROUTING 1 -j $ROUTE_NAT_CHAIN;")
        }

        return commands.joinToString(" ")
    }
}
