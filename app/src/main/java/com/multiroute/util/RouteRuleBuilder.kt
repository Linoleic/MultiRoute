package com.multiroute.util

/**
 * Pure helper object responsible for building Linux policy routing rules for IPv4 and IPv6,
 * local network (LAN) bypass rules, and input sanitization to prevent command injection.
 */
object RouteRuleBuilder {
    private val SAFE_IFACE_REGEX = Regex("^[a-zA-Z0-9_.]{1,15}$")
    private val SAFE_IPV4_PREFIX_REGEX = Regex("""^(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)/(?:[0-9]|[1-2][0-9]|3[0-2])$""")
    private val SAFE_IPV6_PREFIX_REGEX = Regex("""^[0-9a-fA-F:]+/(?:[0-9]|[1-9][0-9]|1[0-2][0-8])$""")

    const val DEFAULT_RULE_PREF = 14500
    const val TRANSIENT_RULE_GUARD_PREF = DEFAULT_RULE_PREF - 1
    const val VPN_CIDR_PASSTHROUGH_PREF = 12900
    const val IPV6_DISABLE_PREF = 12850
    const val IPV6_DNS_BLOCK_PREF = 12810
    const val DNS_MARK_PREF = 12800
    const val LEGACY_DNS_MARK_PREF = 14450
    const val LAN_BYPASS_PREF = 14400
    const val VPN_CIDR_WATCH_SENTINEL = "vpn_cidr_watch"
    const val BOOT_LOG_PATH = "/data/adb/multiroute/last_boot_sync.log"

    /**
     * Effective uid→interface snapshot, published atomically by the app after kernel synchronization.
     * Hooks prefer it over base preferences, including an empty snapshot. Only the app writes it.
     */
    const val RULE_CACHE_PATH = "/data/system/multiroute_rules_cache"

    /**
     * Root-writable marker holding the number of stored scenario plans, or absent when there are none.
     * The app publishes it on every sync; the module (inside system_server, always awake) reads it to
     * decide whether a link change is worth waking the app for, since plans are the only thing whose
     * effect depends on the current links.
     */
    const val SCENARIO_PLAN_MARKER = "/data/system/multiroute_scenario_plans"
    const val CONFIGURED_ROUTE_INTERFACES = "/data/system/multiroute_configured_route_interfaces"

    /**
     * Absolute path to the platform `ip` binary.
     *
     * Mandatory: these commands are also deployed as a `service.d` script, and there the PATH puts
     * busybox first - busybox's `ip` applet only understands the built-in table names
     * (`main`/`local`/`default`) and rejects interface-named tables such as `wlan1`
     * (`ip: invalid argument 'wlan1' to 'table'`), which silently broke every per-UID rule and the
     * readiness probe on a real device.
     */
    const val IP_BIN = "/system/bin/ip"

    /**
     * Absolute path to the platform `iptables` binary, for the same reason as [IP_BIN]: the boot script
     * runs with busybox first in PATH, and only the platform binary is guaranteed to exist.
     */
    const val IPTABLES_BIN = "/system/bin/iptables"

    /** Absolute path to the platform `ip6tables` binary. */
    const val IP6TABLES_BIN = "/system/bin/ip6tables"

    /** Absolute path to the platform `settings` binary. */
    const val SETTINGS_BIN = "/system/bin/settings"

    /** Android `Settings.Secure` key holding `;`-separated cellular-preferred UIDs. */
    const val MOBILE_DATA_PREFERRED_UIDS_KEY = "mobile_data_preferred_uids"

    /** Dedicated mangle POSTROUTING chain for per-UID × outgoing-interface accounting. */
    const val STATS_MANGLE_CHAIN = "MULTIROUTE_STATS"

    /** Dedicated mangle INPUT chain for per-CONNMARK × incoming-interface RX accounting. */
    const val STATS_IN_MANGLE_CHAIN = "MULTIROUTE_STATS_IN"

    /**
     * Dedicated CONNMARK bitfield (bits 22..29, mask 0x3fc00000) avoiding AOSP fwmark (0..19),
     * AOSP bw_mangle (bit 20), HyperOS/QCOM conntrack flags (bit 21), and wakeupctrl (bit 31).
     * High 2 bits (28..29) carry fixed signature `0b10` (0x20000000); low 6 bits (22..27) carry
     * 1-based UID slot IDs (1..63), ensuring at least 2 set bits so single-bit OEM marks never collide.
     */
    const val STATS_CONNMARK_SHIFT = 22
    const val STATS_CONNMARK_SIGNATURE = 0x20000000
    const val STATS_CONNMARK_MASK = 0x3fc00000
    const val STATS_CONNMARK_MAX_UIDS = 63

    fun statsConnmarkValueForSlot(slot: Int): Int {
        require(slot in 1..STATS_CONNMARK_MAX_UIDS) { "Invalid CONNMARK slot: $slot" }
        return STATS_CONNMARK_SIGNATURE or (slot shl STATS_CONNMARK_SHIFT)
    }

    fun statsConnmarkHexForSlot(slot: Int): String =
        "0x${statsConnmarkValueForSlot(slot).toUInt().toString(16)}"

    /** Dedicated NAT chain for the DNS redirect, so it can be flushed without touching anything else. */
    const val DNS_NAT_CHAIN = "MULTIROUTE_DNS"

    /** Dedicated mangle chain that stamps per-interface fwmark on redirected DNS packets before NAT. */
    const val DNS_MANGLE_CHAIN = "MULTIROUTE_DNS_MARK"

    /** Dedicated NAT POSTROUTING chain to masquerade marked DNS packets when rerouted across interfaces. */
    const val DNS_SNAT_CHAIN = "MULTIROUTE_DNS_SNAT"

    /** Dedicated IPv6 NAT chain for L1 IPv6 DNS redirect when `ip6tables -t nat` is available. */
    const val DNS6_NAT_CHAIN = "MULTIROUTE_DNS6"

    /** Dedicated IPv6 mangle chain for stamping per-interface fwmark on redirected IPv6 DNS packets. */
    const val DNS6_MANGLE_CHAIN = "MULTIROUTE_DNS6_MARK"

    /** Dedicated IPv6 NAT POSTROUTING chain for masquerading marked IPv6 DNS packets. */
    const val DNS6_SNAT_CHAIN = "MULTIROUTE_DNS6_SNAT"

