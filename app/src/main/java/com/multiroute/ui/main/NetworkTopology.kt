package com.multiroute.ui.main

import com.multiroute.cellular.CellularTargets
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioObservation
import com.multiroute.util.ChannelFailoverResolver
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.TransparentProxyDiagnostics
import com.multiroute.util.VpnIntranetPassthroughPolicy
import com.multiroute.util.VpnTargets
import com.multiroute.wifi.DualWifiStatus

import kotlin.math.abs

internal data class NetworkTopology(
    val sources: List<TopologyNode>,
    val relays: List<TopologyNode>,
    val egresses: List<TopologyNode>,
    val edges: List<TopologyEdge>,
    val activeScenarioNames: List<String> = emptyList()
)

internal object TopologyCanvasMetrics {
    const val COLUMN_WIDTH_DP = 192
    const val COLUMN_GAP_DP = 32
    const val SIDE_PADDING_DP = 16
    const val VERTICAL_LAYER_GAP_DP = 52
    const val VERTICAL_CARD_MIN_WIDTH_DP = 150
    const val VERTICAL_CARD_GAP_DP = 10

    fun minWidthDp(columnCount: Int): Int =
        SIDE_PADDING_DP * 2 + COLUMN_WIDTH_DP * columnCount + COLUMN_GAP_DP * (columnCount - 1)

    fun verticalMinWidthDp(
        maxLayerSize: Int,
        leftDirectCount: Int = 0,
        rightDirectCount: Int = 0
    ): Int {
        if (maxLayerSize <= 2) return 0
        return SIDE_PADDING_DP * 2 +
            VERTICAL_CARD_MIN_WIDTH_DP * maxLayerSize +
            VERTICAL_CARD_GAP_DP * (maxLayerSize - 1) +
            verticalCorridorWidthDp(leftDirectCount) +
            verticalCorridorWidthDp(rightDirectCount)
    }

    fun laneOffsetDp(directIndex: Int): Int = 7 + directIndex * 6

    fun laneHeightDp(directCount: Int): Int = if (directCount == 0) 0 else 14 + directCount * 6

    fun verticalCorridorWidthDp(directCount: Int): Int = if (directCount == 0) 0 else 20 + directCount * 7

    fun verticalLaneOffsetDp(directIndex: Int): Int = 12 + directIndex * 7
}

/** Effective per-app destinations for the current link observation, plus the selected plans. */
internal data class EffectiveAppTargets(
    val targetsByRuleKey: Map<String, String>,
    val activeScenarioNames: List<String>
)

/** Resolves scenario overlays using the same priority, UID identity and missing-target fallback as route sync. */
internal fun resolveEffectiveAppTargets(
    apps: List<AppItem>,
    channels: List<NetworkChannel>,
    scenario: ScenarioUiState
): EffectiveAppTargets {
    val blocked = apps.filter { it.internetBlocked && com.multiroute.util.RouteRuleBuilder.isValidUid(it.uid) }
        .mapTo(mutableSetOf()) { it.uid }
    fun AppItem.finalTarget(route: String) =
        if (uid in blocked) com.multiroute.model.CHANNEL_BLOCK else route
    if (scenario.routingPaused) {
        return EffectiveAppTargets(apps.associate { it.ruleKey to it.finalTarget(CHANNEL_DEFAULT) }, emptyList())
    }
    val observation = ScenarioObservation.fromChannels(channels)
    val selected = ScenarioEngine.selectProfiles(
        scenario.scenarioProfiles,
        observation,
        scenario.scenarioMode,
        scenario.manualScenarioIds
    )
    val knownChannels = channels.flatMap { listOf(it.id, it.interfaceName) }.toSet()
    val appsByRuleKey = apps.associateBy { it.ruleKey }
    val overridesByUid = mutableMapOf<Int, String>()
    var clearedBase = false
    for (profile in selected) {
        if (profile.bypassBaseRules) {
            clearedBase = true
            overridesByUid.clear()
        }
        // Route sync collapses package keys sharing a UID before resolving that plan's destinations.
        val planByUid = profile.overrides.mapNotNull { (key, rawTarget) ->
            appsByRuleKey[key]?.uid?.takeIf { it > 0 }?.let { it to rawTarget }
        }.toMap()
        for ((uid, rawTarget) in planByUid) {
            val target = ScenarioEngine.resolveOverrideChannel(rawTarget, observation) ?: continue
            if (target == CHANNEL_DEFAULT || com.multiroute.model.PolicyTargets.isPolicyTarget(target) ||
                CellularTargets.isSim(target) || VpnTargets.isVpn(target) ||
                knownChannels.isEmpty() || target in knownChannels
            ) {
                overridesByUid[uid] = target
            }
        }
    }
    return EffectiveAppTargets(
        apps.associate {
            val fallback = if (clearedBase) CHANNEL_DEFAULT else it.targetChannelId
            it.ruleKey to it.finalTarget(overridesByUid[it.uid] ?: fallback)
        },
        selected.map { it.name }
    )
}

