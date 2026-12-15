package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import com.multiroute.BuildConfig
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.CaptivePortalPolicy
import com.multiroute.util.CgroupHookEvidence
import com.multiroute.util.Ipv6DnsMode
import com.multiroute.util.ModuleStatus
import com.multiroute.util.SocketEvidence
import com.multiroute.util.SuHelper
import com.multiroute.util.TransparentProxyDiagnostics
import com.multiroute.util.UpdateChecker
import kotlinx.coroutines.launch

@Composable
internal fun ModuleDiagnosticsPanel(uiState: MainUiState, onProxyUpstream: () -> Unit) {
    val diag = uiState.diagnosticInfo
    var expanded by rememberSaveable { mutableStateOf(false) }
    Spacer(modifier = Modifier.height(4.dp))
    // 模块与路由核心诊断卡片
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_security),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(com.multiroute.R.string.ui_module_channel_state),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // 1. LSPosed 模块状态（精确：区分未激活 / hook 未就绪 / 旧版本待重启 / 记录过期）
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(com.multiroute.R.string.ui_module_state),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
                val moduleStatus = diag?.moduleStatus
                val indicator = moduleStateIndicator(moduleStatus)
                val statusTint = moduleIndicatorColor(indicator)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ModuleIndicatorIcon(indicator, Modifier.size(16.dp))
                    Text(
                        text = if (moduleStatus != null) {
                            SuHelper.moduleStatusLabel(androidx.compose.ui.platform.LocalContext.current, moduleStatus)
                        } else {
                            stringResource(com.multiroute.R.string.ui_checking_module)
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = statusTint
                        )
                    )
                }
                val statusDetail = diag?.moduleStatusDetail
                if (!statusDetail.isNullOrEmpty()) {
                    Text(
                        text = statusDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }

            // 2. Root 运行环境检测
            DiagnosticItem(
                label = stringResource(com.multiroute.R.string.settings_root_env),
                value = if (diag?.isRootGranted == true) stringResource(com.multiroute.R.string.diag_root_ready, diag.suVersion.ifEmpty { "KernelSU" }) else stringResource(com.multiroute.R.string.diag_root_missing)
            )

            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) com.multiroute.R.string.module_hide_details else com.multiroute.R.string.module_show_details))
            }
            AnimatedVisibility(expanded, enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 3. 内核策略路由生效规则统计
            DiagnosticItem(
                label = stringResource(com.multiroute.R.string.settings_kernel_rules),
                value = if ((diag?.kernelRulesCount ?: 0) > 0) stringResource(com.multiroute.R.string.diag_kernel_rules_on, diag?.kernelRulesCount ?: 0) else stringResource(com.multiroute.R.string.diag_kernel_rules_none)
            )

            // 4. 系统蜂窝首选 UID
            DiagnosticItem(
                label = stringResource(com.multiroute.R.string.settings_cellular_uids_2),
                value = diag?.mobileDataPreferredUids?.ifEmpty { stringResource(com.multiroute.R.string.diag_not_set) } ?: stringResource(com.multiroute.R.string.diag_not_set)
            )
            // 5. 热点上行 Hook 状态
            val hotspotStatus by com.multiroute.wifi.DualWifiManager.status.collectAsState()
            DiagnosticItem(
                label = stringResource(com.multiroute.R.string.settings_hotspot_hook_status),
                value = stringResource(when (hotspotStatus.hotspotHookState) {
                    com.multiroute.util.HotspotHookState.LOADED -> com.multiroute.R.string.dual_wifi_hotspot_upstream_hook_loaded
                    com.multiroute.util.HotspotHookState.VERSION_MISMATCH -> com.multiroute.R.string.diag_hotspot_hook_old
                    com.multiroute.util.HotspotHookState.NOT_LOADED -> com.multiroute.R.string.diag_hotspot_hook_not_loaded
                    com.multiroute.util.HotspotHookState.UNKNOWN -> com.multiroute.R.string.ui_unknown
                })
            )
            // 5b. VPN 增强 Hook 状态 (system_server)
            DiagnosticItem(
                label = stringResource(com.multiroute.R.string.settings_vpn_hook_status),
                value = if (diag != null) {
                    stringResource(
                        com.multiroute.R.string.diag_vpn_hook_summary,
                        if (diag.multiVpnHookReady == true) "✓" else "✗",
                        if (diag.vpnHideHookReady == true) "✓" else "✗"
                    )
                } else {
                    stringResource(com.multiroute.R.string.ui_unknown)
                }
            )
            // 6. IPv6 与 DNS 治理能力
            val ipv6Caps = diag?.ipv6Capabilities
            if (ipv6Caps != null && ipv6Caps.probed) {
                val modeLabel = stringResource(
                    when (ipv6Caps.primaryDnsMode) {
                        Ipv6DnsMode.DNAT_L1 -> R.string.ipv6_dns_mode_l1
                        Ipv6DnsMode.FILTER_REJECT_L2 -> R.string.ipv6_dns_mode_l2
                        Ipv6DnsMode.RULE_UNREACHABLE_L3 -> R.string.ipv6_dns_mode_l3
                        Ipv6DnsMode.UNAVAILABLE -> R.string.ipv6_dns_mode_unavailable
                    }
                )
                val yes = "✓"
                val no = "✗"
                val capFlags = "ip -6 rule ${if (ipv6Caps.ip6Rule) yes else no} · " +
                    "filter ${if (ipv6Caps.ip6tablesFilter) yes else no} · " +
                    "nat ${if (ipv6Caps.ip6tablesNat) yes else no}"
                val disabledCount = diag.ipv6DisabledKernelUids.size
                val summary = if (disabledCount > 0) {
                    "$modeLabel ($capFlags) · ${stringResource(R.string.ipv6_diag_disabled_count, disabledCount)}"
                } else {
                    "$modeLabel ($capFlags)"
                }
                DiagnosticItem(
                    label = stringResource(R.string.ipv6_diag_title),
                    value = summary
                )
            }
            TransparentProxyDiagnosticItems(uiState.env.transparentProxyDiagnostics)
            TextButton(onClick = onProxyUpstream) {
                Text(stringResource(R.string.proxy_upstream_title))
            }
                }
            }
        }
    }
}