    /** Dedicated IPv6 filter OUTPUT chain for L2 fast-fail REJECT when falling back to IPv4 DNS. */
    const val DNS6_FILTER_CHAIN = "MULTIROUTE_DNS6_REJECT"

    /** Dedicated mangle OUTPUT chain that lets active VPN egress bypass Qualcomm/HyperOS `qcom_SLA`. */
    const val SLA_GUARD_MANGLE_CHAIN = "MULTIROUTE_SLA_GUARD"

    /** Qualcomm/HyperOS SLM mangle OUTPUT wrapper chain that splits TCP connections across physical links. */
    const val QCOM_SLM_WRAPPER_CHAIN = "qcom_SLM_wapper"

    data class SlaGuardStatus(val qcomSlaPresent: Boolean, val guardProtected: Boolean)

    /** Bits 24..30 of fwmark, disjoint from Android netd (0x001fffff) and wakeupctrl (0x80000000). */
    const val DNS_FWMARK_MASK = "0x7f000000"

    /**
     * Validates whether an interface name consists strictly of alphanumeric and safe chars.
     * Prevents shell command injection vulnerabilities.
     */
    fun isValidInterfaceName(iface: String): Boolean {
        return SAFE_IFACE_REGEX.matches(iface)
    }

    /**
     * Validates whether an IPv4 or IPv6 CIDR prefix is syntactically well-formed and safe.
     */
    fun isValidPrefix(prefix: String): Boolean {
        return SAFE_IPV4_PREFIX_REGEX.matches(prefix) || SAFE_IPV6_PREFIX_REGEX.matches(prefix)
    }

    /**
     * Returns true if [prefix] is an IPv6 link-local CIDR prefix (`fe80::/10`).
     */
    internal fun isLinkLocalIpv6Prefix(prefix: String): Boolean {
        if (!prefix.contains(':')) return false
        val firstHextet = prefix.substringBefore(':').toIntOrNull(16) ?: return false
        return firstHextet in 0xfe80..0xfebf
    }

    /**
     * Validates whether an Android UID is in valid user app range.
     */
    fun isValidUid(uid: Int): Boolean {
        return uid >= 10000 && uid % 100000 >= 10000
    }

    /**
     * Builds cleanup commands for routing rules at specified preference levels.
     */
    fun buildCleanupCommands(
        prefs: List<Int> = listOf(
            DEFAULT_RULE_PREF,
            VPN_CIDR_PASSTHROUGH_PREF,
            IPV6_DISABLE_PREF,
            IPV6_DNS_BLOCK_PREF,
            LAN_BYPASS_PREF,
            DNS_MARK_PREF,
            LEGACY_DNS_MARK_PREF
        )
    ): List<String> {
        val commands = mutableListOf<String>()
        for (pref in prefs) {
            commands.add("while $IP_BIN rule del pref $pref 2>/dev/null; do :; done;")
            commands.add("while $IP_BIN -6 rule del pref $pref 2>/dev/null; do :; done;")
        }
        return commands
    }

    /**
     * Builds local network (LAN) bypass rules at [lanBypassPref] priority.
     * Generates direct subnet rules for connected interfaces (IPv4 and IPv6) to route
     * on-link traffic directly through the associated channel rather than misrouting across channels.
     * Also retains RFC1918 and link-local ranges as fallbacks.
     */
    fun buildLanBypassCommands(
        connectedPrefixes: Map<String, List<String>>,
        lanBypassPref: Int,
        uid: Int
    ): List<String> {
        if (!isValidUid(uid)) return emptyList()
        val commands = mutableListOf<String>()
        val selector = "uidrange $uid-$uid"

        // 1. Channel-specific direct on-link subnet bypass rules (IPv4 & IPv6)
        val sortedIfaces = connectedPrefixes.keys.sorted()
        for (iface in sortedIfaces) {
            if (!isValidInterfaceName(iface)) continue
            val prefixes = connectedPrefixes[iface]?.distinct()?.sorted() ?: continue
            for (prefix in prefixes) {
                if (isValidPrefix(prefix) && !isLinkLocalIpv6Prefix(prefix)) {
                    if (prefix.contains(":")) {
                        commands.add("$IP_BIN -6 rule add $selector to $prefix lookup $iface pref $lanBypassPref;")
                    } else {
                        commands.add("$IP_BIN rule add $selector to $prefix lookup $iface pref $lanBypassPref;")
                    }
                }
            }
        }

        // Private-subnet fallbacks for this physically routed UID.
        commands.add("$IP_BIN rule add $selector to 192.168.0.0/16 lookup main pref $lanBypassPref;")
        commands.add("$IP_BIN rule add $selector to 10.0.0.0/8 lookup main pref $lanBypassPref;")
        commands.add("$IP_BIN rule add $selector to 172.16.0.0/12 lookup main pref $lanBypassPref;")
        commands.add("$IP_BIN rule add $selector to 169.254.0.0/16 lookup main pref $lanBypassPref;")

        // 3. IPv6 link-local bypass
        commands.add("$IP_BIN -6 rule add $selector to fe80::/10 lookup local pref $lanBypassPref;")

        return commands
    }

    /**
     * Builds per-UID routing rules for both IPv4 and IPv6.
     * Rejects invalid interfaces and UIDs.
     *
     * When a UID is in [strictFailClosedUids], an `unreachable` guard is appended at the same [pref]
     * right after the `lookup <iface>` rule for both IPv4 and IPv6 so that if the interface or its
     * routing table disappears before the next sync, traffic fails closed instead of leaking to the
     * system default network.
     */
    fun buildUidRoutingCommands(
        channelToUidsMap: Map<String, List<Int>>,
        pref: Int = DEFAULT_RULE_PREF,
        vpnInterfaces: Set<String> = emptySet(),
        strictFailClosedUids: Set<Int> = emptySet()
    ): List<String> {
        val commands = mutableListOf<String>()
        val sortedChannels = channelToUidsMap.keys.sorted()
        for (iface in sortedChannels) {
            if (!isValidInterfaceName(iface)) continue
            val isPhysical = iface !in vpnInterfaces && !isTunnelInterface(iface)
            val uids = channelToUidsMap[iface]?.filter { isValidUid(it) }?.distinct()?.sorted() ?: continue
            for (uid in uids) {
                val failClosed = uid in strictFailClosedUids
                commands.add("$IP_BIN rule add uidrange $uid-$uid lookup $iface pref $pref;")
                if (failClosed) {
                    commands.add("$IP_BIN rule add unreachable uidrange $uid-$uid pref $pref;")
                }
                commands.add("$IP_BIN -6 rule add uidrange $uid-$uid lookup $iface pref $pref;")
                if (isPhysical || failClosed) {
                    // Keep the guard even while IPv6 works: an IPv4-only physical channel or a later
                    // route withdrawal must not let this UID fall through to another link. A successful
                    // lookup above wins first.
                    commands.add("$IP_BIN -6 rule add unreachable uidrange $uid-$uid pref $pref;")
                }
            }
        }
        return commands
    }