internal enum class TopologyVpnSlot { SINGLE, PRIMARY, SECONDARY }

internal enum class TopologyCidrStatus { NONE, READY, ACTIVE, GLOBAL_PAUSED }

internal data class TopologyCidrInfo(
    val status: TopologyCidrStatus = TopologyCidrStatus.NONE,
    val activePrefixCount: Int = 0,
    val previewPrefixes: List<String> = emptyList(),
    val conflictedCount: Int = 0,
    val hotspotActive: Boolean = false
)

internal data class TopologyMultiVpnConfig(
    val enabled: Boolean = false,
    val secondaryPackages: Set<String> = emptySet(),
    val cidrPassthroughPackages: Set<String> = emptySet(),
    val cidrHotspotPackages: Set<String> = emptySet(),
    val cidrOverrides: Map<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig> = emptyMap()
)

internal sealed interface TopologyNode {
    val id: String

    data class DefaultApps(
        val appCount: Int,
        val vpnCoverageUnknown: Boolean,
        val defaultVpnLabel: String? = null
    ) : TopologyNode {
        override val id = "apps:default"
    }

    data class RoutedApps(
        val target: String,
        val appCount: Int,
        val channel: NetworkChannel?,
        val previewAppNames: List<String> = emptyList()
    ) : TopologyNode {
        override val id = "apps:$target"
    }

    data class ProxyApps(val appCount: Int, val unmappedCount: Int) : TopologyNode {
        override val id = "proxy-apps"
    }

    data class Hotspot(
        val iface: String?,
        val killSwitchActive: Boolean = false,
        val vpnShareActive: Boolean = false
    ) : TopologyNode {
        override val id = "hotspot"
    }

    data class Vpn(
        val channel: NetworkChannel,
        val ownerName: String?,
        val supportsGateway: Boolean,
        val slot: TopologyVpnSlot = TopologyVpnSlot.SINGLE,
        val cidrInfo: TopologyCidrInfo = TopologyCidrInfo()
    ) : TopologyNode {
        override val id = "vpn:${channel.id}"
    }

    data class ProxyGateway(val detected: Boolean, val draftAppCount: Int, val unmappedAppCount: Int) : TopologyNode {
        override val id = "proxy"
    }

    data class Physical(
        val channel: NetworkChannel,
        val activeFailoverTarget: String? = null,
        val backupTarget: String? = null
    ) : TopologyNode {
        override val id = "physical:${channel.id}"
    }

    data class Offline(val target: String) : TopologyNode {
        override val id = "offline:$target"
    }

    data class Blocked(val appCount: Int, val targets: Set<String> = emptySet()) : TopologyNode {
        override val id = "sink:blocked"
    }
}

internal data class VpnUpstreamSnapshot(val configuredTarget: String?, val ownerName: String?)

internal enum class TopologyEdgeStyle { SOLID, DASHED, WARNING, CIDR_PASSTHROUGH, BLOCKED }

internal enum class TopologyEdgeReason {
    SYSTEM_DEFAULT, VPN_DEFAULT, APP_RULE, CIDR_PASSTHROUGH, HOTSPOT_CIDR_PASSTHROUGH,
    OFFLINE, BLOCKED, HOTSPOT_ACTIVE, HOTSPOT_CONFIGURED,
    VPN_REPORTED, VPN_CONFIGURED, VPN_RECHECK, PROXY_SELECTED, PROXY_DRAFT,
    POSSIBLE_BYPASS, FAILOVER_ACTIVE
}

internal data class TopologyEdge(
    val from: String,
    val to: String,
    val style: TopologyEdgeStyle,
    val reason: TopologyEdgeReason,
    val badgeCount: Int = 0
)

