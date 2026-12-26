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

internal fun copyTextToClipboard(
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
internal fun ipModeTitle(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> stringResource(R.string.hotspot_ip_mode_dual)
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6)
}

@Composable
internal fun ipModeShortLabel(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> "IPv4 + IPv6"
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6_short)
}

@Composable
internal fun ipModeDesc(mode: HotspotIpMode): String = when (mode) {
    HotspotIpMode.DUAL_STACK -> stringResource(R.string.hotspot_ip_mode_dual_desc)
    HotspotIpMode.IPV4_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv4_desc)
    HotspotIpMode.IPV6_ONLY -> stringResource(R.string.hotspot_ip_mode_ipv6_desc)
}

@Composable
internal fun tetherTypeLabel(type: TetherType): String = when (type) {
    TetherType.WIFI -> stringResource(R.string.hotspot_tether_type_wifi)
    TetherType.USB -> stringResource(R.string.hotspot_tether_type_usb)
    TetherType.BLUETOOTH -> stringResource(R.string.hotspot_tether_type_bt)
    TetherType.ETHERNET -> stringResource(R.string.hotspot_tether_type_eth)
}

@Composable
internal fun securityLabel(securityType: Int): String = when (securityType) {
    SoftApConfig.SECURITY_OPEN -> stringResource(R.string.hotspot_config_sec_open)
    SoftApConfig.SECURITY_WPA3_SAE_TRANSITION -> stringResource(R.string.hotspot_config_sec_wpa3_trans)
    SoftApConfig.SECURITY_WPA3_SAE -> stringResource(R.string.hotspot_config_sec_wpa3)
    else -> stringResource(R.string.hotspot_config_sec_wpa2)
}

internal fun bandSummary(bands: List<Int>): String = when {
    bands.size > 1 -> "2.4 + 5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_ANY_2_5 -> "2.4 / 5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_5GHZ -> "5 GHz"
    bands.firstOrNull() == SoftApConfig.BAND_6GHZ -> "6 GHz"
    else -> "2.4 GHz"
}