    /**
     * Builds `unreachable` blocking rules at [pref] for UIDs whose assigned channel is offline
     * and configured to block fallback rather than falling back to the system default network.
     */
    fun buildOfflineBlockCommands(
        offlineBlockedUids: Collection<Int>,
        pref: Int = DEFAULT_RULE_PREF,
        capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities.DEFAULT_ASSUMED
    ): List<String> {
        val validUids = offlineBlockedUids.filter(::isValidUid).distinct().sorted()
        if (validUids.isEmpty()) return emptyList()
        val commands = mutableListOf<String>()
        for (uid in validUids) {
            commands.add("$IP_BIN rule add unreachable uidrange $uid-$uid pref $pref;")
            if (capabilities.ip6Rule) {
                commands.add("$IP_BIN -6 rule add unreachable uidrange $uid-$uid pref $pref;")
            }
        }
        return commands
    }

    /**
     * Builds high-priority destination-prefix (`to <prefix>`) passthrough rules for non-global
     * secondary VPNs so all apps (excluding the VPN's own owner UID to prevent loopback) can reach
     * intranet targets while continuing to use their primary VPN or default network for Internet traffic.
     */
    fun buildVpnCidrPassthroughCommands(
        targets: List<VpnIntranetPassthroughPolicy.VpnPassthroughTarget>,
        pref: Int = VPN_CIDR_PASSTHROUGH_PREF,
        blocked: Set<Int> = emptySet()
    ): List<String> {
        if (targets.isEmpty()) return emptyList()
        val commands = mutableListOf<String>()
        for (target in targets.sortedBy { it.interfaceName }) {
            if (!isValidInterfaceName(target.interfaceName)) continue
            val uidRanges = VpnIntranetPassthroughPolicy.buildExcludedOwnerUidRanges(target.ownerUid, blocked)
            if (uidRanges.isEmpty()) continue
            val prefixes = target.prefixes
                .asSequence()
                .mapNotNull(VpnIntranetPassthroughPolicy::normalizePrefix)
                .filter { !isLinkLocalIpv6Prefix(it) }
                .distinct()
                .sortedWith(compareBy<String>({ ':' in it }, { it }))
                .toList()
            for (prefix in prefixes) {
                val ipCmd = if (':' in prefix) "$IP_BIN -6" else IP_BIN
                for (range in uidRanges) {
                    commands.add(
                        "$ipCmd rule add iif lo uidrange ${range.first}-${range.last} " +
                            "to $prefix lookup ${target.interfaceName} pref $pref;"
                    )
                }
            }
        }
        return commands
    }

    /**
     * Builds per-UID IPv6 disable rules (`unreachable` at [pref]) using pure `ip -6 rule`.
     * Runs above channel/VPN rules while keeping `pref 0` (`local` / `::1`) intact so apps
     * immediately receive `ENETUNREACH` and fall back to IPv4 without `ip6tables` dependency.
     */
    fun buildIpv6DisableCommands(
        ipv6DisabledUids: Collection<Int>,
        pref: Int = IPV6_DISABLE_PREF,
        capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities.DEFAULT_ASSUMED
    ): List<String> {
        if (!capabilities.ip6Rule) return emptyList()
        val validUids = ipv6DisabledUids.filter(::isValidUid).distinct().sorted()
        if (validUids.isEmpty()) return emptyList()
        return validUids.map { uid ->
            "$IP_BIN -6 rule add unreachable uidrange $uid-$uid pref $pref;"
        }
    }

