package com.multiroute.hotspot

import android.content.Context
import android.util.Log
import com.multiroute.cellular.CellularTargets
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.ScenarioStore
import com.multiroute.model.NetworkChannel
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnIntranetPassthroughPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Shared kernel policy & stats reconciler for hotspot/tethering management.
 * Invoked both by [HotspotController] (foreground UI) and by background triggers
 * ([HotspotBackgroundWatcher], [com.multiroute.util.RouteSyncCoordinator],
 * [com.multiroute.receiver.BootCompletedReceiver]).
 */
internal object HotspotPolicyReconciler {

    private const val TAG = "HotspotReconciler"
    private const val MARKER_TETHER_START = "__MR_BG_TETHER__"
    private const val MARKER_ADDR_START = "__MR_BG_ADDR__"
    private const val MARKER_LEASES_START = "__MR_BG_LEASES__"
    private const val MARKER_TTL_START = "__MR_BG_TTL__"
    const val MARKER_NEIGH_PREFIX = "__MR_NEIGH__:"
    const val MARKER_IW_PREFIX = "__MR_IW__:"
    const val MARKER_IW_INFO_PREFIX = "__MR_IW_INFO__:"

    data class ReconcileResult(
        val ok: Boolean,
        val activePolicyCount: Int,
        val vpnShareActiveIface: String?,
        val ttlSupported: Boolean,
        val vpnKillSwitchActive: Boolean = false
    )

    data class ResolvedTarget(
        val iface: String,
        val isVpn: Boolean,
        val ipv4Dns: String?
    )

    private val policyMutex = Mutex()
    private val statsMutex = Mutex()
    private val backgroundMutex = Mutex()

    @Volatile
    private var lastAppliedSignature: String? = null

    @Volatile
    private var lastStatsSignature: String? = null

    @Volatile
    private var ttlProbed = false

    @Volatile
    private var ttlSupportedCache = false

    fun isTtlTargetSupportedCached(): Boolean = ttlSupportedCache

    fun isTtlProbed(): Boolean = ttlProbed

    fun updateTtlSupported(supported: Boolean) {
        ttlSupportedCache = supported
        ttlProbed = true
    }

    fun resolveVpnCidrPassthroughSpecs(
        context: Context,
        channels: List<NetworkChannel>
    ): List<HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec> {
        if (!RouteConfigProvider.isMultiVpnEnabled(context) || ScenarioStore.isRoutingPaused(context)) {
            return emptyList()
        }
        val eligiblePackages = RouteConfigProvider.getMultiVpnSecondaryPackages(context) intersect
            RouteConfigProvider.getMultiVpnCidrPassthroughPackages(context) intersect
            RouteConfigProvider.getMultiVpnCidrHotspotPackages(context)
        if (eligiblePackages.isEmpty()) return emptyList()

        val localLanPrefixes = VpnIntranetPassthroughPolicy.extractLocalLanPrefixes(channels)
        val overrides = RouteConfigProvider.getMultiVpnCidrOverrides(context)
        return channels.asSequence()
            .filter { it.isVpn && it.vpnOwnerPackage != null && it.vpnOwnerPackage in eligiblePackages }
            .mapNotNull { ch ->
                val ownerPkg = ch.vpnOwnerPackage ?: return@mapNotNull null
                val rawRoutes = if (ch.vpnRoutePrefixes.isNotEmpty()) {
                    ch.vpnRoutePrefixes
                } else if (RouteRuleBuilder.isValidInterfaceName(ch.interfaceName)) {
                    VpnIntranetPassthroughPolicy.parseShellRouteTable(
                        SuHelper.executeShellWithOutput(
                            "${RouteRuleBuilder.IP_BIN} -4 route show table ${ch.interfaceName} 2>/dev/null",
                            timeoutSeconds = 2
                        ),
                        ipv6 = false
                    )
                } else {
                    emptyList()
                }
                val override = overrides[ownerPkg]
                val assessment = VpnIntranetPassthroughPolicy.assessRoutes(
                    routes = rawRoutes,
                    dnsServers = ch.dnsServers,
                    linkAddresses = ch.allIpAddresses,
                    localLanPrefixes = localLanPrefixes,
                    extraCidrs = override?.extraCidrs.orEmpty(),
                    excludeCidrs = override?.excludeCidrs.orEmpty()
                )
                if (!assessment.isEligibleForPassthrough) return@mapNotNull null
                val ipv4Prefixes = assessment.prefixes.filter { !it.contains(':') }
                if (ipv4Prefixes.isEmpty()) null
                else HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec(ch.interfaceName, ipv4Prefixes)
            }
            .sortedBy { it.vpnIface }
            .toList()
    }