internal fun buildNetworkTopology(
    channels: List<NetworkChannel>,
    apps: List<AppItem>,
    vpnUpstreams: Map<String, VpnUpstreamSnapshot>,
    hotspotStatus: DualWifiStatus,
    proxyState: ProxyUpstreamUiState,
    transparentProxy: TransparentProxyDiagnostics?,
    supportedAndroidVpn: NetworkChannel?,
    effectiveAppTargets: EffectiveAppTargets? = null,
    hotspotVpnShareIface: String? = null,
    multiVpnConfig: TopologyMultiVpnConfig = TopologyMultiVpnConfig(),
    hotspotKillSwitchActive: Boolean = false,
    channelBackups: Map<String, String> = emptyMap(),
    activeFailovers: Map<String, String> = emptyMap()
): NetworkTopology {
    val physical = channels.filterNot { it.isVpn || it.isHotspot }.map { channel ->
        val failover = activeFailovers[channel.id] ?: activeFailovers[channel.interfaceName]
        TopologyNode.Physical(
            channel = channel,
            activeFailoverTarget = failover,
            backupTarget = channelBackups[channel.id]
        )
    }
    val vpnChannels = channels.filter { it.isVpn && !it.isHotspot }
    val localLanPrefixes = if (vpnChannels.isNotEmpty() && multiVpnConfig.enabled) {
        VpnIntranetPassthroughPolicy.extractLocalLanPrefixes(channels)
    } else {
        emptyList()
    }
    val vpns = vpnChannels.map { channel ->
        val snapshot = vpnUpstreams[channel.id]
        val pkg = channel.vpnOwnerPackage
        val slot = when {
            multiVpnConfig.enabled && pkg != null && pkg in multiVpnConfig.secondaryPackages -> TopologyVpnSlot.SECONDARY
            multiVpnConfig.enabled && vpnChannels.size > 1 -> TopologyVpnSlot.PRIMARY
            else -> TopologyVpnSlot.SINGLE
        }
        val cidrInfo = if (slot == TopologyVpnSlot.SECONDARY && pkg != null) {
            val overrideCfg = multiVpnConfig.cidrOverrides[pkg] ?: VpnIntranetPassthroughPolicy.CidrOverrideConfig()
            val assessment = VpnIntranetPassthroughPolicy.assessRoutes(
                routes = channel.vpnRoutePrefixes,
                dnsServers = channel.dnsServers,
                linkAddresses = channel.allIpAddresses,
                localLanPrefixes = localLanPrefixes,
                extraCidrs = overrideCfg.extraCidrs,
                excludeCidrs = overrideCfg.excludeCidrs
            )
            val enabled = pkg in multiVpnConfig.cidrPassthroughPackages
            val ipv4Count = assessment.prefixes.count { ':' !in it }
            val hotspotOn = enabled && !assessment.isGlobalVpn &&
                pkg in multiVpnConfig.cidrHotspotPackages && ipv4Count > 0
            val status = when {
                assessment.isGlobalVpn && enabled -> TopologyCidrStatus.GLOBAL_PAUSED
                enabled && assessment.prefixes.isNotEmpty() -> TopologyCidrStatus.ACTIVE
                assessment.prefixes.isNotEmpty() -> TopologyCidrStatus.READY
                else -> TopologyCidrStatus.NONE
            }
            TopologyCidrInfo(
                status = status,
                activePrefixCount = assessment.prefixes.size,
                previewPrefixes = assessment.prefixes.take(2),
                conflictedCount = assessment.conflictedPrefixes.size,
                hotspotActive = hotspotOn
            )
        } else {
            TopologyCidrInfo()
        }
        TopologyNode.Vpn(
            channel = channel,
            ownerName = snapshot?.ownerName,
            supportsGateway = supportedAndroidVpn?.id == channel.id && supportedAndroidVpn.vpnOwnerUid == channel.vpnOwnerUid,
            slot = slot,
            cidrInfo = cidrInfo
        )
    }
    val physicalTargets = mutableMapOf<String, TopologyNode.Physical>()
    val vpnTargets = mutableMapOf<String, TopologyNode.Vpn>()
    physical.forEach { physicalTargets[it.channel.interfaceName] = it }
    physical.forEach { physicalTargets[it.channel.id] = it }
    vpns.forEach { vpnTargets[it.channel.interfaceName] = it }
    vpns.forEach { vpnTargets[it.channel.id] = it }
    val physicalByInterface = physical.associateBy { it.channel.interfaceName }
    val offline = linkedMapOf<String, TopologyNode.Offline>()
    var blockedAppCount = 0
    val blockedTargets = linkedSetOf<String>()
    val sources = mutableListOf<TopologyNode>()
    val edges = linkedSetOf<TopologyEdge>()

    fun offlineTarget(target: String) = offline.getOrPut(target) { TopologyNode.Offline(target) }

    fun connect(from: TopologyNode, to: TopologyNode, reason: TopologyEdgeReason, badgeCount: Int = 0) {
        val style = when (reason) {
            TopologyEdgeReason.CIDR_PASSTHROUGH, TopologyEdgeReason.HOTSPOT_CIDR_PASSTHROUGH ->
                TopologyEdgeStyle.CIDR_PASSTHROUGH
            TopologyEdgeReason.BLOCKED ->
                TopologyEdgeStyle.BLOCKED
            TopologyEdgeReason.POSSIBLE_BYPASS, TopologyEdgeReason.FAILOVER_ACTIVE ->
                TopologyEdgeStyle.WARNING
            TopologyEdgeReason.OFFLINE, TopologyEdgeReason.HOTSPOT_CONFIGURED, TopologyEdgeReason.VPN_CONFIGURED,
            TopologyEdgeReason.VPN_RECHECK, TopologyEdgeReason.PROXY_DRAFT ->
                TopologyEdgeStyle.DASHED
            else -> TopologyEdgeStyle.SOLID
        }
        edges += TopologyEdge(from.id, to.id, style, reason, badgeCount)
    }

    val appTargets = effectiveAppTargets?.targetsByRuleKey
    val primaryWifiNode = physical.filter { it.channel.transportType == "WLAN" }
        .sortedWith(compareByDescending<TopologyNode.Physical> { it.channel.isDefault }.thenBy { it.channel.interfaceName })
        .firstOrNull()
    val groupedApps = apps.groupBy { app ->
        val target = appTargets?.get(app.ruleKey) ?: app.targetChannelId
        when {
            com.multiroute.model.PolicyTargets.isPolicyTarget(target) -> target
            else -> physicalTargets[target]?.channel?.id ?: vpnTargets[target]?.channel?.id ?: target
        }
    }
    val defaultVpn = vpns.firstOrNull { vpn ->
        val isGlobalRoute = vpn.channel.vpnHasDefaultRoute ||
            VpnIntranetPassthroughPolicy.assessRoutes(routes = vpn.channel.vpnRoutePrefixes).isGlobalVpn
        vpn.slot != TopologyVpnSlot.SECONDARY && (
            (vpn.channel.isDefault && (isGlobalRoute || (vpn.channel.underlyingIface != null && vpn.channel.vpnRoutePrefixes.isEmpty()))) ||
                (physical.none { it.channel.isDefault } && isGlobalRoute)
            )
    }
    val primaryVpnNode = defaultVpn ?: vpns.firstOrNull()
    groupedApps[CHANNEL_DEFAULT]?.let { defaultGroup ->
        val defaultVpnLabel = defaultVpn?.let { vpn ->
            compactVpnOwnerName(vpn.ownerName)
                ?: vpn.channel.vpnAppLabel?.takeIf(String::isNotBlank)
                ?: vpn.channel.interfaceName
        }
        val source = TopologyNode.DefaultApps(
            appCount = defaultGroup.size,
            vpnCoverageUnknown = defaultVpn == null && vpns.isNotEmpty(),
            defaultVpnLabel = defaultVpnLabel
        )
        sources += source
        if (defaultVpn != null) {
            connect(source, defaultVpn, TopologyEdgeReason.VPN_DEFAULT)
        } else {
            // The physical system default is a baseline, not an assertion about any app's VPN coverage.
            physical.singleOrNull { it.channel.isDefault }?.let { connect(source, it, TopologyEdgeReason.SYSTEM_DEFAULT) }
        }
        vpns.filter { it != defaultVpn && it.cidrInfo.status == TopologyCidrStatus.ACTIVE }.forEach { vpn ->
            connect(source, vpn, TopologyEdgeReason.CIDR_PASSTHROUGH, badgeCount = vpn.cidrInfo.activePrefixCount)
        }
    }
    groupedApps.keys.filter { it != CHANNEL_DEFAULT }.sorted().forEach { target ->
        val group = groupedApps.getValue(target)
        val isWifiOnly = com.multiroute.model.PolicyTargets.isWifiOnly(target)
        val isVpnOnly = com.multiroute.model.PolicyTargets.isVpnOnly(target)
        val isBlock = com.multiroute.model.PolicyTargets.isBlock(target)
        val endpoint = if (isWifiOnly) primaryWifiNode else physicalTargets[target]
        val vpn = if (isVpnOnly) primaryVpnNode else vpnTargets[target]
        val previewNames = if (group.size in 1..3) {
            group.map { it.appName.ifBlank { it.packageName } }.distinct().sorted()
        } else {
            emptyList()
        }
        val source = TopologyNode.RoutedApps(target, group.size, endpoint?.channel ?: vpn?.channel, previewNames)
        sources += source
        when {
            isBlock -> {
                blockedAppCount += group.size
                blockedTargets += target
                edges += TopologyEdge(source.id, "sink:blocked", TopologyEdgeStyle.BLOCKED, TopologyEdgeReason.BLOCKED)
            }
            isWifiOnly && endpoint == null -> {
                blockedAppCount += group.size
                blockedTargets += target
                edges += TopologyEdge(source.id, "sink:blocked", TopologyEdgeStyle.BLOCKED, TopologyEdgeReason.BLOCKED)
            }
            isVpnOnly && vpn == null -> {
                blockedAppCount += group.size
                blockedTargets += target
                edges += TopologyEdge(source.id, "sink:blocked", TopologyEdgeStyle.BLOCKED, TopologyEdgeReason.BLOCKED)
            }
            endpoint != null -> {
                val failoverId = activeFailovers[endpoint.channel.id] ?: activeFailovers[endpoint.channel.interfaceName]
                val failoverNode = failoverId?.let { physicalTargets[it] }?.takeIf { it != endpoint }
                if (failoverId == ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE) {
                    blockedAppCount += group.size
                    blockedTargets += target
                    edges += TopologyEdge(source.id, "sink:blocked", TopologyEdgeStyle.BLOCKED, TopologyEdgeReason.BLOCKED)
                } else if (failoverNode != null) {
                    connect(source, endpoint, TopologyEdgeReason.OFFLINE)
                    connect(source, failoverNode, TopologyEdgeReason.FAILOVER_ACTIVE)
                } else {
                    connect(
                        source,
                        endpoint,
                        if (transparentProxy?.mayBypassOn(endpoint.channel.interfaceName) == true) {
                            TopologyEdgeReason.POSSIBLE_BYPASS
                        } else {
                            TopologyEdgeReason.APP_RULE
                        }
                    )
                }
            }
            vpn != null -> connect(source, vpn, TopologyEdgeReason.APP_RULE)
            else -> {
                val failoverId = activeFailovers[target]
                val failoverNode = failoverId?.let { physicalTargets[it] }
                if (failoverId == ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE) {
                    blockedAppCount += group.size
                    blockedTargets += target
                    edges += TopologyEdge(source.id, "sink:blocked", TopologyEdgeStyle.BLOCKED, TopologyEdgeReason.BLOCKED)
                } else {
                    connect(source, offlineTarget(target), TopologyEdgeReason.OFFLINE)
                    if (failoverNode != null) {
                        connect(source, failoverNode, TopologyEdgeReason.FAILOVER_ACTIVE)
                    }
                }
            }
        }
    }

    val hotspotChannel = channels.firstOrNull { it.isHotspot }
    if (hotspotChannel != null || hotspotStatus.isHotspotEnabled) {
        val sharedVpn = hotspotVpnShareIface?.takeIf { it.isNotBlank() }?.let { vpnTargets[it] }
        val source = TopologyNode.Hotspot(
            iface = hotspotChannel?.interfaceName ?: hotspotStatus.hotspotIface,
            killSwitchActive = hotspotKillSwitchActive,
            vpnShareActive = sharedVpn != null
        )
        sources += source
        if (sharedVpn != null) {
            connect(source, sharedVpn, TopologyEdgeReason.HOTSPOT_ACTIVE)
        } else {
            val active = hotspotStatus.hotspotUpstreamActive.split(',')
                .mapNotNull { physicalByInterface[it.trim()] }
            active.forEach { connect(source, it, TopologyEdgeReason.HOTSPOT_ACTIVE) }
            val target = hotspotStatus.hotspotUpstreamTarget
            // The "cellular" preference does not name one specific cellular interface.
            if (target != CHANNEL_DEFAULT && target != "cellular" && target.isNotBlank()) {
                val configured = physicalTargets[target] ?: offlineTarget(target)
                if (configured !in active) connect(source, configured, TopologyEdgeReason.HOTSPOT_CONFIGURED)
            }
        }
        vpns.filter { it != sharedVpn && it.cidrInfo.hotspotActive }.forEach { vpn ->
            connect(source, vpn, TopologyEdgeReason.HOTSPOT_CIDR_PASSTHROUGH, badgeCount = vpn.cidrInfo.activePrefixCount)
        }
    }

    vpns.forEach { vpn ->
        val reportedIface = vpn.channel.underlyingIface
        val reported = physicalByInterface[reportedIface]
        if (reported != null) connect(vpn, reported, TopologyEdgeReason.VPN_REPORTED)
        val target = vpnUpstreams[vpn.channel.id]?.configuredTarget
        if (target != null && target != CHANNEL_DEFAULT && target.isNotBlank()) {
            val configured = physicalTargets[target] ?: offlineTarget(target)
            if (configured != reported) {
                val reason = if (reportedIface == null) TopologyEdgeReason.VPN_CONFIGURED else TopologyEdgeReason.VPN_RECHECK
                connect(vpn, configured, reason)
            }
        }
    }

    val proxyDetected = transparentProxy?.let { diagnostics ->
        diagnostics.interfaces.any { it.singBoxLocalTcPresent } || diagnostics.cgroupHooks.singBoxHookCount > 0
    } ?: false
    val proxy = if (proxyDetected || proxyState.profile != null || proxyState.gatewayAppTargets.isNotEmpty()) {
        TopologyNode.ProxyGateway(
            proxyDetected, proxyState.gatewayAppTargets.size,
            proxyState.gatewayAppTargets.values.count { proxyState.gatewayMappings[it].isNullOrBlank() }
        )
    } else null
    if (proxy != null) {
        if (proxy.draftAppCount > 0) {
            val source = TopologyNode.ProxyApps(proxy.draftAppCount, proxy.unmappedAppCount)
            sources += source
            connect(source, proxy, TopologyEdgeReason.PROXY_DRAFT)
        }
        val member = proxyState.selector?.current
        val selectedTargets = proxyState.profile?.mappings.orEmpty().filterValues { it == member }.keys
        val selected = physical.singleOrNull { it.channel.proxyUpstreamKey() in selectedTargets }
        if (selected != null) connect(proxy, selected, TopologyEdgeReason.PROXY_SELECTED)
        val byMappingKey = physical.mapNotNull { node -> node.channel.proxyUpstreamKey()?.let { it to node } }.toMap()
        proxyState.gatewayAppTargets.values.toSortedSet().forEach { target ->
            connect(proxy, byMappingKey[target] ?: physicalTargets[target] ?: offlineTarget(target), TopologyEdgeReason.PROXY_DRAFT)
        }
    }

    val blockedSink = if (blockedAppCount > 0) listOf(TopologyNode.Blocked(blockedAppCount, blockedTargets)) else emptyList()
    return NetworkTopology(
        sources.toList(), vpns + listOfNotNull(proxy), physical + offline.values + blockedSink, edges.toList(),
        effectiveAppTargets?.activeScenarioNames.orEmpty()
    )
}

