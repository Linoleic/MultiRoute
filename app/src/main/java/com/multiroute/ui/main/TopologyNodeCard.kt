package com.multiroute.ui.main

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.multiroute.R
import com.multiroute.model.NetworkChannel
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelHealthTier
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.NetworkUtils
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun TopologyNodeCard(
    node: TopologyNode,
    reasons: List<TopologyEdgeReason>,
    palette: TopologyPalette,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    healthFlow: StateFlow<Map<String, ChannelHealthStatus>>,
    testResult: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val offline = node is TopologyNode.Offline
    val blocked = node is TopologyNode.Blocked
    val title = topologyCardTitle(node)
    val iface = when (node) {
        is TopologyNode.Physical -> node.channel.interfaceName
        is TopologyNode.Vpn -> node.channel.interfaceName
        else -> null
    }
    val active = if (iface == null) false else {
        val activeFlow = remember(iface, trafficFlow) {
            trafficFlow.map { it[iface].hasTraffic() }.distinctUntilChanged()
        }
        activeFlow.collectAsStateWithLifecycle(initialValue = trafficFlow.value[iface].hasTraffic()).value
    }
    val healthStatus = if (node is TopologyNode.Physical) {
        val chId = node.channel.id
        val chIface = node.channel.interfaceName
        val hFlow = remember(chId, chIface, healthFlow) {
            healthFlow.map { it[chId] ?: it[chIface] }.distinctUntilChanged()
        }
        hFlow.collectAsStateWithLifecycle(initialValue = healthFlow.value[chId] ?: healthFlow.value[chIface]).value
    } else {
        null
    }
    val warning = TopologyEdgeReason.VPN_RECHECK in reasons ||
        TopologyEdgeReason.POSSIBLE_BYPASS in reasons ||
        (node is TopologyNode.Physical && node.activeFailoverTarget != null) ||
        (node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.GLOBAL_PAUSED)
    val container = when {
        blocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
        offline -> MaterialTheme.colorScheme.surfaceContainerLow
        warning -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.48f)
        node is TopologyNode.Physical && node.channel.isDefault -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.58f)
        node is TopologyNode.Vpn && node.channel.isDefault -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val border = when {
        selected && blocked -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.primary
        blocked -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
        active -> MaterialTheme.colorScheme.secondary
        offline -> MaterialTheme.colorScheme.outlineVariant
        warning -> palette.warning.copy(alpha = 0.78f)
        node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.ACTIVE -> palette.cidr.copy(alpha = 0.72f)
        node is TopologyNode.Physical && node.channel.isDefault -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    val animatedContainer by animateColorAsState(
        targetValue = container,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "topologyCardContainer"
    )
    val animatedBorder by animateColorAsState(
        targetValue = border,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "topologyCardBorder"
    )
    val animatedBorderWidth by animateDpAsState(
        targetValue = if (selected || active) 2.dp else 1.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "topologyCardBorderWidth"
    )

    Surface(
        modifier = modifier
            .alpha(if (offline) 0.68f else 1f)
            .clip(MaterialTheme.shapes.large)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .then(if (offline) Modifier.drawWithContent {
                drawContent()
                drawRoundRect(
                    color = animatedBorder, cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                )
            } else Modifier),
        shape = MaterialTheme.shapes.large,
        color = animatedContainer,
        border = if (offline) null else BorderStroke(animatedBorderWidth, animatedBorder),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(
                    painter = painterResource(nodeIcon(node)),
                    contentDescription = null,
                    tint = when {
                        blocked -> MaterialTheme.colorScheme.error
                        offline -> MaterialTheme.colorScheme.onSurfaceVariant
                        warning -> palette.warning
                        node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.ACTIVE -> palette.cidr
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (node is TopologyNode.Physical || node is TopologyNode.Vpn) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                NodeHeaderTrail(node = node, healthStatus = healthStatus, palette = palette)
            }
            nodeSubtitle(node, title)?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (node is TopologyNode.Physical || node is TopologyNode.Vpn) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (node is TopologyNode.RoutedApps && node.previewAppNames.isNotEmpty()) {
                Text(
                    text = node.previewAppNames.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (node is TopologyNode.Vpn) {
                VpnCidrSummary(node.cidrInfo, palette)
            }
            if (warning && node !is TopologyNode.Physical) {
                val label = if (node is TopologyNode.Vpn) R.string.topology_vpn_recheck else R.string.topology_legend_warning
                if (node !is TopologyNode.Vpn || TopologyEdgeReason.VPN_RECHECK in reasons) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = palette.warning)
                }
            }
            if (node is TopologyNode.Vpn && TopologyEdgeReason.VPN_CONFIGURED in reasons) {
                Text(stringResource(R.string.topology_vpn_pending), style = MaterialTheme.typography.labelSmall)
            }
            if (node is TopologyNode.ProxyApps && node.unmappedCount > 0) {
                Text(stringResource(R.string.topology_proxy_unmapped_count, node.unmappedCount), style = MaterialTheme.typography.labelSmall)
            }
            when (node) {
                is TopologyNode.Physical -> ChannelMetrics(node.channel, trafficFlow, testResult)
                is TopologyNode.Vpn -> ChannelMetrics(node.channel, trafficFlow, testResult)
                else -> Unit
            }
        }
    }
}