    /**
     * Generates a single script string to synchronize kernel policy routing rules.
     */
    fun buildFullSyncScript(
        channelToUidsMap: Map<String, List<Int>>,
        connectedPrefixes: Map<String, List<String>> = emptyMap(),
        pref: Int = DEFAULT_RULE_PREF,
        lanBypassPref: Int = LAN_BYPASS_PREF,
        channelResolvers: Map<String, List<String>> = emptyMap(),
        vpnInterfaces: Set<String> = emptySet(),
        dnsExcludedUids: Set<Int> = emptySet(),
        dnsMarkPref: Int = DNS_MARK_PREF,
        vpnCidrTargets: List<VpnIntranetPassthroughPolicy.VpnPassthroughTarget> = emptyList(),
        vpnCidrPref: Int = VPN_CIDR_PASSTHROUGH_PREF,
        ipv6DisabledUids: Set<Int> = emptySet(),
        ipv6Capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities.DEFAULT_ASSUMED,
        ipv6DisablePref: Int = IPV6_DISABLE_PREF,
        ipv6DnsBlockPref: Int = IPV6_DNS_BLOCK_PREF,
        offlineBlockedUids: Set<Int> = emptySet(),
        strictFailClosedUids: Set<Int> = emptySet(),
        useIpBatch: Boolean = false,
        restoreDns4: Boolean = false,
        restoreDns6: Boolean = false
    ): String {
        val uidCmds = buildUidRoutingCommands(channelToUidsMap, pref, vpnInterfaces, strictFailClosedUids)
        val routedUids = channelToUidsMap.filterKeys(::isValidInterfaceName).values.flatten().toSet()
        val offlineCmds = buildOfflineBlockCommands(offlineBlockedUids - routedUids, pref, ipv6Capabilities)
        val transientPref = pref - 1
        val hasPrimaryRules = uidCmds.isNotEmpty() || offlineCmds.isNotEmpty()

        val commands = mutableListOf<String>()
        fun cleanup(prefs: List<Int>) {
            commands += if (useIpBatch) IpRuleBatch.cleanup(prefs) else buildCleanupCommands(prefs)
        }
        fun install(rules: List<String>) {
            commands += if (useIpBatch) IpRuleBatch.install(rules) else rules
        }
        if (useIpBatch || restoreDns4 || restoreDns6) commands += "set -o pipefail || exit 1;"
        cleanup(listOf(transientPref))
        if (hasPrimaryRules) {
            // Make-before-break: install transient guard rules at [pref - 1] before deleting [pref]
            // so high-frequency apps never hit a routing vacuum window mid-sync.
            install(
                buildUidRoutingCommands(channelToUidsMap, transientPref, vpnInterfaces, strictFailClosedUids) +
                    buildOfflineBlockCommands(offlineBlockedUids - routedUids, transientPref, ipv6Capabilities)
            )
        }
        cleanup(
            listOf(pref, vpnCidrPref, ipv6DisablePref, ipv6DnsBlockPref, lanBypassPref,
                dnsMarkPref, LEGACY_DNS_MARK_PREF).distinct()
        )
        val primary = mutableListOf<String>()
        primary += buildIpv6DisableCommands(ipv6DisabledUids, ipv6DisablePref, ipv6Capabilities)
        // CIDR passthrough precedes unreachable rules, so exclude blocked UIDs here too.
        primary += buildVpnCidrPassthroughCommands(vpnCidrTargets, vpnCidrPref, offlineBlockedUids - routedUids)

        if (uidCmds.isNotEmpty()) {
            val physicalPrefixes = connectedPrefixes.filterKeys {
                it !in vpnInterfaces && !isTunnelInterface(it)
            }
            val physicalUids = channelToUidsMap.filterKeys {
                isValidInterfaceName(it) && it !in vpnInterfaces && !isTunnelInterface(it)
            }.values.flatten().distinct().sorted()
            for (uid in physicalUids) {
                primary += buildLanBypassCommands(physicalPrefixes, lanBypassPref, uid)
            }
            primary += uidCmds
        }
        primary += offlineCmds
        install(primary)
        if (hasPrimaryRules) {
            cleanup(listOf(transientPref))
        }
        // DNS marks must be routed before the corresponding netfilter rules are activated.
        val uidResolvers = resolveUidResolvers(channelToUidsMap, channelResolvers, dnsExcludedUids)
        val uidInterfaces = channelToUidsMap.flatMap { (iface, uids) -> uids.map { it to iface } }.toMap()
        commands.addAll(buildDnsRedirectCommands(uidResolvers, uidInterfaces, dnsMarkPref, restoreDns4))
        val uidIpv6Resolvers = resolveUidIpv6Resolvers(
            channelToUidsMap = channelToUidsMap,
            channelResolvers = channelResolvers,
            excludedUids = dnsExcludedUids + ipv6DisabledUids
        )
        val ipv4FallbackUids = uidResolvers.keys - ipv6DisabledUids
        commands.addAll(
            buildIpv6DnsCommands(
                uidIpv6Resolvers = uidIpv6Resolvers,
                uidIpv4FallbackUids = ipv4FallbackUids,
                uidInterfaces = uidInterfaces,
                capabilities = ipv6Capabilities,
                dnsMarkPref = dnsMarkPref,
                dnsBlockPref = ipv6DnsBlockPref,
                useRestore = restoreDns6
            )
        )
        commands.addAll(buildSlaGuardCommands(vpnInterfaces))

        return commands.joinToString(" ")
    }

    fun isTunnelInterface(iface: String): Boolean =
        iface.startsWith("tun") || iface.startsWith("tap") ||
            iface.startsWith("wg") || iface.startsWith("ppp")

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

    internal fun buildRouteReadinessProbe(iface: String, splitVpn: Boolean): String {
        val routeArgs = if (splitVpn) "type unicast dev $iface" else ""
        val match = if (splitVpn) "." else "^default([[:space:]]|$)"
        return listOf("-4", "-6").joinToString(" || ") { family ->
            "/system/bin/ip $family route show table $iface $routeArgs 2>/dev/null | " +
                "/system/bin/grep -Eq '$match'"
        }
    }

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

    /**
     * Parses `iptables -t mangle -S OUTPUT` lines to determine whether `qcom_SLM_wapper` is present
     * and whether [SLA_GUARD_MANGLE_CHAIN] is positioned ahead of it.
     */
    fun parseSlaGuardStatus(mangleOutputLines: List<String>): SlaGuardStatus {
        val slmRegex = Regex("""(?:^|\s)-j\s+${Regex.escape(QCOM_SLM_WRAPPER_CHAIN)}(?:\s|$)""")
        val guardRegex = Regex("""(?:^|\s)-j\s+${Regex.escape(SLA_GUARD_MANGLE_CHAIN)}(?:\s|$)""")
        val slmIdx = mangleOutputLines.indexOfFirst { slmRegex.containsMatchIn(it) }
        val guardIdx = mangleOutputLines.indexOfFirst { guardRegex.containsMatchIn(it) }
        return SlaGuardStatus(
            qcomSlaPresent = slmIdx >= 0,
            guardProtected = slmIdx >= 0 && guardIdx in 0 until slmIdx
        )
    }