/**
 * Reorders `relays` and `egresses` by the barycenter (average normalized position) of their
 * incoming connected nodes so multi-layer edges avoid unnecessary `×` crossings.
 */
internal fun orderTopologyLayersToMinimizeCrossings(topology: NetworkTopology): NetworkTopology {
    if (topology.edges.isEmpty()) return topology
    if (topology.relays.size <= 1 && topology.egresses.size <= 1) return topology

    val sourcePosById = topology.sources.withIndex().associate { (idx, node) ->
        node.id to (idx + 0.5f) / topology.sources.size.coerceAtLeast(1)
    }

    val orderedRelays = if (topology.relays.size <= 1) {
        topology.relays
    } else {
        val incomingToRelay = topology.edges
            .filter { it.from in sourcePosById }
            .groupBy { it.to }
        topology.relays.withIndex().sortedWith(
            compareBy<IndexedValue<TopologyNode>>(
                { indexed ->
                    val refs = incomingToRelay[indexed.value.id].orEmpty()
                        .mapNotNull { sourcePosById[it.from] }
                    if (refs.isEmpty()) Float.MAX_VALUE else refs.average().toFloat()
                },
                { it.index }
            )
        ).map { it.value }
    }

    val upperPosById = buildMap {
        putAll(sourcePosById)
        orderedRelays.forEachIndexed { idx, node ->
            put(node.id, (idx + 0.5f) / orderedRelays.size.coerceAtLeast(1))
        }
    }

    val orderedEgresses = if (topology.egresses.size <= 1) {
        topology.egresses
    } else {
        val incomingToEgress = topology.edges
            .filter { it.from in upperPosById }
            .groupBy { it.to }
        topology.egresses.withIndex().sortedWith(
            compareBy<IndexedValue<TopologyNode>>(
                { indexed ->
                    val refs = incomingToEgress[indexed.value.id].orEmpty()
                        .mapNotNull { upperPosById[it.from] }
                    if (refs.isEmpty()) Float.MAX_VALUE else refs.average().toFloat()
                },
                { it.index }
            )
        ).map { it.value }
    }

    return topology.copy(relays = orderedRelays, egresses = orderedEgresses)
}