@Composable
private fun NodeHeaderTrail(
    node: TopologyNode,
    healthStatus: ChannelHealthStatus?,
    palette: TopologyPalette
) {
    when (node) {
        is TopologyNode.Physical -> {
            if (healthStatus != null) {
                val dotColor = when (healthStatus.tier) {
                    ChannelHealthTier.GOOD -> palette.healthGood
                    ChannelHealthTier.FAIR -> palette.healthFair
                    ChannelHealthTier.POOR -> palette.healthPoor
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                    val rttText = if (healthStatus.lastSucceeded && healthStatus.latestRttMs != null) {
                        stringResource(R.string.topology_health_rtt, healthStatus.latestRttMs)
                    } else {
                        stringResource(R.string.topology_health_unreachable)
                    }
                    Text(
                        text = rttText,
                        style = MaterialTheme.typography.labelSmall,
                        color = dotColor,
                        maxLines = 1
                    )
                }
            }
            if (com.multiroute.util.ChannelFailoverResolver.isBlockOfflineTarget(node.activeFailoverTarget)) {
                TopologyBadge(
                    text = stringResource(R.string.topology_failover_blocked_badge),
                    containerColor = palette.healthPoor.copy(alpha = 0.16f),
                    contentColor = palette.healthPoor
                )
            } else if (node.activeFailoverTarget != null) {
                TopologyBadge(
                    text = stringResource(R.string.topology_failover_active_badge),
                    containerColor = palette.warning.copy(alpha = 0.16f),
                    contentColor = palette.warning
                )
            } else if (node.channel.isDefault) {
                TopologyBadge(
                    text = stringResource(R.string.topology_default_badge),
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary
                )
            }
        }
        is TopologyNode.Vpn -> {
            when (node.slot) {
                TopologyVpnSlot.PRIMARY -> TopologyBadge(
                    text = stringResource(R.string.topology_vpn_slot_primary),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                TopologyVpnSlot.SECONDARY -> TopologyBadge(
                    text = stringResource(R.string.topology_vpn_slot_secondary),
                    containerColor = palette.cidr.copy(alpha = 0.16f),
                    contentColor = palette.cidr
                )
                TopologyVpnSlot.SINGLE -> if (node.channel.isDefault) {
                    TopologyBadge(
                        text = stringResource(R.string.topology_default_badge),
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        is TopologyNode.Hotspot -> {
            if (node.killSwitchActive) {
                TopologyBadge(
                    text = stringResource(R.string.topology_hotspot_kill_switch),
                    containerColor = palette.warning.copy(alpha = 0.16f),
                    contentColor = palette.warning
                )
            } else if (node.vpnShareActive) {
                TopologyBadge(
                    text = stringResource(R.string.topology_hotspot_vpn_share),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun TopologyBadge(text: String, containerColor: Color, contentColor: Color) {
    Surface(shape = RoundedCornerShape(50), color = containerColor) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun VpnCidrSummary(cidrInfo: TopologyCidrInfo, palette: TopologyPalette) {
    when (cidrInfo.status) {
        TopologyCidrStatus.ACTIVE -> {
            val label = if (cidrInfo.hotspotActive) {
                stringResource(R.string.topology_vpn_cidr_active_hotspot, cidrInfo.activePrefixCount)
            } else {
                stringResource(R.string.topology_vpn_cidr_active, cidrInfo.activePrefixCount)
            }
            val detail = buildString {
                append(label)
                if (cidrInfo.previewPrefixes.isNotEmpty()) {
                    append(" · ")
                    append(cidrInfo.previewPrefixes.joinToString(", "))
                }
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.cidr,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (cidrInfo.conflictedCount > 0) {
                Text(
                    text = stringResource(R.string.topology_vpn_cidr_conflict_note, cidrInfo.conflictedCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        TopologyCidrStatus.READY -> {
            Text(
                text = stringResource(R.string.topology_vpn_cidr_ready, cidrInfo.activePrefixCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TopologyCidrStatus.GLOBAL_PAUSED -> {
            Text(
                text = stringResource(R.string.topology_vpn_cidr_global_paused),
                style = MaterialTheme.typography.labelSmall,
                color = palette.warning,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TopologyCidrStatus.NONE -> Unit
    }
}

@Composable
private fun ChannelMetrics(
    channel: NetworkChannel,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    testResult: String?
) {
    val address = channel.ipAddress
    if (address != null) {
        Text(
            text = address,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    ChannelTrafficRateRow(channel.interfaceName, trafficFlow, dense = true)
    if (testResult != null) {
        val context = LocalContext.current
        val failed = NetworkUtils.isFailure(testResult)
        val info = testResult.startsWith(NetworkUtils.INFO_PREFIX)
        val label = NetworkUtils.egressResultLabel(context, testResult)
        val text = if (failed || info) {
            label
        } else {
            stringResource(R.string.topology_test_result, NetworkUtils.compactEgressWithLatencyFirst(label))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun topologyCardTitle(node: TopologyNode): String = when (node) {
    is TopologyNode.Vpn -> {
        compactVpnOwnerName(node.ownerName)
            ?: node.channel.vpnAppLabel?.takeIf(String::isNotBlank)
            ?: topologyNodeTitle(node)
    }
    else -> topologyNodeTitle(node)
}

@Composable
internal fun topologyNodeTitle(node: TopologyNode): String = when (node) {
    is TopologyNode.DefaultApps -> pluralStringResource(R.plurals.topology_default_apps_count, node.appCount, node.appCount)
    is TopologyNode.RoutedApps -> pluralStringResource(R.plurals.topology_routed_apps_count, node.appCount, node.appCount)
    is TopologyNode.Hotspot -> stringResource(R.string.topology_hotspot_downlink)
    is TopologyNode.Vpn -> stringResource(R.string.topology_vpn_iface_title, node.channel.interfaceName)
    is TopologyNode.ProxyGateway -> stringResource(R.string.topology_proxy_gateway)
    is TopologyNode.ProxyApps -> pluralStringResource(R.plurals.topology_proxy_apps_count, node.appCount, node.appCount)
    is TopologyNode.Physical -> topologyChannelTitle(node.channel)
    is TopologyNode.Offline -> NetworkUtils.savedTargetLabel(LocalContext.current, node.target)
    is TopologyNode.Blocked -> stringResource(R.string.topology_blocked_title)
}

@Composable
private fun nodeSubtitle(node: TopologyNode, title: String): String? = when (node) {
    is TopologyNode.DefaultApps -> when {
        node.defaultVpnLabel != null -> stringResource(R.string.topology_default_via_vpn, node.defaultVpnLabel)
        node.vpnCoverageUnknown -> stringResource(R.string.topology_vpn_coverage_unknown)
        else -> null
    }
    is TopologyNode.RoutedApps -> when {
        com.multiroute.model.PolicyTargets.isBlock(node.target) ->
            stringResource(R.string.policy_block_internet)
        com.multiroute.model.PolicyTargets.isWifiOnly(node.target) ->
            node.channel?.let { topologyChannelTitle(it) } ?: stringResource(R.string.policy_wifi_only_blocked_short)
        com.multiroute.model.PolicyTargets.isVpnOnly(node.target) ->
            node.channel?.let { topologyChannelTitle(it) } ?: stringResource(R.string.policy_vpn_only_blocked_short)
        else -> node.channel?.let {
            topologyChannelTitle(it)
        } ?: stringResource(R.string.ui_channel_offline_short, NetworkUtils.savedTargetLabel(LocalContext.current, node.target))
    }
    is TopologyNode.Hotspot -> node.iface ?: stringResource(R.string.topology_hotspot_channel_unavailable)
    is TopologyNode.Vpn -> buildList {
        val hasOwnerTitle = compactVpnOwnerName(node.ownerName) != null ||
            !node.channel.vpnAppLabel.isNullOrBlank()
        if (hasOwnerTitle) add(node.channel.interfaceName)
        node.channel.underlyingIface?.let { add(stringResource(R.string.topology_vpn_reported, it)) }
        if (node.supportsGateway && size < 2) add(stringResource(R.string.topology_vpn_gateway_supported))
    }.joinToString(" · ").ifEmpty { null }
    is TopologyNode.ProxyGateway -> if (node.detected) stringResource(R.string.topology_proxy_detected) else null
    is TopologyNode.ProxyApps -> stringResource(R.string.topology_proxy_draft_pending)
    is TopologyNode.Physical -> node.channel.interfaceName.takeUnless { it == title }
    is TopologyNode.Offline -> stringResource(R.string.topology_offline)
    is TopologyNode.Blocked -> stringResource(R.string.topology_blocked_subtitle, node.appCount)
}

@Composable
internal fun topologyChannelTitle(channel: NetworkChannel): String = when (channel.transportType) {
    "WLAN" -> channel.ssid?.takeIf(String::isNotBlank)
        ?: channel.shortName.takeIf(String::isNotBlank) ?: stringResource(R.string.topology_wifi_title)
    "cellular" -> compactCellularLabel(
        channel.cellularLabel,
        stringResource(R.string.cellular_default_suffix)
    ) ?: channel.shortName
    else -> if (channel.isVpn) {
        channel.vpnAppLabel?.takeIf(String::isNotBlank)?.let {
            stringResource(R.string.transport_vpn_named, it, channel.interfaceName)
        } ?: stringResource(R.string.topology_vpn_iface_title, channel.interfaceName)
    } else {
        channel.shortName
    }
}

private fun nodeIcon(node: TopologyNode): Int = when (node) {
    is TopologyNode.DefaultApps, is TopologyNode.RoutedApps, is TopologyNode.ProxyApps -> R.drawable.ic_symbol_route
    is TopologyNode.Hotspot -> R.drawable.ic_symbol_wifi_tethering
    is TopologyNode.Vpn -> R.drawable.ic_symbol_vpn_key
    is TopologyNode.ProxyGateway -> R.drawable.ic_symbol_dns
    is TopologyNode.Physical -> transportIcon(node.channel)
    is TopologyNode.Offline -> R.drawable.ic_symbol_cloud_off
    is TopologyNode.Blocked -> R.drawable.ic_symbol_block
}

private fun transportIcon(channel: NetworkChannel): Int = when (channel.transportType.lowercase()) {
    "wlan" -> R.drawable.ic_symbol_wifi
    "cellular" -> R.drawable.ic_symbol_signal_cellular_alt
    "ethernet" -> R.drawable.ic_symbol_lan
    else -> R.drawable.ic_symbol_language
}
