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
    val processValue = when {
        snapshot == null -> unknown
        snapshot.detectedProcesses.isNotEmpty() -> snapshot.detectedProcesses.joinToString(", ")
        else -> stringResource(R.string.transparent_proxy_process_none)
    }
    DiagnosticItem(stringResource(R.string.transparent_proxy_process_label), processValue)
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

internal fun isDynamicColorSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.S

internal fun isPredictiveBackSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppearanceSettingsPanel(uiState: MainUiState, viewModel: MainScreenViewModel) {
    // 外观与语言：色卡 + 4 档主题模式（系统/浅色/深色/纯黑）+ 调色风格 + 色彩规范 + 预测性返回 + 语言
    val ctx = LocalContext.current
    val host = ctx as? android.app.Activity
    val themeMode = com.multiroute.theme.ThemeSettings.mode
    val keyColor = com.multiroute.theme.ThemeSettings.keyColor
    val paletteStyle = com.multiroute.theme.ThemeSettings.paletteStyle
    val colorSpec = com.multiroute.theme.ThemeSettings.colorSpec
    val isDark = when (themeMode) {
        "light" -> false
        "dark", "amoled" -> true
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val isAmoled = themeMode == "amoled"
    val language = RouteConfigProvider.getLanguage(ctx)
    val predictiveBackSupported = isPredictiveBackSupported()
    val effectiveSpec = colorSpec.effectiveFor(paletteStyle)
    val spec2025Supported = paletteStyle.supportsSpec2025

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // KSU-style color swatches + 4-mode segmented selector card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.settings_theme_colors_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            if (keyColor == 0 && isDynamicColorSupported()) R.string.settings_dynamic_color
                            else R.string.settings_theme_custom_swatch
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                ThemeColorSwatchRow(
                    selectedKeyColor = keyColor,
                    isDark = isDark,
                    isAmoled = isAmoled,
                    paletteStyle = paletteStyle,
                    colorSpec = colorSpec,
                    onSelectKeyColor = { nextArgb ->
                        RouteConfigProvider.setThemeKeyColor(ctx, nextArgb)
                        com.multiroute.theme.ThemeSettings.keyColor = nextArgb
                        com.multiroute.theme.ThemeSettings.dynamicColor = nextArgb == 0
                    }
                )

                ThemeModeSelectorRow(
                    selectedMode = themeMode,
                    onSelectMode = { mode ->
                        RouteConfigProvider.setThemeMode(ctx, mode)
                        com.multiroute.theme.ThemeSettings.mode = mode
                    }
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            PreferenceChoiceRow(
                title = stringResource(R.string.settings_palette_style),
                choices = com.multiroute.theme.ThemePaletteStyle.entries.map {
                    it.name to stringResource(paletteStyleLabelRes(it))
                },
                selected = paletteStyle.name,
                icon = R.drawable.ic_symbol_palette,
                index = 0,
                count = 4,
                segmented = true,
                onSelect = { styleName ->
                    val style = com.multiroute.theme.ThemePaletteStyle.fromName(styleName)
                    RouteConfigProvider.setThemePaletteStyle(ctx, style.name)
                    com.multiroute.theme.ThemeSettings.paletteStyle = style
                }
            )

            PreferenceChoiceRow(
                title = stringResource(R.string.settings_color_spec),
                summary = if (spec2025Supported) null else stringResource(R.string.settings_color_spec_fallback_hint),
                choices = listOf(
                    com.multiroute.theme.ThemeColorSpec.SPEC_2025.wireName to stringResource(R.string.settings_color_spec_2025),
                    com.multiroute.theme.ThemeColorSpec.SPEC_2021.wireName to stringResource(R.string.settings_color_spec_2021)
                ),
                selected = effectiveSpec.wireName,
                enabled = spec2025Supported,
                icon = R.drawable.ic_symbol_contrast,
                index = 1,
                count = 4,
                segmented = true,
                onSelect = { specName ->
                    val spec = com.multiroute.theme.ThemeColorSpec.fromName(specName)
                    RouteConfigProvider.setThemeColorSpec(ctx, spec.wireName)
                    com.multiroute.theme.ThemeSettings.colorSpec = spec
                }
            )

            SegmentedSwitchItem(
                title = stringResource(com.multiroute.R.string.settings_predictive_back),
                summary = if (predictiveBackSupported) null else stringResource(R.string.settings_predictive_back_unsupported),
                checked = predictiveBackSupported && com.multiroute.theme.ThemeSettings.predictiveBack,
                enabled = predictiveBackSupported,
                icon = R.drawable.ic_symbol_swipe_right,
                index = 2,
                count = 4,
                onCheckedChange = {
                    RouteConfigProvider.setPredictiveBackEnabled(ctx, it)
                    com.multiroute.theme.ThemeSettings.predictiveBack = it
                }
            )

            PreferenceChoiceRow(
                title = stringResource(com.multiroute.R.string.settings_language),
                choices = listOf(
                    "" to stringResource(com.multiroute.R.string.settings_follow_system),
                    "zh-CN" to stringResource(com.multiroute.R.string.settings_language_zh),
                    "en" to stringResource(com.multiroute.R.string.settings_language_en)
                ),
                selected = language,
                icon = R.drawable.ic_symbol_translate,
                index = 3,
                count = 4,
                segmented = true,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SelectableOptionCard(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    copyUrl: String? = null,
    onCopyUrl: ((String) -> Unit)? = null,
    isMonoSubtitle: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = copyUrl?.let { url -> onCopyUrl?.let { cb -> { cb(url) } } }
            ),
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
                if (copyUrl != null && onCopyUrl != null) {
                    IconButton(
                        onClick = { onCopyUrl(copyUrl) },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_content_copy),
                            contentDescription = stringResource(com.multiroute.R.string.test_server_copy_url_cd),
                            modifier = Modifier.size(15.dp),
                            tint = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f)
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        )
                    }
                }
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
                        lineHeight = 15.sp,
                        fontFamily = if (isMonoSubtitle) FontFamily.Monospace else null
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

