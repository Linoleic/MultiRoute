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
        AccountingRules.buildConnmarkProbeCommand()

    fun buildStatsAccountingCommands(
        routedUids: Collection<Int>,
        accountingInterfaces: Collection<String>,
        enableBidirectional: Boolean = false,
        lanBypassUids: Set<Int> = emptySet(),
        lanBypassExtraPrefixes: Collection<String> = emptyList(),
        vpnPassthroughCidrs: List<Pair<Int, List<String>>> = emptyList(),
        uidSlots: Map<Int, Int> = emptyMap()
    ): List<String> =
        AccountingRules.buildStatsAccountingCommands(
            routedUids, accountingInterfaces, enableBidirectional,
            lanBypassUids, lanBypassExtraPrefixes, vpnPassthroughCidrs, uidSlots
        )

    fun buildStatsResetCommands(): String =
        AccountingRules.buildStatsResetCommands()

    fun buildStatsReadCommand(): String =
        AccountingRules.buildStatsReadCommand()

    internal fun buildRouteReadinessProbe(iface: String, splitVpn: Boolean): String {
        val routeArgs = if (splitVpn) "type unicast dev $iface" else ""
        val match = if (splitVpn) "." else "^default([[:space:]]|$)"
        return listOf("-4", "-6").joinToString(" || ") { family ->
            "/system/bin/ip $family route show table $iface $routeArgs 2>/dev/null | " +
                "/system/bin/grep -Eq '$match'"
        }
    }

    fun resolveUidResolvers(
        channelToUidsMap: Map<String, List<Int>>,
        channelResolvers: Map<String, List<String>>,
        excludedUids: Set<Int> = emptySet()
    ): Map<Int, List<String>> =
        DnsRules.resolveUidResolvers(channelToUidsMap, channelResolvers, excludedUids)

    fun resolveUidIpv6Resolvers(
        channelToUidsMap: Map<String, List<Int>>,
        channelResolvers: Map<String, List<String>>,
        excludedUids: Set<Int> = emptySet()
    ): Map<Int, List<String>> =
        DnsRules.resolveUidIpv6Resolvers(channelToUidsMap, channelResolvers, excludedUids)

    fun buildIpv6DnsCommands(
        uidIpv6Resolvers: Map<Int, List<String>>,
        uidIpv4FallbackUids: Collection<Int>,
        uidInterfaces: Map<Int, String> = emptyMap(),
        capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities.DEFAULT_ASSUMED,
        dnsMarkPref: Int = DNS_MARK_PREF,
        dnsBlockPref: Int = IPV6_DNS_BLOCK_PREF,
        useRestore: Boolean = false
    ): List<String> =
        DnsRules.buildIpv6DnsCommands(
            uidIpv6Resolvers, uidIpv4FallbackUids, uidInterfaces,
            capabilities, dnsMarkPref, dnsBlockPref, useRestore
        )

    fun buildDnsRedirectCommands(
        uidResolvers: Map<Int, List<String>>,
        uidInterfaces: Map<Int, String> = emptyMap(),
        dnsMarkPref: Int = DNS_MARK_PREF,
        useRestore: Boolean = false
    ): List<String> =
        DnsRules.buildDnsRedirectCommands(uidResolvers, uidInterfaces, dnsMarkPref, useRestore)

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

    fun buildBootRestoreScript(
        applyScript: String,
        interfaces: Collection<String>,
        logPath: String = BOOT_LOG_PATH,
        waitAttempts: Int = 36,
        waitIntervalSeconds: Int = 5,
        vpnInterfaces: Set<String> = emptySet(),
        managedCellularUids: Collection<Int> = emptySet(),
        clearCellularOnBootUids: Collection<Int> = emptySet()
    ): String =
        BootRestoreScript.buildBootRestoreScript(
            applyScript, interfaces, logPath,
            waitAttempts, waitIntervalSeconds, vpnInterfaces, managedCellularUids, clearCellularOnBootUids
        )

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

    fun buildBootStaleCellularCleanupSnippet(
        staleUids: Collection<Int>,
        logPath: String = BOOT_LOG_PATH,
        indent: String = ""
    ): String =
        BootRestoreScript.buildBootStaleCellularCleanupSnippet(staleUids, logPath, indent)

    fun buildUninstallCellularCleanupSnippet(
        managedUids: Collection<Int>,
        indent: String = "    "
    ): String =
        BootRestoreScript.buildUninstallCellularCleanupSnippet(managedUids, indent)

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
