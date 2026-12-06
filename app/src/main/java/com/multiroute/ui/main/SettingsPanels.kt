package com.multiroute.ui.main

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.BuildConfig
import com.multiroute.R
import com.multiroute.model.AppItem
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.CgroupHookEvidence
import com.multiroute.util.ModuleStatus
import com.multiroute.util.SocketEvidence
import com.multiroute.util.SuHelper
import com.multiroute.util.TransparentProxyDiagnostics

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

            HorizontalDivider()
            SettingsSectionLabel(com.multiroute.R.string.settings_multi_vpn_section)
            val multiVpnHookReady = uiState.diagnosticInfo?.multiVpnHookReady == true
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_multi_vpn_title),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(
                            if (multiVpnHookReady) com.multiroute.R.string.settings_multi_vpn_desc_ready
                            else com.multiroute.R.string.settings_multi_vpn_desc_needs_reboot
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = uiState.isMultiVpnEnabled,
                    onCheckedChange = { viewModel.setMultiVpnEnabled(it) }
                )
            }

            var showMultiVpnPicker by remember { mutableStateOf(false) }
            val ctx = LocalContext.current
            val selectedPkgs = uiState.multiVpnSecondaryPackages
            val selectedSummary = remember(selectedPkgs, ctx) {
                if (selectedPkgs.isEmpty()) null
                else selectedPkgs.sorted().joinToString(", ") { pkg ->
                    runCatching {
                        val pm = ctx.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                }
            }
            AnimatedVisibility(visible = uiState.isMultiVpnEnabled, enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMultiVpnPicker = true },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(com.multiroute.R.string.settings_multi_vpn_apps_title),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = if (selectedSummary == null) {
                                        stringResource(com.multiroute.R.string.settings_multi_vpn_apps_none)
                                    } else {
                                        stringResource(
                                            com.multiroute.R.string.settings_multi_vpn_apps_selected,
                                            selectedPkgs.size,
                                            selectedSummary
                                        )
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_multi_vpn_picker_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    if (selectedPkgs.isNotEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_multi_vpn_cidr_title),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = stringResource(R.string.settings_multi_vpn_cidr_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                                selectedPkgs.sorted().forEach { pkg ->
                                    val label = remember(pkg, ctx) {
                                        runCatching {
                                            val pm = ctx.packageManager
                                            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                                        }.getOrDefault(pkg)
                                    }
                                    val cidrOn = pkg in uiState.multiVpnCidrPassthroughPackages
                                    val hotspotOn = pkg in uiState.multiVpnCidrHotspotPackages
                                    val overrideCfg = uiState.multiVpnCidrOverrides[pkg]
                                        ?: com.multiroute.util.VpnIntranetPassthroughPolicy.CidrOverrideConfig()
                                    var showOverrideDialog by remember(pkg) { mutableStateOf(false) }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = pkg,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Switch(
                                                checked = cidrOn,
                                                onCheckedChange = { checked ->
                                                    viewModel.setMultiVpnCidrPassthrough(pkg, checked)
                                                }
                                            )
                                        }
                                        if (cidrOn) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Switch(
                                                        checked = hotspotOn,
                                                        onCheckedChange = { checked ->
                                                            viewModel.setMultiVpnCidrHotspot(pkg, checked)
                                                        }
                                                    )
                                                    Text(
                                                        text = stringResource(R.string.vpn_cidr_hotspot_short),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                TextButton(
                                                    onClick = { showOverrideDialog = true },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = if (overrideCfg.isEmpty) {
                                                            stringResource(R.string.vpn_cidr_override_btn)
                                                        } else {
                                                            stringResource(
                                                                R.string.vpn_cidr_override_summary,
                                                                overrideCfg.extraCidrs.size,
                                                                overrideCfg.excludeCidrs.size
                                                            )
                                                        },
                                                        style = MaterialTheme.typography.labelSmall
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (showOverrideDialog) {
                                        VpnCidrOverrideDialog(
                                            appLabel = label,
                                            initialConfig = overrideCfg,
                                            showTailscaleQuickChip = pkg.contains("tailscale", ignoreCase = true),
                                            onDismiss = { showOverrideDialog = false },
                                            onSave = { extra, exclude ->
                                                showOverrideDialog = false
                                                viewModel.setMultiVpnCidrOverride(pkg, extra, exclude)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showMultiVpnPicker) {
                SecondaryVpnAppsPickerDialog(
                    selectedPackages = selectedPkgs,
                    onDismiss = { showMultiVpnPicker = false },
                    onConfirm = { chosen ->
                        showMultiVpnPicker = false
                        viewModel.setMultiVpnSecondaryPackages(chosen)
                    }
                )
            }

            HorizontalDivider()
            val vpnHideHookReady = uiState.diagnosticInfo?.vpnHideHookReady == true
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_vpn_hide_title),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(
                            if (vpnHideHookReady) com.multiroute.R.string.settings_vpn_hide_desc_ready
                            else com.multiroute.R.string.settings_vpn_hide_desc_needs_reboot
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = uiState.isVpnHideEnabled,
                    onCheckedChange = { viewModel.setVpnHideEnabled(it) }
                )
            }

            var showVpnHidePicker by remember { mutableStateOf(false) }
            val hidePkgs = uiState.vpnHidePackages
            val hideSummary = remember(hidePkgs, ctx) {
                if (hidePkgs.isEmpty()) null
                else hidePkgs.sorted().joinToString(", ") { pkg ->
                    runCatching {
                        val pm = ctx.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                }
            }
            AnimatedVisibility(visible = uiState.isVpnHideEnabled, enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showVpnHidePicker = true },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(com.multiroute.R.string.settings_vpn_hide_apps_title),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = if (hideSummary == null) {
                                        stringResource(com.multiroute.R.string.settings_vpn_hide_apps_none)
                                    } else {
                                        stringResource(
                                            com.multiroute.R.string.settings_vpn_hide_apps_selected,
                                            hidePkgs.size,
                                            hideSummary
                                        )
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                    Text(
                        text = stringResource(com.multiroute.R.string.settings_vpn_hide_picker_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }

            if (showVpnHidePicker) {
                VpnHideAppsPickerDialog(
                    baseApps = uiState.routing.baseApps,
                    selectedPackages = hidePkgs,
                    onDismiss = { showVpnHidePicker = false },
                    onConfirm = { chosen ->
                        showVpnHidePicker = false
                        viewModel.setVpnHidePackages(chosen)
                    }
                )
            }
        }
    }
}

@Composable
private fun VpnHideAppsPickerDialog(
    baseApps: List<AppItem>,
    selectedPackages: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val uninstalledSuffix = stringResource(R.string.settings_multi_vpn_uninstalled_suffix)
    val candidates = remember(context, baseApps, selectedPackages, uninstalledSuffix) {
        val byPkg = linkedMapOf<String, String>()
        if (baseApps.isNotEmpty()) {
            for (app in baseApps) {
                if (app.packageName != BuildConfig.APPLICATION_ID && app.packageName !in byPkg) {
                    byPkg[app.packageName] = app.appName
                }
            }
        } else {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
            for (ai in installed) {
                if (ai.packageName == BuildConfig.APPLICATION_ID || ai.packageName in byPkg) continue
                val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
                byPkg[ai.packageName] = label
            }
        }
        for (savedPkg in selectedPackages) {
            if (savedPkg != BuildConfig.APPLICATION_ID && savedPkg !in byPkg) {
                byPkg[savedPkg] = "$savedPkg$uninstalledSuffix"
            }
        }
        byPkg.entries
            .map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, String>> { it.first in selectedPackages }.thenBy { it.second.lowercase() })
    }
    var query by remember { mutableStateOf("") }
    var draft by remember(selectedPackages) { mutableStateOf(selectedPackages) }
    val filtered = remember(candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates
        else candidates.filter { (pkg, label) ->
            label.lowercase().contains(q) || pkg.lowercase().contains(q)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_vpn_hide_picker_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.settings_vpn_hide_picker_search)) },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it.first }) { (pkg, label) ->
                        val checked = pkg in draft
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draft = if (checked) draft - pkg else draft + pkg
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    draft = if (isChecked) draft + pkg else draft - pkg
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (label != pkg) {
                                    Text(
                                        text = pkg,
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
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
}

@Composable
private fun SecondaryVpnAppsPickerDialog(
    selectedPackages: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val uninstalledSuffix = stringResource(R.string.settings_multi_vpn_uninstalled_suffix)
    val candidates = remember(context, selectedPackages, uninstalledSuffix) {
        val pm = context.packageManager
        val intent = Intent("android.net.VpnService")
        val resolved = runCatching {
            pm.queryIntentServices(intent, android.content.pm.PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        val byPkg = linkedMapOf<String, String>()
        for (ri in resolved) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            if (pkg in byPkg) continue
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            byPkg[pkg] = label
        }
        for (savedPkg in selectedPackages) {
            if (savedPkg !in byPkg) {
                byPkg[savedPkg] = "$savedPkg$uninstalledSuffix"
            }
        }
        byPkg.entries
            .map { it.key to it.value }
            .sortedBy { it.second.lowercase() }
    }
    var draft by remember(selectedPackages) { mutableStateOf(selectedPackages) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_multi_vpn_picker_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (candidates.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_multi_vpn_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    candidates.forEach { (pkg, label) ->
                        val checked = pkg in draft
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draft = if (checked) draft - pkg else draft + pkg
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    draft = if (isChecked) draft + pkg else draft - pkg
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = label, style = MaterialTheme.typography.bodyMedium)
                                if (label != pkg) {
                                    Text(
                                        text = pkg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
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
            title = { Text(stringResource(com.multiroute.R.string.ui_confirm_clear_title)) },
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

@Composable
internal fun AboutSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel, showTitle: Boolean = true) {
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (showTitle) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_info),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(com.multiroute.R.string.ui_about),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }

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
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = stringResource(com.multiroute.R.string.about_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                lineHeight = 18.sp
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(com.multiroute.R.string.ui_system_support),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = "Android 11+",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(com.multiroute.R.string.ui_open_source_license),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = "GNU GPL-3.0",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            val context = LocalContext.current
            Surface(
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Linoleic/MultiRoute"))
                        context.startActivity(intent)
                    } catch (_: Exception) {
                    }
                },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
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
                                text = "https://github.com/Linoleic/MultiRoute",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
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
                color = MaterialTheme.colorScheme.outline
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { viewModel.exportConfigToFile() },
                    enabled = !uiState.isConfigBusy
                ) { Text(stringResource(com.multiroute.R.string.config_export_file)) }
                TextButton(
                    onClick = { viewModel.exportConfigToClipboard() },
                    enabled = !uiState.isConfigBusy
                ) { Text(stringResource(com.multiroute.R.string.config_export_clipboard)) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            // A file picker instead of a path: Storage Access Framework hands us read access to whatever
            // the user chooses, so no root and no typing are needed.
            val picker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> uri?.let { viewModel.importConfigFromUri(it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    enabled = !uiState.isConfigBusy
                ) { Text(stringResource(com.multiroute.R.string.config_import_pick)) }
                TextButton(
                    onClick = { viewModel.requestImportFromClipboard() },
                    enabled = !uiState.isConfigBusy
                ) { Text(stringResource(com.multiroute.R.string.config_import_clipboard)) }
            }
        }
    }

    if (uiState.showConfigImportConfirm) {
        AlertDialog(
            onDismissRequest = { if (!uiState.isConfigBusy) viewModel.cancelConfigImport() },
            title = { Text(stringResource(com.multiroute.R.string.config_import_title)) },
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
