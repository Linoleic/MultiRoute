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
internal fun HotspotManagementPanel(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val controller = viewModel.hotspotController
    val state by controller.state.collectAsState()
    val wifiStatus by DualWifiManager.status.collectAsState()

    var showConfigDialog by rememberSaveable { mutableStateOf(false) }
    var showQrDialog by rememberSaveable { mutableStateOf(false) }
    var showUpstreamDialog by rememberSaveable { mutableStateOf(false) }
    var showFallbackUpstreamDialog by rememberSaveable { mutableStateOf(false) }
    var showClearPoliciesDialog by rememberSaveable { mutableStateOf(false) }
    var showIpModeDialog by rememberSaveable { mutableStateOf(false) }
    var selectedClientMac by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(lifecycle, controller) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            controller.refreshInternal(includeConfig = true)
            while (true) {
                delay(3000)
                controller.refreshInternal(includeConfig = false)
            }
        }
    }

    val selectedClient = remember(state.clients, state.savedPolicies, selectedClientMac) {
        selectedClientMac?.let { mac ->
            state.clients.firstOrNull { it.mac == mac }
                ?: state.savedPolicies[mac]?.let {
                    HotspotClient(
                        mac = it.mac,
                        iface = "",
                        isOnline = false
                    )
                }
        }
    }

    Column {
        AnimatedVisibility(
            visible = state.errorMessage != null,
            enter = AppMotion.expand(),
            exit = AppMotion.collapse()
        ) {
            state.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_symbol_error),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { controller.clearMessages() }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_symbol_close),
                                contentDescription = stringResource(R.string.hotspot_cd_close),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.statusMessage != null,
            enter = AppMotion.expand(),
            exit = AppMotion.collapse()
        ) {
            state.statusMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_symbol_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { controller.clearMessages() }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_symbol_close),
                                contentDescription = stringResource(R.string.hotspot_cd_close),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        TetheringControlCard(
            state = state,
            wifiStatus = wifiStatus,
            onToggleWifi = { enabled -> controller.setTetheringEnabled(TetherType.WIFI, enabled) },
            onToggleUsb = { enabled -> controller.setTetheringEnabled(TetherType.USB, enabled) },
            onEditConfig = { showConfigDialog = true },
            onShowQr = { showQrDialog = true },
            onCopyPassword = { pwd ->
                copyTextToClipboard(
                    context = context,
                    label = "SoftAP Passphrase",
                    value = pwd,
                    toastMessage = context.getString(R.string.hotspot_passphrase_copied)
                )
            },
            onCopyGateway = { gateway ->
                copyTextToClipboard(
                    context = context,
                    label = "Hotspot Gateway",
                    value = gateway,
                    toastMessage = context.getString(R.string.hotspot_gateway_copied, gateway)
                )
            }
        )

        Spacer(Modifier.height(12.dp))

        HotspotUpstreamCard(
            status = wifiStatus,
            channels = uiState.channels,
            state = state,
            onOpenPicker = { showUpstreamDialog = true },
            onOpenFallbackPicker = { showFallbackUpstreamDialog = true },
            onToggleVpnKillSwitch = { controller.setVpnKillSwitchEnabled(it) }
        )

        Spacer(Modifier.height(12.dp))

        ConnectedClientsCard(
            state = state,
            channels = uiState.channels,
            onRefresh = { controller.refresh(includeConfig = true) },
            onResetStats = {
                controller.resetClientStats()
                Toast.makeText(context, R.string.hotspot_stats_reset_done, Toast.LENGTH_SHORT).show()
            },
            onClientClick = { client -> selectedClientMac = client.mac }
        )

        val onlineMacs = remember(state.clients) { state.clients.mapTo(mutableSetOf()) { it.mac } }
        val offlinePolicies = remember(state.savedPolicies, onlineMacs) {
            state.savedPolicies.values.filter { it.mac !in onlineMacs }.sortedBy { it.mac }
        }
        AnimatedVisibility(
            visible = offlinePolicies.isNotEmpty(),
            enter = AppMotion.expand(),
            exit = AppMotion.collapse()
        ) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                OfflinePoliciesCard(
                    policies = offlinePolicies,
                    channels = uiState.channels,
                    onPolicyClick = { policy -> selectedClientMac = policy.mac },
                    onRemove = { controller.removePolicy(it) },
                    onClearAll = { showClearPoliciesDialog = true }
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        HotspotAdvancedCard(
            state = state,
            onOpenIpModePicker = { showIpModeDialog = true },
            onToggleStats = { controller.setClientStatsEnabled(it) },
            onToggleIsolation = { controller.setClientIsolationEnabled(it) },
            onToggleFixedTtl = { controller.setFixedTtl(it) }
        )
    }

    if (showIpModeDialog) {
        HotspotIpModeDialog(
            currentMode = state.settings.ipMode,
            onSelect = { mode ->
                controller.setIpMode(mode)
                showIpModeDialog = false
            },
            onDismiss = { showIpModeDialog = false }
        )
    }

    if (showConfigDialog && state.softApConfig != null) {
        SoftApConfigDialog(
            initial = state.softApConfig!!,
            capabilities = state.softApCapabilities,
            isWifiHotspotActive = state.wifiTetheringActive || wifiStatus.isHotspotEnabled,
            isSaving = state.isSavingConfig,
            onDismiss = { showConfigDialog = false },
            onSave = { updated, restartIfActive ->
                controller.saveSoftApConfig(updated, restartIfActive = restartIfActive)
                showConfigDialog = false
            }
        )
    }

    if (showQrDialog && state.softApConfig != null) {
        SoftApQrDialog(
            config = state.softApConfig!!,
            onCopyPassword = { pwd ->
                copyTextToClipboard(
                    context = context,
                    label = "SoftAP Passphrase",
                    value = pwd,
                    toastMessage = context.getString(R.string.hotspot_passphrase_copied)
                )
            },
            onDismiss = { showQrDialog = false }
        )
    }

    if (showUpstreamDialog) {
        HotspotUpstreamPicker(
            status = wifiStatus,
            channels = uiState.channels,
            supportsCellularData = uiState.env.supportsCellularData,
            vpnShareActiveIface = state.vpnShareActiveIface,
            vpnKillSwitchActive = state.vpnKillSwitchActive,
            vpnShareTarget = state.settings.vpnShareTarget,
            onSelectTarget = { target ->
                showUpstreamDialog = false
                viewModel.selectHotspotPhysicalUpstream(target)
            },
            onSelectVpnTarget = { vpnIface ->
                showUpstreamDialog = false
                viewModel.selectHotspotVpnUpstream(vpnIface)
            },
            onOpenHotspotSettings = null,
            onDismiss = { showUpstreamDialog = false }
        )
    }

    if (showFallbackUpstreamDialog) {
        HotspotUpstreamPicker(
            status = wifiStatus,
            channels = uiState.channels,
            supportsCellularData = uiState.env.supportsCellularData,
            vpnShareActiveIface = state.vpnShareActiveIface,
            vpnKillSwitchActive = state.vpnKillSwitchActive,
            vpnShareTarget = state.settings.vpnShareTarget,
            physicalFallbackMode = true,
            onSelectTarget = { target ->
                showFallbackUpstreamDialog = false
                viewModel.setHotspotPhysicalFallback(target)
            },
            onSelectVpnTarget = null,
            onOpenHotspotSettings = null,
            onDismiss = { showFallbackUpstreamDialog = false }
        )
    }

    if (selectedClient != null) {
        HotspotClientActionSheet(
            client = selectedClient,
            policy = state.savedPolicies[selectedClient.mac] ?: HotspotClientPolicy(mac = selectedClient.mac),
            channels = uiState.channels,
            vpnShareActiveIface = state.vpnShareActiveIface,
            vpnKillSwitchActive = state.vpnKillSwitchActive,
            onToggleBlock = { blocked -> controller.setClientBlocked(selectedClient.mac, blocked) },
            onSelectRoute = { target -> controller.setClientRouteTarget(selectedClient.mac, target) },
            onSaveAlias = { alias -> controller.setClientAlias(selectedClient.mac, alias) },
            onDismiss = { selectedClientMac = null }
        )
    }

    if (showClearPoliciesDialog) {
        val offlineCount = state.savedPolicies.values.count { policy ->
            state.clients.none { it.mac == policy.mac }
        }
        AlertDialog(
            onDismissRequest = { showClearPoliciesDialog = false },
            title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_clear_all_confirm_title)) },
            text = { Text(stringResource(R.string.hotspot_clear_all_confirm_msg, offlineCount)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearPoliciesDialog = false
                        controller.clearAllPolicies()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.hotspot_clear_all_policies),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearPoliciesDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private fun copyTextToClipboard(
    context: Context,
    label: String,
    value: String,
    toastMessage: String
) {
    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cb?.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TetheringControlCard(
    state: HotspotManagementState,
    wifiStatus: DualWifiStatus,
    onToggleWifi: (Boolean) -> Unit,
    onToggleUsb: (Boolean) -> Unit,
    onEditConfig: () -> Unit,
    onShowQr: () -> Unit,
    onCopyPassword: (String) -> Unit,
    onCopyGateway: (String) -> Unit
) {
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val wifiActive = state.wifiTetheringActive || wifiStatus.isHotspotEnabled

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.hotspot_section_control),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(Modifier.height(12.dp))

            // Wi-Fi Hotspot Switch
            InlineSwitchRow(
                title = stringResource(R.string.hotspot_toggle_wifi_title),
                summary = stringResource(
                    if (wifiActive) R.string.hotspot_toggle_wifi_on else R.string.hotspot_toggle_wifi_off
                ),
                checked = wifiActive,
                onCheckedChange = onToggleWifi,
                icon = R.drawable.ic_symbol_wifi_tethering,
                busy = state.isTogglingWifi,
                titleStyle = MaterialTheme.typography.bodyLarge
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            // USB Tethering Switch
            InlineSwitchRow(
                title = stringResource(R.string.hotspot_toggle_usb_title),
                summary = stringResource(
                    if (state.usbTetheringActive) R.string.hotspot_toggle_usb_on else R.string.hotspot_toggle_usb_off
                ),
                checked = state.usbTetheringActive,
                onCheckedChange = onToggleUsb,
                icon = R.drawable.ic_symbol_lan,
                busy = state.isTogglingUsb,
                titleStyle = MaterialTheme.typography.bodyLarge
            )

            AnimatedVisibility(
                visible = state.tetheredInterfaces.isNotEmpty(),
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.tetheredInterfaces.forEach { entry ->
                            val radioInfos = if (entry.type == TetherType.WIFI) {
                                state.radioInfoByIface[entry.iface].orEmpty()
                            } else {
                                emptyList()
                            }
                            val label = buildString {
                                append(tetherTypeLabel(entry.type))
                                append(" · ")
                                append(entry.iface)
                                if (entry.type == TetherType.WIFI && radioInfos.isEmpty() && wifiStatus.hotspotBand != null) {
                                    append(" · ")
                                    append(wifiStatus.hotspotBand)
                                }
                                entry.ipv4Gateway?.let { append(" · $it") }
                            }
                            val gw = entry.ipv4Gateway
                            if (gw != null) {
                                AssistChip(
                                    onClick = { onCopyGateway(gw) },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                            radioInfos.forEach { info ->
                                val radioText = if (info.bandwidthMhz != null) {
                                    stringResource(
                                        R.string.hotspot_radio_info_bw,
                                        info.bandLabel,
                                        info.channel,
                                        info.bandwidthMhz
                                    )
                                } else {
                                    stringResource(
                                        R.string.hotspot_radio_info_no_bw,
                                        info.bandLabel,
                                        info.channel
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = radioText,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "↓ ${TrafficRateFormatter.formatTotalBytes(state.totalRxBytes)} · ${TrafficRateFormatter.formatSpeed(state.totalRxSpeedBps)}",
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
                                text = "↑ ${TrafficRateFormatter.formatTotalBytes(state.totalTxBytes)} · ${TrafficRateFormatter.formatSpeed(state.totalTxSpeedBps)}",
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

            AnimatedVisibility(
                visible = state.bpfOffloadEnabled && state.activePolicyCount > 0,
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.hotspot_bpf_offload_active_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            // SoftAP Config Summary
            val config = state.softApConfig
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.hotspot_config_summary_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = onShowQr, enabled = config != null) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_qr_code),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.hotspot_qr_btn))
                    }
                    TextButton(onClick = onEditConfig, enabled = config != null && !state.isSavingConfig) {
                        Text(stringResource(R.string.hotspot_config_edit_btn))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (config == null) {
                Text(
                    text = stringResource(R.string.hotspot_config_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val configuredChannels = config.channels
                        .filter { (band, ch) -> ch > 0 && band in config.bands }
                        .toSortedMap()
                        .values
                        .joinToString(" / ")
                    val summaryLine = buildString {
                        append(config.ssid)
                        append(" · ")
                        append(bandSummary(config.bands))
                        if (configuredChannels.isNotEmpty()) {
                            append(" · ")
                            append(stringResource(R.string.hotspot_config_channel_summary, configuredChannels))
                        }
                        append(" · ")
                        append(securityLabel(config.securityType))
                    }
                    Text(
                        text = summaryLine,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (config.securityType != SoftApConfig.SECURITY_OPEN && config.passphrase.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (showPassword) config.passphrase else "•".repeat(config.passphrase.length.coerceAtMost(12)),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clickable { showPassword = !showPassword }
                                    .padding(end = 4.dp)
                            )
                            IconButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    painterResource(
                                        if (showPassword) R.drawable.ic_symbol_visibility_off
                                        else R.drawable.ic_symbol_visibility
                                    ),
                                    contentDescription = stringResource(R.string.hotspot_cd_toggle_password),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onCopyPassword(config.passphrase) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_symbol_content_copy),
                                    contentDescription = stringResource(R.string.hotspot_cd_copy_password),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    val timeoutSummary = when {
                        !config.autoShutdownEnabled -> stringResource(R.string.hotspot_config_timeout_summary_off)
                        config.shutdownTimeoutMillis <= 0L -> stringResource(R.string.hotspot_config_timeout_summary_default)
                        else -> {
                            val mins = ((config.shutdownTimeoutMillis + 30_000L) / 60_000L).coerceAtLeast(1L).toInt()
                            stringResource(R.string.hotspot_config_timeout_summary_min, mins)
                        }
                    }
                    Text(
                        text = timeoutSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HotspotUpstreamCard(
    status: DualWifiStatus,
    channels: List<NetworkChannel>,
    state: HotspotManagementState,
    onOpenPicker: () -> Unit,
    onOpenFallbackPicker: () -> Unit,
    onToggleVpnKillSwitch: (Boolean) -> Unit
) {
    val selectedVpn = state.settings.vpnShareTarget
    val selectedVpnLabel = selectedVpn.takeIf { it.isNotBlank() }?.let { hotspotVpnShareLabel(it, channels) }
    val activeVpnLabel = state.vpnShareActiveIface?.let { hotspotVpnShareLabel(it, channels) }
    val vpnOnline = isHotspotVpnChannelOnline(selectedVpn, channels)
    val hotspotActive = status.isHotspotEnabled || state.tetheredInterfaces.isNotEmpty()
    val physicalFallbackLabel = hotspotUpstreamLabel(status.hotspotUpstreamTarget, channels)
    val vpnKillSwitchBlocking = state.vpnKillSwitchActive && selectedVpnLabel != null

    val hookError = status.hotspotHookState != HotspotHookState.LOADED
    val showHookError = hookError &&
        (selectedVpn.isBlank() || HotspotUpstreamPolicy.normalize(status.hotspotUpstreamTarget) != "default")
    val waitingMismatch = selectedVpn.isBlank() &&
        status.isHotspotEnabled &&
        status.hotspotHookState == HotspotHookState.LOADED &&
        isHotspotUpstreamWaiting(status.hotspotUpstreamTarget, status.hotspotUpstreamActive, channels)

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .animateContentSize(animationSpec = AppMotion.size),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.dual_wifi_hotspot_upstream_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.ui_hotspot_configured_upstream) + ": " +
                            (selectedVpnLabel ?: physicalFallbackLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    when {
                        state.settings.ipMode == HotspotIpMode.IPV6_ONLY && selectedVpnLabel != null -> {
                            Text(
                                text = stringResource(R.string.hotspot_ip_mode_vpn_paused_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        activeVpnLabel != null -> {
                            Text(
                                text = stringResource(R.string.hotspot_vpn_share_active_desc, activeVpnLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        vpnKillSwitchBlocking -> {
                            Text(
                                text = stringResource(R.string.hotspot_vpn_share_killswitch_active, selectedVpnLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        selectedVpnLabel != null && hotspotActive -> {
                            Text(
                                text = stringResource(
                                    R.string.hotspot_vpn_share_fallback_to_desc,
                                    selectedVpnLabel,
                                    physicalFallbackLabel
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        selectedVpnLabel != null && vpnOnline -> {
                            Text(
                                text = stringResource(R.string.hotspot_vpn_share_pending_desc, selectedVpnLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        selectedVpnLabel != null -> {
                            Text(
                                text = stringResource(R.string.hotspot_vpn_share_pending_offline_desc, selectedVpnLabel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        status.isHotspotEnabled && status.hotspotUpstreamActive != "none" -> {
                            Text(
                                text = stringResource(
                                    R.string.dual_wifi_hotspot_upstream_active,
                                    hotspotUpstreamLabel(status.hotspotUpstreamActive, channels)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                FilledTonalButton(onClick = onOpenPicker, enabled = !status.isHotspotSwitching) {
                    Text(stringResource(R.string.topology_action_hotspot_upstream))
                }
            }

            AnimatedVisibility(
                visible = selectedVpn.isNotBlank(),
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(10.dp))

                    InlineSwitchRow(
                        title = stringResource(R.string.hotspot_vpn_killswitch_title),
                        summary = stringResource(R.string.hotspot_vpn_killswitch_desc),
                        checked = state.settings.vpnKillSwitchEnabled,
                        onCheckedChange = onToggleVpnKillSwitch,
                        icon = R.drawable.ic_symbol_security
                    )

                    AnimatedVisibility(
                        visible = !state.settings.vpnKillSwitchEnabled,
                        enter = AppMotion.expand(),
                        exit = AppMotion.collapse()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.hotspot_vpn_fallback_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(R.string.hotspot_vpn_fallback_desc, physicalFallbackLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = onOpenFallbackPicker,
                                enabled = !status.isHotspotSwitching
                            ) {
                                Text(stringResource(R.string.ui_change))
                            }
                        }
                    }
                }
            }

            val currentWarnText = when {
                showHookError -> stringResource(
                    when (status.hotspotHookState) {
                        HotspotHookState.VERSION_MISMATCH -> R.string.dual_wifi_hotspot_upstream_hook_old
                        HotspotHookState.NOT_LOADED -> R.string.dual_wifi_hotspot_upstream_hook_warning
                        else -> R.string.dual_wifi_hotspot_upstream_hook_unknown
                    }
                )
                waitingMismatch -> stringResource(R.string.dual_wifi_hotspot_upstream_waiting)
                else -> null
            }
            var lastWarnText by remember { mutableStateOf("") }
            if (currentWarnText != null) {
                lastWarnText = currentWarnText
            }
            AnimatedVisibility(
                visible = currentWarnText != null,
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                ) {
                    Text(
                        text = currentWarnText ?: lastWarnText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedClientsCard(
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
private fun OfflinePoliciesCard(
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

@Composable
private fun SoftApConfigDialog(
    initial: SoftApConfig,
    capabilities: com.multiroute.hotspot.SoftApCapabilities,
    isWifiHotspotActive: Boolean,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (SoftApConfig, Boolean) -> Unit
) {
    var ssid by rememberSaveable { mutableStateOf(initial.ssid) }
    var passphrase by rememberSaveable { mutableStateOf(initial.passphrase) }
    var securityType by rememberSaveable { mutableIntStateOf(initial.securityType) }
    var bandSelection by rememberSaveable {
        mutableIntStateOf(
            when {
                initial.bands.size > 1 -> 99
                initial.bands.firstOrNull() == SoftApConfig.BAND_ANY_2_5 -> SoftApConfig.BAND_ANY_2_5
                initial.bands.firstOrNull() == SoftApConfig.BAND_5GHZ -> SoftApConfig.BAND_5GHZ
                else -> SoftApConfig.BAND_2GHZ
            }
        )
    }
    var channel24 by rememberSaveable {
        mutableIntStateOf(initial.channels[SoftApConfig.BAND_2GHZ] ?: SoftApConfig.CHANNEL_AUTO)
    }
    var channel5 by rememberSaveable {
        mutableIntStateOf(initial.channels[SoftApConfig.BAND_5GHZ] ?: SoftApConfig.CHANNEL_AUTO)
    }
    var hiddenSsid by rememberSaveable { mutableStateOf(initial.hiddenSsid) }
    var autoShutdown by rememberSaveable { mutableStateOf(initial.autoShutdownEnabled) }
    val presetMinutes = remember { listOf(-1, 5, 10, 15, 30, 60) }
    var timeoutMode by rememberSaveable {
        mutableIntStateOf(
            when {
                initial.shutdownTimeoutMillis <= 0L -> -1
                else -> {
                    val mins = ((initial.shutdownTimeoutMillis + 30_000L) / 60_000L).coerceAtLeast(1L).toInt()
                    if (mins in presetMinutes && mins * 60_000L == initial.shutdownTimeoutMillis) mins else -2
                }
            }
        )
    }
    var customTimeoutText by rememberSaveable {
        mutableStateOf(
            if (initial.shutdownTimeoutMillis > 0L) {
                ((initial.shutdownTimeoutMillis + 30_000L) / 60_000L).coerceAtLeast(1L).toString()
            } else {
                "10"
            }
        )
    }
    val customTimeoutValue = customTimeoutText.toIntOrNull()
    val customTimeoutValid = !autoShutdown || timeoutMode != -2 ||
        (customTimeoutValue != null && customTimeoutValue in SoftApConfig.MIN_SHUTDOWN_TIMEOUT_MINUTES..SoftApConfig.MAX_SHUTDOWN_TIMEOUT_MINUTES)
    var maxClientsText by rememberSaveable { mutableStateOf(initial.maxNumberOfClients.toString()) }
    val maxClientsValue = maxClientsText.toIntOrNull()
    val maxClientsValid = maxClientsValue != null && maxClientsValue in 0..64
    val ssidValid = SoftApConfig.isValidSsid(ssid)
    val passphraseValid = SoftApConfig.isValidPassphrase(securityType, passphrase)
    var showEditPassphrase by rememberSaveable { mutableStateOf(false) }
    var restartAfterSave by rememberSaveable { mutableStateOf(true) }

    val securityOptions = buildList {
        add(SoftApConfig.SECURITY_OPEN to stringResource(R.string.hotspot_config_sec_open))
        add(SoftApConfig.SECURITY_WPA2_PSK to stringResource(R.string.hotspot_config_sec_wpa2))
        if (capabilities.wpa3Supported || initial.securityType == SoftApConfig.SECURITY_WPA3_SAE_TRANSITION) {
            add(SoftApConfig.SECURITY_WPA3_SAE_TRANSITION to stringResource(R.string.hotspot_config_sec_wpa3_trans))
        }
        if (capabilities.wpa3Supported || initial.securityType == SoftApConfig.SECURITY_WPA3_SAE) {
            add(SoftApConfig.SECURITY_WPA3_SAE to stringResource(R.string.hotspot_config_sec_wpa3))
        }
    }

    val bandOptions = buildList {
        add(SoftApConfig.BAND_2GHZ to stringResource(R.string.hotspot_config_band_24))
        add(SoftApConfig.BAND_5GHZ to stringResource(R.string.hotspot_config_band_5))
        add(SoftApConfig.BAND_ANY_2_5 to stringResource(R.string.hotspot_config_band_any_25))
        if (capabilities.bridgedApSupported || initial.bands.size > 1) {
            add(99 to stringResource(R.string.hotspot_config_band_bridged_25))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_config_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it },
                    label = { Text(stringResource(R.string.hotspot_config_ssid_label)) },
                    isError = !ssidValid,
                    supportingText = if (!ssidValid) {
                        { Text(stringResource(R.string.hotspot_config_ssid_error)) }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(stringResource(R.string.hotspot_config_security_label), style = MaterialTheme.typography.labelLarge)
                securityOptions.forEach { (secVal, secLabel) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(securityType == secVal, role = Role.RadioButton) { securityType = secVal }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = securityType == secVal, onClick = null)
                        Text(secLabel, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                if (securityType != SoftApConfig.SECURITY_OPEN) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.hotspot_config_passphrase_label)) },
                        isError = !passphraseValid,
                        supportingText = if (!passphraseValid) {
                            { Text(stringResource(R.string.hotspot_config_passphrase_error)) }
                        } else null,
                        visualTransformation = if (showEditPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEditPassphrase = !showEditPassphrase }) {
                                Icon(
                                    painterResource(
                                        if (showEditPassphrase) R.drawable.ic_symbol_visibility_off
                                        else R.drawable.ic_symbol_visibility
                                    ),
                                    contentDescription = stringResource(R.string.hotspot_cd_toggle_password)
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(stringResource(R.string.hotspot_config_band_label), style = MaterialTheme.typography.labelLarge)
                bandOptions.forEach { (bVal, bLabel) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(bandSelection == bVal, role = Role.RadioButton) { bandSelection = bVal }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = bandSelection == bVal, onClick = null)
                        Text(bLabel, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                val channels24List = remember(capabilities.supportedChannels24g) {
                    capabilities.supportedChannels24g.ifEmpty { (1..11).toList() }
                }
                val channels5List = remember(capabilities.supportedChannels5g) {
                    capabilities.supportedChannels5g.ifEmpty { listOf(36, 40, 44, 48, 149, 153, 157, 161, 165) }
                }
                when (bandSelection) {
                    SoftApConfig.BAND_2GHZ -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_label),
                            channels = channels24List,
                            selected = channel24,
                            markDfs = false,
                            onSelect = { channel24 = it }
                        )
                    }
                    SoftApConfig.BAND_5GHZ -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_label),
                            channels = channels5List,
                            selected = channel5,
                            markDfs = true,
                            onSelect = { channel5 = it }
                        )
                    }
                    99 -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_24_label),
                            channels = channels24List,
                            selected = channel24,
                            markDfs = false,
                            onSelect = { channel24 = it }
                        )
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_5_label),
                            channels = channels5List,
                            selected = channel5,
                            markDfs = true,
                            onSelect = { channel5 = it }
                        )
                    }
                    SoftApConfig.BAND_ANY_2_5 -> {
                        Text(
                            text = stringResource(R.string.hotspot_config_channel_any_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (bandSelection != SoftApConfig.BAND_ANY_2_5) {
                    val hintText = capabilities.countryCode?.let {
                        stringResource(R.string.hotspot_config_channel_hint_country, it)
                    } ?: stringResource(R.string.hotspot_config_channel_hint)
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = maxClientsText,
                    onValueChange = { input -> maxClientsText = input.filter { it.isDigit() } },
                    label = { Text(stringResource(R.string.hotspot_config_max_clients_label)) },
                    isError = !maxClientsValid,
                    supportingText = if (!maxClientsValid) {
                        { Text(stringResource(R.string.hotspot_config_max_clients_error)) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                InlineSwitchRow(
                    title = stringResource(R.string.hotspot_config_hidden_ssid),
                    checked = hiddenSsid,
                    onCheckedChange = { hiddenSsid = it },
                    icon = R.drawable.ic_symbol_visibility_off
                )

                InlineSwitchRow(
                    title = stringResource(R.string.hotspot_config_auto_shutdown),
                    checked = autoShutdown,
                    onCheckedChange = { autoShutdown = it },
                    icon = R.drawable.ic_symbol_timer
                )

                if (autoShutdown) {
                    Text(
                        text = stringResource(R.string.hotspot_config_timeout_label),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presetMinutes.forEach { preset ->
                            val label = if (preset == -1) {
                                stringResource(R.string.hotspot_config_timeout_default)
                            } else {
                                stringResource(R.string.hotspot_config_timeout_minutes, preset)
                            }
                            FilterChip(
                                selected = timeoutMode == preset,
                                onClick = { timeoutMode = preset },
                                label = { Text(label) }
                            )
                        }
                        FilterChip(
                            selected = timeoutMode == -2,
                            onClick = { timeoutMode = -2 },
                            label = { Text(stringResource(R.string.hotspot_config_timeout_custom)) }
                        )
                    }
                    if (timeoutMode == -2) {
                        OutlinedTextField(
                            value = customTimeoutText,
                            onValueChange = { input -> customTimeoutText = input.filter { it.isDigit() } },
                            label = { Text(stringResource(R.string.hotspot_config_timeout_custom_label)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = !customTimeoutValid,
                            supportingText = if (!customTimeoutValid) {
                                { Text(stringResource(R.string.hotspot_config_timeout_error)) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (isWifiHotspotActive) {
                    InlineSwitchRow(
                        title = stringResource(R.string.hotspot_config_restart_after_save),
                        checked = restartAfterSave,
                        onCheckedChange = { restartAfterSave = it },
                        icon = R.drawable.ic_symbol_refresh
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving && ssidValid && passphraseValid && customTimeoutValid && maxClientsValid,
                onClick = {
                    val bands = when (bandSelection) {
                        99 -> if (initial.bands.size > 1) initial.bands else listOf(SoftApConfig.BAND_2GHZ, SoftApConfig.BAND_5GHZ)
                        SoftApConfig.BAND_ANY_2_5 -> listOf(SoftApConfig.BAND_ANY_2_5)
                        SoftApConfig.BAND_5GHZ -> listOf(SoftApConfig.BAND_5GHZ)
                        else -> listOf(SoftApConfig.BAND_2GHZ)
                    }
                    val resolvedTimeoutMillis = when {
                        !autoShutdown -> initial.shutdownTimeoutMillis
                        timeoutMode == -1 -> SoftApConfig.DEFAULT_SHUTDOWN_TIMEOUT_MILLIS
                        timeoutMode > 0 -> timeoutMode * 60_000L
                        else -> (customTimeoutText.toLongOrNull() ?: 10L) * 60_000L
                    }
                    val channelsMap = when (bandSelection) {
                        99 -> mapOf(
                            SoftApConfig.BAND_2GHZ to channel24,
                            SoftApConfig.BAND_5GHZ to channel5
                        )
                        SoftApConfig.BAND_ANY_2_5 -> mapOf(SoftApConfig.BAND_ANY_2_5 to SoftApConfig.CHANNEL_AUTO)
                        SoftApConfig.BAND_5GHZ -> mapOf(SoftApConfig.BAND_5GHZ to channel5)
                        else -> mapOf(SoftApConfig.BAND_2GHZ to channel24)
                    }
                    onSave(
                        initial.copy(
                            ssid = ssid,
                            passphrase = if (securityType == SoftApConfig.SECURITY_OPEN) "" else passphrase,
                            securityType = securityType,
                            bands = bands,
                            channels = channelsMap,
                            hiddenSsid = hiddenSsid,
                            autoShutdownEnabled = autoShutdown,
                            shutdownTimeoutMillis = resolvedTimeoutMillis,
                            maxNumberOfClients = maxClientsText.toIntOrNull()?.coerceIn(0, 64) ?: 0
                        ),
                        isWifiHotspotActive && restartAfterSave
                    )
                }
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HotspotClientActionSheet(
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

@Composable
private fun SoftApQrDialog(
    config: SoftApConfig,
    onCopyPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val qrMatrix = remember(config.ssid, config.passphrase, config.securityType, config.hiddenSsid) {
        runCatching { WifiQrEncoder.encodeQr(WifiQrEncoder.buildWifiPayload(config)) }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_qr_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (qrMatrix != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        tonalElevation = 0.dp
                    ) {
                        Canvas(
                            modifier = Modifier
                                .padding(14.dp)
                                .size(210.dp)
                        ) {
                            val totalModules = qrMatrix.size + 8 // 4-module quiet zone on each side
                            val cellSize = size.width / totalModules.toFloat()
                            for (y in 0 until qrMatrix.size) {
                                for (x in 0 until qrMatrix.size) {
                                    if (qrMatrix[x, y]) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset((x + 4) * cellSize, (y + 4) * cellSize),
                                            size = Size(cellSize + 0.5f, cellSize + 0.5f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "${config.ssid} · ${securityLabel(config.securityType)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.hotspot_qr_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = if (config.securityType != SoftApConfig.SECURITY_OPEN && config.passphrase.isNotEmpty()) {
            {
                TextButton(onClick = { onCopyPassword(config.passphrase) }) {
                    Text(stringResource(R.string.hotspot_cd_copy_password))
                }
            }
        } else null
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HotspotAdvancedCard(
    state: HotspotManagementState,
    onOpenIpModePicker: () -> Unit,
    onToggleStats: (Boolean) -> Unit,
    onToggleIsolation: (Boolean) -> Unit,
    onToggleFixedTtl: (Boolean) -> Unit
) {
    val isIpv6Only = state.settings.ipMode == HotspotIpMode.IPV6_ONLY
    val ttlEnabled = state.ttlTargetSupported && !isIpv6Only
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SettingsSectionLabel(R.string.hotspot_advanced_title)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            SegmentedListItem(
                onClick = onOpenIpModePicker,
                verticalAlignment = Alignment.CenterVertically,
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 4),
                colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                leadingContent = {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_public),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                },
                content = {
                    Text(
                        text = stringResource(R.string.hotspot_ip_mode_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                    )
                },
                supportingContent = {
                    Text(
                        text = ipModeDesc(state.settings.ipMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = ipModeShortLabel(state.settings.ipMode),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_chevron_right),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            )
            SegmentedSwitchItem(
                title = stringResource(R.string.hotspot_stats_toggle_title),
                summary = stringResource(R.string.hotspot_stats_toggle_desc),
                checked = state.settings.clientStatsEnabled,
                onCheckedChange = onToggleStats,
                icon = R.drawable.ic_symbol_bar_chart,
                index = 1,
                count = 4
            )
            SegmentedSwitchItem(
                title = stringResource(R.string.hotspot_isolation_toggle_title),
                summary = stringResource(R.string.hotspot_isolation_toggle_desc),
                checked = state.settings.clientIsolationEnabled,
                onCheckedChange = onToggleIsolation,
                icon = R.drawable.ic_symbol_security,
                index = 2,
                count = 4
            )
            SegmentedSwitchItem(
                title = stringResource(R.string.hotspot_ttl_toggle_title),
                summary = stringResource(
                    when {
                        !state.ttlTargetSupported -> R.string.hotspot_ttl_unsupported_desc
                        isIpv6Only -> R.string.hotspot_ttl_ipv6_only_desc
                        else -> R.string.hotspot_ttl_toggle_desc
                    }
                ),
                checked = state.settings.fixedTtlEnabled && ttlEnabled,
                enabled = ttlEnabled,
                onCheckedChange = onToggleFixedTtl,
                icon = R.drawable.ic_symbol_tune,
                index = 3,
                count = 4
            )
        }
    }
}

@Composable
private fun ChannelChipPicker(
    label: String,
    channels: List<Int>,
    selected: Int,
    markDfs: Boolean,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selected == SoftApConfig.CHANNEL_AUTO,
                onClick = { onSelect(SoftApConfig.CHANNEL_AUTO) },
                label = { Text(stringResource(R.string.hotspot_config_channel_auto)) }
            )
            channels.forEach { ch ->
                val chipText = if (markDfs && SoftApConfig.isDfsChannel5g(ch)) {
                    stringResource(R.string.hotspot_config_channel_dfs_suffix, ch)
                } else {
                    ch.toString()
                }
                FilterChip(
                    selected = selected == ch,
                    onClick = { onSelect(ch) },
                    label = { Text(chipText) }
                )
            }
        }
    }
}

@Composable
private fun HotspotIpModeDialog(
    currentMode: HotspotIpMode,
    onSelect: (HotspotIpMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_ip_mode_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HotspotIpMode.entries.forEach { mode ->
                    val selected = mode == currentMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected, role = Role.RadioButton) { onSelect(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(
                            modifier = Modifier.padding(start = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = ipModeTitle(mode),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = ipModeDesc(mode),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.hotspot_ip_mode_reconnect_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
private fun ipModeTitle(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> stringResource(R.string.hotspot_ip_mode_dual)
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6)
}

@Composable
private fun ipModeShortLabel(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> "IPv4 + IPv6"
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6_short)
}

@Composable
private fun ipModeDesc(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> stringResource(R.string.hotspot_ip_mode_dual_desc)
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4_desc)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6_desc)
}

@Composable
private fun tetherTypeLabel(type: TetherType): String = when (type) {
    TetherType.WIFI -> stringResource(R.string.hotspot_tether_type_wifi)
    TetherType.USB -> stringResource(R.string.hotspot_tether_type_usb)
    TetherType.BLUETOOTH -> stringResource(R.string.hotspot_tether_type_bt)
    TetherType.ETHERNET -> stringResource(R.string.hotspot_tether_type_eth)
}

@Composable
private fun securityLabel(securityType: Int): String = when (securityType) {
    SoftApConfig.SECURITY_OPEN -> stringResource(R.string.hotspot_config_sec_open)
    SoftApConfig.SECURITY_WPA3_SAE_TRANSITION -> stringResource(R.string.hotspot_config_sec_wpa3_trans)
    SoftApConfig.SECURITY_WPA3_SAE -> stringResource(R.string.hotspot_config_sec_wpa3)
    else -> stringResource(R.string.hotspot_config_sec_wpa2)
}

private fun bandSummary(bands: List<Int>): String = when {
    bands.size > 1 -> "2.4 + 5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_ANY_2_5 -> "2.4 / 5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_5GHZ -> "5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_6GHZ -> "6 GHz"
    else -> "2.4 GHz"
}
