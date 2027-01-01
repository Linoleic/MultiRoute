package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle
import com.multiroute.ui.common.SegmentedSwitchItem

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.multiroute.theme.AppMotion
import com.multiroute.util.NetworkUtils
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.multiroute.BuildConfig
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.BackgroundKeepAlivePolicy
import com.multiroute.util.CaptivePortalPolicy
import com.multiroute.util.CgroupHookEvidence
import com.multiroute.util.Ipv6DnsMode
import com.multiroute.util.ModuleStatus
import com.multiroute.util.OemBackgroundGuide
import com.multiroute.util.SocketEvidence
import com.multiroute.util.SuHelper
import com.multiroute.util.TransparentProxyDiagnostics
import com.multiroute.util.UpdateChecker
import kotlinx.coroutines.launch


internal data class DetectionSectionLayout(
    val holdOffIndex: Int?,
    val probeInternetIndex: Int?,
    val autoProbeIndex: Int,
    val captivePortalIndex: Int,
    val count: Int
)

internal fun computeDetectionSectionLayout(
    showHoldOff: Boolean,
    showProbeInternet: Boolean
): DetectionSectionLayout {
    var next = 0
    val holdOff = if (showHoldOff) next++ else null
    val probeInternet = if (showProbeInternet) next++ else null
    val autoProbe = next++
    val captivePortal = next++
    return DetectionSectionLayout(holdOff, probeInternet, autoProbe, captivePortal, next)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BackgroundKeepAliveCard(
    isRootGranted: Boolean,
    index: Int,
    count: Int
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(BackgroundKeepAlivePolicy.inspect(context)) }
    var applying by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        status = BackgroundKeepAlivePolicy.inspect(context)
    }

    val statusTextRes = when {
        status.backgroundRestricted -> R.string.settings_bg_keepalive_restricted
        !status.ignoringBatteryOptimizations -> R.string.settings_bg_keepalive_warning
        else -> R.string.settings_bg_keepalive_ok
    }
    val statusColor = when {
        status.needsAttention -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val oemHintRes = when (status.oemGuide) {
        OemBackgroundGuide.COLOROS -> R.string.settings_bg_keepalive_hint_coloros
        OemBackgroundGuide.HYPEROS -> R.string.settings_bg_keepalive_hint_hyperos
        OemBackgroundGuide.ORIGINOS -> R.string.settings_bg_keepalive_hint_originos
        OemBackgroundGuide.GENERIC -> null
    }

    Surface(
        shape = ListItemDefaults.segmentedShapes(index = index, count = count).shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_power_settings_new),
                    contentDescription = null,
                    tint = if (status.needsAttention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp).size(22.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_bg_keepalive_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                    )
                    Text(
                        text = stringResource(statusTextRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor
                    )
                    if (oemHintRes != null) {
                        Text(
                            text = stringResource(oemHintRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 38.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (status.needsAttention && isRootGranted) {
                    FilledTonalButton(
                        enabled = !applying,
                        onClick = {
                            applying = true
                            scope.launch {
                                val ok = SuHelper.addSelfToBatteryWhitelist(context)
                                status = BackgroundKeepAlivePolicy.inspect(context)
                                applying = false
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        if (ok) R.string.settings_bg_keepalive_whitelist_ok
                                        else R.string.settings_bg_keepalive_whitelist_failed
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Text(stringResource(R.string.settings_bg_keepalive_whitelist_action))
                    }
                }
                if (status.needsAttention) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(BackgroundKeepAlivePolicy.buildAppDetailsIntent(context.packageName))
                            }
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_bg_keepalive_open_app_info))
                    }
                } else {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(BackgroundKeepAlivePolicy.buildAppDetailsIntent(context.packageName))
                            }
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_bg_keepalive_open_app_info))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NetworkSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SettingsSectionLabel(com.multiroute.R.string.settings_connection_keepalive)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.settings_keep_cellular),
                summary = stringResource(
                    if (uiState.supportsCellularData) com.multiroute.R.string.settings_keep_cellular_desc
                    else com.multiroute.R.string.settings_cellular_unsupported
                ),
                checked = uiState.isMobileDataAlwaysOn,
                enabled = uiState.supportsCellularData,
                icon = R.drawable.ic_symbol_signal_cellular_alt,
                index = 0,
                count = 2,
                onCheckedChange = { viewModel.toggleMobileDataAlwaysOn() }
            )
            BackgroundKeepAliveCard(
                isRootGranted = uiState.isRootGranted,
                index = 1,
                count = 2
            )
        }

        Spacer(Modifier.height(4.dp))
        SettingsSectionLabel(com.multiroute.R.string.settings_routing_behavior)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.routing_pause_global_title),
                summary = stringResource(com.multiroute.R.string.routing_pause_global_hint),
                checked = uiState.routingPaused,
                icon = R.drawable.ic_symbol_pause_circle,
                destructive = true,
                index = 0,
                count = 3,
                onCheckedChange = { viewModel.setRoutingPaused(it) }
            )

            val ipv6Caps = uiState.diagnosticInfo?.ipv6Capabilities
            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.settings_dns_redirect),
                summary = stringResource(com.multiroute.R.string.settings_dns_redirect_desc),
                checked = uiState.isDnsFollowsChannel,
                icon = R.drawable.ic_symbol_dns,
                index = 1,
                count = 3,
                onCheckedChange = { viewModel.toggleDnsFollowsChannel() },
                supportingExtra = if (uiState.isDnsFollowsChannel && ipv6Caps != null && ipv6Caps.probed) {
                    {
                        val statusRes = when (ipv6Caps.primaryDnsMode) {
                            Ipv6DnsMode.DNAT_L1 -> R.string.settings_dns_ipv6_l1
                            Ipv6DnsMode.FILTER_REJECT_L2 -> R.string.settings_dns_ipv6_l2
                            Ipv6DnsMode.RULE_UNREACHABLE_L3 -> R.string.settings_dns_ipv6_l3
                            Ipv6DnsMode.UNAVAILABLE -> R.string.settings_dns_ipv6_unavailable
                        }
                        Text(
                            text = stringResource(statusRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    null
                }
            )

            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.settings_auto_failover),
                summary = stringResource(com.multiroute.R.string.settings_auto_failover_desc),
                checked = uiState.isAutoFailoverEnabled,
                icon = R.drawable.ic_symbol_alt_route,
                index = 2,
                count = 3,
                onCheckedChange = { viewModel.toggleAutoFailover() }
            )
        }

        Spacer(Modifier.height(4.dp))
        SettingsSectionLabel(com.multiroute.R.string.settings_detection_parameters)
        val showHoldOff = uiState.isAutoFailoverEnabled || uiState.scenarioProfiles.isNotEmpty()
        val showProbeInternet = uiState.isAutoFailoverEnabled
        val layout = computeDetectionSectionLayout(
            showHoldOff = showHoldOff,
            showProbeInternet = showProbeInternet
        )
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            AnimatedVisibility(
                visible = showHoldOff,
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                Surface(
                    shape = ListItemDefaults.segmentedShapes(
                        index = layout.holdOffIndex ?: 0,
                        count = layout.count
                    ).shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_timer),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        com.multiroute.R.string.settings_failover_holdoff,
                                        uiState.failoverHoldOffSeconds
                                    ),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                                )
                                Text(
                                    text = stringResource(com.multiroute.R.string.settings_failover_holdoff_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        val holdOffOptions = listOf(1, 2, 3, 5, 8)
                        val toggleColors = ToggleButtonDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        val leadingShapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                        val middleShapes = ButtonGroupDefaults.connectedMiddleButtonShapes()
                        val trailingShapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                        ButtonGroup(
                            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                        ) {
                            holdOffOptions.forEachIndexed { index, secs ->
                                val shapes = when (index) {
                                    0 -> leadingShapes
                                    holdOffOptions.lastIndex -> trailingShapes
                                    else -> middleShapes
                                }
                                customItem(
                                    buttonGroupContent = {
                                        ToggleButton(
                                            checked = uiState.failoverHoldOffSeconds == secs,
                                            onCheckedChange = { viewModel.updateFailoverHoldOffSeconds(secs) },
                                            modifier = Modifier.weight(1f),
                                            shapes = shapes,
                                            colors = toggleColors
                                        ) {
                                            Text("${secs}s")
                                        }
                                    },
                                    menuContent = {
                                        DropdownMenuItem(
                                            text = { Text("${secs}s") },
                                            onClick = { viewModel.updateFailoverHoldOffSeconds(secs) }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showProbeInternet,
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                SegmentedSwitchItem(
                    title = stringResource(com.multiroute.R.string.settings_failover_probe_internet),
                    summary = stringResource(com.multiroute.R.string.settings_failover_probe_internet_desc),
                    checked = uiState.isFailoverProbeInternet,
                    icon = R.drawable.ic_symbol_public,
                    index = layout.probeInternetIndex ?: 0,
                    count = layout.count,
                    onCheckedChange = { viewModel.toggleFailoverProbeInternet() }
                )
            }

            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.settings_health_auto_probe),
                summary = stringResource(com.multiroute.R.string.settings_health_auto_probe_desc),
                checked = uiState.isChannelHealthAutoProbeEnabled,
                icon = R.drawable.ic_symbol_speed,
                index = layout.autoProbeIndex,
                count = layout.count,
                onCheckedChange = { viewModel.toggleChannelHealthAutoProbe() }
            )

            CaptivePortalSettingRow(
                uiState = uiState,
                viewModel = viewModel,
                index = layout.captivePortalIndex,
                count = layout.count
            )
        }
    }
}

@Composable
internal fun TestNodeSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    // 公网出口测试设置
    val context = LocalContext.current
    val vpnEffective = uiState.testServerConfig.effectiveForChannel(isVpn = true)
    val (probeLabel, probeDetail) = appProbeSummary(
        context = context,
        savedProbe = uiState.failoverProbeUrl,
        cpState = uiState.captivePortalState
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(com.multiroute.R.string.settings_egress),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )

            TestNodeSettingRow(
                label = stringResource(com.multiroute.R.string.test_server_tab_direct),
                value = uiState.testServerConfig.displayName(context),
                detail = uiState.testServerConfig.activeUrl,
                isMonoDetail = true,
                onClick = { viewModel.openTestServerDialog(TestServerDialogTab.DIRECT) }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            TestNodeSettingRow(
                label = stringResource(com.multiroute.R.string.test_server_tab_vpn),
                value = uiState.testServerConfig.vpnDisplayName(context),
                detail = vpnEffective.activeUrl,
                isMonoDetail = true,
                onClick = { viewModel.openTestServerDialog(TestServerDialogTab.VPN) }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            TestNodeSettingRow(
                label = stringResource(com.multiroute.R.string.settings_failover_probe_url_title),
                value = probeLabel,
                detail = probeDetail,
                isMonoDetail = false,
                onClick = { viewModel.openTestServerDialog(TestServerDialogTab.PROBE_204) }
            )

            Text(
                text = stringResource(com.multiroute.R.string.ui_test_server_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun TestNodeSettingRow(
    label: String,
    value: String,
    detail: String,
    isMonoDetail: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (isMonoDetail) FontFamily.Monospace else null,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_symbol_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.outline
        )
    }
}

internal fun appProbeSummary(
    context: android.content.Context,
    savedProbe: String,
    cpState: CaptivePortalPolicy.SystemCaptivePortalState
): Pair<String, String> {
    val trimmed = savedProbe.trim()
    val label = when {
        trimmed.isEmpty() -> context.getString(com.multiroute.R.string.settings_app_probe_mode_builtin)
        trimmed == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ->
            context.getString(com.multiroute.R.string.settings_app_probe_mode_follow_cp)
        else -> {
            val matched = CaptivePortalPolicy.Preset.entries.firstOrNull {
                it != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT &&
                    (it.httpUrl.equals(trimmed, ignoreCase = true) ||
                        it.httpsUrl.equals(trimmed, ignoreCase = true))
            }
            when (matched) {
                CaptivePortalPolicy.Preset.MIUI -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_miui)
                CaptivePortalPolicy.Preset.HUAWEI -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_huawei)
                CaptivePortalPolicy.Preset.VIVO -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_vivo)
                CaptivePortalPolicy.Preset.CLOUDFLARE -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_cloudflare)
                CaptivePortalPolicy.Preset.GOOGLE -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_google)
                else -> context.getString(com.multiroute.R.string.settings_captive_portal_preset_custom)
            }
        }
    }
    val detail = when {
        trimmed.isEmpty() -> context.getString(com.multiroute.R.string.settings_failover_probe_url_default)
        trimmed == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ->
            cpState.effectiveUrl().ifBlank { context.getString(com.multiroute.R.string.settings_captive_portal_preset_default) }
        else -> trimmed
    }
    return label to detail
}
@Composable
private fun captivePortalPresetLabel(preset: CaptivePortalPolicy.Preset): String = when (preset) {
    CaptivePortalPolicy.Preset.SYSTEM_DEFAULT ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_default)
    CaptivePortalPolicy.Preset.MIUI ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_miui)
    CaptivePortalPolicy.Preset.HUAWEI ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_huawei)
    CaptivePortalPolicy.Preset.VIVO ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_vivo)
    CaptivePortalPolicy.Preset.CLOUDFLARE ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_cloudflare)
    CaptivePortalPolicy.Preset.GOOGLE ->
        stringResource(com.multiroute.R.string.settings_captive_portal_preset_google)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CaptivePortalSettingRow(
    uiState: MainUiState,
    viewModel: MainScreenViewModel,
    index: Int,
    count: Int
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var showCaptivePortalDialog by remember { mutableStateOf(false) }
    val cpState = uiState.captivePortalState
    val detectedPreset = cpState.detectPreset()
    val cpSummaryText = detectedPreset?.let { captivePortalPresetLabel(it) }
        ?: stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom)
    val effectiveCpUrl = cpState.effectiveUrl()

    SegmentedListItem(
        onClick = { showCaptivePortalDialog = true },
        enabled = uiState.isRootGranted,
        verticalAlignment = Alignment.CenterVertically,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_symbol_captive_portal),
                contentDescription = null,
                tint = if (uiState.isRootGranted) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                modifier = Modifier.size(22.dp)
            )
        },
        content = {
            Text(
                text = stringResource(com.multiroute.R.string.settings_captive_portal_title),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
            )
        },
        supportingContent = if (effectiveCpUrl.isNotBlank()) {
            {
                Text(
                    text = effectiveCpUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            null
        },
        trailingContent = {
            Text(
                text = cpSummaryText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    )

    if (showCaptivePortalDialog) {
        var customExpanded by remember(showCaptivePortalDialog) {
            mutableStateOf(detectedPreset == null)
        }
        var customInput by remember(showCaptivePortalDialog) {
            mutableStateOf(if (detectedPreset == null) cpState.summaryUrl() else "")
        }
        var customError by remember(showCaptivePortalDialog) { mutableStateOf(false) }

        val probeableChannels = remember(uiState.channels) {
            uiState.channels.filterNot { it.isHotspot }
        }
        var selectedProbeIface by remember(showCaptivePortalDialog, probeableChannels) {
            mutableStateOf(
                probeableChannels.firstOrNull { it.isDefault && !it.isVpn }?.interfaceName
                    ?: probeableChannels.firstOrNull { !it.isVpn }?.interfaceName
                    ?: probeableChannels.firstOrNull()?.interfaceName
            )
        }
        var isProbingCp by remember(showCaptivePortalDialog) { mutableStateOf(false) }
        var cpProbeResults by remember(showCaptivePortalDialog) {
            mutableStateOf<Map<String, CaptivePortalPolicy.CaptivePortalProbeResult>>(emptyMap())
        }

        fun runMultiCpProbe() {
            if (isProbingCp) return
            val targets = buildList {
                val sysHttp = cpState.systemDefaultHttpUrl.ifBlank { null }
                val sysHttps = cpState.systemDefaultHttpsUrl.ifBlank { null }
                if (sysHttp != null || sysHttps != null) {
                    add(
                        CaptivePortalPolicy.CaptivePortalProbeTarget(
                            id = CaptivePortalPolicy.Preset.SYSTEM_DEFAULT.id,
                            httpUrl = sysHttp,
                            httpsUrl = sysHttps
                        )
                    )
                }
                CaptivePortalPolicy.Preset.entries
                    .filter { it != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT }
                    .forEach { preset ->
                        add(
                            CaptivePortalPolicy.CaptivePortalProbeTarget(
                                id = preset.id,
                                httpUrl = preset.httpUrl,
                                httpsUrl = preset.httpsUrl
                            )
                        )
                    }
                val customCandidate = customInput.trim().ifBlank {
                    if (detectedPreset == null) cpState.summaryUrl() else ""
                }
                CaptivePortalPolicy.validateCustomUrl(customCandidate)?.let { validCustom ->
                    val (httpUrl, httpsUrl, _) = CaptivePortalPolicy.deriveEndpointsForCustomUrl(validCustom)
                    add(
                        CaptivePortalPolicy.CaptivePortalProbeTarget(
                            id = "custom",
                            httpUrl = httpUrl,
                            httpsUrl = httpsUrl
                        )
                    )
                }
            }
            isProbingCp = true
            cpProbeResults = emptyMap()
            coroutineScope.launch {
                try {
                    NetworkUtils.probeCaptivePortalEndpoints(
                        context = context,
                        channelInterfaceName = selectedProbeIface,
                        targets = targets,
                        onEachResult = { res ->
                            cpProbeResults = cpProbeResults + (res.targetId to res)
                        }
                    )
                } finally {
                    isProbingCp = false
                }
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showCaptivePortalDialog = false },
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
            ),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(com.multiroute.R.string.settings_captive_portal_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = stringResource(com.multiroute.R.string.settings_captive_portal_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (probeableChannels.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(com.multiroute.R.string.settings_captive_portal_probe_channel_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = { runMultiCpProbe() },
                            enabled = !isProbingCp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            if (isProbingCp) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(com.multiroute.R.string.settings_captive_portal_probe_running),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_network_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (cpProbeResults.isEmpty()) com.multiroute.R.string.settings_captive_portal_probe_run
                                        else com.multiroute.R.string.settings_captive_portal_probe_rerun
                                    ),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        probeableChannels.forEach { ch ->
                            FilterChip(
                                selected = selectedProbeIface == ch.interfaceName,
                                onClick = {
                                    if (!isProbingCp && selectedProbeIface != ch.interfaceName) {
                                        selectedProbeIface = ch.interfaceName
                                        cpProbeResults = emptyMap()
                                    }
                                },
                                label = {
                                    Text(
                                        text = NetworkUtils.channelLabel(context, ch),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }
                }

                fun copyCpUrl(url: String) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("MultiRoute Captive Portal", url))
                    Toast.makeText(
                        context,
                        context.getString(com.multiroute.R.string.test_server_url_copied),
                        Toast.LENGTH_SHORT
                    ).show()
                }

                CaptivePortalPolicy.Preset.entries.forEach { preset ->
                    val isSelected = !customExpanded && detectedPreset == preset
                    val presetUrl = if (preset == CaptivePortalPolicy.Preset.SYSTEM_DEFAULT) {
                        cpState.effectiveDefaultUrl().ifBlank { null }
                    } else {
                        preset.httpsUrl
                    }
                    val subtitle = if (preset == CaptivePortalPolicy.Preset.SYSTEM_DEFAULT) {
                        val defaultUrl = cpState.effectiveDefaultUrl()
                        if (defaultUrl.isNotBlank()) {
                            stringResource(com.multiroute.R.string.settings_captive_portal_detected_default, defaultUrl)
                        } else {
                            stringResource(com.multiroute.R.string.settings_captive_portal_detected_default_unknown)
                        }
                    } else {
                        preset.httpsUrl.orEmpty()
                    }
                    SelectableOptionCard(
                        title = captivePortalPresetLabel(preset),
                        subtitle = subtitle,
                        selected = isSelected,
                        onClick = {
                            viewModel.applyCaptivePortalPreset(preset)
                            showCaptivePortalDialog = false
                        },
                        copyUrl = presetUrl,
                        onCopyUrl = ::copyCpUrl,
                        isMonoSubtitle = preset != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT,
                        trailingContent = {
                            CaptivePortalProbeBadge(
                                result = cpProbeResults[preset.id],
                                isProbing = isProbingCp &&
                                    (preset != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT || cpState.effectiveDefaultUrl().isNotBlank())
                            )
                        }
                    )
                }

                val isCustomSelected = customExpanded || detectedPreset == null
                val collapsedCustomUrl = if (!customExpanded && detectedPreset == null) {
                    cpState.summaryUrl().ifBlank { null }
                } else null
                SelectableOptionCard(
                    title = stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom),
                    subtitle = if (!customExpanded) {
                        collapsedCustomUrl
                            ?: stringResource(com.multiroute.R.string.settings_captive_portal_custom_hint)
                    } else null,
                    selected = isCustomSelected,
                    onClick = { customExpanded = true },
                    copyUrl = collapsedCustomUrl,
                    onCopyUrl = ::copyCpUrl,
                    isMonoSubtitle = collapsedCustomUrl != null,
                    trailingContent = {
                        CaptivePortalProbeBadge(
                            result = cpProbeResults["custom"],
                            isProbing = false
                        )
                    },
                    extraContent = {
                        AnimatedVisibility(
                            visible = customExpanded,
                            enter = AppMotion.expand(),
                            exit = AppMotion.collapse()
                        ) {
                            OutlinedTextField(
                                value = customInput,
                                onValueChange = { value ->
                                    customInput = value.replace("\r", "").replace("\n", "")
                                    customError = false
                                },
                                singleLine = false,
                                minLines = 1,
                                maxLines = 3,
                                textStyle = MaterialTheme.typography.bodySmall,
                                isError = customError,
                                label = {
                                    Text(
                                        text = stringResource(com.multiroute.R.string.settings_captive_portal_custom_label),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = stringResource(com.multiroute.R.string.settings_captive_portal_custom_placeholder),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    )
                                },
                                supportingText = {
                                    Text(
                                        text = stringResource(
                                            if (customError) com.multiroute.R.string.settings_failover_probe_url_invalid
                                            else com.multiroute.R.string.settings_captive_portal_custom_hint
                                        )
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            )
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (customExpanded) {
                        TextButton(onClick = { showCaptivePortalDialog = false }) {
                            Text(stringResource(com.multiroute.R.string.ui_cancel))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            enabled = customInput.isNotBlank(),
                            onClick = {
                                if (viewModel.applyCustomCaptivePortalUrl(customInput)) {
                                    showCaptivePortalDialog = false
                                } else {
                                    customError = true
                                }
                            }
                        ) {
                            Text(stringResource(com.multiroute.R.string.ui_save_apply))
                        }
                    } else {
                        TextButton(onClick = { showCaptivePortalDialog = false }) {
                            Text(stringResource(com.multiroute.R.string.ui_close))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptivePortalProbeBadge(
    result: CaptivePortalPolicy.CaptivePortalProbeResult?,
    isProbing: Boolean
) {
    if (result == null) {
        if (isProbing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(11.dp), strokeWidth = 1.6.dp)
                Text(
                    text = stringResource(com.multiroute.R.string.settings_captive_portal_probe_running),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
        return
    }
    val summary = result.summaryStatus()
    val badgeColor = when (summary) {
        CaptivePortalPolicy.CaptivePortalProbeSummary.ALL_OK -> MaterialTheme.colorScheme.primary
        CaptivePortalPolicy.CaptivePortalProbeSummary.HTTP_ONLY,
        CaptivePortalPolicy.CaptivePortalProbeSummary.HTTPS_ONLY,
        CaptivePortalPolicy.CaptivePortalProbeSummary.PORTAL_DETECTED -> MaterialTheme.colorScheme.tertiary
        CaptivePortalPolicy.CaptivePortalProbeSummary.FAILED -> MaterialTheme.colorScheme.error
    }
    val text = when (summary) {
        CaptivePortalPolicy.CaptivePortalProbeSummary.ALL_OK ->
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_ok, result.bestRttMs ?: 1L)
        CaptivePortalPolicy.CaptivePortalProbeSummary.HTTP_ONLY ->
            stringResource(
                com.multiroute.R.string.settings_captive_portal_probe_http_only,
                result.http?.rttMs ?: 1L,
                formatSingleEndpointFailure(result.https)
            )
        CaptivePortalPolicy.CaptivePortalProbeSummary.HTTPS_ONLY ->
            stringResource(
                com.multiroute.R.string.settings_captive_portal_probe_https_only,
                result.https?.rttMs ?: 1L,
                formatSingleEndpointFailure(result.http)
            )
        CaptivePortalPolicy.CaptivePortalProbeSummary.PORTAL_DETECTED -> {
            val code = result.http?.takeIf { it.outcome == CaptivePortalPolicy.EndpointProbeOutcome.CAPTIVE_PORTAL }?.httpCode
                ?: result.https?.httpCode ?: 302
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_portal, code)
        }
        CaptivePortalPolicy.CaptivePortalProbeSummary.FAILED ->
            formatSingleEndpointFailure(result.https ?: result.http)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum"
        ),
        color = badgeColor,
        modifier = Modifier.padding(top = 2.dp)
    )
}

@Composable
private fun formatSingleEndpointFailure(res: CaptivePortalPolicy.SingleEndpointProbeResult?): String =
    when (res?.outcome) {
        CaptivePortalPolicy.EndpointProbeOutcome.CAPTIVE_PORTAL ->
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_portal, res.httpCode ?: 302)
        CaptivePortalPolicy.EndpointProbeOutcome.DNS_FAILED ->
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_dns_fail)
        CaptivePortalPolicy.EndpointProbeOutcome.UNREACHABLE ->
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_unreachable)
        CaptivePortalPolicy.EndpointProbeOutcome.HTTP_ERROR ->
            stringResource(com.multiroute.R.string.settings_captive_portal_probe_http_err, res.httpCode ?: 0)
        else -> stringResource(com.multiroute.R.string.settings_captive_portal_probe_timeout)
    }
