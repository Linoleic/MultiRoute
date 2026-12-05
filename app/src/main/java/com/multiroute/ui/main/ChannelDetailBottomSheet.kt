package com.multiroute.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.wifi.hotspotBandLabel
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.HotspotHookState
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.wifi.DualWifiStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * 网络通道深度属性与独立出口诊断抽屉 (ChannelDetailBottomSheet)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelDetailBottomSheet(
    channel: NetworkChannel,
    channels: List<NetworkChannel>,
    scenario: ScenarioUiState,
    routedApps: List<AppItem>,
    testResult: String?,
    isTestingSingle: Boolean,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>? = null,
    healthStatus: ChannelHealthStatus? = null,
    isProbingHealth: Boolean = false,
    backupTarget: String? = null,
    activeFailoverTarget: String? = null,
    testServerName: String = "",
    testServerUrl: String = "",
    mayBypassTransparentProxy: Boolean = false,
    physicalVpnBypassWarning: PhysicalVpnBypassWarning? = null,
    hotspotStatus: DualWifiStatus? = null,
    hotspotState: com.multiroute.hotspot.HotspotManagementState? = null,
    onChangeHotspotUpstream: (() -> Unit)? = null,
    onOpenHotspotSettings: (() -> Unit)? = null,
    onChangeVpnUpstream: (() -> Unit)? = null,
    onProbeHealth: (() -> Unit)? = null,
    onChangeBackupChannel: (() -> Unit)? = null,
    onTestChannel: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        ChannelDetailContent(
            channel = channel,
            channels = channels,
            scenario = scenario,
            routedApps = routedApps,
            testResult = testResult,
            isTestingSingle = isTestingSingle,
            trafficFlow = trafficFlow,
            healthStatus = healthStatus,
            isProbingHealth = isProbingHealth,
            backupTarget = backupTarget,
            activeFailoverTarget = activeFailoverTarget,
            testServerName = testServerName,
            testServerUrl = testServerUrl,
            mayBypassTransparentProxy = mayBypassTransparentProxy,
            physicalVpnBypassWarning = physicalVpnBypassWarning,
            hotspotStatus = hotspotStatus,
            hotspotState = hotspotState,
            onChangeHotspotUpstream = onChangeHotspotUpstream,
            onOpenHotspotSettings = onOpenHotspotSettings,
            showCloseButton = true,
            onChangeVpnUpstream = onChangeVpnUpstream,
            onProbeHealth = onProbeHealth,
            onChangeBackupChannel = onChangeBackupChannel,
            onTestChannel = onTestChannel,
            onDismiss = onDismiss
        )
    }
}

/**
 * 通道详情核心内容（供手机底部抽屉与平板/宽横屏右侧详情面板共用）
 */
