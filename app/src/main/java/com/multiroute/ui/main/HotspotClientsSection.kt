package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle
import com.multiroute.ui.common.InlineSwitchRow
import com.multiroute.ui.common.SegmentedSwitchItem

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.multiroute.R
import com.multiroute.hotspot.HotspotClient
import com.multiroute.hotspot.HotspotClientPolicy
import com.multiroute.hotspot.HotspotClientTraffic
import com.multiroute.hotspot.HotspotIpMode
import com.multiroute.hotspot.HotspotManagementState
import com.multiroute.hotspot.SoftApConfig
import com.multiroute.hotspot.SoftApRadioInfo
import com.multiroute.hotspot.TetherType
import com.multiroute.hotspot.WifiQrEncoder
import com.multiroute.model.NetworkChannel
import com.multiroute.theme.AppMotion
import com.multiroute.util.HotspotHookState
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.wifi.DualWifiManager
import com.multiroute.wifi.DualWifiStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConnectedClientsCard(
    state: HotspotManagementState,
    channels: List<NetworkChannel>,
    onRefresh: () -> Unit,
    onResetStats: () -> Unit,
    onClientClick: (HotspotClient) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.hotspot_clients_title, state.clients.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state.settings.clientStatsEnabled && state.clients.isNotEmpty()) {
                    IconButton(onClick = onResetStats) {
                        Icon(
                            painterResource(R.drawable.ic_symbol_cleaning_services),
                            contentDescription = stringResource(R.string.hotspot_client_stats_reset_cd),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(onClick = onRefresh, enabled = !state.isRefreshing) {
                    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        if (state.isRefreshing) {
                            LoadingIndicator(modifier = Modifier.size(20.dp))
                        } else {
                            Icon(
                                painterResource(R.drawable.ic_symbol_refresh),
                                contentDescription = stringResource(R.string.hotspot_cd_refresh)
                            )
                        }
                    }
                }
            }

            if (state.tetheredInterfaces.isEmpty()) {
                Text(
                    text = stringResource(R.string.hotspot_clients_inactive_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (state.clients.isEmpty()) {
                Text(
                    text = stringResource(R.string.hotspot_clients_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.clients.forEachIndexed { idx, client ->
                    if (idx > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                    HotspotClientRow(
                        client = client,
                        policy = state.savedPolicies[client.mac],
                        traffic = state.clientTraffic[client.mac],
                        showTrafficSlot = state.settings.clientStatsEnabled,
                        vpnShareActiveIface = state.vpnShareActiveIface,
                        vpnKillSwitchActive = state.vpnKillSwitchActive,
                        channels = channels,
                        onClick = { onClientClick(client) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HotspotClientRow(
    client: HotspotClient,
    policy: HotspotClientPolicy?,
    traffic: HotspotClientTraffic?,
    showTrafficSlot: Boolean,
    vpnShareActiveIface: String?,
    vpnKillSwitchActive: Boolean,
    channels: List<NetworkChannel>,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val title = policy?.alias?.takeIf { it.isNotBlank() }
        ?: client.hostname?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.hotspot_client_unknown_name)

    val ipSummary = buildString {
        append(client.ipv4 ?: stringResource(R.string.hotspot_client_no_ipv4))
        if (client.ipv6Addresses.isNotEmpty()) {
            append(" (+${client.ipv6Addresses.size} IPv6)")
        }
    }

    val meta = buildString {
        append(tetherTypeLabel(client.tetherType))
        append(" (").append(client.iface).append(")")
        client.signalDbm?.let { append(" · ${it} dBm") }
        client.txBitrateMbps?.let { append(" · ${it.toInt()} Mbps") }
        if (!client.isOnline) {
            append(" · ").append(stringResource(R.string.hotspot_client_offline_tag))
        }
    }
    val trafficDownloadText = if (showTrafficSlot) {
        val rxBytes = traffic?.rxBytes ?: 0L
        val rxSpeed = traffic?.rxSpeedBps ?: 0L
        "↓ ${TrafficRateFormatter.formatTotalBytes(rxBytes)} · ${TrafficRateFormatter.formatSpeed(rxSpeed)}"
    } else null
    val trafficUploadText = if (showTrafficSlot) {
        val txBytes = traffic?.txBytes ?: 0L
        val txSpeed = traffic?.txSpeedBps ?: 0L
        "↑ ${TrafficRateFormatter.formatTotalBytes(txBytes)} · ${TrafficRateFormatter.formatSpeed(txSpeed)}"
    } else null

    val badgeLabel: String
    val badgeContainer: androidx.compose.ui.graphics.Color
    val badgeContent: androidx.compose.ui.graphics.Color
    when {
        policy?.blocked == true -> {
            badgeLabel = stringResource(R.string.hotspot_client_badge_blocked)
            badgeContainer = MaterialTheme.colorScheme.errorContainer
            badgeContent = MaterialTheme.colorScheme.onErrorContainer
        }
        policy != null && policy.routeTarget.isNotBlank() && policy.routeTarget != "default" -> {
            val ch = channels.firstOrNull {
                it.interfaceName.equals(policy.routeTarget, true) || it.id.equals(policy.routeTarget, true)
            }
            val targetLabel = if (ch != null) NetworkUtils.channelLabel(context, ch)
            else NetworkUtils.savedTargetLabel(context, policy.routeTarget)
            badgeLabel = stringResource(R.string.hotspot_client_badge_routed, targetLabel)
            badgeContainer = MaterialTheme.colorScheme.primaryContainer
            badgeContent = MaterialTheme.colorScheme.onPrimaryContainer
        }
        vpnKillSwitchActive -> {
            badgeLabel = stringResource(R.string.hotspot_client_badge_vpn_blocked)
            badgeContainer = MaterialTheme.colorScheme.errorContainer
            badgeContent = MaterialTheme.colorScheme.onErrorContainer
        }
        vpnShareActiveIface != null -> {
            badgeLabel = stringResource(R.string.hotspot_client_badge_shared_vpn, vpnShareActiveIface)
            badgeContainer = MaterialTheme.colorScheme.tertiaryContainer
            badgeContent = MaterialTheme.colorScheme.onTertiaryContainer
        }
        else -> {
            badgeLabel = stringResource(R.string.hotspot_client_badge_default)
            badgeContainer = MaterialTheme.colorScheme.surfaceContainerHighest
            badgeContent = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (showTrafficSlot) 88.dp else 68.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = badgeContainer,
                modifier = Modifier.widthIn(max = 156.dp)
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = ipSummary,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = client.mac,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trafficDownloadText != null && trafficUploadText != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = trafficDownloadText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = trafficUploadText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun OfflinePoliciesCard(
    policies: List<HotspotClientPolicy>,
    channels: List<NetworkChannel>,
    onPolicyClick: (HotspotClientPolicy) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val context = LocalContext.current
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.hotspot_offline_policies_title, policies.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onClearAll) {
                    Text(stringResource(R.string.hotspot_clear_all_policies))
                }
            }
            policies.forEach { policy ->
                val desc = buildList {
                    if (policy.blocked) add(stringResource(R.string.hotspot_client_badge_blocked))
                    if (policy.routeTarget.isNotBlank() && policy.routeTarget != "default") {
                        val ch = channels.firstOrNull {
                            it.interfaceName.equals(policy.routeTarget, true) || it.id.equals(policy.routeTarget, true)
                        }
                        val label = if (ch != null) NetworkUtils.channelLabel(context, ch)
                        else NetworkUtils.savedTargetLabel(context, policy.routeTarget)
                        add(stringResource(R.string.hotspot_client_badge_routed, label))
                    }
                }.joinToString(" · ")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPolicyClick(policy) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = policy.alias.ifBlank { policy.mac },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "${policy.mac}${if (desc.isNotEmpty()) " · $desc" else ""}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onRemove(policy.mac) }) {
                        Icon(
                            painterResource(R.drawable.ic_symbol_delete),
                            contentDescription = stringResource(R.string.hotspot_cd_delete_policy)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HotspotClientActionSheet(
    client: HotspotClient,
    policy: HotspotClientPolicy,
    channels: List<NetworkChannel>,
    vpnShareActiveIface: String?,
    vpnKillSwitchActive: Boolean,
    onToggleBlock: (Boolean) -> Unit,
    onSelectRoute: (String) -> Unit,
    onSaveAlias: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var aliasInput by remember(client.mac, policy.alias) { mutableStateOf(policy.alias) }
    val physicalChannels = remember(channels) {
        channels.filter { it.isHotspotUpstream() }.distinctBy { it.interfaceName }
    }
    val vpnChannels = remember(channels) {
        channels.filter { !it.isHotspot && (it.isVpn || RouteRuleBuilder.isTunnelInterface(it.interfaceName)) }
            .distinctBy { it.interfaceName }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "${stringResource(R.string.hotspot_client_action_title)} · ${client.ipv4 ?: client.mac}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (client.iface.isNotEmpty()) {
                    buildString {
                        append(client.hostname ?: stringResource(R.string.hotspot_client_unknown_name))
                        append(" · ").append(tetherTypeLabel(client.tetherType)).append(" (").append(client.iface).append(")")
                    }
                } else {
                    stringResource(R.string.hotspot_client_offline_sheet_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val copyItems = buildList {
                    client.ipv4?.let { add("IPv4" to it) }
                    add("MAC" to client.mac)
                    client.ipv6Addresses.forEach { add("IPv6" to it) }
                }
                copyItems.forEach { (kind, value) ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable {
                            copyTextToClipboard(
                                context = context,
                                label = kind,
                                value = value,
                                toastMessage = context.getString(R.string.hotspot_value_copied, value)
                            )
                        }
                    ) {
                        Text(
                            text = value,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.hotspot_client_tap_to_copy_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
            )

            OutlinedTextField(
                value = aliasInput,
                onValueChange = { aliasInput = it },
                label = { Text(stringResource(R.string.hotspot_client_alias_label)) },
                placeholder = { Text(stringResource(R.string.hotspot_client_alias_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onSaveAlias(aliasInput)
                        focusManager.clearFocus()
                    }
                ),
                trailingIcon = {
                    if (aliasInput != policy.alias) {
                        TextButton(onClick = {
                            onSaveAlias(aliasInput)
                            focusManager.clearFocus()
                        }) {
                            Text(stringResource(android.R.string.ok))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            InlineSwitchRow(
                title = stringResource(R.string.hotspot_client_block_title),
                summary = stringResource(R.string.hotspot_client_block_desc),
                checked = policy.blocked,
                onCheckedChange = onToggleBlock,
                icon = R.drawable.ic_symbol_link_off,
                destructive = true,
                titleStyle = MaterialTheme.typography.bodyLarge
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Text(
                text = stringResource(R.string.hotspot_client_route_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            val isDefaultSelected = policy.routeTarget.isBlank() || policy.routeTarget == "default"
            val defaultRouteLabel = when {
                vpnKillSwitchActive -> stringResource(R.string.hotspot_client_route_follow_killswitch)
                vpnShareActiveIface != null -> stringResource(R.string.hotspot_client_route_follow_vpn, vpnShareActiveIface)
                else -> stringResource(R.string.hotspot_client_route_follow)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(isDefaultSelected, role = Role.RadioButton) { onSelectRoute("default") }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = isDefaultSelected, onClick = null)
                Text(
                    defaultRouteLabel,
                    modifier = Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            (physicalChannels + vpnChannels).forEach { channel ->
                val isVpn = channel.isVpn || RouteRuleBuilder.isTunnelInterface(channel.interfaceName)
                val targetValue = when {
                    isVpn -> channel.id
                    channel.subscriptionId > 0 -> HotspotUpstreamPolicy.subscriptionTarget(channel.subscriptionId)
                    else -> channel.interfaceName
                }
                val selected = policy.routeTarget.equals(targetValue, ignoreCase = true) ||
                    policy.routeTarget.equals(channel.interfaceName, ignoreCase = true)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected, role = Role.RadioButton) { onSelectRoute(targetValue) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Text(
                        text = NetworkUtils.channelLabel(context, channel),
                        modifier = Modifier.weight(1f).padding(start = 10.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (isVpn) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.hotspot_client_vpn_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