@Composable
private fun TransparentProxyDiagnosticItems(snapshot: TransparentProxyDiagnostics?) {
    Text(
        text = stringResource(R.string.transparent_proxy_diagnostics_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
    val unknown = stringResource(R.string.transparent_proxy_unknown)
    val interfaces = snapshot?.interfaces.orEmpty()
    val singBoxTc = interfaces.filter { it.singBoxLocalTcPresent }.joinToString { it.interfaceName }
    val genericTc = interfaces.filter { it.unattributedBpfPresent }.joinToString { it.interfaceName }
    val platformTc = interfaces.filter { it.platformBpfPresent }.joinToString { it.interfaceName }
    val uncheckedTc = interfaces.filterNot { it.checked }.joinToString { it.interfaceName }
    val tcSummary = mutableListOf<String>()
    if (singBoxTc.isNotEmpty()) tcSummary += stringResource(R.string.transparent_proxy_tc_sing_box, singBoxTc)
    if (genericTc.isNotEmpty()) tcSummary += stringResource(R.string.transparent_proxy_tc_unattributed, genericTc)
    if (platformTc.isNotEmpty()) tcSummary += stringResource(R.string.transparent_proxy_tc_platform, platformTc)
    if (tcSummary.isEmpty() && interfaces.any { it.checked }) tcSummary += stringResource(R.string.transparent_proxy_no_tc_evidence)
    if (uncheckedTc.isNotEmpty()) tcSummary += stringResource(R.string.transparent_proxy_tc_incomplete, uncheckedTc)
    DiagnosticItem(stringResource(R.string.transparent_proxy_tc_label), tcSummary.joinToString("\n").ifEmpty { unknown })
    DiagnosticItem(
        label = stringResource(R.string.transparent_proxy_cgroup_label),
        value = CgroupDiagnosticsSummary(snapshot?.cgroupHooks)
    )
    val sockets = snapshot?.establishedSockets
    if (sockets != null && sockets.status != SocketEvidence.Status.SKIPPED_NO_KNOWN_PROCESS) {
        val observedInterfaces = sockets.perInterface.entries.joinToString { (iface, count) -> "$iface ($count)" }
        DiagnosticItem(
            label = stringResource(R.string.transparent_proxy_socket_label),
            value = when {
                sockets.status == SocketEvidence.Status.ERROR -> stringResource(R.string.transparent_proxy_check_failed)
                sockets.status == SocketEvidence.Status.UNAVAILABLE -> stringResource(R.string.transparent_proxy_tool_unavailable)
                observedInterfaces.isNotEmpty() -> observedInterfaces
                sockets.establishedCount == 0 -> stringResource(R.string.transparent_proxy_socket_none)
                else -> stringResource(R.string.transparent_proxy_socket_unknown_interface)
            }
        )
    }
}

@Composable
private fun CgroupDiagnosticsSummary(hooks: CgroupHookEvidence?): String {
    if (hooks == null) return stringResource(R.string.transparent_proxy_unknown)

    val summary = mutableListOf<String>()
    when (hooks.status) {
        CgroupHookEvidence.Status.AVAILABLE -> {
            if (hooks.singBoxHookCount > 0) summary += stringResource(R.string.transparent_proxy_cgroup_sing_box, hooks.singBoxHookCount)
            if (hooks.platformHookCount > 0) summary += stringResource(R.string.transparent_proxy_cgroup_platform, hooks.platformHookCount)
            if (hooks.unattributedHookCount > 0) summary += stringResource(R.string.transparent_proxy_cgroup_count, hooks.unattributedHookCount)
            if (summary.isEmpty()) summary += stringResource(R.string.transparent_proxy_cgroup_no_evidence)
        }
        CgroupHookEvidence.Status.UNAVAILABLE -> summary += stringResource(R.string.transparent_proxy_tool_unavailable)
        CgroupHookEvidence.Status.ERROR -> summary += stringResource(R.string.transparent_proxy_check_failed)
    }
    if (hooks.singBoxHookCount == 0 && hooks.singBoxSocketProgramHeld) {
        summary += stringResource(R.string.transparent_proxy_cgroup_held_program)
    }
    return summary.joinToString("\n")
}

@Composable
internal fun BackupSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel, showTitle: Boolean = true) {
    ConfigBackupCard(uiState = uiState, viewModel = viewModel, showTitle = showTitle)
}

@Composable
internal fun AppearanceSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    // 外观与语言：主题（跟随系统/浅色/深色）+ 动态取色 + 语言
    val ctx = LocalContext.current
    val host = ctx as? android.app.Activity
    val themeMode = com.multiroute.theme.ThemeSettings.mode
    val language = RouteConfigProvider.getLanguage(ctx)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {


            PreferenceChoiceRow(
                title = stringResource(com.multiroute.R.string.settings_theme),
                choices = listOf("system" to stringResource(com.multiroute.R.string.settings_follow_system),
                    "light" to stringResource(com.multiroute.R.string.settings_theme_light),
                    "dark" to stringResource(com.multiroute.R.string.settings_theme_dark)), selected = themeMode,
                onSelect = { mode ->
                    RouteConfigProvider.setThemeMode(ctx, mode)
                    com.multiroute.theme.ThemeSettings.mode = mode
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(com.multiroute.R.string.settings_dynamic_color),
                    style = MaterialTheme.typography.bodySmall
                )
                Switch(
                    checked = com.multiroute.theme.ThemeSettings.dynamicColor,
                    onCheckedChange = {
                        RouteConfigProvider.setDynamicColor(ctx, it)
                        com.multiroute.theme.ThemeSettings.dynamicColor = it
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(com.multiroute.R.string.settings_predictive_back),
                    style = MaterialTheme.typography.bodySmall
                )
                Switch(
                    checked = com.multiroute.theme.ThemeSettings.predictiveBack,
                    onCheckedChange = {
                        RouteConfigProvider.setPredictiveBackEnabled(ctx, it)
                        com.multiroute.theme.ThemeSettings.predictiveBack = it
                    }
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            PreferenceChoiceRow(
                title = stringResource(com.multiroute.R.string.settings_language),
                choices = listOf("" to stringResource(com.multiroute.R.string.settings_follow_system),
                    "zh-CN" to stringResource(com.multiroute.R.string.settings_language_zh),
                    "en" to stringResource(com.multiroute.R.string.settings_language_en)), selected = language,
                onSelect = { tag ->
                    if (language != tag) {
                        RouteConfigProvider.setLanguage(ctx, tag)
                        com.multiroute.util.AppLocaleHelper.applyLanguage(ctx, tag)
                        host?.recreate()
                    }
                }
            )

        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NetworkSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsSectionLabel(com.multiroute.R.string.settings_connection_keepalive)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_keep_cellular),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (uiState.supportsCellularData) 1f else 0.38f)
                    )
                    Text(
                        text = stringResource(if (uiState.supportsCellularData) com.multiroute.R.string.settings_keep_cellular_desc
                            else com.multiroute.R.string.settings_cellular_unsupported),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.supportsCellularData) MaterialTheme.colorScheme.outline
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    )
                }
                Switch(
                    checked = uiState.isMobileDataAlwaysOn,
                    enabled = uiState.supportsCellularData,
                    onCheckedChange = { viewModel.toggleMobileDataAlwaysOn() }
                )
            }



            HorizontalDivider()
            SettingsSectionLabel(com.multiroute.R.string.settings_routing_behavior)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.routing_pause_global_title),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.routing_pause_global_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = uiState.routingPaused,
                    onCheckedChange = { viewModel.setRoutingPaused(it) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_dns_redirect),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_dns_redirect_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    val ipv6Caps = uiState.diagnosticInfo?.ipv6Capabilities
                    if (uiState.isDnsFollowsChannel && ipv6Caps != null && ipv6Caps.probed) {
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
                }
                Switch(
                    checked = uiState.isDnsFollowsChannel,
                    onCheckedChange = { viewModel.toggleDnsFollowsChannel() }
                )
            }


            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_auto_failover),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_auto_failover_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = uiState.isAutoFailoverEnabled,
                    onCheckedChange = { viewModel.toggleAutoFailover() }
                )
            }

            AnimatedVisibility(visible = uiState.isAutoFailoverEnabled || uiState.scenarioProfiles.isNotEmpty(),
                enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider()
                SettingsSectionLabel(com.multiroute.R.string.settings_detection_parameters)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_failover_holdoff, uiState.failoverHoldOffSeconds),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_failover_holdoff_desc),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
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

                if (uiState.isAutoFailoverEnabled) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                }
            }

            }
            AnimatedVisibility(visible = uiState.isAutoFailoverEnabled,
                enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(com.multiroute.R.string.settings_failover_probe_internet),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = stringResource(com.multiroute.R.string.settings_failover_probe_internet_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Switch(
                            checked = uiState.isFailoverProbeInternet,
                            onCheckedChange = { viewModel.toggleFailoverProbeInternet() }
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            SettingsSectionLabel(com.multiroute.R.string.settings_detection_verification_section)

            AppProbeUrlSettingRow(uiState = uiState, viewModel = viewModel)

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_health_auto_probe),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_health_auto_probe_desc),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = uiState.isChannelHealthAutoProbeEnabled,
                    onCheckedChange = { viewModel.toggleChannelHealthAutoProbe() }
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            CaptivePortalSettingRow(uiState = uiState, viewModel = viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TestNodeSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    // 公网出口测试设置
    val context = LocalContext.current
    val vpnEffective = uiState.testServerConfig.effectiveForChannel(isVpn = true)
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.test_server_tab_direct),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = uiState.testServerConfig.displayName(context),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = uiState.testServerConfig.activeUrl,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                FilledTonalButton(
                    onClick = { viewModel.openTestServerDialog(initialVpn = false) },
                    shapes = ButtonDefaults.shapes()
                ) {
                    Icon(painterResource(R.drawable.ic_symbol_tune), contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(com.multiroute.R.string.ui_change))
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.test_server_tab_vpn),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = uiState.testServerConfig.vpnDisplayName(context),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = vpnEffective.activeUrl,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                FilledTonalButton(
                    onClick = { viewModel.openTestServerDialog(initialVpn = true) },
                    shapes = ButtonDefaults.shapes()
                ) {
                    Icon(painterResource(R.drawable.ic_symbol_tune), contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(com.multiroute.R.string.ui_change))
                }
            }

            Text(
                text = stringResource(com.multiroute.R.string.ui_test_server_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
internal fun RuleActionsMenu(uiState: MainUiState, viewModel: MainScreenViewModel) {
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { showMenu = true }) {
            Icon(painterResource(R.drawable.ic_symbol_more_vert), contentDescription = stringResource(com.multiroute.R.string.rules_actions))
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(if (uiState.routingPaused) com.multiroute.R.string.routing_resume_action else com.multiroute.R.string.routing_pause_global_title),
                        color = if (uiState.routingPaused) MaterialTheme.colorScheme.primary else LocalContentColor.current
                    )
                },
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_symbol_power_settings_new),
                        contentDescription = null,
                        tint = if (uiState.routingPaused) MaterialTheme.colorScheme.primary else LocalContentColor.current
                    )
                },
                enabled = !uiState.isSyncing,
                onClick = { showMenu = false; viewModel.setRoutingPaused(!uiState.routingPaused) }
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (uiState.isSyncing) com.multiroute.R.string.ui_syncing_kernel else com.multiroute.R.string.ui_force_resync)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_symbol_sync), contentDescription = null) },
                enabled = !uiState.isSyncing,
                onClick = { showMenu = false; viewModel.forceSyncAllRules() }
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(com.multiroute.R.string.ui_clear_all_rules), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_symbol_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                enabled = !uiState.isSyncing,
                onClick = { showMenu = false; showClearDialog = true }
            )
        }
    }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            icon = { Icon(painterResource(R.drawable.ic_symbol_warning), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { AutoSizeDialogTitle(stringResource(com.multiroute.R.string.ui_confirm_clear_title)) },
            text = { Text(stringResource(com.multiroute.R.string.ui_clear_rules_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllRules()
                        showClearDialog = false
                    }
                ) {
                    Text(stringResource(com.multiroute.R.string.ui_confirm_clear), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(com.multiroute.R.string.ui_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AboutSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel, showTitle: Boolean = true) {
    val context = LocalContext.current
    val packageInfo = remember(context) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        } catch (_: Exception) {
            null
        }
    }
    val versionName = packageInfo?.versionName ?: "1.0.0"
    val versionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        packageInfo?.longVersionCode ?: 1L
    } else {
        @Suppress("DEPRECATION")
        packageInfo?.versionCode?.toLong() ?: 1L
    }
    val systemSupportLabel = stringResource(com.multiroute.R.string.ui_system_support)
    val licenseLabel = stringResource(com.multiroute.R.string.ui_open_source_license)
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableManifest by remember { mutableStateOf<UpdateChecker.UpdateManifest?>(null) }

    availableManifest?.let { manifest ->
        AlertDialog(
            onDismissRequest = { availableManifest = null },
            title = { AutoSizeDialogTitle(stringResource(com.multiroute.R.string.update_dialog_title)) },
            text = {
                Text(
                    stringResource(
                        com.multiroute.R.string.update_dialog_body,
                        versionName,
                        manifest.version,
                        manifest.versionCode
                    )
                )
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { availableManifest = null }) {
                        Text(stringResource(com.multiroute.R.string.update_action_later))
                    }
                    if (manifest.changelogUrl.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(manifest.changelogUrl)))
                                } catch (_: Exception) {
                                }
                            }
                        ) {
                            Text(stringResource(com.multiroute.R.string.update_action_changelog))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        availableManifest = null
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(manifest.downloadUrl)))
                        } catch (_: Exception) {
                        }
                    }
                ) {
                    Text(stringResource(com.multiroute.R.string.update_action_download))
                }
            }
        )
    }

    // 关于卡片
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_background),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(scaleX = 1.45f, scaleY = 1.45f)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(if (showTitle) com.multiroute.R.string.ui_about else com.multiroute.R.string.app_name),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ) {
                            Text(
                                text = "v$versionName ($versionCode)",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics {
                                contentDescription = "$systemSupportLabel: Android 11+"
                            }
                        ) {
                            Text(
                                text = "Android 11+",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics {
                                contentDescription = "$licenseLabel: GPL-3.0"
                            }
                        ) {
                            Text(
                                text = "GPL-3.0",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(com.multiroute.R.string.about_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            Surface(
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Linoleic/MultiRoute"))
                        context.startActivity(intent)
                    } catch (_: Exception) {
                    }
                },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_code),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(com.multiroute.R.string.ui_github_repo),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = "github.com/Linoleic/MultiRoute",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_open_in_new),
                        contentDescription = stringResource(com.multiroute.R.string.cd_open_link),
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            FilledTonalButton(
                onClick = {
                    if (checkingUpdate) return@FilledTonalButton
                    checkingUpdate = true
                    scope.launch {
                        val res = UpdateChecker.checkLatest(
                            currentVersionCode = versionCode.toInt(),
                            currentVersionName = versionName
                        )
                        checkingUpdate = false
                        when (res) {
                            is UpdateChecker.UpdateCheckResult.UpdateAvailable -> {
                                availableManifest = res.manifest
                            }
                            is UpdateChecker.UpdateCheckResult.UpToDate -> {
                                Toast.makeText(
                                    context,
                                    context.getString(com.multiroute.R.string.update_up_to_date, versionName),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is UpdateChecker.UpdateCheckResult.Failed -> {
                                val reasonText = when (res.reason) {
                                    UpdateChecker.FailureReason.TIMEOUT ->
                                        context.getString(com.multiroute.R.string.update_err_timeout)
                                    UpdateChecker.FailureReason.NETWORK ->
                                        context.getString(com.multiroute.R.string.update_err_network)
                                    UpdateChecker.FailureReason.HTTP ->
                                        context.getString(com.multiroute.R.string.update_err_http, res.detail)
                                    UpdateChecker.FailureReason.INVALID_MANIFEST ->
                                        context.getString(com.multiroute.R.string.update_err_manifest)
                                }
                                Toast.makeText(
                                    context,
                                    context.getString(com.multiroute.R.string.update_check_failed, reasonText),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                },
                enabled = !checkingUpdate,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (checkingUpdate) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(com.multiroute.R.string.update_checking))
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(com.multiroute.R.string.action_check_update))
                }
            }
        }
    }
}

@Composable
fun ConfigBackupCard(uiState: MainUiState, viewModel: MainScreenViewModel, showTitle: Boolean = true) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (showTitle) Text(
                text = stringResource(com.multiroute.R.string.config_card_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                text = stringResource(com.multiroute.R.string.config_card_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val fontScale = LocalConfiguration.current.fontScale
            val btnPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = maxWidth < 290.dp || fontScale > 1.1f
                if (stackButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.exportConfigToFile() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_backup), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_export_file), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = { viewModel.exportConfigToClipboard() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_export_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.exportConfigToFile() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_backup), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_export_file), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = { viewModel.exportConfigToClipboard() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_export_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            // A file picker instead of a path: Storage Access Framework hands us read access to whatever
            // the user chooses, so no root and no typing are needed.
            val picker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> uri?.let { viewModel.importConfigFromUri(it) } }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = maxWidth < 290.dp || fontScale > 1.1f
                if (stackButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_download), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_import_pick), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { viewModel.requestImportFromClipboard() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_import_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_download), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_import_pick), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { viewModel.requestImportFromClipboard() },
                            enabled = !uiState.isConfigBusy,
                            contentPadding = btnPadding,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(com.multiroute.R.string.config_import_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (uiState.showConfigImportConfirm) {
        AlertDialog(
            onDismissRequest = { if (!uiState.isConfigBusy) viewModel.cancelConfigImport() },
            title = { AutoSizeDialogTitle(stringResource(com.multiroute.R.string.config_import_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(stringResource(com.multiroute.R.string.config_import_message))
                    uiState.configImportPreview?.let { preview ->
                        Text(
                            stringResource(
                                com.multiroute.R.string.config_preview_counts,
                                preview.document.assignments.size,
                                preview.document.profiles.size
                            )
                        )
                        preview.document.sections.forEach { section ->
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = !uiState.isConfigBusy) {
                                    viewModel.toggleConfigImportSection(section)
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = section in uiState.configImportSections,
                                    enabled = !uiState.isConfigBusy,
                                    onCheckedChange = { viewModel.toggleConfigImportSection(section) }
                                )
                                Text(
                                    stringResource(
                                        when (section) {
                                            com.multiroute.data.ConfigTransfer.Section.ASSIGNMENTS -> com.multiroute.R.string.config_section_assignments
                                            com.multiroute.data.ConfigTransfer.Section.SCENARIOS -> com.multiroute.R.string.config_section_scenarios
                                            com.multiroute.data.ConfigTransfer.Section.ROUTING -> com.multiroute.R.string.config_section_routing
                                            com.multiroute.data.ConfigTransfer.Section.DUAL_WIFI -> com.multiroute.R.string.config_section_dual_wifi
                                            com.multiroute.data.ConfigTransfer.Section.HOTSPOT -> com.multiroute.R.string.config_section_hotspot
                                            com.multiroute.data.ConfigTransfer.Section.APPEARANCE -> com.multiroute.R.string.config_section_appearance
                                            com.multiroute.data.ConfigTransfer.Section.TEST_SERVER -> com.multiroute.R.string.config_section_test_server
                                        }
                                    )
                                )
                            }
                        }
                        if (preview.document.ignored > 0) Text(stringResource(com.multiroute.R.string.config_ignored_entries, preview.document.ignored))
                        if (preview.missingApps.isNotEmpty()) Text(stringResource(com.multiroute.R.string.config_missing_apps, preview.missingApps.joinToString()))
                        if (preview.unavailableChannels.isNotEmpty()) Text(
                            stringResource(
                                com.multiroute.R.string.config_offline_channels,
                                preview.unavailableChannels.joinToString { NetworkUtils.savedTargetLabel(context, it) }
                            )
                        )
                        if (preview.incompatibleScheme) Text(stringResource(com.multiroute.R.string.config_scheme_fallback))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.confirmConfigImport() },
                    enabled = !uiState.isConfigBusy && uiState.configImportSections.isNotEmpty()
                ) {
                    Text(stringResource(com.multiroute.R.string.config_import_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.cancelConfigImport() },
                    enabled = !uiState.isConfigBusy
                ) {
                    Text(stringResource(com.multiroute.R.string.ui_cancel))
                }
            }
        )
    }
}

@Composable
private fun SelectableOptionCard(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    trailingContent: (@Composable () -> Unit)? = null,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
        }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (selected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_check),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp
                    ),
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.outline
                    }
                )
            }
            trailingContent?.invoke()
            extraContent?.invoke(this)
        }
    }
}

