package com.multiroute.ui.main

import androidx.annotation.DrawableRes
import com.multiroute.ui.common.SegmentedSwitchItem
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.ui.common.AutoSizeDialogTitle
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets
import com.multiroute.theme.AppMotion
import com.multiroute.theme.RoutingDimensions
import com.multiroute.ui.wifi.hotspotBandLabel
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.AppTrafficSnapshot
import com.multiroute.util.AppTrafficStatsParser
import com.multiroute.util.HotspotHookState
import com.multiroute.util.NetworkUtils
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.wifi.DualWifiStatus

internal data class ChannelPickerEntry(
    val key: String,
    val title: String,
    val subtitle: String,
    val note: String? = null,
    @param:DrawableRes val icon: Int? = null,
    val selected: Boolean? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

internal fun PhysicalVpnBypassWarning.stringResId(): Int = when (this) {
    PhysicalVpnBypassWarning.MODULE_INACTIVE -> R.string.vpn_physical_manual_bypass_hint
    PhysicalVpnBypassWarning.VPN_LOCKDOWN -> R.string.vpn_lockdown_physical_hint
    PhysicalVpnBypassWarning.VPN_HTTP_PROXY -> R.string.vpn_http_proxy_physical_hint
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChannelSelectBottomSheet(
    app: AppItem,
    channels: List<NetworkChannel>,
    isForbidden: (NetworkChannel) -> Boolean,
    mayBypassTransparentProxy: (NetworkChannel) -> Boolean = { false },
    physicalVpnBypassWarning: (NetworkChannel) -> PhysicalVpnBypassWarning? = { null },
    gatewayChannels: List<NetworkChannel> = emptyList(),
    gatewayMappings: Map<String, String> = emptyMap(),
    gatewayTarget: String? = null,
    gatewayBusy: Boolean = false,
    gatewayEnabled: Boolean = true,
    gatewayNotice: ProxyGatewayAvailabilityNotice? = null,
    availableOutbounds: Set<String> = emptySet(),
    compatibleVpn: NetworkChannel? = null,
    trafficSnapshot: AppTrafficSnapshot? = null,
    onRefreshTraffic: (() -> Unit)? = null,
    onResetTraffic: (() -> Unit)? = null,
    ipv6Disabled: Boolean = false,
    ipv6ControlEnabled: Boolean = true,
    onToggleIpv6Disabled: (() -> Unit)? = null,
    onSelectGateway: (String?, String?, (Boolean) -> Unit) -> Unit = { _, _, _ -> },
    onPreviewGateway: () -> Unit,
    onSelectChannel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var pendingGatewayKey by rememberSaveable { mutableStateOf<String?>(null) }
    var outboundTag by rememberSaveable { mutableStateOf("") }
    var proxyExpansionOverride by rememberSaveable(app.ruleKey) { mutableStateOf<Boolean?>(null) }
    val proxyRulesExpanded = proxyExpansionOverride ?: (gatewayTarget != null || gatewayMappings.isNotEmpty() || compatibleVpn != null)
    val offline = app.targetChannelId != CHANNEL_DEFAULT &&
        !PolicyTargets.isPolicyTarget(app.targetChannelId) &&
        channels.none { it.matchesTarget(app) }
    val isVpnOwner = app.uid > 0 && channels.any { it.isVpn && it.vpnOwnerUid == app.uid }
    val vpnBypassWarnings = buildList {
        if (!isVpnOwner) {
            channels.forEach { channel ->
                if (!isForbidden(channel)) {
                    physicalVpnBypassWarning(channel)?.stringResId()?.let { resId ->
                        if (resId !in this) add(resId)
                    }
                }
            }
        }
    }
    val entries = buildList {
        add(
            ChannelPickerEntry(
                key = "default",
                title = stringResource(R.string.ui_default_follow_system),
                subtitle = stringResource(R.string.ui_default_follow_system_desc),
                icon = R.drawable.ic_symbol_language,
                selected = app.targetChannelId == CHANNEL_DEFAULT,
                onClick = { onSelectChannel(CHANNEL_DEFAULT) }
            )
        )
        channels.forEach { channel ->
            val forbidden = isForbidden(channel)
            add(
                ChannelPickerEntry(
                    key = "channel:${channel.id}",
                    title = NetworkUtils.channelLabel(context, channel),
                    subtitle = when {
                        forbidden && channel.vpnOwnerUid == app.uid -> stringResource(R.string.channel_vpn_self_forbidden)
                        forbidden -> stringResource(R.string.ui_vpn_loop_blocked)
                        else -> channelOptionSubtitle(channel)
                    },
                    note = if (!forbidden && mayBypassTransparentProxy(channel)) {
                        stringResource(R.string.transparent_proxy_channel_bypass)
                    } else null,
                    icon = getTransportIcon(channel.transportType),
                    selected = channel.matchesTarget(app),
                    enabled = !forbidden,
                    onClick = { onSelectChannel(channel.id) }
                )
            )
        }
        if (offline) {
            add(
                ChannelPickerEntry(
                    key = "offline",
                    title = stringResource(
                        R.string.ui_channel_offline,
                        NetworkUtils.savedTargetLabel(context, app.targetChannelId)
                    ),
                    subtitle = stringResource(R.string.ui_iface_offline_note),
                    icon = R.drawable.ic_symbol_cloud_off,
                    selected = true,
                    enabled = false,
                    onClick = {}
                )
            )
        }
    }
    val gatewayEntries = buildList {
        gatewayChannels.forEach { channel ->
            val key = checkNotNull(channel.proxyUpstreamKey())
            add(ChannelPickerEntry(
                key = "gateway:$key",
                title = NetworkUtils.channelLabel(context, channel),
                subtitle = gatewayMappings[key] ?: stringResource(R.string.proxy_gateway_app_unmapped),
                icon = R.drawable.ic_symbol_dns,
                selected = gatewayTarget == key,
                enabled = !gatewayBusy && gatewayEnabled,
                onClick = {
                    val tag = gatewayMappings[key]
                    if (tag.isNullOrBlank()) {
                        pendingGatewayKey = key
                        outboundTag = ""
                    } else onSelectGateway(key, null) {}
                }
            ))
        }
        if (gatewayTarget != null) {
            add(ChannelPickerEntry(
                key = "gateway:remove",
                title = stringResource(R.string.proxy_gateway_app_remove),
                subtitle = stringResource(R.string.proxy_gateway_app_remove_desc),
                icon = R.drawable.ic_symbol_cloud_off,
                enabled = !gatewayBusy,
                onClick = { onSelectGateway(null, null) {} }
            ))
        }
    }

    val blockedByPolicy = app.internetBlocked

    ChannelPickerSheet(singleChoice = true, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(app.appName, app.packageName, app, onClose = onDismiss)
            if (trafficSnapshot != null) {
                AppTrafficVerificationCard(
                    snapshot = trafficSnapshot,
                    channels = channels,
                    onRefresh = onRefreshTraffic,
                    onReset = onResetTraffic,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (app.uid > 0 && channels.any { it.isVpn && it.vpnOwnerUid == app.uid }) {
                Text(
                    text = stringResource(R.string.ui_vpn_client_picker_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(R.string.ui_assign_channel),
                modifier = Modifier.padding(
                    top = RoutingDimensions.rowVerticalPadding,
                    bottom = RoutingDimensions.textGap
                ).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
            ChannelOption(entry = entry, index = index, count = entries.size)
        }
        if (vpnBypassWarnings.isNotEmpty()) {
            item(key = "channel-bypass-notice") {
                CompactBypassNotice(
                    messages = vpnBypassWarnings.map { stringResource(it) },
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
        item(key = "quick-policies-header") {
            Text(
                text = stringResource(R.string.policy_section_title),
                modifier = Modifier.padding(
                    top = RoutingDimensions.rowVerticalPadding + 4.dp,
                    bottom = RoutingDimensions.textGap
                ).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        item(key = "quick-policies-row") {
            QuickPolicyRow(
                wifiOnlySelected = PolicyTargets.isWifiOnly(app.targetChannelId),
                vpnOnlySelected = PolicyTargets.isVpnOnly(app.targetChannelId),
                blockSelected = blockedByPolicy,
                vpnOnlyEnabled = !isVpnOwner,
                onWifiOnlyClick = {
                    onSelectChannel(PolicyTargets.toggleSelection(app.targetChannelId, CHANNEL_WIFI_ONLY))
                },
                onVpnOnlyClick = {
                    onSelectChannel(PolicyTargets.toggleSelection(app.targetChannelId, CHANNEL_VPN_ONLY))
                },
                onBlockClick = {
                    onSelectChannel(CHANNEL_BLOCK)
                }
            )
        }
        if (!ipv6ControlEnabled) {
            item(key = "block-ipv6-warning") {
                Text(
                    text = stringResource(R.string.block_ipv6_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        if (blockedByPolicy) {
            item(key = "persistent-block-info") {
                Text(
                    text = stringResource(R.string.persistent_block_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (onToggleIpv6Disabled != null) {
            item(key = "ipv6-control-section") {
                SegmentedSwitchItem(
                    title = stringResource(R.string.ipv6_disable_title),
                    summary = stringResource(
                        when {
                            !ipv6ControlEnabled -> R.string.ipv6_disable_unsupported
                            blockedByPolicy -> R.string.ipv6_disable_covered_by_block
                            else -> R.string.ipv6_disable_desc
                        }
                    ),
                    checked = ipv6Disabled,
                    enabled = ipv6ControlEnabled && !blockedByPolicy,
                    onCheckedChange = { onToggleIpv6Disabled() },
                    icon = R.drawable.ic_symbol_link_off,
                    index = 0,
                    count = 1,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        }
        if (gatewayEnabled || gatewayTarget != null) {
            item(key = "gateway-section") {
                val summary = when {
                    gatewayTarget != null -> {
                        val current = channels.firstOrNull { it.proxyUpstreamKey() == gatewayTarget }
                        val label = current?.let { NetworkUtils.channelLabel(context, it) }
                            ?: NetworkUtils.savedTargetLabel(context, gatewayTarget)
                        stringResource(R.string.proxy_gateway_app_saved, label)
                    }
                    else -> stringResource(when (gatewayNotice) {
                        ProxyGatewayAvailabilityNotice.UNSUPPORTED_ANDROID_VPN ->
                            R.string.proxy_gateway_app_collapsed_unsupported_vpn
                        ProxyGatewayAvailabilityNotice.NO_PROXY_DETECTED ->
                            R.string.proxy_gateway_app_collapsed_no_proxy
                        null -> R.string.proxy_gateway_app_collapsed_hint
                    })
                }
                ExpandableProxySectionHeader(
                    title = stringResource(R.string.proxy_gateway_app_title),
                    expanded = proxyRulesExpanded,
                    collapsedSummary = summary,
                    onToggle = { proxyExpansionOverride = !proxyRulesExpanded },
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .semantics { heading() }
                )
                AnimatedVisibility(
                    visible = proxyRulesExpanded,
                    enter = AppMotion.expand(),
                    exit = AppMotion.collapse()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (gatewayNotice != null) {
                            ProxyGatewayNoticeBanner(notice = gatewayNotice)
                        }
                        Text(
                            text = stringResource(when {
                                app.targetChannelId == CHANNEL_DEFAULT -> R.string.proxy_gateway_app_hint
                                compatibleVpn?.matchesTarget(app) == true -> R.string.proxy_gateway_app_vpn_hint
                                else -> R.string.proxy_gateway_app_physical_draft_hint
                            }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (gatewayTarget != null) {
                            val current = channels.firstOrNull { it.proxyUpstreamKey() == gatewayTarget }
                            val label = current?.let { NetworkUtils.channelLabel(context, it) }
                                ?: NetworkUtils.savedTargetLabel(context, gatewayTarget)
                            Text(
                                text = stringResource(R.string.proxy_gateway_app_saved, label),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val issue = when {
                                current == null -> R.string.proxy_gateway_skip_offline
                                gatewayMappings[gatewayTarget].isNullOrBlank() -> R.string.proxy_gateway_skip_mapping
                                else -> null
                            }
                            if (issue != null) {
                                Text(
                                    text = stringResource(issue),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = onPreviewGateway, enabled = !gatewayBusy) {
                                Text(stringResource(R.string.proxy_gateway_open_tool))
                            }
                        }
                        if (gatewayEnabled && gatewayChannels.isEmpty()) {
                            Text(
                                text = stringResource(R.string.proxy_gateway_app_no_channels),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (gatewayEntries.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                                gatewayEntries.forEachIndexed { index, entry ->
                                    ChannelOption(entry = entry, index = index, count = gatewayEntries.size)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingChannel = gatewayChannels.firstOrNull { it.proxyUpstreamKey() == pendingGatewayKey }
    if (pendingGatewayKey != null) {
        AlertDialog(
            onDismissRequest = { if (!gatewayBusy) pendingGatewayKey = null },
            title = { AutoSizeDialogTitle(stringResource(R.string.proxy_gateway_app_outbound_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.proxy_gateway_app_outbound_hint),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    pendingChannel?.let { Text(NetworkUtils.channelLabel(context, it), style = MaterialTheme.typography.labelMedium) }
                    OutboundTagInputField(
                        value = outboundTag,
                        onValueChange = { outboundTag = it },
                        label = stringResource(R.string.proxy_gateway_outbound_tag),
                        placeholder = null,
                        enabled = !gatewayBusy && pendingChannel != null,
                        availableOutbounds = availableOutbounds,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !gatewayBusy && pendingChannel != null && outboundTag.isNotBlank(),
                    onClick = {
                        onSelectGateway(pendingGatewayKey, outboundTag) { saved ->
                            if (saved) pendingGatewayKey = null
                        }
                    }
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(enabled = !gatewayBusy, onClick = { pendingGatewayKey = null }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VpnUpstreamPicker(
    upstream: VpnUpstream,
    channels: List<NetworkChannel>,
    onSelectChannel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val entries = buildList {
        add(ChannelPickerEntry(
            key = CHANNEL_DEFAULT,
            title = stringResource(R.string.vm_system_default),
            subtitle = stringResource(R.string.ui_vpn_upstream_follow_system),
            icon = R.drawable.ic_symbol_language,
            selected = upstream.baseTarget == CHANNEL_DEFAULT,
            onClick = { onSelectChannel(CHANNEL_DEFAULT) }
        ))
        channels.forEach { channel ->
            add(ChannelPickerEntry(
                key = "channel:${channel.id}",
                title = NetworkUtils.channelLabel(context, channel),
                subtitle = channelOptionSubtitle(channel),
                icon = getTransportIcon(channel.transportType),
                selected = channel.id == upstream.baseTarget || channel.interfaceName == upstream.baseTarget,
                onClick = { onSelectChannel(channel.id) }
            ))
        }
        val offline = upstream.baseTarget != CHANNEL_DEFAULT &&
            channels.none { it.id == upstream.baseTarget || it.interfaceName == upstream.baseTarget }
        if (offline) {
            add(ChannelPickerEntry(
                key = "offline",
                title = stringResource(
                    R.string.ui_channel_offline,
                    NetworkUtils.savedTargetLabel(context, upstream.baseTarget)
                ),
                subtitle = stringResource(R.string.ui_iface_offline_note),
                icon = R.drawable.ic_symbol_cloud_off,
                selected = true,
                enabled = false,
                onClick = {}
            ))
        }
    }

    ChannelPickerSheet(singleChoice = true, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(
                title = stringResource(R.string.ui_vpn_upstream_picker),
                subtitle = upstream.ownerName ?: stringResource(R.string.ui_vpn_client)
            )
            if (upstream.scenarioName != null) {
                Text(
                    text = stringResource(R.string.ui_vpn_upstream_edit_base),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
            ChannelOption(entry = entry, index = index, count = entries.size)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun HotspotUpstreamPicker(
    status: DualWifiStatus,
    channels: List<NetworkChannel>,
    supportsCellularData: Boolean = true,
    vpnShareActiveIface: String? = null,
    vpnKillSwitchActive: Boolean = false,
    vpnShareTarget: String = "",
    physicalFallbackMode: Boolean = false,
    onSelectTarget: (String) -> Unit,
    onSelectVpnTarget: ((String) -> Unit)? = null,
    onOpenHotspotSettings: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val includeVpn = !physicalFallbackMode && onSelectVpnTarget != null
    val vpnSelected = includeVpn && vpnShareTarget.isNotBlank()
    val options = buildHotspotUpstreamOptions(
        channels = channels,
        currentTarget = if (vpnSelected) "default" else status.hotspotUpstreamTarget,
        supportsCellularData = supportsCellularData,
        primaryConnected = !status.primarySsid.isNullOrBlank(),
        secondaryConnected = status.secondaryConnected,
        primaryIface = status.primaryIface,
        secondaryIface = status.secondaryIface
    )
    val hasSpecificCellular = options.count { it.channel?.transportType.equals("cellular", ignoreCase = true) } > 1
    val entries = options.map { option ->
        val selected = !vpnSelected &&
            isHotspotTargetSelected(option.target, status.hotspotUpstreamTarget, hasSpecificCellular)
        when {
            option.isDefault -> ChannelPickerEntry(
                key = "hotspot:default",
                title = stringResource(R.string.dual_wifi_hotspot_upstream_default),
                subtitle = stringResource(R.string.ui_hotspot_upstream_follow_system),
                icon = R.drawable.ic_symbol_language,
                selected = selected,
                onClick = { onSelectTarget("default") }
            )
            option.isStandbyCellular -> ChannelPickerEntry(
                key = "hotspot:cellular",
                title = stringResource(R.string.ui_hotspot_upstream_standby_cellular),
                subtitle = stringResource(R.string.ui_hotspot_upstream_cellular_desc),
                icon = getTransportIcon("cellular"),
                selected = selected,
                onClick = { onSelectTarget("cellular") }
            )
            option.channel != null -> ChannelPickerEntry(
                key = "hotspot:${option.channel.interfaceName}",
                title = NetworkUtils.channelLabel(context, option.channel),
                subtitle = channelOptionSubtitle(option.channel),
                icon = getTransportIcon(option.channel.transportType),
                selected = selected,
                onClick = { onSelectTarget(option.target) }
            )
            option.isOfflineSaved -> {
                val rawLabel = hotspotUpstreamLabel(option.target, channels)
                val offlineTitle = if (com.multiroute.util.HotspotUpstreamPolicy.subscriptionIdOf(option.target) != null) {
                    rawLabel
                } else {
                    stringResource(R.string.ui_channel_offline, rawLabel)
                }
                ChannelPickerEntry(
                    key = "hotspot:offline:${option.target}",
                    title = offlineTitle,
                    subtitle = stringResource(R.string.ui_hotspot_upstream_offline_desc),
                    icon = R.drawable.ic_symbol_cloud_off,
                    selected = selected,
                    enabled = false,
                    onClick = {}
                )
            }
            else -> ChannelPickerEntry(
                key = "hotspot:${option.target}",
                title = hotspotUpstreamLabel(option.target, channels),
                subtitle = option.target,
                icon = getTransportIcon("WLAN"),
                selected = selected,
                onClick = { onSelectTarget(option.target) }
            )
        }
    }

    val vpnOptions = if (includeVpn) buildHotspotVpnOptions(channels, vpnShareTarget) else emptyList()
    val vpnEntries = vpnOptions.map { option ->
        val channel = option.channel
        if (channel != null) {
            val selected = vpnShareTarget.equals(option.target, ignoreCase = true) ||
                vpnShareTarget.equals(option.iface, ignoreCase = true) ||
                vpnShareTarget.equals(channel.id, ignoreCase = true)
            ChannelPickerEntry(
                key = "hotspot:vpn:${option.target}",
                title = NetworkUtils.channelLabel(context, channel),
                subtitle = channelOptionSubtitle(channel),
                note = stringResource(R.string.hotspot_vpn_picker_note),
                icon = getTransportIcon("vpn"),
                selected = selected,
                onClick = { onSelectVpnTarget?.invoke(option.target) }
            )
        } else {
            ChannelPickerEntry(
                key = "hotspot:vpn:offline:${option.target}",
                title = stringResource(
                    R.string.ui_channel_offline,
                    NetworkUtils.savedTargetLabel(context, option.target)
                ),
                subtitle = stringResource(R.string.ui_hotspot_upstream_offline_desc),
                icon = R.drawable.ic_symbol_cloud_off,
                selected = true,
                enabled = false,
                onClick = {}
            )
        }
    }

    val activeVpnLabel = vpnShareActiveIface?.let { hotspotVpnShareLabel(it, channels) }
    val targetVpnLabel = vpnShareTarget.takeIf { it.isNotBlank() }?.let { hotspotVpnShareLabel(it, channels) }
    val vpnOnline = isHotspotVpnChannelOnline(vpnShareTarget, channels)
    val physicalFallbackLabel = hotspotUpstreamLabel(status.hotspotUpstreamTarget, channels)
    val headerTitle = stringResource(
        if (physicalFallbackMode) R.string.ui_hotspot_fallback_picker else R.string.ui_hotspot_upstream_picker
    )
    val headerSubtitle = if (physicalFallbackMode) {
        stringResource(R.string.ui_hotspot_fallback_picker_desc)
    } else {
        when {
            status.isHotspotEnabled && activeVpnLabel != null -> stringResource(
                R.string.dual_wifi_hotspot_upstream_active,
                activeVpnLabel
            )
            status.isHotspotEnabled && vpnKillSwitchActive && targetVpnLabel != null -> stringResource(
                R.string.hotspot_vpn_share_killswitch_active,
                targetVpnLabel
            )
            status.isHotspotEnabled && targetVpnLabel != null -> stringResource(
                R.string.hotspot_vpn_share_fallback_to_desc,
                targetVpnLabel,
                physicalFallbackLabel
            )
            !status.isHotspotEnabled && targetVpnLabel != null && vpnOnline -> stringResource(
                R.string.hotspot_vpn_share_pending_desc,
                targetVpnLabel
            )
            !status.isHotspotEnabled && targetVpnLabel != null -> stringResource(
                R.string.hotspot_vpn_share_pending_offline_desc,
                targetVpnLabel
            )
            !status.isHotspotEnabled -> stringResource(R.string.settings_hotspot_card_desc_inactive)
            status.hotspotUpstreamActive != "none" -> stringResource(
                R.string.dual_wifi_hotspot_upstream_active,
                hotspotUpstreamLabel(status.hotspotUpstreamActive, channels)
            )
            else -> stringResource(R.string.settings_hotspot_card_desc)
        }
    }

    ChannelPickerSheet(singleChoice = true, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(
                title = headerTitle,
                subtitle = headerSubtitle
            )
            if (status.isHotspotEnabled) {
                val band = hotspotBandLabel(status.hotspotFreq, status.hotspotBand, status.hotspotBandRes)
                if (band != null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = band,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            if (status.isHotspotEnabled && status.hotspotHookState != HotspotHookState.LOADED) {
                Text(
                    text = stringResource(when (status.hotspotHookState) {
                        HotspotHookState.VERSION_MISMATCH -> R.string.dual_wifi_hotspot_upstream_hook_old
                        HotspotHookState.NOT_LOADED -> R.string.dual_wifi_hotspot_upstream_hook_warning
                        else -> R.string.dual_wifi_hotspot_upstream_hook_unknown
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        if (vpnEntries.isNotEmpty()) {
            item(key = "section-physical") {
                Text(
                    text = stringResource(R.string.ui_hotspot_upstream_section_physical),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
        itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
            ChannelOption(entry = entry, index = index, count = entries.size)
        }
        if (vpnEntries.isNotEmpty()) {
            item(key = "section-vpn") {
                Text(
                    text = stringResource(R.string.ui_hotspot_upstream_section_vpn),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
            }
            itemsIndexed(vpnEntries, key = { _, entry -> entry.key }) { index, entry ->
                ChannelOption(entry = entry, index = index, count = vpnEntries.size)
            }
        }
        if (onOpenHotspotSettings != null) {
            item(key = "hotspot-settings") {
                OutlinedButton(
                    onClick = onOpenHotspotSettings,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Text(stringResource(R.string.dual_wifi_hotspot_btn))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProxyUpstreamPicker(
    state: ProxyUpstreamUiState,
    channels: List<NetworkChannel>,
    onSelectChannel: (String) -> Unit,
    onConfigure: () -> Unit,
    onDismiss: () -> Unit
) {
    val profile = state.profile ?: return
    val context = LocalContext.current
    val online = channels.mapNotNull { channel -> channel.proxyUpstreamKey()?.let { it to channel } }.toMap()
    val selected = state.selector?.current
    val entries = profile.mappings.map { (key, member) ->
        val channel = online[key]
        val title = channel?.let { NetworkUtils.channelLabel(context, it) } ?: NetworkUtils.savedTargetLabel(context, key)
        ChannelPickerEntry(
            key = key,
            title = title,
            subtitle = member,
            note = when {
                channel == null -> stringResource(R.string.proxy_upstream_inactive_channel)
                state.selector != null && member !in state.selector.members -> stringResource(R.string.proxy_upstream_missing_member)
                else -> null
            },
            icon = channel?.let { getTransportIcon(it.transportType) } ?: R.drawable.ic_symbol_language,
            selected = member == selected,
            enabled = !state.busy && channel != null && member in state.selector?.members.orEmpty(),
            onClick = { onSelectChannel(key) }
        )
    }

    ChannelPickerSheet(singleChoice = true, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(
                title = stringResource(R.string.proxy_upstream_apply),
                subtitle = if (selected == null) profile.group else stringResource(R.string.proxy_upstream_selected, selected)
            )
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ProxyUpstreamMessage(state.failure)
        }
        itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
            ChannelOption(entry = entry, index = index, count = entries.size)
        }
        item(key = "configure") {
            TextButton(onClick = onConfigure, enabled = !state.busy) {
                Text(stringResource(R.string.proxy_upstream_configure))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BatchChannelSelectBottomSheet(
    selectedCount: Int,
    internetBlockState: BatchInternetBlockState,
    channels: List<NetworkChannel>,
    blockedVpnCounts: Map<String, Int>,
    mayBypassTransparentProxy: (NetworkChannel) -> Boolean = { false },
    physicalVpnBypassWarning: (NetworkChannel) -> PhysicalVpnBypassWarning? = { null },
    onSelectChannel: (String) -> Unit,
    onUnblockInternet: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val entries = buildList {
        add(
            ChannelPickerEntry(
                key = "default",
                title = stringResource(R.string.ui_default_no_routing),
                subtitle = stringResource(R.string.ui_clear_assigned_desc, selectedCount),
                icon = R.drawable.ic_symbol_language,
                onClick = { onSelectChannel(CHANNEL_DEFAULT) }
            )
        )
        channels.forEach { channel ->
            val blocked = blockedVpnCounts[channel.id] ?: 0
            val available = selectedCount > blocked
            add(
                ChannelPickerEntry(
                    key = "channel:${channel.id}",
                    title = NetworkUtils.channelLabel(context, channel),
                    subtitle = channelOptionSubtitle(channel),
                    note = listOfNotNull(
                        when {
                            !available -> stringResource(R.string.routing_batch_vpn_unavailable)
                            blocked > 0 -> stringResource(R.string.routing_batch_vpn_skipped, blocked)
                            else -> null
                        },
                        if (available && mayBypassTransparentProxy(channel)) {
                            stringResource(R.string.transparent_proxy_channel_bypass)
                        } else null
                    ).joinToString("\n").ifEmpty { null },
                    icon = getTransportIcon(channel.transportType),
                    enabled = available,
                    onClick = { onSelectChannel(channel.id) }
                )
            )
        }
    }

    val batchVpnBypassWarnings = buildList {
        channels.forEach { channel ->
            val blocked = blockedVpnCounts[channel.id] ?: 0
            if (selectedCount > blocked) {
                physicalVpnBypassWarning(channel)?.stringResId()?.let { resId ->
                    if (resId !in this) add(resId)
                }
            }
        }
    }

    ChannelPickerSheet(singleChoice = false, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(
                title = stringResource(R.string.ui_choose_target_channel),
                subtitle = stringResource(R.string.ui_batch_assign_desc, selectedCount)
            )
        }
        itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
            ChannelOption(entry = entry, index = index, count = entries.size)
        }
        if (batchVpnBypassWarnings.isNotEmpty()) {
            item(key = "batch-channel-bypass-notice") {
                CompactBypassNotice(
                    messages = batchVpnBypassWarnings.map { stringResource(it) },
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
        item(key = "batch-quick-policies-header") {
            Text(
                text = stringResource(R.string.policy_section_title),
                modifier = Modifier.padding(
                    top = RoutingDimensions.rowVerticalPadding + 4.dp,
                    bottom = RoutingDimensions.textGap
                ).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        item(key = "batch-quick-policies-row") {
            QuickPolicyRow(
                wifiOnlySelected = null,
                vpnOnlySelected = null,
                blockSelected = internetBlockState.hasBlockedApps && !internetBlockState.hasUnblockedApps,
                onWifiOnlyClick = { onSelectChannel(CHANNEL_WIFI_ONLY) },
                onVpnOnlyClick = { onSelectChannel(CHANNEL_VPN_ONLY) },
                onBlockClick = {
                    if (internetBlockState.canBlock) onSelectChannel(CHANNEL_BLOCK)
                    else if (internetBlockState.canUnblock) onUnblockInternet()
                }
            )
        }
        if (internetBlockState.canBlock && internetBlockState.canUnblock) {
            item(key = "batch-unblock-action") {
                QuickPolicyTile(
                    title = stringResource(R.string.unblock_internet),
                    subtitle = stringResource(R.string.restore_route),
                    icon = R.drawable.ic_symbol_block,
                    selected = false,
                    tone = QuickPolicyTone.PRIMARY,
                    onClick = onUnblockInternet,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
internal fun CompactBypassNotice(
    messages: List<String>,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_symbol_info),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 1.dp).size(16.dp)
            )
            Text(
                text = messages.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private enum class QuickPolicyTone { PRIMARY, TERTIARY, DESTRUCTIVE }

@Composable
internal fun QuickPolicyRow(
    wifiOnlySelected: Boolean?,
    vpnOnlySelected: Boolean? = null,
    blockSelected: Boolean?,
    onWifiOnlyClick: () -> Unit,
    onVpnOnlyClick: () -> Unit = {},
    onBlockClick: () -> Unit,
    vpnOnlyEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        QuickPolicyTile(
            title = stringResource(R.string.policy_wifi_only),
            subtitle = stringResource(R.string.policy_wifi_only_short_desc),
            icon = R.drawable.ic_symbol_wifi,
            selected = wifiOnlySelected,
            tone = QuickPolicyTone.PRIMARY,
            onClick = onWifiOnlyClick,
            modifier = Modifier.weight(1f).fillMaxHeight()
        )
        QuickPolicyTile(
            title = stringResource(R.string.policy_vpn_only),
            subtitle = stringResource(
                if (vpnOnlyEnabled) R.string.policy_vpn_only_short_desc
                else R.string.policy_vpn_only_self_disabled
            ),
            icon = R.drawable.ic_symbol_vpn_key,
            selected = vpnOnlySelected,
            tone = QuickPolicyTone.TERTIARY,
            enabled = vpnOnlyEnabled,
            onClick = onVpnOnlyClick,
            modifier = Modifier.weight(1f).fillMaxHeight()
        )
        QuickPolicyTile(
            title = stringResource(if (blockSelected == true) R.string.unblock_internet else R.string.policy_block_internet),
            subtitle = stringResource(if (blockSelected == true) R.string.restore_route else R.string.policy_block_internet_short_desc),
            icon = R.drawable.ic_symbol_block,
            selected = blockSelected,
            tone = QuickPolicyTone.DESTRUCTIVE,
            onClick = onBlockClick,
            modifier = Modifier.weight(1f).fillMaxHeight()
        )
    }
}

@Composable
private fun QuickPolicyTile(
    title: String,
    subtitle: String,
    @DrawableRes icon: Int,
    selected: Boolean?,
    tone: QuickPolicyTone,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val isSelected = selected == true && enabled
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainerLowest
        isSelected && tone == QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.errorContainer
        isSelected && tone == QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.tertiaryContainer
        isSelected -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val border = when {
        !enabled -> null
        isSelected && tone == QuickPolicyTone.DESTRUCTIVE -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
        isSelected && tone == QuickPolicyTone.TERTIARY -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary)
        isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        else -> null
    }
    val iconTint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isSelected && tone == QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.error
        isSelected && tone == QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.tertiary
        isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
        tone == QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
        tone == QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.9f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val titleColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isSelected && tone == QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.onErrorContainer
        isSelected && tone == QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.onTertiaryContainer
        isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        isSelected && tone == QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
        isSelected && tone == QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
        isSelected -> MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val checkTint = when (tone) {
        QuickPolicyTone.DESTRUCTIVE -> MaterialTheme.colorScheme.error
        QuickPolicyTone.TERTIARY -> MaterialTheme.colorScheme.tertiary
        QuickPolicyTone.PRIMARY -> MaterialTheme.colorScheme.primary
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics {
            role = Role.RadioButton
            if (selected != null) {
                this.selected = isSelected
            }
        },
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = border
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
                if (isSelected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_check_circle_filled),
                        contentDescription = null,
                        tint = checkTint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChannelPickerSheet(
    singleChoice: Boolean,
    onDismiss: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().then(if (singleChoice) Modifier.selectableGroup() else Modifier),
            contentPadding = PaddingValues(
                start = RoutingDimensions.contentPadding,
                end = RoutingDimensions.contentPadding,
                bottom = RoutingDimensions.contentPadding + 8.dp
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            content = content
        )
    }
}

@Composable
internal fun ChannelPickerHeader(
    title: String,
    subtitle: String,
    app: AppItem? = null,
    onClose: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = RoutingDimensions.rowVerticalPadding),
        horizontalArrangement = Arrangement.spacedBy(RoutingDimensions.rowContentGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (app != null) AppIcon(drawable = app.icon)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RoutingDimensions.textGap)
        ) {
            Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onClose != null) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_close),
                    contentDescription = stringResource(R.string.ui_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChannelOption(
    entry: ChannelPickerEntry,
    index: Int,
    count: Int
) {
    val shapes = ListItemDefaults.segmentedShapes(index = index, count = count)
    val colors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedLeadingContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedTrailingContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedSupportingContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        disabledLeadingContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        disabledTrailingContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        disabledSupportingContentColor = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
    )
    val supporting: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.subtitle, style = MaterialTheme.typography.bodyMedium)
            if (entry.note != null) {
                Text(
                    entry.note,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (entry.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
        }
    }
    val leading: (@Composable () -> Unit)? = entry.icon?.let { iconRes ->
        { Icon(painterResource(iconRes), contentDescription = null) }
    }
    val trailing: @Composable () -> Unit = {
        if (entry.selected != null) {
            RadioButton(selected = entry.selected, enabled = entry.enabled, onClick = null)
        } else {
            Icon(
                painterResource(R.drawable.ic_symbol_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
        }
    }
    if (entry.selected != null) {
        SegmentedListItem(
            selected = entry.selected,
            onClick = entry.onClick,
            shapes = shapes,
            enabled = entry.enabled,
            colors = colors,
            leadingContent = leading,
            supportingContent = supporting,
            trailingContent = trailing,
            content = { Text(entry.title, style = MaterialTheme.typography.bodyLarge) }
        )
    } else {
        SegmentedListItem(
            onClick = entry.onClick,
            shapes = shapes,
            enabled = entry.enabled,
            colors = colors,
            leadingContent = leading,
            supportingContent = supporting,
            trailingContent = trailing,
            content = { Text(entry.title, style = MaterialTheme.typography.bodyLarge) }
        )
    }
}

private fun NetworkChannel.matchesTarget(app: AppItem) = id == app.targetChannelId || interfaceName == app.targetChannelId

@Composable
internal fun channelOptionSubtitle(channel: NetworkChannel): String {
    val ssid = channel.ssid?.let { " [$it]" }.orEmpty()
    val ip = channel.ipAddress ?: stringResource(R.string.ui_no_ip)
    val default = if (channel.isDefault) stringResource(R.string.channel_current_default) else ""
    return stringResource(R.string.channel_subtitle, channel.interfaceName, ssid, ip) + default
}

@Composable
private fun AppTrafficVerificationCard(
    snapshot: AppTrafficSnapshot,
    channels: List<NetworkChannel>,
    onRefresh: (() -> Unit)?,
    onReset: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val (badgeTextRes, dotColor, badgeContainer) = when (snapshot.verification) {
        AppEgressVerificationState.VERIFIED -> Triple(
            R.string.app_traffic_status_verified,
            Color(0xFF2E7D32),
            Color(0xFF2E7D32).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MIXED -> Triple(
            R.string.app_traffic_status_mixed,
            Color(0xFFB26A00),
            Color(0xFFB26A00).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MISMATCH -> Triple(
            R.string.app_traffic_status_mismatch,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        )
        AppEgressVerificationState.NO_TRAFFIC -> Triple(
            R.string.app_traffic_status_no_traffic,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.app_traffic_verify_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(dotColor, CircleShape)
                        )
                        Text(
                            text = stringResource(badgeTextRes),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = dotColor
                        )
                    }
                }
                if (onRefresh != null) {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_refresh),
                            contentDescription = stringResource(R.string.app_traffic_refresh_cd),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (onReset != null) {
                    IconButton(onClick = onReset, modifier = Modifier.size(28.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_delete),
                            contentDescription = stringResource(R.string.app_traffic_reset_cd),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            val expectedLabel = snapshot.expectedInterface?.let { iface ->
                channels.firstOrNull { it.interfaceName == iface }?.let { NetworkUtils.channelLabel(context, it) } ?: iface
            }
            val summaryText = buildString {
                if (expectedLabel != null) {
                    append(stringResource(R.string.app_traffic_expected_target, expectedLabel))
                    append(" · ")
                }
                append(
                    stringResource(
                        R.string.app_traffic_outbound_summary,
                        TrafficRateFormatter.formatTotalBytes(snapshot.totalBytes),
                        snapshot.totalPackets
                    )
                )
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (snapshot.breakdown.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snapshot.breakdown.forEach { item ->
                        val ifaceLabel = if (item.interfaceName == AppTrafficStatsParser.OTHER_INTERFACE_KEY) {
                            stringResource(R.string.app_traffic_other_iface)
                        } else {
                            channels.firstOrNull { it.interfaceName == item.interfaceName }
                                ?.let { NetworkUtils.channelLabel(context, it) }
                                ?: item.interfaceName
                        }
                        val isExpected = snapshot.expectedInterface == null || item.interfaceName == snapshot.expectedInterface
                        val barColor = if (isExpected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = ifaceLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isExpected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Text(
                                    text = "${TrafficRateFormatter.formatTotalBytes(item.bytes)} (${item.sharePercent}%)",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (item.sharePercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = barColor,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.app_traffic_verify_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