    /**
     * Builds `mangle OUTPUT` commands that insert [SLA_GUARD_MANGLE_CHAIN] right before
     * [QCOM_SLM_WRAPPER_CHAIN] when active VPN interfaces exist, letting `-o <vpnIface>` egress
     * `ACCEPT` before `qcom_SLA` can hijack default-routed TCP connections onto physical SIMs.
     */
    fun buildSlaGuardCommands(vpnInterfaces: Collection<String>): List<String> {
        val safeVpns = vpnInterfaces.filter(::isValidInterfaceName).distinct().sorted()
        val commands = mutableListOf<String>()
        commands.add("while $IPTABLES_BIN -t mangle -D OUTPUT -j $SLA_GUARD_MANGLE_CHAIN 2>/dev/null; do :; done;")
        if (safeVpns.isEmpty()) {
            commands.add("$IPTABLES_BIN -t mangle -F $SLA_GUARD_MANGLE_CHAIN 2>/dev/null || true;")
            commands.add("$IPTABLES_BIN -t mangle -X $SLA_GUARD_MANGLE_CHAIN 2>/dev/null || true;")
            return commands
        }
        val addAccepts = safeVpns.joinToString(" ") { iface ->
            "$IPTABLES_BIN -t mangle -A $SLA_GUARD_MANGLE_CHAIN -o $iface -j ACCEPT;"
        }
        commands.add(
            "_mr_slm=\$($IPTABLES_BIN -t mangle -L OUTPUT --line-numbers 2>/dev/null | " +
                "while read _mr_num _mr_tgt _mr_rest; do " +
                "if [ \"\$_mr_tgt\" = \"$QCOM_SLM_WRAPPER_CHAIN\" ]; then echo \"\$_mr_num\"; break; fi; done); " +
                "if [ -n \"\$_mr_slm\" ]; then " +
                "$IPTABLES_BIN -t mangle -N $SLA_GUARD_MANGLE_CHAIN 2>/dev/null || true; " +
                "$IPTABLES_BIN -t mangle -F $SLA_GUARD_MANGLE_CHAIN; " +
                "$addAccepts " +
                "$IPTABLES_BIN -t mangle -I OUTPUT \"\$_mr_slm\" -j $SLA_GUARD_MANGLE_CHAIN; " +
                "else " +
                "$IPTABLES_BIN -t mangle -F $SLA_GUARD_MANGLE_CHAIN 2>/dev/null || true; " +
                "$IPTABLES_BIN -t mangle -X $SLA_GUARD_MANGLE_CHAIN 2>/dev/null || true; " +
                "fi;"
        )
        return commands
    }

    /**
     * Builds a self-healing boot-time recovery script for Magisk/KernelSU `service.d`.
     *
     * `service.d` runs during `late_start`, i.e. usually before Wi-Fi/cellular routing tables exist.
     * Two failure modes were observed on a real device and shape this design:
     *
     *  1. applying too early fails for every interface-dependent rule, and because applying starts with
     *     a cleanup pass it can also *delete* rules another component (the app) already installed;
     *  2. a long-running watch loop is unreliable here - the shell interpreter reads the script file
     *     incrementally, so when the app rewrites it (which it does on every sync) the running
     *     instance can die mid-flight.
     *
     * Therefore the generated script stays short-lived and only applies once **every** referenced
     * channel has a routing table, and otherwise logs and exits, leaving later network changes to the
     * app (which keeps a NetworkCallback and is woken by the module's boot broadcast).
     */
    fun buildBootRestoreScript(
        applyScript: String,
        interfaces: Collection<String>,
        logPath: String = BOOT_LOG_PATH,
        waitAttempts: Int = 36,
        waitIntervalSeconds: Int = 5,
        vpnInterfaces: Set<String> = emptySet(),
        managedCellularUids: Collection<Int> = emptySet(),
        clearCellularOnBootUids: Collection<Int> = emptySet()
    ): String {
        val safeIfaces = interfaces.filter { isValidInterfaceName(it) }.distinct().sorted()
        val logDir = logPath.substringBeforeLast('/', "/data/adb/multiroute")
        val uninstallCellularCleanup = buildUninstallCellularCleanupSnippet(managedCellularUids, indent = "    ")
        val uninstallCellularCleanupIndented = buildUninstallCellularCleanupSnippet(managedCellularUids, indent = "      ")
        val staleCellularCleanup = buildBootStaleCellularCleanupSnippet(clearCellularOnBootUids, logPath, indent = "")

        // Without any channel there is usually nothing to restore, and an empty `for` list would be a
        // shell syntax error - emit a no-op script unless channel-independent rules (e.g. IPv6 disable)
        // or stale dynamic cellular UIDs to clear on boot exist.
        if (safeIfaces.isEmpty()) {
            val trimmedApply = applyScript.trim()
            if (trimmedApply.isEmpty()) {
                val cleanupBlock = if (uninstallCellularCleanup.isNotEmpty()) "\n$uninstallCellularCleanup" else ""
                if (staleCellularCleanup.isEmpty()) {
                    return """
                        |#!/system/bin/sh
                        |# MultiRoute boot-time policy routing recovery
                        |# Generated automatically - do not edit by hand.
                        |mkdir -p $logDir && chmod 700 $logDir
                        |if [ "${'$'}(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
                        |  if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then$cleanupBlock
                        |    rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "$logPath" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
                        |    exit 0
                        |  fi
                        |fi
                        |echo "[${'$'}(date '+%Y-%m-%d %H:%M:%S')] no channels configured; nothing to restore" >> "$logPath" && chmod 600 "$logPath" 2>/dev/null
                        |exit 0
                        """.trimMargin()
                }
                val stalePlaceholder = staleCellularCleanup.replace("$", "@@")
                val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
                    "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
                } else ""
                val staleOnlyTemplate = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}

_mr_wait=0
while [ "@@_mr_wait" -lt 15 ]; do
  cleanup_if_uninstalled
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
    break
  fi
  _mr_wait=@@((_mr_wait + 1))
  sleep 2
done
cleanup_if_uninstalled
@@STALE_CELLULAR_CLEANUP@@
log "no channels configured; nothing to restore"
exit 0
"""
                return staleOnlyTemplate
                    .trimIndent()
                    .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
                    .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
                    .replace("@@LOG_DIR@@", logDir)
                    .replace("@@LOG_PATH@@", logPath)
                    .replace("@@", "$")
            }
            val indentedIndependent = trimmedApply.lines().joinToString("\n") { "  $it" }
            val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
                "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
            } else ""
            val stalePlaceholder = if (staleCellularCleanup.isNotEmpty()) {
                "\n${staleCellularCleanup.replace("$", "@@")}\n"
            } else ""
            val independentTemplate = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

cleanup_if_uninstalled

log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}@@STALE_CELLULAR_CLEANUP@@

apply_rules() {
@@BODY@@
}

log "applying channel-independent rules"
apply_rules
log "apply finished (rc=@@?)"
exit 0
"""
            return independentTemplate
                .trimIndent()
                .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
                .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
                .replace("@@BODY@@", indentedIndependent)
                .replace("@@LOG_DIR@@", logDir)
                .replace("@@LOG_PATH@@", logPath)
                .replace("@@", "$")
        }

        val body = applyScript.trim().ifEmpty { ":" }
        val indentedBody = body.lines().joinToString("\n") { "  $it" }
        val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
            "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
        } else ""
        val stalePlaceholder = if (staleCellularCleanup.isNotEmpty()) {
            "\n${staleCellularCleanup.replace("$", "@@")}\n"
        } else ""

        val template = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