@Composable
private fun AppProbeUrlSettingRow(uiState: MainUiState, viewModel: MainScreenViewModel) {
    var showProbeUrlDialog by remember { mutableStateOf(false) }
    val cpState = uiState.captivePortalState
    val savedProbe = uiState.failoverProbeUrl.trim()
    val probeSummaryLabel = when {
        savedProbe.isEmpty() -> stringResource(com.multiroute.R.string.settings_app_probe_mode_builtin)
        savedProbe == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ->
            stringResource(com.multiroute.R.string.settings_app_probe_mode_follow_cp)
        else -> {
            val matched = CaptivePortalPolicy.Preset.entries.firstOrNull {
                it != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT &&
                    (it.httpUrl.equals(savedProbe, ignoreCase = true) ||
                        it.httpsUrl.equals(savedProbe, ignoreCase = true))
            }
            if (matched != null) captivePortalPresetLabel(matched)
            else stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom)
        }
    }
    val probeSummaryDetail = when {
        savedProbe.isEmpty() -> stringResource(com.multiroute.R.string.settings_failover_probe_url_default)
        savedProbe == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ->
            cpState.effectiveUrl().ifBlank { stringResource(com.multiroute.R.string.settings_captive_portal_preset_default) }
        else -> savedProbe
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showProbeUrlDialog = true }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(com.multiroute.R.string.settings_failover_probe_url_title),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = probeSummaryLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = probeSummaryDetail,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                color = MaterialTheme.colorScheme.outline
            )
        }
        Icon(
            painter = painterResource(com.multiroute.R.drawable.ic_symbol_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp)
        )
    }

    if (showProbeUrlDialog) {
        val isBuiltIn = savedProbe.isEmpty()
        val isFollowSystem = savedProbe == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP
        val matchedPreset = CaptivePortalPolicy.Preset.entries.firstOrNull { preset ->
            preset != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT &&
                (preset.httpUrl.equals(savedProbe, ignoreCase = true) ||
                    preset.httpsUrl.equals(savedProbe, ignoreCase = true))
        }
        val isCustomInitial = savedProbe.isNotEmpty() && !isFollowSystem && matchedPreset == null

        var customExpanded by remember(showProbeUrlDialog) { mutableStateOf(isCustomInitial) }
        var inputUrl by remember(showProbeUrlDialog) {
            mutableStateOf(if (isCustomInitial) savedProbe else "")
        }
        var showError by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showProbeUrlDialog = false },
            title = {
                AutoSizeDialogTitle(text = stringResource(com.multiroute.R.string.settings_failover_probe_url_title))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_failover_probe_url_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectableOptionCard(
                        title = stringResource(com.multiroute.R.string.settings_app_probe_mode_builtin),
                        subtitle = stringResource(com.multiroute.R.string.settings_failover_probe_url_default),
                        selected = !customExpanded && isBuiltIn,
                        onClick = {
                            viewModel.updateFailoverProbeUrl("")
                            showProbeUrlDialog = false
                        }
                    )
                    val systemCpUrl = cpState.effectiveUrl()
                    SelectableOptionCard(
                        title = stringResource(com.multiroute.R.string.settings_app_probe_mode_follow_cp),
                        subtitle = if (systemCpUrl.isNotBlank()) {
                            stringResource(com.multiroute.R.string.settings_app_probe_mode_follow_cp_desc, systemCpUrl)
                        } else {
                            stringResource(com.multiroute.R.string.settings_captive_portal_preset_default)
                        },
                        selected = !customExpanded && isFollowSystem,
                        onClick = {
                            viewModel.updateFailoverProbeUrl(CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP)
                            showProbeUrlDialog = false
                        }
                    )
                    CaptivePortalPolicy.Preset.entries
                        .filter { it != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT }
                        .forEach { preset ->
                            val probeUrl = preset.httpUrl ?: return@forEach
                            SelectableOptionCard(
                                title = captivePortalPresetLabel(preset),
                                subtitle = probeUrl,
                                selected = !customExpanded && matchedPreset == preset,
                                onClick = {
                                    viewModel.updateFailoverProbeUrl(probeUrl)
                                    showProbeUrlDialog = false
                                }
                            )
                        }
                    val isCustomSelected = customExpanded || isCustomInitial
                    SelectableOptionCard(
                        title = stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom),
                        subtitle = if (!customExpanded) {
                            if (isCustomInitial) savedProbe else stringResource(com.multiroute.R.string.settings_captive_portal_custom_hint)
                        } else null,
                        selected = isCustomSelected,
                        onClick = { customExpanded = true },
                        extraContent = {
                            AnimatedVisibility(
                                visible = customExpanded,
                                enter = AppMotion.expand(),
                                exit = AppMotion.collapse()
                            ) {
                                OutlinedTextField(
                                    value = inputUrl,
                                    onValueChange = { value ->
                                        inputUrl = value.replace("\r", "").replace("\n", "")
                                        showError = false
                                    },
                                    singleLine = false,
                                    minLines = 1,
                                    maxLines = 3,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    isError = showError,
                                    label = {
                                        Text(
                                            text = stringResource(com.multiroute.R.string.settings_failover_probe_url_label),
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    placeholder = {
                                        Text(
                                            text = stringResource(
                                                com.multiroute.R.string.settings_failover_probe_url_placeholder,
                                                NetworkUtils.PROBE_URL_CLOUDFLARE
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        )
                                    },
                                    supportingText = if (showError) {
                                        { Text(stringResource(com.multiroute.R.string.settings_failover_probe_url_invalid)) }
                                    } else null,
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                )
                            }
                        }
                    )
                }
            },
            confirmButton = {
                if (customExpanded) {
                    TextButton(
                        enabled = inputUrl.isNotBlank() && inputUrl.trim() != savedProbe,
                        onClick = {
                            if (viewModel.updateFailoverProbeUrl(inputUrl)) {
                                showProbeUrlDialog = false
                            } else {
                                showError = true
                            }
                        }
                    ) {
                        Text(stringResource(com.multiroute.R.string.ui_save_apply))
                    }
                } else {
                    TextButton(onClick = { showProbeUrlDialog = false }) {
                        Text(stringResource(com.multiroute.R.string.ui_close))
                    }
                }
            },
            dismissButton = if (customExpanded) {
                {
                    TextButton(onClick = { showProbeUrlDialog = false }) {
                        Text(stringResource(com.multiroute.R.string.ui_cancel))
                    }
                }
            } else null
        )
    }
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

