package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.IP6TABLES_BIN
import com.multiroute.util.RouteRuleBuilder.IPTABLES_BIN
import com.multiroute.util.RouteRuleBuilder.STATS_CONNMARK_MASK
import com.multiroute.util.RouteRuleBuilder.STATS_CONNMARK_MAX_UIDS
import com.multiroute.util.RouteRuleBuilder.STATS_IN_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.STATS_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.isLinkLocalIpv6Prefix
import com.multiroute.util.RouteRuleBuilder.isValidInterfaceName
import com.multiroute.util.RouteRuleBuilder.isValidPrefix
import com.multiroute.util.RouteRuleBuilder.isValidUid
import com.multiroute.util.RouteRuleBuilder.statsConnmarkHexForSlot

/** Generate per-UID mangle chains and counter commands for both address families. */
internal object AccountingRules {
    fun buildConnmarkProbeCommand(): String =
        "/system/bin/grep -qwi connmark /proc/net/ip_tables_matches 2>/dev/null && " +
            "/system/bin/grep -qi CONNMARK /proc/net/ip_tables_targets 2>/dev/null && " +
            "$IPTABLES_BIN -t mangle -m connmark -h >/dev/null 2>&1"

    /**
     * Builds IPv4 + IPv6 `mangle POSTROUTING` accounting commands in [STATS_MANGLE_CHAIN]
     * for [routedUids] across [accountingInterfaces], plus a non-loopback catch-all rule per UID.
     * When [enableBidirectional] is true, also stamps signed CONNMARK bits 22..29 on outbound packets
     * and creates [STATS_IN_MANGLE_CHAIN] in `mangle INPUT` for incoming RX accounting.
     * Excludes non-routable link-local/multicast/broadcast traffic chain-wide and private LAN
     * subnets for [lanBypassUids] so legitimate LAN bypass traffic is not misreported as escape.
     * Drops and deletes the chains cleanly when [routedUids] has no valid entries.
     */
    fun buildStatsAccountingCommands(
        routedUids: Collection<Int>,
        accountingInterfaces: Collection<String>,
        enableBidirectional: Boolean = false,
        lanBypassUids: Set<Int> = emptySet(),
        lanBypassExtraPrefixes: Collection<String> = emptyList(),
        vpnPassthroughCidrs: List<Pair<Int, List<String>>> = emptyList(),
        uidSlots: Map<Int, Int> = emptyMap()
    ): List<String> {
        val safeUids = routedUids.filter(::isValidUid).distinct().sorted()
        val safeIfaces = accountingInterfaces
            .filter { isValidInterfaceName(it) && it != "lo" }
            .distinct()
            .sorted()
            .take(12)
        val safeLanExtra = lanBypassExtraPrefixes
            .filter { isValidPrefix(it) && !isLinkLocalIpv6Prefix(it) }
            .distinct()
            .sorted()
        val safeVpnCidrs = vpnPassthroughCidrs.mapNotNull { (ownerUid, prefixes) ->
            val valid = prefixes.filter(::isValidPrefix).distinct().sorted()
            if (valid.isEmpty()) null else ownerUid to valid
        }

        val commands = mutableListOf<String>()
        val maskHex = "0x${STATS_CONNMARK_MASK.toString(16)}"
        val v4ChainSkipCidrs = listOf("169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32")
        val v6ChainSkipCidrs = listOf("fe80::/10", "ff00::/8")
        val v4InSkipCidrs = listOf("169.254.0.0/16", "224.0.0.0/4")
        val v6InSkipCidrs = listOf("fe80::/10", "ff00::/8")
        val v4LanCidrs = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16") +
            safeLanExtra.filterNot { it.contains(':') }
        val v6LanCidrs = listOf("fc00::/7") +
            safeLanExtra.filter { it.contains(':') }

        for (bin in listOf(IPTABLES_BIN, IP6TABLES_BIN)) {
            val isV6 = bin == IP6TABLES_BIN
            if (safeUids.isEmpty() || !enableBidirectional) {
                commands.add("$bin -t mangle -D INPUT -j $STATS_IN_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -F $STATS_IN_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -X $STATS_IN_MANGLE_CHAIN 2>/dev/null || true;")
            }
            if (safeUids.isEmpty()) {
                commands.add("$bin -t mangle -D POSTROUTING -j $STATS_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -F $STATS_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -X $STATS_MANGLE_CHAIN 2>/dev/null || true;")
            } else {
                commands.add("$bin -t mangle -N $STATS_MANGLE_CHAIN 2>/dev/null || true;")
                commands.add("$bin -t mangle -F $STATS_MANGLE_CHAIN;")
                commands.add(
                    "$bin -t mangle -C POSTROUTING -j $STATS_MANGLE_CHAIN 2>/dev/null || " +
                        "$bin -t mangle -A POSTROUTING -j $STATS_MANGLE_CHAIN;"
                )
                for (cidr in if (isV6) v6ChainSkipCidrs else v4ChainSkipCidrs) {
                    commands.add("$bin -t mangle -A $STATS_MANGLE_CHAIN -d $cidr -j RETURN;")
                }
                if (enableBidirectional) {
                    commands.add("$bin -t mangle -N $STATS_IN_MANGLE_CHAIN 2>/dev/null || true;")
                    commands.add("$bin -t mangle -F $STATS_IN_MANGLE_CHAIN;")
                    commands.add(
                        "$bin -t mangle -C INPUT -j $STATS_IN_MANGLE_CHAIN 2>/dev/null || " +
                            "$bin -t mangle -A INPUT -j $STATS_IN_MANGLE_CHAIN;"
                    )
                    for (cidr in if (isV6) v6InSkipCidrs else v4InSkipCidrs) {
                        commands.add("$bin -t mangle -A $STATS_IN_MANGLE_CHAIN -s $cidr -j RETURN;")
                    }
                }
                safeUids.forEachIndexed { idx, uid ->
                    val skipLan = uid in lanBypassUids
                    val lanCidrs = if (isV6) v6LanCidrs else v4LanCidrs
                    val vpnCidrsForUid = safeVpnCidrs
                        .asSequence()
                        .filter { (ownerUid, _) -> ownerUid != uid }
                        .flatMap { (_, cidrs) -> cidrs.asSequence() }
                        .filter { if (isV6) it.contains(':') else !it.contains(':') }
                        .toList()
                    val uidSkipCidrs = buildList {
                        if (skipLan) addAll(lanCidrs)
                        addAll(vpnCidrsForUid)
                    }.distinct()
                    for (cidr in uidSkipCidrs) {
                        commands.add(
                            "$bin -t mangle -A $STATS_MANGLE_CHAIN -m owner --uid-owner $uid -d $cidr -j RETURN;"
                        )
                    }
                    val slot = uidSlots[uid]?.takeIf { it in 1..STATS_CONNMARK_MAX_UIDS }
                        ?: if (uidSlots.isEmpty() && idx < STATS_CONNMARK_MAX_UIDS) idx + 1 else null
                    val markHex = if (enableBidirectional && slot != null) {
                        statsConnmarkHexForSlot(slot)
                    } else null
                    if (markHex != null) {
                        commands.add(
                            "$bin -t mangle -A $STATS_MANGLE_CHAIN -m owner --uid-owner $uid " +
                                "-j CONNMARK --set-xmark $markHex/$maskHex;"
                        )
                    }
                    for (iface in safeIfaces) {
                        commands.add("$bin -t mangle -A $STATS_MANGLE_CHAIN -m owner --uid-owner $uid -o $iface -j RETURN;")
                    }
                    commands.add("$bin -t mangle -A $STATS_MANGLE_CHAIN -m owner --uid-owner $uid ! -o lo -j RETURN;")
                    if (markHex != null) {
                        for (cidr in uidSkipCidrs) {
                            commands.add(
                                "$bin -t mangle -A $STATS_IN_MANGLE_CHAIN -m connmark --mark $markHex/$maskHex -s $cidr -j RETURN;"
                            )
                        }
                        for (iface in safeIfaces) {
                            commands.add(
                                "$bin -t mangle -A $STATS_IN_MANGLE_CHAIN -m connmark --mark $markHex/$maskHex -i $iface -j RETURN;"
                            )
                        }
                        commands.add(
                            "$bin -t mangle -A $STATS_IN_MANGLE_CHAIN -m connmark --mark $markHex/$maskHex ! -i lo -j RETURN;"
                        )
                    }
                }
            }
        }
        return commands
    }