    internal fun buildPolicySignature(
        tetheredInterfaces: List<TetheredInterface>,
        settings: HotspotSettings,
        vpnShare: HotspotPolicyRuleBuilder.VpnShareSpec?,
        vpnCidrPassthroughs: List<HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec>,
        vpnKillSwitchActive: Boolean,
        effectiveTtl: Int?,
        effectiveIsolation: Boolean,
        blocks: List<HotspotPolicyRuleBuilder.ClientBlockSpec>,
        routes: List<HotspotPolicyRuleBuilder.ClientRouteSpec>,
        channels: List<NetworkChannel>
    ): String {
        val ifIndexByIface = channels.associate { it.interfaceName to it.interfaceIndex }
        return buildString {
            append(tetheredInterfaces.joinToString(",") { "${it.iface}:${it.ipv4Subnet.orEmpty()}" })
            append("|M:").append(settings.ipMode.wireName)
            append("|V:")
            append(
                vpnShare?.let {
                    "${it.vpnIface}@${ifIndexByIface[it.vpnIface] ?: -1}:${it.vpnDnsIpv4.orEmpty()}"
                }.orEmpty()
            )
            append("|VC:")
            append(
                vpnCidrPassthroughs.joinToString(",") {
                    "${it.vpnIface}@${ifIndexByIface[it.vpnIface] ?: -1}=[${it.prefixes.joinToString("+")}]"
                }
            )
            append("|K:").append(vpnKillSwitchActive)
            append("|S:").append(settings.clientStatsEnabled)
            append("|T:").append(effectiveTtl ?: 0)
            append("|I:").append(effectiveIsolation)
            append("|B:")
            append(blocks.joinToString(",") { "${it.mac}@${it.downstreamIface}" })
            append("|R:")
            append(
                routes.joinToString(",") {
                    "${it.mac}@${it.downstreamIface}=${it.ipv4}->${it.targetIface}@${ifIndexByIface[it.targetIface] ?: -1}:${it.isVpnTarget}"
                }
            )
        }
    }