/** Returns the selected node and all nodes/edges reachable in either direction from it. */
internal fun traceConnectedGraph(
    topology: NetworkTopology,
    selectedNodeId: String
): Pair<Set<String>, Set<TopologyEdge>> {
    val allIds = (topology.sources + topology.relays + topology.egresses).mapTo(mutableSetOf()) { it.id }
    if (selectedNodeId !in allIds) return emptySet<String>() to emptySet()

    val connectedNodes = linkedSetOf(selectedNodeId)
    val connectedEdges = linkedSetOf<TopologyEdge>()

    fun traverse(adjacency: Map<String, List<TopologyEdge>>, nextNode: (TopologyEdge) -> String) {
        val queue = ArrayDeque<String>()
        queue += selectedNodeId
        val visited = mutableSetOf(selectedNodeId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            adjacency[current].orEmpty().forEach { edge ->
                val to = nextNode(edge)
                if (to in allIds) {
                    connectedEdges += edge
                    connectedNodes += to
                    if (visited.add(to)) queue += to
                }
            }
        }
    }

    traverse(topology.edges.groupBy { it.to }) { it.from }
    traverse(topology.edges.groupBy { it.from }) { it.to }
    return connectedNodes to connectedEdges
}

internal enum class VerticalCorridorSide { LEFT, RIGHT }