    fun buildStatsResetCommands(): String =
        "$IPTABLES_BIN -t mangle -Z $STATS_MANGLE_CHAIN 2>/dev/null || true; " +
            "$IP6TABLES_BIN -t mangle -Z $STATS_MANGLE_CHAIN 2>/dev/null || true; " +
            "$IPTABLES_BIN -t mangle -Z $STATS_IN_MANGLE_CHAIN 2>/dev/null || true; " +
            "$IP6TABLES_BIN -t mangle -Z $STATS_IN_MANGLE_CHAIN 2>/dev/null || true;"

    fun buildStatsReadCommand(): String =
        "$IPTABLES_BIN -t mangle -L $STATS_MANGLE_CHAIN -nvx 2>/dev/null; " +
            "echo '${AppTrafficStatsParser.V6_SEPARATOR}'; " +
            "$IP6TABLES_BIN -t mangle -L $STATS_MANGLE_CHAIN -nvx 2>/dev/null; " +
            "echo '${AppTrafficStatsParser.IN_V4_SEPARATOR}'; " +
            "$IPTABLES_BIN -t mangle -L $STATS_IN_MANGLE_CHAIN -nvx 2>/dev/null; " +
            "echo '${AppTrafficStatsParser.IN_V6_SEPARATOR}'; " +
            "$IP6TABLES_BIN -t mangle -L $STATS_IN_MANGLE_CHAIN -nvx 2>/dev/null"
}