    suspend fun reconcilePolicies(
        tetheredInterfaces: List<TetheredInterface>,
        clients: List<HotspotClient>,
        policies: Map<String, HotspotClientPolicy>,
        settings: HotspotSettings,
        channels: List<NetworkChannel>,
        force: Boolean,
        vpnCidrPassthroughs: List<HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec> = emptyList()
    ): ReconcileResult = policyMutex.withLock {
        val blocks = mutableListOf<HotspotPolicyRuleBuilder.ClientBlockSpec>()
        val routes = mutableListOf<HotspotPolicyRuleBuilder.ClientRouteSpec>()

        val isIpv6Only = settings.ipMode == HotspotIpMode.IPV6_ONLY
        val vpnShareChannel = if (isIpv6Only) {
            null
        } else {
            settings.vpnShareTarget.takeIf { it.isNotBlank() }?.let { target ->
                channels.firstOrNull { ch ->
                    (ch.isVpn || RouteRuleBuilder.isTunnelInterface(ch.interfaceName)) &&
                        (ch.interfaceName.equals(target, ignoreCase = true) || ch.id.equals(target, ignoreCase = true))
                }
            }
        }
        val vpnShareSpec = if (!isIpv6Only && tetheredInterfaces.isNotEmpty() && vpnShareChannel != null) {
            HotspotPolicyRuleBuilder.VpnShareSpec(
                vpnIface = vpnShareChannel.interfaceName,
                vpnDnsIpv4 = vpnShareChannel.dnsServers.firstOrNull { RouteRuleBuilder.isValidPrefix("$it/32") }
            )
        } else {
            null
        }

        if (tetheredInterfaces.isNotEmpty()) {
            val clientsByMac = clients.associateBy { it.mac }
            for ((mac, policy) in policies) {
                val client = clientsByMac[mac] ?: continue
                if (policy.blocked) {
                    blocks += HotspotPolicyRuleBuilder.ClientBlockSpec(
                        mac = mac,
                        downstreamIface = client.iface
                    )
                    continue
                }
                if (isIpv6Only) continue
                val resolved = resolveTargetInterface(policy.routeTarget, channels)
                val ipv4 = client.ipv4
                if (resolved != null && !ipv4.isNullOrBlank()) {
                    routes += HotspotPolicyRuleBuilder.ClientRouteSpec(
                        mac = mac,
                        ipv4 = ipv4,
                        downstreamIface = client.iface,
                        targetIface = resolved.iface,
                        blockIpv6Leak = resolved.isVpn || vpnShareSpec != null,
                        isVpnTarget = resolved.isVpn,
                        vpnDnsIpv4 = resolved.ipv4Dns
                    )
                }
            }
        }

        val effectiveVpnCidrPassthroughs = if (isIpv6Only) emptyList() else vpnCidrPassthroughs
        val effectiveTtl = if (!isIpv6Only && settings.fixedTtlEnabled && ttlSupportedCache && tetheredInterfaces.isNotEmpty()) {
            settings.fixedTtlValue.coerceIn(1, 255)
        } else {
            null
        }
        val effectiveIsolation = settings.clientIsolationEnabled && tetheredInterfaces.isNotEmpty()
        val vpnKillSwitchActive = !isIpv6Only &&
            tetheredInterfaces.isNotEmpty() &&
            settings.vpnShareTarget.isNotBlank() &&
            settings.vpnKillSwitchEnabled &&
            vpnShareSpec == null

        val signature = buildPolicySignature(
            tetheredInterfaces = tetheredInterfaces,
            settings = settings,
            vpnShare = vpnShareSpec,
            vpnCidrPassthroughs = effectiveVpnCidrPassthroughs,
            vpnKillSwitchActive = vpnKillSwitchActive,
            effectiveTtl = effectiveTtl,
            effectiveIsolation = effectiveIsolation,
            blocks = blocks,
            routes = routes,
            channels = channels
        )
        val activeCount = blocks.size + routes.size +
            (if (vpnShareSpec != null) 1 else 0) +
            effectiveVpnCidrPassthroughs.size +
            (if (vpnKillSwitchActive) 1 else 0) +
            (if (effectiveTtl != null) 1 else 0) +
            (if (effectiveIsolation) 1 else 0) +
            (if (settings.ipMode != HotspotIpMode.DUAL_STACK && tetheredInterfaces.isNotEmpty()) 1 else 0)

        if (!force && signature == lastAppliedSignature) {
            return@withLock ReconcileResult(
                ok = true,
                activePolicyCount = activeCount,
                vpnShareActiveIface = vpnShareSpec?.vpnIface,
                ttlSupported = ttlSupportedCache,
                vpnKillSwitchActive = vpnKillSwitchActive
            )
        }

        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tetheredInterfaces,
            blocks = blocks,
            routes = routes,
            vpnShare = vpnShareSpec,
            fixedTtlValue = effectiveTtl,
            keepBpfOffloadDisabled = settings.clientStatsEnabled,
            clientIsolationEnabled = effectiveIsolation,
            vpnKillSwitchActive = vpnKillSwitchActive,
            vpnCidrPassthroughs = effectiveVpnCidrPassthroughs,
            ipMode = settings.ipMode
        )
        val ok = withContext(Dispatchers.IO) {
            SuHelper.executeCommand(script)
        }
        if (ok) {
            lastAppliedSignature = signature
        } else {
            Log.w(TAG, "Failed to apply hotspot policy script")
        }
        ReconcileResult(
            ok = ok,
            activePolicyCount = activeCount,
            vpnShareActiveIface = vpnShareSpec?.vpnIface,
            ttlSupported = ttlSupportedCache,
            vpnKillSwitchActive = vpnKillSwitchActive
        )
    }

    suspend fun reconcileStatsChain(
        clients: List<HotspotClient>,
        enabled: Boolean,
        force: Boolean
    ): Boolean = statsMutex.withLock {
        val effectiveEnabled = enabled && clients.isNotEmpty()
        val signature = if (!effectiveEnabled) {
            "OFF"
        } else {
            clients.sortedBy { it.mac }.joinToString(",") {
                "${it.mac}@${it.iface}:${it.ipv4.orEmpty()}:${it.ipv6Addresses.joinToString("+")}"
            }
        }
        if (!force && signature == lastStatsSignature) return@withLock true

        val commands = HotspotPolicyRuleBuilder.buildStatsAccountingCommands(clients, effectiveEnabled)
        val ok = withContext(Dispatchers.IO) {
            SuHelper.executeCommand(commands.joinToString(" "))
        }
        if (ok) {
            lastStatsSignature = signature
        }
        ok
    }

    suspend fun reconcileFromBackground(
        context: Context,
        force: Boolean = false,
        routeChannels: List<NetworkChannel>? = null,
        clearingVpnShare: Boolean = false
    ): Boolean {
        val appContext = context.applicationContext
        val policies = HotspotPolicyStore.loadPolicies(appContext)
        val settings = HotspotPolicyStore.loadSettings(appContext)
        val hasVpnCidrHotspot = RouteConfigProvider.isMultiVpnEnabled(appContext) &&
            (RouteConfigProvider.getMultiVpnSecondaryPackages(appContext) intersect
                RouteConfigProvider.getMultiVpnCidrPassthroughPackages(appContext) intersect
                RouteConfigProvider.getMultiVpnCidrHotspotPackages(appContext)).isNotEmpty()
        val hasConfiguredPolicies = settings.hasActivePolicy() || hasVpnCidrHotspot || policies.values.any {
            it.blocked || (it.routeTarget.isNotBlank() && it.routeTarget != "default")
        }
        if (!clearingVpnShare && !hasConfiguredPolicies && lastAppliedSignature == null && lastStatsSignature == null) {
            return true
        }

        return backgroundMutex.withLock {
            withContext(Dispatchers.IO) {
                val baseCmd = buildString {
                    append("echo $MARKER_TETHER_START; /system/bin/dumpsys tethering 2>/dev/null; ")
                    append("echo $MARKER_ADDR_START; /system/bin/ip -o -4 addr show 2>/dev/null; ")
                    append("echo $MARKER_LEASES_START; cat /data/misc/dhcp/dnsmasq.leases 2>/dev/null || true")
                    if (!ttlProbed) {
                        append("; echo $MARKER_TTL_START; cat /proc/net/ip_tables_targets 2>/dev/null || true")
                    }
                }
                val baseLines = runCatching {
                    SuHelper.executeShellWithOutput(baseCmd, timeoutSeconds = 6)
                }.getOrDefault(emptyList())

                val tetherLines = sectionLines(baseLines, MARKER_TETHER_START, MARKER_ADDR_START)
                if (tetherLines.none { it.isNotBlank() } || MARKER_LEASES_START !in baseLines) {
                    return@withContext false
                }
                val addrLines = sectionLines(baseLines, MARKER_ADDR_START, MARKER_LEASES_START)
                val leaseLines = sectionLines(
                    baseLines,
                    MARKER_LEASES_START,
                    if (!ttlProbed) MARKER_TTL_START else null
                )
                if (!ttlProbed) {
                    val ttlLines = sectionLines(baseLines, MARKER_TTL_START, null)
                    updateTtlSupported(HotspotTrafficParser.parseTtlTargetSupported(ttlLines))
                }

                val tetheredInterfaces = HotspotClientParser.parseTetheredInterfaces(tetherLines, addrLines)
                val leases = HotspotClientParser.parseDhcpLeases(tetherLines + leaseLines)

                val clients = if (tetheredInterfaces.isNotEmpty()) {
                    val clientCmd = buildString {
                        tetheredInterfaces.forEach { entry ->
                            val safeIface = entry.iface
                            append("echo ${MARKER_NEIGH_PREFIX}$safeIface; ")
                            append("/system/bin/ip -4 neigh show dev $safeIface 2>/dev/null; ")
                            append("/system/bin/ip -6 neigh show dev $safeIface 2>/dev/null; ")
                            if (entry.type == TetherType.WIFI) {
                                append("echo ${MARKER_IW_PREFIX}$safeIface; ")
                                append("if [ -x /system/bin/iw ]; then /system/bin/iw dev $safeIface station dump 2>/dev/null; fi; ")
                            }
                        }
                    }
                    val clientLines = runCatching {
                        SuHelper.executeShellWithOutput(clientCmd, timeoutSeconds = 5)
                    }.getOrDefault(emptyList())
                    buildMergedClients(tetheredInterfaces, clientLines, leases)
                } else {
                    emptyList()
                }

                // If tethering is live, validate the upstream against current links after taking
                // the hotspot lock. Inactive cleanup needs no second network inventory.
                val channels = if (tetheredInterfaces.isEmpty() && routeChannels != null) {
                    routeChannels
                } else {
                    runCatching { NetworkUtils.getActiveChannels(appContext) }.getOrDefault(emptyList())
                }
                val vpnCidrPassthroughs = resolveVpnCidrPassthroughSpecs(appContext, channels)
                val policyRes = reconcilePolicies(
                    tetheredInterfaces = tetheredInterfaces,
                    clients = clients,
                    policies = policies,
                    settings = settings,
                    channels = channels,
                    force = force,
                    vpnCidrPassthroughs = vpnCidrPassthroughs
                )
                val statsOk = reconcileStatsChain(
                    clients = if (tetheredInterfaces.isNotEmpty()) clients else emptyList(),
                    enabled = settings.clientStatsEnabled,
                    force = force
                )
                policyRes.ok && statsOk
            }
        }
    }

    fun resolveTargetInterface(target: String, channels: List<NetworkChannel>): ResolvedTarget? {
        val trimmed = target.trim()
        if (trimmed.isEmpty() || trimmed.equals("default", ignoreCase = true)) return null
        val eligible = channels.filter { !it.isHotspot }

        HotspotUpstreamPolicy.subscriptionIdOf(trimmed)?.let { subId ->
            val ch = eligible.firstOrNull { it.subscriptionId == subId } ?: return null
            return ResolvedTarget(ch.interfaceName, isVpn = false, ipv4Dns = null)
        }
        if (CellularTargets.isSim(trimmed)) {
            val ch = eligible.firstOrNull { it.id == trimmed || it.subscriptionKey == trimmed } ?: return null
            return ResolvedTarget(ch.interfaceName, isVpn = false, ipv4Dns = null)
        }
        val matched = eligible.firstOrNull {
            it.interfaceName.equals(trimmed, ignoreCase = true) || it.id.equals(trimmed, ignoreCase = true)
        } ?: return null
        val isVpn = matched.isVpn || RouteRuleBuilder.isTunnelInterface(matched.interfaceName)
        val vpnDns = if (isVpn) {
            matched.dnsServers.firstOrNull { RouteRuleBuilder.isValidPrefix("$it/32") }
        } else null
        return ResolvedTarget(matched.interfaceName, isVpn = isVpn, ipv4Dns = vpnDns)
    }

    fun buildMergedClients(
        tetheredInterfaces: List<TetheredInterface>,
        clientLines: List<String>,
        leases: Map<String, Pair<String?, String?>>
    ): List<HotspotClient> {
        val neighByIface = mutableMapOf<String, MutableList<String>>()
        val iwByIface = mutableMapOf<String, MutableList<String>>()
        var currentTarget: MutableList<String>? = null

        for (line in clientLines) {
            when {
                line.startsWith(MARKER_NEIGH_PREFIX) -> {
                    val iface = line.removePrefix(MARKER_NEIGH_PREFIX).trim()
                    currentTarget = neighByIface.getOrPut(iface) { mutableListOf() }
                }
                line.startsWith(MARKER_IW_PREFIX) -> {
                    val iface = line.removePrefix(MARKER_IW_PREFIX).trim()
                    currentTarget = iwByIface.getOrPut(iface) { mutableListOf() }
                }
                line.startsWith(MARKER_IW_INFO_PREFIX) -> {
                    currentTarget = null
                }
                else -> currentTarget?.add(line)
            }
        }

        val allClients = mutableListOf<HotspotClient>()
        for (entry in tetheredInterfaces) {
            val neighbors = HotspotClientParser.parseNeighbors(
                lines = neighByIface[entry.iface].orEmpty(),
                iface = entry.iface,
                tetherType = entry.type
            )
            val stations = if (entry.type == TetherType.WIFI) {
                HotspotClientParser.parseIwStationDump(iwByIface[entry.iface].orEmpty())
            } else emptyMap()
            val merged = HotspotClientParser.mergeClients(
                neighbors = neighbors,
                leases = emptyMap(),
                stations = stations,
                iface = entry.iface,
                tetherType = entry.type
            ).map { client ->
                val lease = leases[client.mac]
                if (lease != null) {
                    client.copy(
                        ipv4 = client.ipv4 ?: lease.first,
                        hostname = client.hostname ?: lease.second
                    )
                } else client
            }
            allClients.addAll(merged)
        }
        // Deterministic ordering by transport + MAC keeps quiet clients from jumping positions when REACHABLE <-> STALE flips.
        return allClients.sortedWith(
            compareBy<HotspotClient> { it.tetherType.ordinal }
                .thenBy { if (it.state == "LEASE") 1 else 0 }
                .thenBy { it.mac }
        )
    }

    fun sectionLines(lines: List<String>, startMarker: String, endMarker: String?): List<String> {
        val startIdx = lines.indexOfFirst { it.trim() == startMarker }
        if (startIdx < 0) return emptyList()
        val endIdx = if (endMarker != null) {
            val idx = lines.indexOfFirst { it.trim() == endMarker }
            if (idx > startIdx) idx else lines.size
        } else lines.size
        return lines.subList(startIdx + 1, endIdx)
    }
}