internal enum class VerticalPortSide { TOP, BOTTOM, LEFT, RIGHT }

internal data class VerticalDirectEdgePlan(
    val edge: TopologyEdge,
    val side: VerticalCorridorSide,
    val laneIndex: Int,
    val startPort: VerticalPortSide,
    val endPort: VerticalPortSide,
    val topBusIndex: Int = -1,
    val bottomBusIndex: Int = -1
)

internal data class VerticalDirectRoutingPlan(
    val plans: Map<TopologyEdge, VerticalDirectEdgePlan> = emptyMap(),
    val leftCount: Int = 0,
    val rightCount: Int = 0,
    val topBusCount: Int = 0,
    val bottomBusCount: Int = 0
)

internal data class TopoPoint(val x: Float, val y: Float)

internal data class TopoRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

internal data class VerticalDirectPathSpec(
    val waypoints: List<TopoPoint>,
    val arrowAngleRad: Float
)

internal fun planVerticalDirectEdges(topology: NetworkTopology): VerticalDirectRoutingPlan {
    if (topology.relays.isEmpty()) return VerticalDirectRoutingPlan()
    val sourceIndex = topology.sources.withIndex().associate { (i, n) -> n.id to i }
    val egressIndex = topology.egresses.withIndex().associate { (i, n) -> n.id to i }
    val directEdges = topology.edges.filter { it.from in sourceIndex && it.to in egressIndex }
    if (directEdges.isEmpty()) return VerticalDirectRoutingPlan()

    data class Draft(
        val edge: TopologyEdge,
        val srcIdx: Int,
        val dstIdx: Int,
        val srcPos: Float,
        val dstPos: Float,
        val avgPos: Float
    )

    val drafts = directEdges.map { edge ->
        val sIdx = sourceIndex.getValue(edge.from)
        val dIdx = egressIndex.getValue(edge.to)
        val sPos = (sIdx + 0.5f) / topology.sources.size
        val dPos = (dIdx + 0.5f) / topology.egresses.size
        Draft(edge, sIdx, dIdx, sPos, dPos, (sPos + dPos) / 2f)
    }

    val sideByEdge = mutableMapOf<TopologyEdge, VerticalCorridorSide>()
    var leftCount = 0
    var rightCount = 0
    for (draft in drafts) {
        if (draft.avgPos < 0.499f) {
            sideByEdge[draft.edge] = VerticalCorridorSide.LEFT
            leftCount++
        } else if (draft.avgPos > 0.501f) {
            sideByEdge[draft.edge] = VerticalCorridorSide.RIGHT
            rightCount++
        }
    }
    for (draft in drafts) {
        if (draft.edge in sideByEdge) continue
        val side = when {
            leftCount < rightCount -> VerticalCorridorSide.LEFT
            rightCount < leftCount -> VerticalCorridorSide.RIGHT
            draft.dstPos < draft.srcPos -> VerticalCorridorSide.LEFT
            else -> VerticalCorridorSide.RIGHT
        }
        sideByEdge[draft.edge] = side
        if (side == VerticalCorridorSide.LEFT) leftCount++ else rightCount++
    }

    data class PartialPlan(
        val draft: Draft,
        val side: VerticalCorridorSide,
        val startPort: VerticalPortSide,
        val endPort: VerticalPortSide,
        val spanRank: Int
    )

    val partials = drafts.map { draft ->
        val side = sideByEdge.getValue(draft.edge)
        val startPort = when {
            side == VerticalCorridorSide.LEFT && draft.srcIdx == 0 -> VerticalPortSide.LEFT
            side == VerticalCorridorSide.RIGHT && draft.srcIdx == topology.sources.lastIndex -> VerticalPortSide.RIGHT
            else -> VerticalPortSide.BOTTOM
        }
        val endPort = when {
            side == VerticalCorridorSide.LEFT && draft.dstIdx == 0 -> VerticalPortSide.LEFT
            side == VerticalCorridorSide.RIGHT && draft.dstIdx == topology.egresses.lastIndex -> VerticalPortSide.RIGHT
            else -> VerticalPortSide.TOP
        }
        val spanRank = (if (startPort != VerticalPortSide.BOTTOM) 1 else 0) +
            (if (endPort != VerticalPortSide.TOP) 1 else 0)
        PartialPlan(draft, side, startPort, endPort, spanRank)
    }

    val laneByEdge = mutableMapOf<TopologyEdge, Int>()
    for (side in VerticalCorridorSide.entries) {
        val sorted = partials.filter { it.side == side }.sortedWith(
            compareBy<PartialPlan>(
                { it.spanRank },
                { it.draft.srcIdx },
                { it.draft.dstIdx },
                { it.draft.edge.from },
                { it.draft.edge.to },
                { it.draft.edge.reason.ordinal }
            )
        )
        sorted.forEachIndexed { index, item -> laneByEdge[item.draft.edge] = index }
    }

    val topBusByEdge = mutableMapOf<TopologyEdge, Int>()
    val topBusSorted = partials.filter { it.startPort == VerticalPortSide.BOTTOM }.sortedWith(
        compareBy<PartialPlan>(
            { if (it.side == VerticalCorridorSide.LEFT) 0 else 1 },
            { laneByEdge.getValue(it.draft.edge) },
            { it.draft.srcIdx },
            { it.draft.dstIdx },
            { it.draft.edge.from },
            { it.draft.edge.to }
        )
    )
    topBusSorted.forEachIndexed { index, item -> topBusByEdge[item.draft.edge] = index }

    val bottomBusByEdge = mutableMapOf<TopologyEdge, Int>()
    val bottomBusSorted = partials.filter { it.endPort == VerticalPortSide.TOP }.sortedWith(
        compareBy<PartialPlan>(
            { if (it.side == VerticalCorridorSide.LEFT) 0 else 1 },
            { laneByEdge.getValue(it.draft.edge) },
            { it.draft.dstIdx },
            { it.draft.srcIdx },
            { it.draft.edge.from },
            { it.draft.edge.to }
        )
    )
    bottomBusSorted.forEachIndexed { index, item -> bottomBusByEdge[item.draft.edge] = index }

    val plans = partials.associate { item ->
        val edge = item.draft.edge
        edge to VerticalDirectEdgePlan(
            edge = edge,
            side = item.side,
            laneIndex = laneByEdge.getValue(edge),
            startPort = item.startPort,
            endPort = item.endPort,
            topBusIndex = topBusByEdge[edge] ?: -1,
            bottomBusIndex = bottomBusByEdge[edge] ?: -1
        )
    }

    return VerticalDirectRoutingPlan(
        plans = plans,
        leftCount = leftCount,
        rightCount = rightCount,
        topBusCount = topBusSorted.size,
        bottomBusCount = bottomBusSorted.size
    )
}