# Remove leftover root artifacts on post-boot invocation if the package was uninstalled.
cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

cleanup_if_uninstalled

# service.d scripts are launched with busybox in PATH, whose `ip` applet does not support
# `ip route show table <name>` - so the readiness probe would always report "not ready".
# Absolute paths to the platform tools are therefore mandatory here.
log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}@@STALE_CELLULAR_CLEANUP@@

# VPN channels can have split routes instead of a default route.
is_ready() {
  case "@@1" in
@@READY_CASES@@
    *) return 1 ;;
  esac
}

# Readiness mask of all channels, e.g. "10" = first ready, second not ready yet.
ready_state() {
  _st=""
  for _f in @@IFACES@@; do
    if is_ready "@@_f"; then _st="@@_st""1"; else _st="@@_st""0"; fi
  done
  echo "@@_st"
}

apply_rules() {
@@BODY@@
}

# service.d runs before the interfaces are connected, so wait (bounded) for their routing tables.
# Applying while a table is missing would both fail and wipe rules the app may already have set.
_n=0
while [ "@@_n" -lt @@WAIT_ATTEMPTS@@ ]; do
  cleanup_if_uninstalled
  _state="@@(ready_state)"
  case "@@_state" in
    *0*) ;;
    *) break ;;
  esac
  _n=@@((_n + 1))
  sleep @@WAIT_INTERVAL@@
done

cleanup_if_uninstalled

_state="@@(ready_state)"
case "@@_state" in
  *0*)
    log "channels not ready (mask @@_state) after @@_n attempt(s); skipping apply - the MultiRoute app will apply once networks are up"
    ;;
  *)
    log "all channels ready (mask @@_state); applying rules"
    apply_rules
    log "apply finished (rc=@@?)"
    ;;