@Composable
private fun CaptivePortalSettingRow(uiState: MainUiState, viewModel: MainScreenViewModel) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var showCaptivePortalDialog by remember { mutableStateOf(false) }
    val cpState = uiState.captivePortalState
    val detectedPreset = cpState.detectPreset()
    val cpSummaryText = detectedPreset?.let { captivePortalPresetLabel(it) }
        ?: stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = uiState.isRootGranted) { showCaptivePortalDialog = true }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(com.multiroute.R.string.settings_captive_portal_title),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = cpSummaryText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            val effectiveCpUrl = cpState.effectiveUrl()
            if (effectiveCpUrl.isNotBlank()) {
                Text(
                    text = effectiveCpUrl,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp
                    ),
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_symbol_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.outline
        )
    }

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

        AlertDialog(
            onDismissRequest = { showCaptivePortalDialog = false },
            title = { AutoSizeDialogTitle(stringResource(com.multiroute.R.string.settings_captive_portal_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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

                    CaptivePortalPolicy.Preset.entries.forEach { preset ->
                        val isSelected = !customExpanded && detectedPreset == preset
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
                    SelectableOptionCard(
                        title = stringResource(com.multiroute.R.string.settings_captive_portal_preset_custom),
                        subtitle = if (!customExpanded) {
                            if (detectedPreset == null && cpState.summaryUrl().isNotBlank()) {
                                cpState.summaryUrl()
                            } else {
                                stringResource(com.multiroute.R.string.settings_captive_portal_custom_hint)
                            }
                        } else null,
                        selected = isCustomSelected,
                        onClick = { customExpanded = true },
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
                }
            },
            confirmButton = {
                if (customExpanded) {
                    TextButton(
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
            },
            dismissButton = if (customExpanded) {
                {
                    TextButton(onClick = { showCaptivePortalDialog = false }) {
                        Text(stringResource(com.multiroute.R.string.ui_cancel))
                    }
                }
            } else null
        )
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
