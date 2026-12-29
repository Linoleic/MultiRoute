package com.multiroute.ui.main

import com.multiroute.data.ProxyUpstreamProfile
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.ScenarioTrigger
import com.multiroute.util.ChannelFailoverResolver
import com.multiroute.util.CgroupHookEvidence
import com.multiroute.util.ClashProxyUpstreamClient.Selector
import com.multiroute.util.SocketEvidence
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.TcInterfaceEvidence
import com.multiroute.util.TransparentProxyDiagnostics
import com.multiroute.wifi.DualWifiStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTopologyTest {
    @Test
    fun persistentBlocksCoverSharedUidButNotAnotherUserDuringPause() {
        val first = app(1, "wlan0").copy(uid = 10001, internetBlocked = true)
        val shared = app(2).copy(uid = 10001)
        val clone = first.copy(uid = 110001, userId = 1, internetBlocked = false)
        val targets = resolveEffectiveAppTargets(
            listOf(first, shared, clone), emptyList(), ScenarioUiState(routingPaused = true)
        ).targetsByRuleKey
        assertEquals("policy:block", targets[first.ruleKey])
        assertEquals("policy:block", targets[shared.ruleKey])
        assertEquals(CHANNEL_DEFAULT, targets[clone.ruleKey])
    }

    @Test
    fun minimumWidthAccountsForColumnsAndTheirGaps() {
        assertEquals(672, TopologyCanvasMetrics.minWidthDp(3))
        assertEquals(448, TopologyCanvasMetrics.minWidthDp(2))
    }

    @Test
    fun everyDirectEdgeHasItsOwnLaneBelowTheHeadingsAndAboveTheCards() {
        assertEquals(0, TopologyCanvasMetrics.laneHeightDp(0))
        val count = 7
        val offsets = (0 until count).map(TopologyCanvasMetrics::laneOffsetDp)
        assertEquals(count, offsets.toSet().size)
        assertTrue(offsets.first() > 0)
        assertTrue(offsets.last() < TopologyCanvasMetrics.laneHeightDp(count))
    }

    private val wifi = channel("wlan0").copy(isDefault = true)
    private val simKey = "sim_" + "a".repeat(64)
    private val cellular = channel("rmnet_data2").copy(id = simKey, subscriptionKey = simKey, transportType = "cellular")
    private val vpn = channel("tun0").copy(isVpn = true, vpnOwnerUid = 10101, underlyingIface = wifi.interfaceName)

    @Test
    fun groupsDefaultAndAssignedAppsAndShowsOfflineTargets() {
        val graph = topology(
            channels = listOf(wifi, cellular),
            apps = listOf(app(1), app(2, cellular.id), app(3, cellular.interfaceName), app(4, "eth0"))
        )
        val default = graph.sources.filterIsInstance<TopologyNode.DefaultApps>().single()
        val groups = graph.sources.filterIsInstance<TopologyNode.RoutedApps>().associateBy { it.target }
        assertEquals(1, default.appCount)
        assertEquals(2, groups.getValue(cellular.id).appCount)
        assertEquals(TopologyNode.Offline("eth0"), graph.egresses.last())
        assertEquals(TopologyEdgeStyle.SOLID, graph.edgeFrom(default).style)
        assertEquals(TopologyNode.Physical(wifi).id, graph.edgeFrom(default).to)
        assertEquals(TopologyNode.Physical(cellular).id, graph.edgeFrom(groups.getValue(cellular.id)).to)
        assertEquals(TopologyEdgeStyle.DASHED, graph.edgeFrom(groups.getValue("eth0")).style)
    }

    @Test
    fun vpnReportedUpstreamAndMatchingConfigurationShareOneEdge() {
        val graph = topology(
            channels = listOf(wifi, vpn),
            apps = listOf(app(1), app(2, vpn.id)),
            vpnUpstreams = mapOf(vpn.id to VpnUpstreamSnapshot(wifi.id, "Example VPN")),
            supportedAndroidVpn = vpn
        )
        val relay = graph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertEquals("Example VPN", relay.ownerName)
        assertTrue(relay.supportsGateway)
        assertEquals(TopologyEdge(relay.id, TopologyNode.Physical(wifi).id, TopologyEdgeStyle.SOLID, TopologyEdgeReason.VPN_REPORTED), graph.edgeFrom(relay))
        assertEquals(relay.id, graph.edgeFrom(graph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()).to)
        assertTrue(graph.sources.filterIsInstance<TopologyNode.DefaultApps>().single().vpnCoverageUnknown)
    }

    @Test
    fun vpnConfiguredTargetIsDashedAndMissingObservationDoesNotInventAnActiveLink() {
        val input = mapOf(vpn.id to VpnUpstreamSnapshot(cellular.id, null))
        val graph = topology(channels = listOf(wifi, cellular, vpn), vpnUpstreams = input)
        assertEquals(setOf(TopologyEdgeReason.VPN_REPORTED, TopologyEdgeReason.VPN_RECHECK), graph.edges.map { it.reason }.toSet())
        val pending = graph.edges.single { it.reason == TopologyEdgeReason.VPN_RECHECK }
        assertEquals(TopologyEdgeStyle.DASHED, pending.style)
        assertEquals(TopologyNode.Physical(cellular).id, pending.to)

        val withoutObservation = topology(
            channels = listOf(wifi.copy(isDefault = false), vpn.copy(isDefault = true, underlyingIface = null)),
            apps = listOf(app(1)), vpnUpstreams = input
        )
        val configured = withoutObservation.edges.single { it.reason == TopologyEdgeReason.VPN_CONFIGURED }
        assertEquals(TopologyNode.Offline(cellular.id).id, configured.to)
        assertFalse(withoutObservation.edges.any { it.reason == TopologyEdgeReason.VPN_REPORTED })
        assertFalse(withoutObservation.edges.any { it.from == TopologyNode.DefaultApps(1, true).id })
    }

    @Test
    fun warnsOnlyOnPhysicalAssignmentAndSeparatesSelectorReadbackFromDraft() {
        val diagnostics = TransparentProxyDiagnostics(
            listOf(TcInterfaceEvidence(wifi.interfaceName, true, false, true), TcInterfaceEvidence(cellular.interfaceName, true, false, false)),
            CgroupHookEvidence(CgroupHookEvidence.Status.AVAILABLE),
            SocketEvidence(SocketEvidence.Status.SKIPPED_NO_KNOWN_PROCESS, 0)
        )
        val state = ProxyUpstreamUiState(
            profile = ProxyUpstreamProfile(9090, "Upstream", mapOf(wifi.id to "selected", cellular.id to "cellular")),
            selector = Selector("selected", setOf("selected", "cellular")),
            gatewayAppTargets = mapOf("app2" to cellular.id, "app3" to cellular.id, "app4" to "eth0")
        )
        val graph = topology(listOf(wifi, cellular), listOf(app(1, cellular.id), app(2)), proxy = state, diagnostics = diagnostics)
        val relay = graph.relays.filterIsInstance<TopologyNode.ProxyGateway>().single()
        assertTrue(relay.detected)
        assertEquals(3, relay.draftAppCount)
        assertEquals(1, relay.unmappedAppCount)
        val risk = graph.edges.single { it.style == TopologyEdgeStyle.WARNING }
        assertEquals(TopologyEdgeReason.POSSIBLE_BYPASS, risk.reason)
        assertEquals(TopologyNode.Physical(cellular).id, risk.to)
        val proxyEdges = graph.edges.filter { it.from == relay.id }
        assertEquals(TopologyNode.Physical(wifi).id, proxyEdges.single { it.style == TopologyEdgeStyle.SOLID }.to)
        assertEquals(setOf(TopologyNode.Physical(cellular).id, TopologyNode.Offline("eth0").id),
            proxyEdges.filter { it.reason == TopologyEdgeReason.PROXY_DRAFT }.map { it.to }.toSet())
    }

    @Test
    fun hotspotUsesReportedUpstreamAndDoesNotInferOneFromTheDefaultNetwork() {
        assertTrue(topology(listOf(wifi)).sources.none { it is TopologyNode.Hotspot })
        val downlink = channel("swlan0").copy(isHotspot = true)
        val unknown = topology(listOf(wifi, downlink))
        assertEquals(TopologyNode.Hotspot("swlan0"), unknown.sources.single())
        assertTrue(unknown.edges.isEmpty())
        val status = DualWifiStatus(isHotspotEnabled = true, hotspotIface = downlink.id,
            hotspotUpstreamActive = wifi.interfaceName, hotspotUpstreamTarget = cellular.id)
        val known = topology(listOf(wifi, cellular), hotspot = status)
        assertEquals(TopologyNode.Hotspot("swlan0"), known.sources.single())
        assertEquals(TopologyEdgeStyle.SOLID, known.edges.single { it.reason == TopologyEdgeReason.HOTSPOT_ACTIVE }.style)
        assertEquals(TopologyEdgeStyle.DASHED, known.edges.single { it.reason == TopologyEdgeReason.HOTSPOT_CONFIGURED }.style)
    }

    @Test
    fun aDraftAddressingAnOnlineInterfaceStaysDashedEvenWithoutAnExportableSimIdentity() {
        val unrecognized = cellular.copy(id = cellular.interfaceName, subscriptionKey = null)
        val graph = topology(
            channels = listOf(unrecognized),
            proxy = ProxyUpstreamUiState(gatewayAppTargets = mapOf("app1" to unrecognized.interfaceName))
        )
        val egress = TopologyNode.Physical(unrecognized)
        assertEquals(listOf(egress), graph.egresses)
        assertEquals(
            setOf(
                TopologyEdge("proxy-apps", "proxy", TopologyEdgeStyle.DASHED, TopologyEdgeReason.PROXY_DRAFT),
                TopologyEdge("proxy", egress.id, TopologyEdgeStyle.DASHED, TopologyEdgeReason.PROXY_DRAFT)
            ), graph.edges.toSet()
        )
    }

    @Test
    fun activeScenarioOverridesBaseAndUnresolvedSymbolicTargetFallsBack() {
        val base = app(1, wifi.id).copy(uid = 10_001)
        val app2 = app(2, wifi.id).copy(uid = 10_002)
        val profiles = listOf(
            ScenarioProfile(
                id = "active", name = "Work", trigger = ScenarioTrigger.Always,
                overrides = mapOf(base.ruleKey to cellular.id, app2.ruleKey to ScenarioEngine.symbolicSsid("Missing"))
            )
        )
        val scenario = ScenarioUiState(scenarioProfiles = profiles)
        val resolved = resolveEffectiveAppTargets(listOf(base, app2), listOf(wifi, cellular), scenario)
        assertEquals(cellular.id, resolved.targetsByRuleKey[base.ruleKey])
        assertEquals(wifi.id, resolved.targetsByRuleKey[app2.ruleKey])
        assertEquals(listOf("Work"), resolved.activeScenarioNames)

        val graph = topology(
            channels = listOf(wifi, cellular), apps = listOf(base, app2), effectiveTargets = resolved
        )
        val groups = graph.sources.filterIsInstance<TopologyNode.RoutedApps>().associateBy { it.target }
        assertEquals(1, groups.getValue(cellular.id).appCount)
        assertEquals(1, groups.getValue(wifi.id).appCount)
        assertEquals(listOf("Work"), graph.activeScenarioNames)
    }

    @Test
    fun laterPlansOverrideSharedUidAndUnresolvedTargetsKeepAnEarlierPlan() {
        val first = app(1).copy(uid = 10_001)
        val shared = app(2).copy(uid = first.uid)
        val work = wifi.copy(ssid = "Office")
        val early = ScenarioProfile("first", "Earlier", priority = 2, trigger = ScenarioTrigger.Always,
            overrides = mapOf(first.ruleKey to ScenarioEngine.symbolicSsid("Office")))
        val later = ScenarioProfile("later", "Later", priority = 8, trigger = ScenarioTrigger.Always,
            overrides = mapOf(shared.ruleKey to CHANNEL_DEFAULT))
        val apps = listOf(first, shared)
        val channels = listOf(work, cellular)
        val state = ScenarioUiState(scenarioProfiles = listOf(later, early))
        assertEquals(mapOf(first.ruleKey to CHANNEL_DEFAULT, shared.ruleKey to CHANNEL_DEFAULT),
            resolveEffectiveAppTargets(apps, channels, state).targetsByRuleKey)

        val unresolved = later.copy(overrides = mapOf(shared.ruleKey to ScenarioEngine.symbolicSsid("Missing")))
        val observed = resolveEffectiveAppTargets(apps, channels, state.copy(scenarioProfiles = listOf(unresolved, early)))
        assertEquals(mapOf(first.ruleKey to wifi.id, shared.ruleKey to wifi.id), observed.targetsByRuleKey)
        assertEquals(listOf("Earlier", "Later"), observed.activeScenarioNames)
    }

    @Test
    fun proxyAppsSourceConnectsToGatewayAsDraft() {
        val graph = topology(
            channels = listOf(wifi),
            proxy = ProxyUpstreamUiState(
                gatewayAppTargets = mapOf("app1" to wifi.id),
                savedGatewayMappings = mapOf(wifi.id to "outbound")
            )
        )
        val source = graph.sources.filterIsInstance<TopologyNode.ProxyApps>().single()
        val relay = graph.relays.filterIsInstance<TopologyNode.ProxyGateway>().single()
        assertEquals(1, source.appCount)
        assertEquals(0, source.unmappedCount)
        assertEquals(
            TopologyEdge(source.id, relay.id, TopologyEdgeStyle.DASHED, TopologyEdgeReason.PROXY_DRAFT),
            graph.edges.single { it.from == source.id }
        )
        val egress = TopologyNode.Physical(wifi)
        val (nodes, edges) = traceConnectedGraph(graph, source.id)
        assertEquals(setOf(source.id, relay.id, egress.id), nodes)
        assertEquals(graph.edges.toSet(), edges)
    }

    @Test
    fun bypassBaseRulesClearsBaseAssignmentsAndKeepsExceptions() {
        val app1 = app(1, wifi.id).copy(uid = 10_001)
        val app2 = app(2, cellular.id).copy(uid = 10_002)
        val home = ScenarioProfile(
            id = "home",
            name = "Home",
            priority = 10,
            trigger = ScenarioTrigger.Always,
            bypassBaseRules = true,
            overrides = mapOf(app2.ruleKey to wifi.id)
        )
        val scenario = ScenarioUiState(scenarioProfiles = listOf(home))
        val resolved = resolveEffectiveAppTargets(listOf(app1, app2), listOf(wifi, cellular), scenario)
        assertEquals(CHANNEL_DEFAULT, resolved.targetsByRuleKey[app1.ruleKey])
        assertEquals(wifi.id, resolved.targetsByRuleKey[app2.ruleKey])
    }

    @Test
    fun disabledScenarioModeAndGlobalPauseResolveCorrectly() {
        val app1 = app(1, wifi.id).copy(uid = 10_001)
        val plan = ScenarioProfile(
            id = "always",
            name = "Always",
            trigger = ScenarioTrigger.Always,
            overrides = mapOf(app1.ruleKey to cellular.id)
        )
        val disabled = resolveEffectiveAppTargets(
            listOf(app1),
            listOf(wifi, cellular),
            ScenarioUiState(
                scenarioProfiles = listOf(plan),
                scenarioMode = com.multiroute.util.ScenarioEngine.SelectionMode.DISABLED
            )
        )
        assertEquals(wifi.id, disabled.targetsByRuleKey[app1.ruleKey])
        assertTrue(disabled.activeScenarioNames.isEmpty())

        val paused = resolveEffectiveAppTargets(
            listOf(app1),
            listOf(wifi, cellular),
            ScenarioUiState(
                scenarioProfiles = listOf(plan),
                scenarioMode = com.multiroute.util.ScenarioEngine.SelectionMode.AUTOMATIC,
                routingPaused = true
            )
        )
        assertEquals(CHANNEL_DEFAULT, paused.targetsByRuleKey[app1.ruleKey])
        assertTrue(paused.activeScenarioNames.isEmpty())
    }

    @Test
    fun traceConnectedGraphIncludesVpnAncestorsAndDescendantsButNotUnrelatedNodes() {
        val unrelated = channel("wlan9")
        val graph = topology(
            channels = listOf(wifi, cellular, vpn, unrelated),
            apps = listOf(app(1), app(2, vpn.id), app(3, unrelated.id)),
            vpnUpstreams = mapOf(vpn.id to VpnUpstreamSnapshot(wifi.id, null))
        )
        val vpnNode = graph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        val (nodes, edges) = traceConnectedGraph(graph, vpnNode.id)
        assertEquals(
            setOf(vpnNode.id, TopologyNode.RoutedApps(vpn.id, 1, vpn).id, TopologyNode.Physical(wifi).id), nodes
        )
        assertEquals(2, edges.size)
        assertTrue(edges.any { it.from == TopologyNode.RoutedApps(vpn.id, 1, vpn).id && it.to == vpnNode.id })
        assertTrue(edges.any { it.from == vpnNode.id && it.to == TopologyNode.Physical(wifi).id })
        assertFalse(nodes.contains(TopologyNode.Physical(unrelated).id))
    }

    @Test
    fun hotspotRoutesThroughVpnRelayWhenVpnShareIsActiveAndFallsBackOtherwise() {
        val hotspotDownlink = channel("ap_br_wlan2").copy(isHotspot = true)
        val hotspotStatus = DualWifiStatus(
            isHotspotEnabled = true,
            hotspotIface = hotspotDownlink.interfaceName,
            hotspotUpstreamTarget = cellular.id,
            hotspotUpstreamActive = wifi.interfaceName
        )
        val sharedGraph = topology(
            channels = listOf(wifi, cellular, vpn, hotspotDownlink),
            hotspot = hotspotStatus,
            hotspotVpnShareIface = vpn.interfaceName
        )
        val hotspotNode = sharedGraph.sources.filterIsInstance<TopologyNode.Hotspot>().single()
        val vpnNode = sharedGraph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertEquals(
            TopologyEdge(hotspotNode.id, vpnNode.id, TopologyEdgeStyle.SOLID, TopologyEdgeReason.HOTSPOT_ACTIVE),
            sharedGraph.edgeFrom(hotspotNode)
        )

        val fallbackGraph = topology(
            channels = listOf(wifi, cellular, hotspotDownlink),
            hotspot = hotspotStatus,
            hotspotVpnShareIface = vpn.interfaceName
        )
        assertEquals(
            TopologyEdge(hotspotNode.id, TopologyNode.Physical(wifi).id, TopologyEdgeStyle.SOLID, TopologyEdgeReason.HOTSPOT_ACTIVE),
            fallbackGraph.edges.first { it.from == hotspotNode.id && it.reason == TopologyEdgeReason.HOTSPOT_ACTIVE }
        )
    }

    @Test
    fun defaultAppsConnectsToPrimaryGlobalVpnAndClearsCoverageUnknown() {
        val globalVpn = vpn.copy(
            isDefault = true,
            vpnOwnerPackage = "com.clash.meta",
            vpnRoutePrefixes = listOf("0.0.0.0/0", "::/0"),
            vpnHasDefaultRoute = true
        )
        val graph = topology(
            channels = listOf(wifi.copy(isDefault = false), globalVpn),
            apps = listOf(app(1)),
            vpnUpstreams = mapOf(globalVpn.id to VpnUpstreamSnapshot(wifi.id, "FlClash"))
        )
        val defaultNode = graph.sources.filterIsInstance<TopologyNode.DefaultApps>().single()
        val vpnNode = graph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertFalse(defaultNode.vpnCoverageUnknown)
        assertEquals("FlClash", defaultNode.defaultVpnLabel)
        assertEquals(
            TopologyEdge(defaultNode.id, vpnNode.id, TopologyEdgeStyle.SOLID, TopologyEdgeReason.VPN_DEFAULT),
            graph.edgeFrom(defaultNode)
        )

        val splitRouteVpn = vpn.copy(
            isDefault = true,
            vpnOwnerPackage = "com.clash.meta",
            vpnRoutePrefixes = listOf("1.0.0.0/8", "128.0.0.0/1"),
            vpnHasDefaultRoute = false
        )
        val splitGraph = topology(
            channels = listOf(wifi.copy(isDefault = false), splitRouteVpn),
            apps = listOf(app(1)),
            vpnUpstreams = mapOf(splitRouteVpn.id to VpnUpstreamSnapshot(wifi.id, "FlClash"))
        )
        val splitDefault = splitGraph.sources.filterIsInstance<TopologyNode.DefaultApps>().single()
        assertFalse(splitDefault.vpnCoverageUnknown)
        assertEquals(TopologyEdgeReason.VPN_DEFAULT, splitGraph.edgeFrom(splitDefault).reason)
    }

    @Test
    fun secondaryVpnCidrPassthroughCreatesCyanEdgesFromDefaultAppsAndHotspot() {
        val primaryVpn = vpn.copy(
            isDefault = true,
            vpnOwnerPackage = "com.clash.meta",
            vpnRoutePrefixes = listOf("0.0.0.0/0"),
            vpnHasDefaultRoute = true
        )
        val secondaryVpn = channel("tun2").copy(
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = wifi.interfaceName,
            vpnRoutePrefixes = listOf("100.64.0.0/10", "fd7a:115c:a1e0::/48")
        )
        val hotspotDownlink = channel("ap_br_wlan2").copy(isHotspot = true)
        val hotspotStatus = DualWifiStatus(
            isHotspotEnabled = true,
            hotspotIface = hotspotDownlink.interfaceName,
            hotspotUpstreamActive = wifi.interfaceName
        )
        val multiVpn = TopologyMultiVpnConfig(
            enabled = true,
            secondaryPackages = setOf("com.tailscale.ipn"),
            cidrPassthroughPackages = setOf("com.tailscale.ipn"),
            cidrHotspotPackages = setOf("com.tailscale.ipn")
        )
        val graph = buildNetworkTopology(
            channels = listOf(wifi.copy(isDefault = false), primaryVpn, secondaryVpn, hotspotDownlink),
            apps = listOf(app(1)),
            vpnUpstreams = mapOf(
                primaryVpn.id to VpnUpstreamSnapshot(wifi.id, "FlClash"),
                secondaryVpn.id to VpnUpstreamSnapshot(wifi.id, "Tailscale")
            ),
            hotspotStatus = hotspotStatus,
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = multiVpn
        )
        val relays = graph.relays.filterIsInstance<TopologyNode.Vpn>().associateBy { it.channel.id }
        val pNode = relays.getValue(primaryVpn.id)
        val sNode = relays.getValue(secondaryVpn.id)
        assertEquals(TopologyVpnSlot.PRIMARY, pNode.slot)
        assertEquals(TopologyVpnSlot.SECONDARY, sNode.slot)
        assertEquals(TopologyCidrStatus.ACTIVE, sNode.cidrInfo.status)
        assertEquals(2, sNode.cidrInfo.activePrefixCount)
        assertTrue(sNode.cidrInfo.hotspotActive)

        val defaultNode = graph.sources.filterIsInstance<TopologyNode.DefaultApps>().single()
        val hotspotNode = graph.sources.filterIsInstance<TopologyNode.Hotspot>().single()
        assertTrue(
            TopologyEdge(defaultNode.id, sNode.id, TopologyEdgeStyle.CIDR_PASSTHROUGH, TopologyEdgeReason.CIDR_PASSTHROUGH, badgeCount = 2) in graph.edges
        )
        assertTrue(
            TopologyEdge(hotspotNode.id, sNode.id, TopologyEdgeStyle.CIDR_PASSTHROUGH, TopologyEdgeReason.HOTSPOT_CIDR_PASSTHROUGH, badgeCount = 2) in graph.edges
        )
    }

    @Test
    fun secondaryVpnGlobalModePausesCidrPassthroughAndEmitsNoCidrEdge() {
        val secondaryExitNode = channel("tun2").copy(
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = wifi.interfaceName,
            vpnRoutePrefixes = listOf("0.0.0.0/0", "100.64.0.0/10"),
            vpnHasDefaultRoute = true
        )
        val graph = buildNetworkTopology(
            channels = listOf(wifi, secondaryExitNode),
            apps = listOf(app(1)),
            vpnUpstreams = mapOf(secondaryExitNode.id to VpnUpstreamSnapshot(wifi.id, "Tailscale")),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = TopologyMultiVpnConfig(
                enabled = true,
                secondaryPackages = setOf("com.tailscale.ipn"),
                cidrPassthroughPackages = setOf("com.tailscale.ipn")
            )
        )
        val sNode = graph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertEquals(TopologyCidrStatus.GLOBAL_PAUSED, sNode.cidrInfo.status)
        assertFalse(graph.edges.any { it.style == TopologyEdgeStyle.CIDR_PASSTHROUGH })
    }

    @Test
    fun activeFailoverEmitsFailoverEdgeAndMarksPhysicalNode() {
        val graph = buildNetworkTopology(
            channels = listOf(wifi, cellular),
            apps = listOf(app(1, wifi.id)),
            vpnUpstreams = emptyMap(),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            channelBackups = mapOf(wifi.id to cellular.id),
            activeFailovers = mapOf(wifi.id to cellular.id)
        )
        val wifiNode = graph.egresses.filterIsInstance<TopologyNode.Physical>().first { it.channel.id == wifi.id }
        val cellNode = graph.egresses.filterIsInstance<TopologyNode.Physical>().first { it.channel.id == cellular.id }
        val routed = graph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()
        assertEquals(cellular.id, wifiNode.activeFailoverTarget)
        assertEquals(cellular.id, wifiNode.backupTarget)
        assertTrue(TopologyEdge(routed.id, wifiNode.id, TopologyEdgeStyle.DASHED, TopologyEdgeReason.OFFLINE) in graph.edges)
        assertTrue(TopologyEdge(routed.id, cellNode.id, TopologyEdgeStyle.WARNING, TopologyEdgeReason.FAILOVER_ACTIVE) in graph.edges)
    }

    @Test
    fun routedAppsPreviewsSmallAppGroupNames() {
        val small = listOf(app(2, wifi.id), app(1, wifi.id))
        val smallGraph = topology(channels = listOf(wifi), apps = small)
        val smallNode = smallGraph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()
        assertEquals(listOf("App 1", "App 2"), smallNode.previewAppNames)

        val large = (1..4).map { app(it, wifi.id) }
        val largeGraph = topology(channels = listOf(wifi), apps = large)
        val largeNode = largeGraph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()
        assertTrue(largeNode.previewAppNames.isEmpty())
    }

    @Test
    fun verticalCorridorMetricsScaleWithDirectEdgeCount() {
        assertEquals(0, TopologyCanvasMetrics.verticalCorridorWidthDp(0))
        val offsets = (0 until 4).map(TopologyCanvasMetrics::verticalLaneOffsetDp)
        assertEquals(4, offsets.toSet().size)
        assertTrue(offsets.first() > 0)
        assertTrue(offsets.last() < TopologyCanvasMetrics.verticalCorridorWidthDp(4))
    }

    @Test
    fun persistentVpnTargetSurvivesInterfaceRenumberingInTopologyAndScenarioOverrides() {
        val vpnKey = "vpn:com.tailscale.ipn"
        val renumberedVpn = channel("tun1").copy(
            id = vpnKey,
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = wifi.interfaceName
        )
        val app1 = app(1, vpnKey).copy(uid = 10568)
        val scenario = ScenarioUiState(
            scenarioProfiles = listOf(
                ScenarioProfile(
                    id = "work",
                    name = "Work",
                    trigger = ScenarioTrigger.Always,
                    overrides = mapOf(app1.ruleKey to vpnKey)
                )
            )
        )
        val resolved = resolveEffectiveAppTargets(listOf(app1), listOf(wifi), scenario)
        assertEquals(vpnKey, resolved.targetsByRuleKey[app1.ruleKey])

        val graph = topology(
            channels = listOf(wifi, renumberedVpn),
            apps = listOf(app1),
            vpnUpstreams = mapOf(vpnKey to VpnUpstreamSnapshot(wifi.id, "Tailscale"))
        )
        val routed = graph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()
        val vpnNode = graph.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertEquals(vpnKey, routed.target)
        assertEquals(vpnNode.id, graph.edgeFrom(routed).to)
    }

    @Test
    fun verticalMinWidthScalesOnlyForThreeOrMoreNodesPerLayer() {
        assertEquals(0, TopologyCanvasMetrics.verticalMinWidthDp(1))
        assertEquals(0, TopologyCanvasMetrics.verticalMinWidthDp(2))
        val w3 = TopologyCanvasMetrics.verticalMinWidthDp(3)
        val w4 = TopologyCanvasMetrics.verticalMinWidthDp(4)
        val w4Corridor = TopologyCanvasMetrics.verticalMinWidthDp(4, rightDirectCount = 2)
        val w4BothCorridors = TopologyCanvasMetrics.verticalMinWidthDp(4, leftDirectCount = 1, rightDirectCount = 2)
        assertTrue(w3 > 500)
        assertTrue(w4 > w3)
        assertTrue(w4Corridor > w4)
        assertTrue(w4BothCorridors > w4Corridor)
    }

    @Test
    fun scenarioA_secondaryTailscaleWithSingleRoutedAppAndDualSimAvoidsAllCards() {
        val sim2 = cellular.copy(id = "sim_" + "b".repeat(64), interfaceName = "rmnet_data4", isDefault = true)
        val sim1 = cellular.copy(id = "sim_" + "c".repeat(64), interfaceName = "rmnet_data5", isDefault = false)
        val tailscaleKey = "vpn:com.tailscale.ipn"
        val tailscale = channel("tun0").copy(
            id = tailscaleKey,
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = sim2.interfaceName,
            vpnRoutePrefixes = listOf("100.64.0.0/10", "fd7a:115c:a1e0::/48")
        )
        val graph = buildNetworkTopology(
            channels = listOf(sim2, sim1, tailscale),
            apps = listOf(app(1), app(2, tailscaleKey)),
            vpnUpstreams = mapOf(tailscaleKey to VpnUpstreamSnapshot(sim2.id, "Tailscale")),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = TopologyMultiVpnConfig(
                enabled = true,
                secondaryPackages = setOf("com.tailscale.ipn")
            )
        )
        val plan = planVerticalDirectEdges(graph)
        assertEquals(1, plan.leftCount)
        assertEquals(0, plan.rightCount)
        val defaultToSim2 = plan.plans.values.single()
        assertEquals(VerticalCorridorSide.LEFT, defaultToSim2.side)
        assertEquals(VerticalPortSide.LEFT, defaultToSim2.startPort)
        assertEquals(VerticalPortSide.LEFT, defaultToSim2.endPort)
        assertVerticalDirectPathsAvoidAllCards(graph)
    }

    @Test
    fun scenarioB_primaryGlobalClashPlusSecondaryTailscaleAndDirectSimBypass() {
        val primaryClashKey = "vpn:com.follow.clash"
        val secondaryTailscaleKey = "vpn:com.tailscale.ipn"
        val primaryClash = channel("tun0").copy(
            id = primaryClashKey,
            isVpn = true,
            isDefault = true,
            vpnOwnerUid = 10501,
            vpnOwnerPackage = "com.follow.clash",
            underlyingIface = wifi.interfaceName,
            vpnRoutePrefixes = listOf("0.0.0.0/0"),
            vpnHasDefaultRoute = true
        )
        val tailscale = channel("tun1").copy(
            id = secondaryTailscaleKey,
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = cellular.interfaceName,
            vpnRoutePrefixes = listOf("100.64.0.0/10")
        )
        val graph = buildNetworkTopology(
            channels = listOf(wifi.copy(isDefault = false), cellular, primaryClash, tailscale),
            apps = listOf(app(1), app(2, secondaryTailscaleKey), app(3, cellular.id)),
            vpnUpstreams = mapOf(
                primaryClashKey to VpnUpstreamSnapshot(wifi.id, "FlClash"),
                secondaryTailscaleKey to VpnUpstreamSnapshot(cellular.id, "Tailscale")
            ),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = TopologyMultiVpnConfig(
                enabled = true,
                secondaryPackages = setOf("com.tailscale.ipn"),
                cidrPassthroughPackages = setOf("com.tailscale.ipn")
            )
        )
        val plan = planVerticalDirectEdges(graph)
        assertEquals(1, plan.plans.size)
        val bypassEdge = plan.plans.values.single()
        assertEquals(TopologyEdgeReason.APP_RULE, bypassEdge.edge.reason)
        assertEquals(VerticalCorridorSide.RIGHT, bypassEdge.side)
        assertVerticalDirectPathsAvoidAllCards(graph)
    }

    @Test
    fun scenarioC_crossDiagonalAndMiddleToMiddleBusRoutingAvoidsAllCards() {
        val sim2 = cellular.copy(id = "sim_" + "d".repeat(64), interfaceName = "rmnet_data4")
        val eth = channel("eth0")
        val tailscaleKey = "vpn:com.tailscale.ipn"
        val tailscale = channel("tun0").copy(
            id = tailscaleKey,
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = wifi.interfaceName
        )
        val clashKey = "vpn:com.follow.clash"
        val clash = channel("tun1").copy(
            id = clashKey,
            isVpn = true,
            vpnOwnerUid = 10501,
            vpnOwnerPackage = "com.follow.clash",
            underlyingIface = eth.interfaceName
        )
        // 3 sources: DefaultApps(0 -> sim2 middle), RoutedApps(1 -> eth right), RoutedApps(2 -> wifi left)
        val graph = buildNetworkTopology(
            channels = listOf(wifi.copy(isDefault = false), sim2.copy(isDefault = true), eth, tailscale, clash),
            apps = listOf(
                app(1),
                app(2, eth.id),
                app(3, wifi.id)
            ),
            vpnUpstreams = mapOf(
                tailscaleKey to VpnUpstreamSnapshot(wifi.id, "Tailscale"),
                clashKey to VpnUpstreamSnapshot(eth.id, "FlClash")
            ),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null
        )
        // Force DefaultApps -> sim2 (middle egress) by checking default goes to sim2, plus 2 cross-diagonal edges
        val plan = planVerticalDirectEdges(graph)
        assertEquals(3, plan.plans.size)
        assertTrue(plan.topBusCount >= 1)
        assertTrue(plan.bottomBusCount >= 1)
        assertVerticalDirectPathsAvoidAllCards(graph, unevenHeights = true)
    }

    @Test
    fun scenarioD_hotspotDirectAndCidrPassthroughWithKillSwitchNestsCleanly() {
        val hotspotDownlink = channel("ap_br_wlan2").copy(isHotspot = true)
        val tailscaleKey = "vpn:com.tailscale.ipn"
        val tailscale = channel("tun1").copy(
            id = tailscaleKey,
            isVpn = true,
            vpnOwnerUid = 10569,
            vpnOwnerPackage = "com.tailscale.ipn",
            underlyingIface = wifi.interfaceName,
            vpnRoutePrefixes = listOf("100.64.0.0/10")
        )
        val hotspotStatus = DualWifiStatus(
            isHotspotEnabled = true,
            hotspotIface = hotspotDownlink.interfaceName,
            hotspotUpstreamTarget = cellular.id,
            hotspotUpstreamActive = wifi.interfaceName
        )
        val graph = buildNetworkTopology(
            channels = listOf(wifi, cellular, tailscale, hotspotDownlink),
            apps = listOf(app(1), app(2, cellular.id)),
            vpnUpstreams = mapOf(tailscaleKey to VpnUpstreamSnapshot(wifi.id, "Tailscale")),
            hotspotStatus = hotspotStatus,
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = TopologyMultiVpnConfig(
                enabled = true,
                secondaryPackages = setOf("com.tailscale.ipn"),
                cidrPassthroughPackages = setOf("com.tailscale.ipn"),
                cidrHotspotPackages = setOf("com.tailscale.ipn")
            ),
            hotspotKillSwitchActive = true
        )
        val hotspotNode = graph.sources.filterIsInstance<TopologyNode.Hotspot>().single()
        assertTrue(hotspotNode.killSwitchActive)
        val plan = planVerticalDirectEdges(graph)
        assertTrue(plan.plans.size >= 3)
        assertVerticalDirectPathsAvoidAllCards(graph, unevenHeights = true)
    }

    @Test
    fun scenarioE_activeFailoverAndOfflineTargetAndProxyGatewayAvoidsAllCards() {
        val offlineTarget = "eth0"
        val graph = buildNetworkTopology(
            channels = listOf(wifi, cellular, vpn),
            apps = listOf(app(1, wifi.id), app(2, vpn.id), app(3, offlineTarget)),
            vpnUpstreams = mapOf(vpn.id to VpnUpstreamSnapshot(wifi.id, "Example VPN")),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(
                profile = ProxyUpstreamProfile(9090, "Proxy", mapOf(wifi.id to "selected")),
                selector = Selector("selected", setOf("selected")),
                gatewayAppTargets = mapOf("app4" to cellular.id)
            ),
            transparentProxy = null,
            supportedAndroidVpn = null,
            channelBackups = mapOf(wifi.id to cellular.id, offlineTarget to cellular.id),
            activeFailovers = mapOf(wifi.id to cellular.id, offlineTarget to cellular.id)
        )
        assertTrue(graph.edges.any { it.reason == TopologyEdgeReason.FAILOVER_ACTIVE })
        assertTrue(graph.edges.any { it.reason == TopologyEdgeReason.OFFLINE })
        assertVerticalDirectPathsAvoidAllCards(graph, unevenHeights = true)
    }

    @Test
    fun scenarioF_fourConcurrentVpnsAndThreePhysicalEgressesWithBothCorridors() {
        val sim2 = cellular.copy(id = "sim_" + "e".repeat(64), interfaceName = "rmnet_data4")
        val wifi2 = channel("wlan1").copy(ssid = "R3G")
        val vpns = (0 until 4).map { idx ->
            channel("tun$idx").copy(
                id = "vpn:com.vpn.app$idx",
                isVpn = true,
                isDefault = idx == 0,
                vpnOwnerUid = 10500 + idx,
                vpnOwnerPackage = "com.vpn.app$idx",
                underlyingIface = if (idx % 2 == 0) wifi.interfaceName else wifi2.interfaceName,
                vpnRoutePrefixes = if (idx == 0) listOf("0.0.0.0/0") else listOf("100.64.0.0/10")
            )
        }
        val graph = buildNetworkTopology(
            channels = listOf(sim2, wifi2, wifi.copy(isDefault = false)) + vpns,
            apps = listOf(
                app(1),
                app(2, wifi.id),
                app(3, sim2.id),
                app(4, vpns[1].id)
            ),
            vpnUpstreams = vpns.associate {
                it.id to VpnUpstreamSnapshot(if (it.underlyingIface == wifi.interfaceName) wifi.id else wifi2.id, it.vpnOwnerPackage)
            },
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            multiVpnConfig = TopologyMultiVpnConfig(
                enabled = true,
                secondaryPackages = vpns.drop(1).mapNotNull { it.vpnOwnerPackage }.toSet()
            )
        )
        val plan = planVerticalDirectEdges(graph)
        assertEquals(2, plan.plans.size)
        assertEquals(1, plan.leftCount)
        assertEquals(1, plan.rightCount)
        val minW = TopologyCanvasMetrics.verticalMinWidthDp(4, plan.leftCount, plan.rightCount)
        assertTrue(minW > TopologyCanvasMetrics.verticalMinWidthDp(4))
        assertVerticalDirectPathsAvoidAllCards(graph, unevenHeights = true)
    }

    @Test
    fun scenarioG_singleNodePerLayerAndTwoLayerNoRelayGraph() {
        // 1x1x1 with direct edge
        val singlePerLayer = topology(
            channels = listOf(wifi, vpn),
            apps = listOf(app(1)),
            vpnUpstreams = mapOf(vpn.id to VpnUpstreamSnapshot(wifi.id, "Example VPN"))
        )
        val singlePlan = planVerticalDirectEdges(singlePerLayer)
        assertEquals(1, singlePlan.plans.size)
        assertVerticalDirectPathsAvoidAllCards(singlePerLayer)

        // 2-layer graph without relays -> no corridors needed
        val twoLayer = topology(
            channels = listOf(wifi, cellular),
            apps = listOf(app(1), app(2, cellular.id))
        )
        val twoLayerPlan = planVerticalDirectEdges(twoLayer)
        assertTrue(twoLayerPlan.plans.isEmpty())
        assertEquals(0, twoLayerPlan.leftCount)
        assertEquals(0, twoLayerPlan.rightCount)
    }

    private fun assertVerticalDirectPathsAvoidAllCards(
        topology: NetworkTopology,
        unevenHeights: Boolean = false,
        viewportWidthDp: Float = 400f
    ) {
        val density = 3f
        val routing = planVerticalDirectEdges(topology)
        if (routing.plans.isEmpty()) return

        val layers = listOf(topology.sources, topology.relays, topology.egresses).filter { it.isNotEmpty() }
        val maxLayerSize = layers.maxOfOrNull { it.size } ?: 0
        val minWidthDp = TopologyCanvasMetrics.verticalMinWidthDp(maxLayerSize, routing.leftCount, routing.rightCount)
        val graphWidthDp = maxOf(viewportWidthDp, minWidthDp.toFloat())
        val canvasWidthDp = graphWidthDp - TopologyCanvasMetrics.SIDE_PADDING_DP * 2f
        val leftCorridorDp = TopologyCanvasMetrics.verticalCorridorWidthDp(routing.leftCount).toFloat()
        val rightCorridorDp = TopologyCanvasMetrics.verticalCorridorWidthDp(routing.rightCount).toFloat()
        val cardsAreaWidthDp = canvasWidthDp - leftCorridorDp - rightCorridorDp
        val layerGapDp = TopologyCanvasMetrics.VERTICAL_LAYER_GAP_DP.toFloat()
        val cardGapDp = TopologyCanvasMetrics.VERTICAL_CARD_GAP_DP.toFloat()
        val headerPlusGapDp = 28f

        val rects = mutableMapOf<String, TopoRect>()
        val rowBottoms = mutableListOf<Float>()
        var yDp = 0f
        layers.forEachIndexed { layerIdx, nodes ->
            val cardsTopDp = yDp + headerPlusGapDp
            val cardWidthDp = (cardsAreaWidthDp - cardGapDp * (nodes.size - 1)) / nodes.size
            var maxBottomDp = cardsTopDp
            nodes.forEachIndexed { nodeIdx, node ->
                val heightDp = if (unevenHeights) 96f + ((layerIdx * 17 + nodeIdx * 29) % 44) else 108f
                val leftDp = leftCorridorDp + nodeIdx * (cardWidthDp + cardGapDp)
                val rect = TopoRect(
                    left = leftDp * density,
                    top = cardsTopDp * density,
                    right = (leftDp + cardWidthDp) * density,
                    bottom = (cardsTopDp + heightDp) * density
                )
                rects[node.id] = rect
                maxBottomDp = maxOf(maxBottomDp, cardsTopDp + heightDp)
            }
            rowBottoms += maxBottomDp * density
            yDp = maxBottomDp + layerGapDp
        }

        val canvasWidthPx = canvasWidthDp * density
        val leftCorridorPx = leftCorridorDp * density
        val rightCorridorPx = rightCorridorDp * density
        val sourceRowBottom = rowBottoms.first()
        val relayRowBottom = if (rowBottoms.size >= 2) rowBottoms[1] else sourceRowBottom
        val layerGapPx = layerGapDp * density

        val outgoingByPort = mutableMapOf<Pair<String, VerticalPortSide>, List<TopologyEdge>>()
        val incomingByPort = mutableMapOf<Pair<String, VerticalPortSide>, List<TopologyEdge>>()
        topology.edges.groupBy { it.from to (routing.plans[it]?.startPort ?: VerticalPortSide.BOTTOM) }
            .forEach { (k, list) -> outgoingByPort[k] = list }
        topology.edges.groupBy { it.to to (routing.plans[it]?.endPort ?: VerticalPortSide.TOP) }
            .forEach { (k, list) -> incomingByPort[k] = list }

        val eps = 0.5f
        for ((edge, plan) in routing.plans) {
            val from = rects.getValue(edge.from)
            val to = rects.getValue(edge.to)
            val outPeers = outgoingByPort.getValue(edge.from to plan.startPort)
            val inPeers = incomingByPort.getValue(edge.to to plan.endPort)
            val startFrac = 0.2f + 0.6f * (outPeers.indexOf(edge) + 0.5f) / outPeers.size
            val endFrac = 0.2f + 0.6f * (inPeers.indexOf(edge) + 0.5f) / inPeers.size

            val spec = computeVerticalDirectPath(
                plan = plan,
                routing = routing,
                from = from,
                to = to,
                startFraction = startFrac,
                endFraction = endFrac,
                canvasWidth = canvasWidthPx,
                leftCorridorPx = leftCorridorPx,
                rightCorridorPx = rightCorridorPx,
                sourceRowBottom = sourceRowBottom,
                relayRowBottom = relayRowBottom,
                layerGapPx = layerGapPx,
                density = density
            )
            assertTrue("Expected at least 4 waypoints for $edge", spec.waypoints.size >= 4)

            for (i in 0 until spec.waypoints.lastIndex) {
                val p = spec.waypoints[i]
                val q = spec.waypoints[i + 1]
                val isHoriz = kotlin.math.abs(p.y - q.y) < 0.01f
                val isVert = kotlin.math.abs(p.x - q.x) < 0.01f
                assertTrue("Segment must be orthogonal for $edge: $p -> $q", isHoriz || isVert)

                for ((nodeId, rect) in rects) {
                    val isEndpoint = nodeId == edge.from || nodeId == edge.to
                    val minX = minOf(p.x, q.x)
                    val maxX = maxOf(p.x, q.x)
                    val minY = minOf(p.y, q.y)
                    val maxY = maxOf(p.y, q.y)
                    if (isEndpoint) {
                        val hitsInterior = maxX > rect.left + eps && minX < rect.right - eps &&
                            maxY > rect.top + eps && minY < rect.bottom - eps
                        assertFalse("Edge $edge penetrates endpoint $nodeId: $p -> $q vs $rect", hitsInterior)
                    } else {
                        val touchesCard = maxX >= rect.left - eps && minX <= rect.right + eps &&
                            maxY >= rect.top - eps && minY <= rect.bottom + eps
                        assertFalse("Edge $edge occluded by non-endpoint $nodeId: $p -> $q vs $rect", touchesCard)
                    }
                }
            }
        }
    }

    @Test
    fun orderTopologyLayersToMinimizeCrossings_alignsEgressesBelowConnectedRelays() {
        val wlan = NetworkChannel("wlan0", "F5G", "WLAN", "wlan0", ipAddress = null)
        val sim2 = NetworkChannel("rmnet_data3", "SIM 2", "cellular", "rmnet_data3", ipAddress = null)
        val flclash = NetworkChannel("vpn_flclash", "FlClash", "VPN", "tun0", ipAddress = null, isVpn = true, isDefault = true, underlyingIface = "rmnet_data3")
        val tailscale = NetworkChannel("vpn_ts", "Tailscale", "VPN", "tun1", ipAddress = null, isVpn = true, underlyingIface = "wlan0")

        val topo = topology(
            channels = listOf(wlan, sim2, flclash, tailscale),
            apps = listOf(app(1, CHANNEL_DEFAULT), app(2, "vpn_ts")),
            vpnUpstreams = mapOf(
                "vpn_flclash" to VpnUpstreamSnapshot("rmnet_data3", "FlClash"),
                "vpn_ts" to VpnUpstreamSnapshot("wlan0", "Tailscale")
            )
        )
        // Before ordering: physical egresses are [wlan0, rmnet_data3] while relays are [flclash (left -> rmnet_data3), tailscale (right -> wlan0)], creating an X crossing.
        val ordered = orderTopologyLayersToMinimizeCrossings(topo)
        assertEquals(listOf("vpn_flclash", "vpn_ts"), ordered.relays.map { (it as TopologyNode.Vpn).channel.id })
        assertEquals(listOf("rmnet_data3", "wlan0"), ordered.egresses.map { (it as TopologyNode.Physical).channel.id })
    }

    @Test
    fun defaultTopologyOrientationFollowsViewportAspectRatioWithConfigurationFallback() {
        assertEquals(
            TopologyOrientation.HORIZONTAL,
            resolveDefaultTopologyOrientation(369f, 740f, android.content.res.Configuration.ORIENTATION_PORTRAIT)
        )
        assertEquals(
            TopologyOrientation.VERTICAL,
            resolveDefaultTopologyOrientation(740f, 369f, android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        )
        assertEquals(
            TopologyOrientation.HORIZONTAL,
            resolveDefaultTopologyOrientation(720f, 1100f, android.content.res.Configuration.ORIENTATION_PORTRAIT)
        )
        assertEquals(
            TopologyOrientation.VERTICAL,
            resolveDefaultTopologyOrientation(1100f, 720f, android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        )
        assertEquals(
            TopologyOrientation.HORIZONTAL,
            resolveDefaultTopologyOrientation(600f, 600f, android.content.res.Configuration.ORIENTATION_PORTRAIT)
        )
        assertEquals(
            TopologyOrientation.VERTICAL,
            resolveDefaultTopologyOrientation(0f, 0f, android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        )
        assertEquals(
            TopologyOrientation.HORIZONTAL,
            resolveDefaultTopologyOrientation(0f, 0f, android.content.res.Configuration.ORIENTATION_PORTRAIT)
        )
    }

    @Test
    fun blockPolicyRoutesToDedicatedBlockedSinkNode() {
        val graph = topology(
            channels = listOf(wifi),
            apps = listOf(app(1, com.multiroute.model.CHANNEL_BLOCK), app(2, com.multiroute.model.CHANNEL_BLOCK))
        )
        val blockedNode = graph.egresses.filterIsInstance<TopologyNode.Blocked>().single()
        assertEquals(2, blockedNode.appCount)
        assertEquals(setOf(com.multiroute.model.CHANNEL_BLOCK), blockedNode.targets)
        assertTrue(graph.egresses.none { it is TopologyNode.Offline })
        val routed = graph.sources.filterIsInstance<TopologyNode.RoutedApps>().single()
        val edge = graph.edgeFrom(routed)
        assertEquals(blockedNode.id, edge.to)
        assertEquals(TopologyEdgeStyle.BLOCKED, edge.style)
        assertEquals(TopologyEdgeReason.BLOCKED, edge.reason)
    }

    @Test
    fun vpnOnlyAndWifiOnlyPoliciesMapToActiveRelayOrBlockedSink() {
        val vpnChannel = channel("tun0").copy(id = "vpn:com.follow.clash", isVpn = true, isDefault = true)
        val withVpn = topology(
            channels = listOf(wifi, vpnChannel),
            apps = listOf(app(1, com.multiroute.model.CHANNEL_VPN_ONLY))
        )
        val vpnNode = withVpn.relays.filterIsInstance<TopologyNode.Vpn>().single()
        assertEquals(vpnNode.id, withVpn.edgeFrom(withVpn.sources.single()).to)
        assertTrue(withVpn.egresses.none { it is TopologyNode.Blocked })

        val withoutVpn = topology(
            channels = listOf(wifi),
            apps = listOf(app(1, com.multiroute.model.CHANNEL_VPN_ONLY))
        )
        val blockedNoVpn = withoutVpn.egresses.filterIsInstance<TopologyNode.Blocked>().single()
        assertEquals(1, blockedNoVpn.appCount)
        assertEquals(blockedNoVpn.id, withoutVpn.edgeFrom(withoutVpn.sources.single()).to)

        val withoutWifi = topology(
            channels = listOf(cellular),
            apps = listOf(app(2, com.multiroute.model.CHANNEL_WIFI_ONLY))
        )
        val blockedNoWifi = withoutWifi.egresses.filterIsInstance<TopologyNode.Blocked>().single()
        assertEquals(1, blockedNoWifi.appCount)
        assertEquals(blockedNoWifi.id, withoutWifi.edgeFrom(withoutWifi.sources.single()).to)
    }

    @Test
    fun blockedShortcutIncludesIndependentAndOfflineBlocksButNotOtherConfiguredApps() {
        val apps = listOf(
            app(1).copy(internetBlocked = true), app(2, "rmnet_data9"), app(3, wifi.id),
            app(4, CHANNEL_VPN_ONLY), app(5, "wlan9"), app(6)
        ).mapIndexed { index, item -> item.copy(uid = 10001 + index) }
        val channels = listOf(wifi)
        val effective = resolveEffectiveAppTargets(apps, channels, ScenarioUiState())
        val failovers = mapOf("rmnet_data9" to ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE)
        val graph = buildNetworkTopology(
            channels, apps, emptyMap(), DualWifiStatus(), ProxyUpstreamUiState(), null, null,
            effective, activeFailovers = failovers
        )
        val sink = graph.egresses.filterIsInstance<TopologyNode.Blocked>().single()
        assertEquals(setOf(CHANNEL_BLOCK, "rmnet_data9", CHANNEL_VPN_ONLY), sink.targets)
        fun filtered(endpoints: PolicyEndpoints) = apps.filter {
            endpoints.matches(effective.targetsByRuleKey.getValue(it.ruleKey), FILTER_TOPOLOGY_BLOCKED, null)
        }
        val matches = filtered(PolicyEndpoints(channels, failovers))
        assertEquals(listOf(apps[0], apps[1], apps[3]), matches)
        assertEquals(sink.appCount, matches.size)
        assertEquals(listOf(apps[0], apps[3]), filtered(PolicyEndpoints(channels)))
        assertEquals(listOf(apps[0]), filtered(PolicyEndpoints(channels + vpn)))
    }

    @Test
    fun blockedShortcutResolvesInterfaceAliasesAndIgnoresSuccessfulFailovers() {
        for (key in listOf(cellular.id, cellular.interfaceName)) {
            val endpoints = PolicyEndpoints(listOf(cellular, wifi), mapOf(
                key to ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE, "wlan9" to wifi.id
            ))
            assertTrue(endpoints.matches(cellular.id, FILTER_TOPOLOGY_BLOCKED, null))
            assertTrue(endpoints.matches(cellular.interfaceName, FILTER_TOPOLOGY_BLOCKED, null))
            assertFalse(endpoints.matches("wlan9", FILTER_TOPOLOGY_BLOCKED, null))
            assertFalse(endpoints.matches(CHANNEL_WIFI_ONLY, FILTER_TOPOLOGY_BLOCKED, null))
        }
    }

    @Test
    fun offlineChannelWithBlockFailoverRoutesToBlockedSink() {
        val graph = buildNetworkTopology(
            channels = listOf(wifi),
            apps = listOf(app(1, "rmnet_data9")),
            vpnUpstreams = emptyMap(),
            hotspotStatus = DualWifiStatus(),
            proxyState = ProxyUpstreamUiState(),
            transparentProxy = null,
            supportedAndroidVpn = null,
            activeFailovers = mapOf("rmnet_data9" to com.multiroute.util.ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE)
        )
        val blocked = graph.egresses.filterIsInstance<TopologyNode.Blocked>().single()
        assertEquals(1, blocked.appCount)
        assertEquals(setOf("rmnet_data9"), blocked.targets)
        assertEquals(blocked.id, graph.edgeFrom(graph.sources.single()).to)
    }

    @Test
    fun scenarioPolicyEndpointsAgreeAcrossTopologyEditorAndEffectiveFilters() {
        val tunnel = vpn.copy(id = "vpn:com.example.client", isDefault = true)
        val channels = listOf(vpn.copy(id = "tun1", interfaceName = "tun1"), tunnel, wifi, cellular)
        val apps = (1..4).map { app(it, cellular.id).copy(uid = 10000 + it) }
        val targets = listOf(CHANNEL_VPN_ONLY, CHANNEL_WIFI_ONLY, CHANNEL_BLOCK, "wlan9")
        val profile = ScenarioProfile("test", "Test", trigger = ScenarioTrigger.Always,
            overrides = apps.mapIndexed { i, app -> app.ruleKey to targets[i] }.toMap())
        val effective = resolveEffectiveAppTargets(apps, channels, ScenarioUiState(scenarioProfiles = listOf(profile)))
        val groups = topology(channels, apps, effectiveTargets = effective)
            .sources.filterIsInstance<TopologyNode.RoutedApps>().associateBy { it.target }
        val endpoints = PolicyEndpoints(channels)
        for ((index, channel) in listOf(tunnel, wifi).withIndex()) {
            val target = effective.targetsByRuleKey.getValue(apps[index].ruleKey)
            assertEquals(targets[index], target)
            assertEquals(channel, groups.getValue(target).channel)
            assertEquals(channel, resolveScenarioOverrideTarget(target, channels).onlineChannel)
            assertTrue(endpoints.matches(target, channel.id, channel.interfaceName))
            assertTrue(endpoints.matches(target, channel.interfaceName, null))
            assertTrue(endpoints.matches(target, target, null))
            assertFalse(endpoints.matches(target, cellular.id, cellular.interfaceName))
            assertFalse(endpoints.matches(target, CHANNEL_BLOCK, null))
        }
        assertFalse(endpoints.matches(CHANNEL_VPN_ONLY, "tun1", null))
        assertTrue(resolveScenarioOverrideTarget(CHANNEL_BLOCK, channels).isBlocked)
        assertEquals(CHANNEL_BLOCK, effective.targetsByRuleKey[apps[2].ruleKey])
        assertEquals(cellular.id, effective.targetsByRuleKey[apps[3].ruleKey])
    }

    @Test
    fun unavailablePoliciesBlockButOfflineInterfacesStayOffline() {
        val channels = listOf(wifi.copy(isHotspot = true), cellular)
        val endpoints = PolicyEndpoints(channels)
        for (target in listOf(CHANNEL_VPN_ONLY, CHANNEL_WIFI_ONLY, CHANNEL_BLOCK)) {
            assertTrue(resolveScenarioOverrideTarget(target, channels).isBlocked)
            assertTrue(endpoints.matches(target, CHANNEL_BLOCK, null))
            assertFalse(endpoints.matches(target, cellular.id, cellular.interfaceName))
        }
        assertFalse(resolveScenarioOverrideTarget("wlan9", channels).isBlocked)
        assertFalse(endpoints.matches("wlan9", CHANNEL_BLOCK, null))
    }

    @Test
    fun vpnOwnerDoesNotAppearAsRoutedThroughItsOwnTunnel() {
        val owner = app(1, CHANNEL_VPN_ONLY).copy(uid = vpn.vpnOwnerUid)
        val channels = listOf(vpn, wifi)
        val effective = resolveEffectiveAppTargets(listOf(owner), channels, ScenarioUiState())
        assertEquals(CHANNEL_BLOCK, effective.targetsByRuleKey[owner.ruleKey])
        assertTrue(resolveScenarioOverrideTarget(CHANNEL_VPN_ONLY, channels, owner).isBlocked)
    }

    private fun channel(iface: String) = NetworkChannel(iface, iface, "WLAN", iface, ipAddress = null)

    private fun app(index: Int, target: String = CHANNEL_DEFAULT) = AppItem(
        packageName = "app$index", appName = "App $index", icon = null, targetChannelId = target, isSystemApp = false
    )

    private fun topology(
        channels: List<NetworkChannel>,
        apps: List<AppItem> = emptyList(),
        vpnUpstreams: Map<String, VpnUpstreamSnapshot> = emptyMap(),
        hotspot: DualWifiStatus = DualWifiStatus(),
        proxy: ProxyUpstreamUiState = ProxyUpstreamUiState(),
        diagnostics: TransparentProxyDiagnostics? = null,
        supportedAndroidVpn: NetworkChannel? = null,
        effectiveTargets: EffectiveAppTargets? = null,
        hotspotVpnShareIface: String? = null
    ) = buildNetworkTopology(
        channels, apps, vpnUpstreams, hotspot, proxy, diagnostics, supportedAndroidVpn, effectiveTargets, hotspotVpnShareIface
    )

    private fun NetworkTopology.edgeFrom(node: TopologyNode) = edges.single { it.from == node.id }
}