esac
exit 0
"""

        return template
            .trimIndent()
            .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
            .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
            .replace("@@BODY@@", indentedBody)
            .replace("@@READY_CASES@@", safeIfaces.joinToString("\n") { iface ->
                "    $iface) ${buildRouteReadinessProbe(iface, iface in vpnInterfaces)} ;;"
            })
            .replace("@@IFACES@@", safeIfaces.joinToString(" "))
            .replace("@@WAIT_ATTEMPTS@@", waitAttempts.toString())
            .replace("@@WAIT_INTERVAL@@", waitIntervalSeconds.toString())
            .replace("@@LOG_DIR@@", logDir)
            .replace("@@LOG_PATH@@", logPath)
            .replace("@@", "$")
    }

    /**
     * Parses the output of `cmd package list packages -U` (`package:<name> uid:<uid>` lines) into a
     * name→uid map, keeping only [wanted] packages (when non-empty) and plausible app UIDs.
     *
     * Kept pure so the parsing - the part that silently broke the previous dual-app implementation -
     * is covered by unit tests.
     */
    fun parsePackageUidOutput(lines: Collection<String>, wanted: Set<String> = emptySet()): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        for (raw in lines) {
            val line = raw.trim()
            if (!line.startsWith("package:")) continue
            val name = line.removePrefix("package:").substringBefore(' ').trim()
            if (name.isEmpty()) continue
            if (wanted.isNotEmpty() && !wanted.contains(name)) continue
            val uid = line.substringAfter("uid:", "").trim().toIntOrNull() ?: continue
            if (isValidUid(uid)) result[name] = uid
        }
        return result
    }

    /**
     * Builds a single shell snippet that lists every secondary user (OEM clone space / work profile)
     * with its packages and UIDs. Emits `USER <id>` blocks followed by `package:<name> uid:<uid>` lines,
     * consumed by [parseSecondaryUserListing].
     *
     * Only plain numeric ids are iterated, because `for x in $(...)` word-splits on IFS. The user *name*
     * is deliberately not collected: it can contain spaces/non-ASCII and the UI shows the numeric space
     * id instead ("微信 (999)"), which removed a whole class of shell/parsing fragility.
     */
    fun buildSecondaryUserListingQuery(): String =
        "users=\$(cmd user list 2>/dev/null) || exit \$?; " +
                "ids=\$(printf '%s\\n' \"\$users\" | /system/bin/sed -n 's/.*UserInfo{\\([0-9][0-9]*\\):.*/\\1/p') || exit \$?; " +
                "[ -n \"\$ids\" ] || exit 1; " +
                "for id in \$ids; do " +
                "[ \"\$id\" = \"0\" ] && continue; " +
                "packages=\$(cmd package list packages -U --user \"\$id\" 2>/dev/null) || exit \$?; " +
                "[ -n \"\$packages\" ] || exit 1; " +
                "echo \"USER \$id\"; " +
                "printf '%s\\n' \"\$packages\"; " +
                "done"

    const val SECONDARY_QUERY_SENTINEL = "MULTIROUTE_SECONDARY_OK"

    /** One secondary user (app-clone space / work profile) and the packages installed in it. */
    data class SecondaryUserInstalls(
        val userId: Int,
        val packageUids: Map<String, Int>
    )

    /** Result of querying secondary-user installs, distinguishing empty devices from failed/timed-out shells. */
    data class SecondaryUserScanResult(
        val installs: List<SecondaryUserInstalls>,
        val succeeded: Boolean
    )

    /** null means the snapshot is incomplete. Never rebuild blocks from stale numeric UIDs. */
    internal fun resolveInternetBlockUids(
        keys: Set<String>,
        scan: () -> SecondaryUserScanResult,
        primaryUid: (String) -> Int
    ): Set<Int>? {
        val installs = if (keys.any { parseRuleKey(it).second > 0 }) {
            val result = scan()
            if (!result.succeeded) return null
            result.installs.associateBy { it.userId }
        } else emptyMap()
        return keys.mapNotNullTo(sortedSetOf()) { key ->
            val (pkg, user) = parseRuleKey(key)
            val uid = if (user == 0) primaryUid(pkg) else installs[user]?.packageUids?.get(pkg)
            uid?.takeIf { isValidUid(it) && it / 100000 == user }
        }
    }

    fun parseSecondaryUserListingWithSentinel(
        lines: Collection<String>,
        sentinel: String = SECONDARY_QUERY_SENTINEL
    ): SecondaryUserScanResult {
        val succeeded = lines.any { it.trim() == sentinel }
        if (!succeeded) return SecondaryUserScanResult(emptyList(), succeeded = false)
        val body = lines.filterNot { it.trim() == sentinel }
        // A shell can return success with diagnostic text instead of a package listing.
        var user = 0
        var hasPackages = true
        for (line in body.map { it.trim() }.filter { it.isNotEmpty() }) {
            if (line.startsWith("USER ")) {
                user = line.removePrefix("USER ").toIntOrNull() ?: 0
                if (!hasPackages || user <= 0) return SecondaryUserScanResult(emptyList(), false)
                hasPackages = false
            } else if (line.startsWith("package:")) {
                val uid = line.substringAfter("uid:", "").trim().toIntOrNull()
                if (user <= 0 || uid == null || uid / 100000 != user) {
                    return SecondaryUserScanResult(emptyList(), false)
                }
                hasPackages = true
            }
        }
        if (!hasPackages) return SecondaryUserScanResult(emptyList(), false)
        return SecondaryUserScanResult(parseSecondaryUserListing(body), succeeded = true)
    }

    /** Parses [buildSecondaryUserListingQuery] output; malformed blocks are skipped. */
    fun parseSecondaryUserListing(lines: Collection<String>): List<SecondaryUserInstalls> {
        val result = mutableListOf<SecondaryUserInstalls>()
        var userId = -1
        var block = mutableListOf<String>()

        fun flush() {
            if (userId > 0) {
                val uids = parsePackageUidOutput(block).filterValues { it / 100000 == userId }
                if (uids.isNotEmpty()) result.add(SecondaryUserInstalls(userId, uids))
            }
            block = mutableListOf()
        }

        for (raw in lines) {
            val line = raw.trim()
            when {
                line.startsWith("USER ") -> {
                    flush()
                    userId = line.removePrefix("USER ").trim().toIntOrNull() ?: -1
                }

                line.startsWith("package:") -> block.add(line)
            }
        }
        flush()
        return result
    }

    /**
     * Rule-store key for a package install: the plain package name for the primary user and
     * `"<pkg>@<userId>"` for OEM clone spaces / work profiles, so both can be configured separately.
     */
    fun ruleKey(packageName: String, userId: Int = 0): String =
        if (userId == 0) packageName else "$packageName@$userId"

    /** Inverse of [ruleKey]; malformed keys are treated as primary-user keys. */
    fun parseRuleKey(key: String): Pair<String, Int> {
        val at = key.lastIndexOf('@')
        if (at <= 0) return key to 0
        val userId = key.substring(at + 1).toIntOrNull() ?: return key to 0
        return key.substring(0, at) to userId
    }

    /** Parses the `;`-separated UID list Android uses for `mobile_data_preferred_uids`. */
    fun parseUidList(raw: String?): Set<Int> =
        raw?.split(';')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { isValidUid(it) }
            ?.toSet()
            .orEmpty()

    /** Serializes a UID list in the same form; drops invalid entries and keeps it sorted. */
    fun buildUidList(uids: Collection<Int>): String =
        uids.filter { isValidUid(it) }.distinct().sorted().joinToString(";")

    /**
     * Builds a safe shell command to update Android's `Settings.Secure.mobile_data_preferred_uids`.
     * Single-quotes non-empty `;`-separated lists so shells never treat `;` as a command separator,
     * and deletes the key entirely when [uids] is empty.
     */
    fun buildMobileDataPreferredUidsCommand(uids: Collection<Int>): String {
        val text = buildUidList(uids)
        return if (text.isEmpty()) {
            "$SETTINGS_BIN delete secure $MOBILE_DATA_PREFERRED_UIDS_KEY"
        } else {
            "$SETTINGS_BIN put secure $MOBILE_DATA_PREFERRED_UIDS_KEY '$text'"
        }
    }

    /**
     * Builds a POSIX `/system/bin/sh` snippet executed on boot before the app has published a fresh
     * `#boot:<boot_count>` rule snapshot. Removes only stale dynamic [staleUids] from
     * `Settings.Secure.mobile_data_preferred_uids` so Wi-Fi LAN access is never blocked by leftover
     * SIM preferences from the previous boot.
     */
    fun buildBootStaleCellularCleanupSnippet(
        staleUids: Collection<Int>,
        logPath: String = BOOT_LOG_PATH,
        indent: String = ""
    ): String {
        val managed = buildUidList(staleUids)
        if (managed.isEmpty()) return ""
        val removal = buildUninstallCellularCleanupSnippet(staleUids, indent = "$indent  ")
        return buildString {
            appendLine("${indent}_mr_boot=\$($SETTINGS_BIN get global boot_count 2>/dev/null)")
            appendLine("${indent}_mr_cache_boot=\$(/system/bin/head -n 1 $RULE_CACHE_PATH 2>/dev/null)")
            appendLine("${indent}if [ -n \"\$_mr_boot\" ] && [ \"\$_mr_boot\" != \"null\" ] && [ \"\$_mr_cache_boot\" != \"#boot:\$_mr_boot\" ]; then")
            appendLine(removal)
            appendLine("${indent}  echo \"[\$(/system/bin/date '+%Y-%m-%d %H:%M:%S')] cleared stale dynamic cellular preferred UIDs\" >> \"$logPath\" && chmod 600 \"$logPath\" 2>/dev/null")
            append("${indent}fi")
        }
    }

    /**
     * Builds a POSIX `/system/bin/sh` snippet run on uninstall to remove only [managedUids]
     * from `Settings.Secure.mobile_data_preferred_uids` while preserving third-party/system UIDs.
     */
    fun buildUninstallCellularCleanupSnippet(
        managedUids: Collection<Int>,
        indent: String = "    "
    ): String {
        val managed = buildUidList(managedUids)
        if (managed.isEmpty()) return ""
        return buildString {
            appendLine("${indent}_mr_mdp=\$($SETTINGS_BIN get secure $MOBILE_DATA_PREFERRED_UIDS_KEY 2>/dev/null)")
            appendLine("${indent}if [ -n \"\$_mr_mdp\" ] && [ \"\$_mr_mdp\" != \"null\" ]; then")
            appendLine("${indent}  _mr_keep=\"\"")
            appendLine("${indent}  _mr_old_ifs=\"\$IFS\"")
            appendLine("${indent}  IFS=\";\"")
            appendLine("${indent}  for _mr_u in \$_mr_mdp; do")
            appendLine("${indent}    case \";$managed;\" in")
            appendLine("${indent}      *\";\$_mr_u;\"*) ;;")
            appendLine("${indent}      *) [ -n \"\$_mr_u\" ] && _mr_keep=\"\${_mr_keep:+\$_mr_keep;}\$_mr_u\" ;;")
            appendLine("${indent}    esac")
            appendLine("${indent}  done")
            appendLine("${indent}  IFS=\"\$_mr_old_ifs\"")
            appendLine("${indent}  if [ -n \"\$_mr_keep\" ]; then")
            appendLine("${indent}    $SETTINGS_BIN put secure $MOBILE_DATA_PREFERRED_UIDS_KEY \"\$_mr_keep\" 2>/dev/null || true")
            appendLine("${indent}  else")
            appendLine("${indent}    $SETTINGS_BIN delete secure $MOBILE_DATA_PREFERRED_UIDS_KEY 2>/dev/null || true")
            appendLine("${indent}  fi")
            append("${indent}fi")
        }
    }

    /**
     * Reconciles the assigned cellular UIDs with the platform's list.
     *
     * Returns the new platform list and the new bookkeeping of what this app contributed. Only UIDs
     * recorded in [ours] are ever removed, so entries owned by the system or another tool survive
     * untouched, and only UIDs that were genuinely missing are recorded as ours.
     */
    fun mergeCellularUids(
        platform: Set<Int>,
        assigned: Set<Int>,
        ours: Set<Int>
    ): Pair<Set<Int>, Set<Int>> {
        val toRemove = ours - assigned
        val toAdd = assigned.filterNot { platform.contains(it) }.toSet()
        return ((platform + toAdd) - toRemove) to ((ours + toAdd) - toRemove)
    }

    /**
     * Extracts the `uid -> table` mapping from `ip rule show pref 14500` output, whose lines look like
     * `14500: from all uidrange 10530-10530 lookup wlan1`. Used to compare what is configured with what
     * the kernel actually holds; lines with a range instead of a single UID are ignored.
     */
    fun parseKernelUidRules(lines: Collection<String>, includeUnreachable: Boolean = false): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        for (raw in lines) {
            val line = raw.trim()
            if (!line.startsWith("$DEFAULT_RULE_PREF:")) continue
            val range = line.substringAfter("uidrange ", "").substringBefore(' ').trim()
            val table = line.substringAfter("lookup ", "").substringBefore(' ').trim().ifEmpty {
                if (includeUnreachable && "unreachable" in line.split(' ')) "unreachable" else ""
            }
            if (range.isEmpty() || table.isEmpty()) continue
            val from = range.substringBefore('-').toIntOrNull() ?: continue
            val to = range.substringAfter('-', range).toIntOrNull() ?: continue
            if (from != to || !isValidUid(from)) continue
            if (table != "unreachable" || from !in result) {
                result[from] = table
            }
        }
        return result
    }

    /**
     * Extracts per-UID IPv6-disabled entries from `ip -6 rule show pref 12850` output.
     */
    fun parseKernelIpv6DisabledUids(lines: Collection<String>, pref: Int = IPV6_DISABLE_PREF): Set<Int> {
        val result = linkedSetOf<Int>()
        for (raw in lines) {
            val line = raw.trim()
            if (!line.startsWith("$pref:")) continue
            if (!line.split(Regex("\\s+")).contains("unreachable")) continue
            val range = line.substringAfter("uidrange ", "").substringBefore(' ').trim()
            if (range.isEmpty()) continue
            val from = range.substringBefore('-').toIntOrNull() ?: continue
            val to = range.substringAfter('-', range).toIntOrNull() ?: continue
            if (from == to && isValidUid(from)) {
                result.add(from)
            }
        }
        return result
    }

    /**
     * Serializes a uid→interface map for [RULE_CACHE_PATH]. Invalid entries are dropped and the output
     * is sorted so the file stays stable/diffable; one `"<uid> <iface>"` record per line.
     */
    fun buildRuleCacheText(uidToIface: Map<Int, String>): String =
        uidToIface.entries
            .filter { isValidUid(it.key) && isValidInterfaceName(it.value) }
            .sortedBy { it.key }
            .joinToString("\n") { "${it.key} ${it.value}" }

    /** Parses [buildRuleCacheText] output; blank, comment and malformed lines are ignored. */
    fun parseRuleCache(text: String?): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        for (raw in text?.lines().orEmpty()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
            if (parts.size < 2) continue
            val uid = parts[0].toIntOrNull() ?: continue
            val iface = parts[1]
            if (isValidUid(uid) && isValidInterfaceName(iface)) result[uid] = iface
        }
        return result
    }
}

/**
 * Stable CONNMARK slot allocator so adding or removing a routed UID never shifts existing UIDs'
 * slot numbers, and freed slots are only reused after fresh slots are exhausted to minimize
 * conntrack cross-talk on lingering connections.
 */
internal class StatsSlotAllocator(
    private val maxSlots: Int = RouteRuleBuilder.STATS_CONNMARK_MAX_UIDS
) {
    private val activeSlots = LinkedHashMap<Int, Int>()
    private val retiredSlots = ArrayDeque<Int>()
    private var nextFreshSlot = 1

    @Synchronized
    fun assign(routedUids: Collection<Int>): Map<Int, Int> {
        val desired = routedUids.filter(RouteRuleBuilder::isValidUid).distinct().sorted()
        val desiredSet = desired.toHashSet()

        val iterator = activeSlots.entries.iterator()
        while (iterator.hasNext()) {
            val (uid, slot) = iterator.next()
            if (uid !in desiredSet) {
                iterator.remove()
                if (slot !in retiredSlots) {
                    retiredSlots.addLast(slot)
                }
            }
        }

        for (uid in desired) {
            if (uid in activeSlots) continue
            val slot = when {
                nextFreshSlot <= maxSlots -> nextFreshSlot++
                retiredSlots.isNotEmpty() -> retiredSlots.removeFirst()
                else -> break
            }
            activeSlots[uid] = slot
        }

        return activeSlots.toSortedMap()
    }

    @Synchronized
    fun clear() {
        activeSlots.clear()
        retiredSlots.clear()
        nextFreshSlot = 1
    }
}