internal fun computeVerticalDirectPath(
    plan: VerticalDirectEdgePlan,
    routing: VerticalDirectRoutingPlan,
    from: TopoRect,
    to: TopoRect,
    startFraction: Float,
    endFraction: Float,
    canvasWidth: Float,
    leftCorridorPx: Float,
    rightCorridorPx: Float,
    sourceRowBottom: Float,
    relayRowBottom: Float,
    layerGapPx: Float,
    density: Float
): VerticalDirectPathSpec {
    val laneOffsetPx = TopologyCanvasMetrics.verticalLaneOffsetDp(plan.laneIndex) * density
    val laneX = when (plan.side) {
        VerticalCorridorSide.LEFT -> (leftCorridorPx - laneOffsetPx).coerceIn(
            4f * density,
            (leftCorridorPx - 6f * density).coerceAtLeast(4f * density)
        )
        VerticalCorridorSide.RIGHT -> {
            val cardsRight = canvasWidth - rightCorridorPx
            (cardsRight + laneOffsetPx).coerceIn(
                (cardsRight + 6f * density).coerceAtMost(canvasWidth - 4f * density),
                canvasWidth - 4f * density
            )
        }
    }

    fun busY(rowBottom: Float, busIndex: Int, busCount: Int): Float {
        val minY = rowBottom + 10f * density
        val maxY = (rowBottom + layerGapPx - 10f * density).coerceAtLeast(minY)
        return minY + (busIndex + 1f) / (busCount.coerceAtLeast(1) + 1f) * (maxY - minY)
    }

    val waypoints = mutableListOf<TopoPoint>()
    when (plan.startPort) {
        VerticalPortSide.LEFT -> {
            val startY = from.top + from.height * startFraction
            waypoints += TopoPoint(from.left, startY)
            waypoints += TopoPoint(laneX, startY)
        }
        VerticalPortSide.RIGHT -> {
            val startY = from.top + from.height * startFraction
            waypoints += TopoPoint(from.right, startY)
            waypoints += TopoPoint(laneX, startY)
        }
        VerticalPortSide.BOTTOM, VerticalPortSide.TOP -> {
            val startX = from.left + from.width * startFraction
            val topY = busY(sourceRowBottom, plan.topBusIndex.coerceAtLeast(0), routing.topBusCount)
            waypoints += TopoPoint(startX, from.bottom)
            waypoints += TopoPoint(startX, topY)
            waypoints += TopoPoint(laneX, topY)
        }
    }

    val arrowAngleRad: Float
    when (plan.endPort) {
        VerticalPortSide.LEFT -> {
            val endY = to.top + to.height * endFraction
            waypoints += TopoPoint(laneX, endY)
            waypoints += TopoPoint(to.left, endY)
            arrowAngleRad = 0f
        }
        VerticalPortSide.RIGHT -> {
            val endY = to.top + to.height * endFraction
            waypoints += TopoPoint(laneX, endY)
            waypoints += TopoPoint(to.right, endY)
            arrowAngleRad = Math.PI.toFloat()
        }
        VerticalPortSide.TOP, VerticalPortSide.BOTTOM -> {
            val endX = to.left + to.width * endFraction
            val botY = busY(relayRowBottom, plan.bottomBusIndex.coerceAtLeast(0), routing.bottomBusCount)
            waypoints += TopoPoint(laneX, botY)
            waypoints += TopoPoint(endX, botY)
            waypoints += TopoPoint(endX, to.top)
            arrowAngleRad = (Math.PI / 2.0).toFloat()
        }
    }

    return VerticalDirectPathSpec(waypoints = waypoints, arrowAngleRad = arrowAngleRad)
}