@Composable
internal fun ChannelDetailContent(
    channel: NetworkChannel,
    channels: List<NetworkChannel>,
    scenario: ScenarioUiState,
    routedApps: List<AppItem>,
    testResult: String?,
    isTestingSingle: Boolean,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>? = null,
    healthStatus: ChannelHealthStatus? = null,
    isProbingHealth: Boolean = false,
    backupTarget: String? = null,
    activeFailoverTarget: String? = null,
    testServerName: String = "",
    testServerUrl: String = "",
    mayBypassTransparentProxy: Boolean = false,
    physicalVpnBypassWarning: PhysicalVpnBypassWarning? = null,
    hotspotStatus: DualWifiStatus? = null,
    hotspotState: com.multiroute.hotspot.HotspotManagementState? = null,
    onChangeHotspotUpstream: (() -> Unit)? = null,
    onOpenHotspotSettings: (() -> Unit)? = null,
    showCloseButton: Boolean = true,
    modifier: Modifier = Modifier,
    onChangeVpnUpstream: (() -> Unit)? = null,
    onProbeHealth: (() -> Unit)? = null,
    onChangeBackupChannel: (() -> Unit)? = null,
    onTestChannel: () -> Unit,
    onDismiss: () -> Unit = {}
) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = if (showCloseButton) 0.dp else 16.dp, bottom = if (showCloseButton) 36.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 头部：通道基本信息与状态
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(getTransportIcon(channel.transportType)),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = NetworkUtils.channelLabel(androidx.compose.ui.platform.LocalContext.current, channel),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = stringResource(R.string.ui_underlying_iface, channel.interfaceName) +
                            if (channel.ssid != null) " (SSID: ${channel.ssid})" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (channel.isVpn) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = stringResource(com.multiroute.R.string.channel_badge_vpn),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    if (channel.isDefault) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = stringResource(com.multiroute.R.string.vm_system_default),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    } else if (channel.isHotspot) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = stringResource(com.multiroute.R.string.channel_badge_hotspot),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }

                if (showCloseButton) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_close),
                            contentDescription = stringResource(com.multiroute.R.string.ui_close),
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (mayBypassTransparentProxy) {
                Text(
                    text = stringResource(R.string.transparent_proxy_channel_bypass),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (physicalVpnBypassWarning != null) {
                Text(
                    text = stringResource(physicalVpnBypassWarning.stringResId()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (trafficFlow != null) {
                Text(
                    text = stringResource(com.multiroute.R.string.traffic_section_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                ChannelTrafficDetailCard(
                    interfaceName = channel.interfaceName,
                    trafficFlow = trafficFlow
                )
            }

            // 1. 网络链路与拓扑参数
            Text(
                text = stringResource(com.multiroute.R.string.ui_topology),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DetailPropertyRow(label = stringResource(com.multiroute.R.string.ui_iface_type), value = NetworkUtils.channelLabel(androidx.compose.ui.platform.LocalContext.current, channel))
                    DetailPropertyRow(label = stringResource(com.multiroute.R.string.ui_kernel_iface), value = channel.interfaceName)
                    if (channel.isVpn) {
                        VpnUpstreamDetails(channel, channels, scenario, onChangeVpnUpstream)
                    }
                    if (channel.isHotspot && hotspotStatus != null) {
                        HotspotUpstreamDetails(hotspotStatus, hotspotState, channels, onChangeHotspotUpstream)
                    }
                    if (channel.ssid != null) {
                        DetailPropertyRow(label = "Wi-Fi SSID", value = channel.ssid)
                    }
                    val bandLabel = NetworkUtils.wifiBandLabel(channel.frequencyMhz)
                    if (bandLabel.isNotEmpty()) {
                        DetailPropertyRow(
                            label = stringResource(com.multiroute.R.string.ui_wifi_band),
                            value = stringResource(
                                com.multiroute.R.string.ui_wifi_band_value,
                                bandLabel,
                                NetworkUtils.wifiChannelNumber(channel.frequencyMhz)
                            )
                        )
                    }
                    val wifiRxMbps = channel.wifiRxLinkSpeedMbps
                    val wifiTxMbps = channel.wifiTxLinkSpeedMbps
                    if (channel.transportType == "WLAN" && (wifiRxMbps > 0 || wifiTxMbps > 0)) {
                        val linkRateText = when {
                            wifiRxMbps > 0 && wifiTxMbps > 0 -> stringResource(com.multiroute.R.string.ui_link_speed, wifiRxMbps, wifiTxMbps)
                            wifiRxMbps > 0 -> stringResource(com.multiroute.R.string.ui_link_speed_rx_only, wifiRxMbps)
                            else -> stringResource(com.multiroute.R.string.ui_link_speed_tx_only, wifiTxMbps)
                        }
                        DetailPropertyRow(
                            label = stringResource(com.multiroute.R.string.ui_wifi_link_rate),
                            value = linkRateText
                        )
                    }
                    DetailPropertyRow(
                        label = if (channel.isVpn) stringResource(com.multiroute.R.string.ui_vpn_tunnel_ip_label) else stringResource(com.multiroute.R.string.ui_primary_ip),
                        value = channel.ipAddress ?: stringResource(com.multiroute.R.string.ui_none)
                    )
                    if (channel.allIpAddresses.isNotEmpty()) {
                        DetailPropertyRow(
                            label = stringResource(com.multiroute.R.string.ui_assigned_ips),
                            value = channel.allIpAddresses.joinToString("\n")
                        )
                    }
                    DetailPropertyRow(label = stringResource(com.multiroute.R.string.ui_gateway), value = channel.gateway ?: stringResource(com.multiroute.R.string.ui_direct_or_auto))
                    DetailPropertyRow(
                        label = stringResource(com.multiroute.R.string.ui_dns_servers),
                        value = if (channel.dnsServers.isNotEmpty()) channel.dnsServers.joinToString("\n") else stringResource(com.multiroute.R.string.ui_dns_system)
                    )
                    if (!channel.domains.isNullOrEmpty()) {
                        DetailPropertyRow(label = stringResource(com.multiroute.R.string.ui_search_domains), value = channel.domains)
                    }
                    DetailPropertyRow(label = stringResource(com.multiroute.R.string.ui_mtu), value = if (channel.mtu > 0) stringResource(com.multiroute.R.string.ui_mtu_value, channel.mtu) else stringResource(com.multiroute.R.string.ui_unknown))
                    DetailPropertyRow(
                        label = stringResource(com.multiroute.R.string.ui_estimated_bandwidth),
                        value = if (channel.downlinkBps > 0 || channel.uplinkBps > 0) {
                            stringResource(com.multiroute.R.string.ui_link_speed, channel.downlinkBps / 1000, channel.uplinkBps / 1000)
                        } else {
                            stringResource(com.multiroute.R.string.ui_adaptive)
                        }
                    )
                    DetailPropertyRow(
                        label = stringResource(com.multiroute.R.string.ui_metered),
                        value = if (channel.isMetered) stringResource(com.multiroute.R.string.ui_metered_yes) else stringResource(com.multiroute.R.string.ui_metered_no)
                    )
                    if (!channel.isHotspot) {
                        val ctx = LocalContext.current
                        val backupDisplay = if (backupTarget.isNullOrBlank()) {
                            stringResource(com.multiroute.R.string.channel_backup_default)
                        } else {
                            channels.firstOrNull { it.id == backupTarget || it.interfaceName == backupTarget }
                                ?.let { NetworkUtils.channelLabel(ctx, it) }
                                ?: NetworkUtils.savedTargetLabel(ctx, backupTarget)
                        }
                        DetailPropertyRow(
                            label = stringResource(com.multiroute.R.string.channel_backup_label),
                            value = backupDisplay,
                            onChange = onChangeBackupChannel
                        )
                        if (activeFailoverTarget != null) {
                            val activeLabel = channels.firstOrNull {
                                it.id == activeFailoverTarget || it.interfaceName == activeFailoverTarget
                            }?.let { NetworkUtils.channelLabel(ctx, it) } ?: activeFailoverTarget
                            Text(
                                text = stringResource(com.multiroute.R.string.channel_failover_active_note, activeLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }

            // 2. 当前绑定此通道的应用
            Text(
                text = stringResource(
                    if (channel.isVpn) R.string.ui_vpn_routed_apps else R.string.ui_routed_apps,
                    routedApps.size
                ),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                )
            ) {
                if (channel.isHotspot) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(com.multiroute.R.string.channel_hotspot_routing_forbidden),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else if (routedApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(com.multiroute.R.string.ui_no_routed_apps),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        routedApps.forEach { app ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AppIcon(drawable = app.icon, size = 32.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. 通道连通与出口诊断（统一卡片）
            Text(
                text = stringResource(com.multiroute.R.string.ui_egress_diag),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            if (channel.isHotspot) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_info),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = stringResource(com.multiroute.R.string.channel_hotspot_downlink_note),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
                if (onOpenHotspotSettings != null) {
                    OutlinedButton(
                        onClick = onOpenHotspotSettings,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(stringResource(R.string.dual_wifi_hotspot_btn))
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (healthStatus != null) {
                            ChannelHealthInlineSummary(status = healthStatus)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }

                        if (testResult != null) {
                            val isFailed = NetworkUtils.isFailure(testResult)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isFailed) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                                else Color(0xFFE8F5E9),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            if (isFailed) R.drawable.ic_symbol_error
                                            else R.drawable.ic_symbol_check_circle_filled
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (isFailed) MaterialTheme.colorScheme.error else Color(0xFF2E7D32)
                                    )
                                    Text(
                                        text = NetworkUtils.egressResultLabel(androidx.compose.ui.platform.LocalContext.current, testResult),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isFailed) MaterialTheme.colorScheme.error else Color(0xFF1B5E20)
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = stringResource(com.multiroute.R.string.ui_not_tested),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }

                        if (testServerName.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_dns),
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                                Text(
                                    text = stringResource(com.multiroute.R.string.ui_test_node_short, testServerName),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Button(
                            onClick = onTestChannel,
                            enabled = !isTestingSingle && !isProbingHealth,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isTestingSingle) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(com.multiroute.R.string.ui_probing_channel, channel.interfaceName))
                            } else {
                                Icon(painterResource(R.drawable.ic_symbol_travel_explore), contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(com.multiroute.R.string.ui_test_channel_egress, channel.interfaceName))
                            }
                        }

                        if (onProbeHealth != null) {
                            OutlinedButton(
                                onClick = onProbeHealth,
                                enabled = !isProbingHealth && !isTestingSingle,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                if (isProbingHealth) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_symbol_speed),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(com.multiroute.R.string.channel_health_quick_204))
                            }
                        }
                    }
                }
            }

            if (showCloseButton) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(stringResource(com.multiroute.R.string.ui_close))
                }
            }
        }
}

@Composable
private fun VpnUpstreamDetails(
    channel: NetworkChannel,
    channels: List<NetworkChannel>,
    scenario: ScenarioUiState,
    onChangeUpstream: (() -> Unit)?
) {
    val context = LocalContext.current
    val upstream = rememberVpnUpstream(channel, channels, scenario)
    if (channel.vpnOwnerUid > 0) {
        DetailPropertyRow(
            stringResource(R.string.ui_vpn_creator_label),
            upstream.ownerName ?: "UID ${channel.vpnOwnerUid}"
        )
    }
    DetailPropertyRow(
        label = stringResource(R.string.ui_vpn_configured_upstream),
        value = upstream.configuredLabel(),
        onChange = onChangeUpstream?.takeIf { upstream.canEdit }
    )
    if (upstream.scenarioName != null) {
        Text(
            stringResource(R.string.ui_vpn_upstream_scenario, upstream.scenarioName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (onChangeUpstream != null && !upstream.canEdit) {
        Text(
            text = stringResource(R.string.ui_vpn_upstream_owner_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    DetailPropertyRow(
        label = stringResource(R.string.ui_vpn_reported_upstream),
        value = upstream.reportedChannel?.let { NetworkUtils.channelLabel(context, it) }
            ?: upstream.reportedIface ?: stringResource(R.string.ui_vpn_upstream_unavailable)
    )
    if (upstream.needsReconnect) {
        Text(
            text = stringResource(R.string.ui_vpn_upstream_reconnect),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HotspotUpstreamDetails(
    status: DualWifiStatus,
    hotspotState: com.multiroute.hotspot.HotspotManagementState?,
    channels: List<NetworkChannel>,
    onChangeUpstream: (() -> Unit)?
) {
    if (status.isHotspotEnabled) {
        val band = hotspotBandLabel(status.hotspotFreq, status.hotspotBand, status.hotspotBandRes)
        if (band != null) {
            DetailPropertyRow(
                label = stringResource(R.string.ui_wifi_band),
                value = band
            )
        }
    }
    val activeVpnLabel = hotspotState?.vpnShareActiveIface?.let { hotspotVpnShareLabel(it, channels) }
    val selectedVpn = hotspotState?.settings?.vpnShareTarget.orEmpty()
    val selectedVpnLabel = selectedVpn.takeIf { it.isNotBlank() }?.let { hotspotVpnShareLabel(it, channels) }
    val blockedVpnLabel = if (hotspotState?.vpnKillSwitchActive == true) selectedVpnLabel else null
    val physicalFallbackLabel = hotspotUpstreamLabel(status.hotspotUpstreamTarget, channels)

    DetailPropertyRow(
        label = stringResource(R.string.ui_hotspot_configured_upstream),
        value = selectedVpnLabel ?: physicalFallbackLabel,
        onChange = onChangeUpstream
    )
    DetailPropertyRow(
        label = stringResource(R.string.ui_hotspot_reported_upstream),
        value = when {
            activeVpnLabel != null -> activeVpnLabel
            blockedVpnLabel != null -> stringResource(R.string.hotspot_vpn_share_killswitch_active, blockedVpnLabel)
            status.hotspotUpstreamActive != "none" -> hotspotUpstreamLabel(status.hotspotUpstreamActive, channels)
            else -> stringResource(R.string.ui_vpn_upstream_unavailable)
        }
    )
    if (selectedVpnLabel != null && hotspotState?.settings?.vpnKillSwitchEnabled != true) {
        DetailPropertyRow(
            label = stringResource(R.string.ui_hotspot_physical_upstream_fallback),
            value = physicalFallbackLabel
        )
    }
    when {
        activeVpnLabel != null -> {
            Text(
                text = stringResource(R.string.hotspot_upstream_vpn_detail_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        blockedVpnLabel != null -> {
            Text(
                text = stringResource(R.string.hotspot_upstream_blocked_by_killswitch, blockedVpnLabel),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        selectedVpnLabel != null -> {
            Text(
                text = stringResource(R.string.hotspot_vpn_share_fallback_to_desc, selectedVpnLabel, physicalFallbackLabel),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        status.isHotspotEnabled && status.hotspotHookState != HotspotHookState.LOADED -> {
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
        status.isHotspotEnabled && status.hotspotHookState == HotspotHookState.LOADED -> {
            val mismatch = isHotspotUpstreamWaiting(status.hotspotUpstreamTarget, status.hotspotUpstreamActive, channels)
            if (mismatch) {
                Text(
                    text = stringResource(R.string.dual_wifi_hotspot_upstream_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun DetailPropertyRow(label: String, value: String, onChange: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = if (onChange == null) Alignment.Top else Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.widthIn(min = 100.dp, max = 130.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End
        )
        if (onChange != null) {
            TextButton(onClick = onChange, modifier = Modifier.padding(start = 4.dp)) {
                Text(stringResource(R.string.ui_change))
            }
        }
    }
}
