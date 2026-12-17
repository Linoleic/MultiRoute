package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.data.AppUsageSummary
import com.multiroute.data.ChannelCategory
import com.multiroute.data.ChannelUsageSummary
import com.multiroute.data.QuotaAlertLevel
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.data.TrafficDashboardSnapshot
import com.multiroute.data.TrafficTimeRange
import com.multiroute.data.TrafficTrendPoint
import com.multiroute.theme.RoutingDimensions
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.UidActiveSocketProcess
import com.multiroute.util.UidProcessInspectionResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class TrafficSubView {
    OVERVIEW,
    CHANNELS,
    APPS
}

private enum class AppSortMode {
    TOTAL,
    RX,
    TX
}

@Composable
internal fun TrafficStatsActionsMenu(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val isRefreshing by viewModel.isRefreshingTrafficHistory.collectAsState()
    val range by viewModel.trafficTimeRange.collectAsState()
    val dashboard by viewModel.trafficDashboard.collectAsState()
    val simQuotas by viewModel.simTrafficQuotas.collectAsState()
    val uidInspectionState by viewModel.uidProcessInspection.collectAsState()
    var showMenu by remember { mutableStateOf(false) }
    var showQuotaDialog by rememberSaveable { mutableStateOf(false) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            viewModel.exportTrafficCsvToUri(uri)
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { viewModel.refreshTrafficHistory(captureNow = true) },
            enabled = !isRefreshing
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_refresh),
                    contentDescription = stringResource(R.string.app_traffic_refresh_cd)
                )
            }
        }
        Box {
            IconButton(onClick = { showMenu = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_more_vert),
                    contentDescription = stringResource(R.string.traffic_actions_cd)
                )
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.traffic_quota_menu_action)) },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_symbol_tune),
                            contentDescription = null
                        )
                    },
                    onClick = {
                        showMenu = false
                        showQuotaDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.traffic_export_csv_action)) },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_symbol_article),
                            contentDescription = null
                        )
                    },
                    onClick = {
                        showMenu = false
                        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                        csvLauncher.launch("multiroute-traffic-${range.name.lowercase(Locale.US)}-$stamp.csv")
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.traffic_bg_snapshot_title)) },
                    trailingIcon = {
                        Checkbox(
                            checked = uiState.isTrafficBackgroundSnapshotEnabled,
                            onCheckedChange = null
                        )
                    },
                    onClick = {
                        viewModel.toggleTrafficBackgroundSnapshot()
                        showMenu = false
                    }
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.traffic_history_clear_action),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_symbol_delete),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    onClick = {
                        showMenu = false
                        showClearConfirm = true
                    }
                )
            }
        }
    }

    if (showQuotaDialog) {
        val simOptions = remember(uiState.channels, dashboard.physicalChannels, simQuotas) {
            val map = LinkedHashMap<String, String>()
            uiState.channels
                .filter { !it.isVpn && !it.isHotspot && it.transportType.equals("cellular", ignoreCase = true) }
                .forEach { ch -> map[ch.id] = ch.cellularLabel ?: ch.shortName }
            dashboard.physicalChannels
                .filter { it.transportType.equals("cellular", ignoreCase = true) }
                .forEach { ch -> map.putIfAbsent(ch.key, ch.label) }
            simQuotas.keys
                .filter { it != SimTrafficQuotaPolicy.DEFAULT_KEY }
                .forEach { k -> map.putIfAbsent(k, k) }
            map.entries.map { it.key to it.value }
        }
        SimQuotaConfigDialog(
            simOptions = simOptions,
            quotas = simQuotas,
            onSave = { key, quota ->
                viewModel.saveSimTrafficQuota(key, quota)
                showQuotaDialog = false
            },
            onClear = { key ->
                viewModel.clearSimTrafficQuota(key)
                showQuotaDialog = false
            },
            onDismiss = { showQuotaDialog = false }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { AutoSizeDialogTitle(stringResource(R.string.traffic_history_clear_title)) },
            text = { Text(stringResource(R.string.traffic_history_clear_msg)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearTrafficHistory()
                }) {
                    Text(stringResource(R.string.traffic_history_clear_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TrafficStatsTab(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val range by viewModel.trafficTimeRange.collectAsState()
    val dashboard by viewModel.trafficDashboard.collectAsState()
    val simQuotas by viewModel.simTrafficQuotas.collectAsState()
    val uidInspectionState by viewModel.uidProcessInspection.collectAsState()

    var subView by rememberSaveable { mutableStateOf(TrafficSubView.OVERVIEW) }
    var inspectedChannelKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedAppKey by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshTrafficHistory(captureNow = true)
    }

    val installedByRuleKey = remember(uiState.routing.baseApps) {
        uiState.routing.baseApps.associateBy { it.ruleKey }
    }
    val installedByUid = remember(uiState.routing.baseApps) {
        uiState.routing.baseApps.associateBy { it.uid }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
                .padding(horizontal = RoutingDimensions.contentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Time-range chips
            val timeOptions = listOf(
                TrafficTimeRange.TODAY to R.string.traffic_range_today,
                TrafficTimeRange.DAYS_7 to R.string.traffic_range_7d,
                TrafficTimeRange.BILLING_CYCLE to R.string.traffic_range_billing_cycle,
                TrafficTimeRange.DAYS_30 to R.string.traffic_range_30d
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                timeOptions.forEach { (itemRange, labelRes) ->
                    FilterChip(
                        selected = range == itemRange,
                        onClick = { viewModel.setTrafficTimeRange(itemRange) },
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }

            // 3-segment view switcher: Overview | Channels | Apps
            val toggleColors = ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            val tabs = listOf(
                Triple(TrafficSubView.OVERVIEW, R.string.traffic_tab_overview, ButtonGroupDefaults.connectedLeadingButtonShapes()),
                Triple(TrafficSubView.CHANNELS, R.string.traffic_tab_channels, ButtonGroupDefaults.connectedMiddleButtonShapes()),
                Triple(TrafficSubView.APPS, R.string.traffic_tab_apps, ButtonGroupDefaults.connectedTrailingButtonShapes())
            )
            ButtonGroup(
                overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                tabs.forEach { (tabView, labelRes, shapes) ->
                    customItem(
                        buttonGroupContent = {
                            ToggleButton(
                                checked = subView == tabView,
                                onCheckedChange = { if (it) subView = tabView },
                                modifier = Modifier.weight(1f).height(36.dp),
                                shapes = shapes,
                                colors = toggleColors,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1
                                )
                            }
                        },
                        menuContent = {
                            DropdownMenuItem(
                                text = { Text(stringResource(labelRes)) },
                                onClick = { subView = tabView }
                            )
                        }
                    )
                }
            }

            when (subView) {
                TrafficSubView.OVERVIEW -> OverviewSubView(
                    dashboard = dashboard,
                    simQuotas = simQuotas,
                    installedByRuleKey = installedByRuleKey,
                    installedByUid = installedByUid,
                    onOpenChannel = { inspectedChannelKey = it },
                    onOpenApp = { inspectedAppKey = it },
                    onSwitchView = { subView = it }
                )
                TrafficSubView.CHANNELS -> ChannelsSubView(
                    dashboard = dashboard,
                    simQuotas = simQuotas,
                    onOpenChannel = { inspectedChannelKey = it }
                )
                TrafficSubView.APPS -> AppsSubView(
                    dashboard = dashboard,
                    installedByRuleKey = installedByRuleKey,
                    installedByUid = installedByUid,
                    onOpenApp = { inspectedAppKey = it }
                )
            }
        }
    }

    val allChannels = remember(dashboard) {
        dashboard.physicalChannels + dashboard.virtualChannels
    }
    val inspectedChannel = inspectedChannelKey?.let { key ->
        allChannels.firstOrNull { it.key == key }
    }
    if (inspectedChannel != null) {
        ChannelDetailSheet(
            channel = inspectedChannel,
            simQuotas = simQuotas,
            apps = dashboard.appsByChannel[inspectedChannel.key].orEmpty(),
            trend = dashboard.channelTrends[inspectedChannel.key].orEmpty(),
            hotspotClients = if (inspectedChannel.category == ChannelCategory.HOTSPOT) {
                dashboard.hotspotClients
            } else emptyList(),
            installedByRuleKey = installedByRuleKey,
            installedByUid = installedByUid,
            onDismiss = { inspectedChannelKey = null },
            onSelectApp = { appKey ->
                inspectedChannelKey = null
                inspectedAppKey = appKey
            }
        )
    }

    val inspectedApp = inspectedAppKey?.let { key ->
        dashboard.apps.firstOrNull { it.appKey == key }
    }
    if (inspectedApp != null) {
        val appItem = installedByRuleKey[inspectedApp.appKey] ?: installedByUid[inspectedApp.uid]
        AppDetailSheet(
            app = inspectedApp,
            appItem = appItem,
            trend = dashboard.appTrends[inspectedApp.appKey].orEmpty(),
            uidInspectionState = uidInspectionState,
            onInspectUid = { viewModel.inspectUidProcesses(it) },
            onClearUidInspection = { viewModel.clearUidProcessInspection() },
            onDismiss = { inspectedAppKey = null },
            onSelectChannel = { channelKey ->
                inspectedAppKey = null
                inspectedChannelKey = channelKey
            },
            onEditRoutingRule = if (appItem != null) {
                {
                    inspectedAppKey = null
                    viewModel.openAppSheet(appItem)
                }
            } else null
        )
    }
}

@Composable
private fun OverviewSubView(
    dashboard: TrafficDashboardSnapshot,
    simQuotas: Map<String, SimTrafficQuota>,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onOpenChannel: (String) -> Unit,
    onOpenApp: (String) -> Unit,
    onSwitchView: (TrafficSubView) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Physical totals card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_overview_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.lastRecordedAtMs > 0L) {
                        val timeText = remember(dashboard.lastRecordedAtMs) {
                            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                .format(Date(dashboard.lastRecordedAtMs))
                        }
                        Text(
                            text = stringResource(R.string.traffic_last_updated, timeText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_download_short),
                        value = TrafficRateFormatter.formatTotalBytes(dashboard.totalPhysicalRxBytes),
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_upload_short),
                        value = TrafficRateFormatter.formatTotalBytes(dashboard.totalPhysicalTxBytes),
                        accent = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_physical_total),
                        value = TrafficRateFormatter.formatTotalBytes(dashboard.totalPhysicalBytes),
                        accent = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                }

                val vpnTotal = dashboard.totalVpnRxBytes + dashboard.totalVpnTxBytes
                val hsTotal = dashboard.totalHotspotRxBytes + dashboard.totalHotspotTxBytes
                if (vpnTotal > 0L || hsTotal > 0L) {
                    Text(
                        text = stringResource(
                            R.string.traffic_virtual_inline_summary,
                            TrafficRateFormatter.formatTotalBytes(vpnTotal),
                            TrafficRateFormatter.formatTotalBytes(hsTotal)
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = stringResource(
                        if (dashboard.usedSystemNetStats) R.string.traffic_source_fusion
                        else R.string.traffic_source_local
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }

        // 2. Interactive trend chart
        if (dashboard.overallTrend.isNotEmpty()) {
            val trendTitleRes = when (dashboard.range) {
                TrafficTimeRange.TODAY -> R.string.traffic_trend_today
                TrafficTimeRange.DAYS_7 -> R.string.traffic_trend_7d
                TrafficTimeRange.BILLING_CYCLE -> R.string.traffic_trend_billing
                TrafficTimeRange.DAYS_30, TrafficTimeRange.ALL -> R.string.traffic_trend_30d
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val peakBytes = dashboard.overallTrend.maxOfOrNull { it.totalBytes } ?: 0L
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(trendTitleRes),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(
                                R.string.traffic_peak_badge,
                                TrafficRateFormatter.formatTotalBytes(peakBytes)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    InteractiveTrendBarChart(points = dashboard.overallTrend)
                }
            }
        }

        // 3. Top physical channels preview
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_top_channels),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.physicalChannels.size + dashboard.virtualChannels.size > 3) {
                        Text(
                            text = stringResource(R.string.traffic_view_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSwitchView(TrafficSubView.CHANNELS) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                val topChannels = (dashboard.physicalChannels + dashboard.virtualChannels).take(3)
                if (topChannels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                    }
                }
            }
        }

        // 4. Top apps preview
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_top_apps),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.apps.size > 5) {
                        Text(
                            text = stringResource(R.string.traffic_view_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSwitchView(TrafficSubView.APPS) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                val topApps = dashboard.apps.take(5)
                if (topApps.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_app_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topApps.forEachIndexed { idx, app ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val appItem = installedByRuleKey[app.appKey] ?: installedByUid[app.uid]
                        AppUsageRow(
                            app = app,
                            appItem = appItem,
                            onClick = { onOpenApp(app.appKey) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelsSubView(
    dashboard: TrafficDashboardSnapshot,
    simQuotas: Map<String, SimTrafficQuota>,
    onOpenChannel: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Section 1: Physical Channels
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
                    text = stringResource(R.string.traffic_physical_channels_section),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (dashboard.physicalChannels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    dashboard.physicalChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                    }
                }
            }
        }

        // Section 2: VPN Tunnels & Hotspot
        if (dashboard.virtualChannels.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.traffic_virtual_channels_section),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.traffic_virtual_carry_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    dashboard.virtualChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AppsSubView(
    dashboard: TrafficDashboardSnapshot,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onOpenApp: (String) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedChannelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var routedOnly by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(AppSortMode.TOTAL) }

    val channelOptions = remember(dashboard) {
        (dashboard.physicalChannels + dashboard.virtualChannels).distinctBy { it.key }
    }

    val filteredApps = remember(
        dashboard.apps,
        searchQuery,
        selectedChannelFilter,
        routedOnly,
        sortMode,
        installedByRuleKey,
        installedByUid
    ) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        dashboard.apps.asSequence()
            .filter { app ->
                val appItem = installedByRuleKey[app.appKey] ?: installedByUid[app.uid]
                if (routedOnly) {
                    val target = appItem?.targetChannelId
                    if (target.isNullOrBlank() || target == com.multiroute.model.CHANNEL_DEFAULT) return@filter false
                }
                if (selectedChannelFilter != null && app.channels.none { it.channelKey == selectedChannelFilter }) {
                    return@filter false
                }
                if (q.isNotEmpty()) {
                    val nameMatch = (appItem?.appName ?: app.label).lowercase(Locale.ROOT).contains(q)
                    val pkgMatch = app.appKey.lowercase(Locale.ROOT).contains(q)
                    val uidMatch = app.uid >= 0 && app.uid.toString().contains(q)
                    val posixMatch = SystemUidCatalog.find(app.uid)?.posixName?.lowercase(Locale.ROOT)?.contains(q) == true
                    if (!nameMatch && !pkgMatch && !uidMatch && !posixMatch) return@filter false
                }
                true
            }
            .sortedWith(
                when (sortMode) {
                    AppSortMode.TOTAL -> compareByDescending<AppUsageSummary> { it.totalBytes }
                    AppSortMode.RX -> compareByDescending<AppUsageSummary> { it.rxBytes }
                    AppSortMode.TX -> compareByDescending<AppUsageSummary> { it.txBytes }
                }
            )
            .toList()
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.traffic_search_apps_hint), maxLines = 1) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_search),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_close),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        // Filter chips (All / Routed / By Channel)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedChannelFilter == null && !routedOnly,
                onClick = {
                    selectedChannelFilter = null
                    routedOnly = false
                },
                label = { Text(stringResource(R.string.traffic_filter_all_apps), maxLines = 1) }
            )
            FilterChip(
                selected = routedOnly,
                onClick = { routedOnly = !routedOnly },
                label = { Text(stringResource(R.string.traffic_filter_routed_only), maxLines = 1) }
            )
            channelOptions.forEach { ch ->
                FilterChip(
                    selected = selectedChannelFilter == ch.key,
                    onClick = {
                        selectedChannelFilter = if (selectedChannelFilter == ch.key) null else ch.key
                    },
                    label = { Text(ch.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }

        // Sort chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                AppSortMode.TOTAL to R.string.traffic_sort_total,
                AppSortMode.RX to R.string.traffic_sort_rx,
                AppSortMode.TX to R.string.traffic_sort_tx
            ).forEach { (mode, labelRes) ->
                FilterChip(
                    selected = sortMode == mode,
                    onClick = { sortMode = mode },
                    label = { Text(stringResource(labelRes), maxLines = 1) }
                )
            }
        }

        if (filteredApps.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_no_app_data),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    itemsIndexed(filteredApps, key = { _, app -> app.appKey }) { idx, app ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 6.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                        val appItem = installedByRuleKey[app.appKey] ?: installedByUid[app.uid]
                        AppUsageRow(
                            app = app,
                            appItem = appItem,
                            onClick = { onOpenApp(app.appKey) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelUsageRow(
    channel: ChannelUsageSummary,
    simQuotas: Map<String, SimTrafficQuota> = emptyMap(),
    onClick: () -> Unit
) {
    val quota = if (channel.category == ChannelCategory.PHYSICAL &&
        channel.transportType.equals("cellular", ignoreCase = true)
    ) {
        SimTrafficQuotaPolicy.findQuotaForChannel(simQuotas, channel.key, channel.simSubId)
    } else null
    val quotaEval = quota?.let { SimTrafficQuotaPolicy.evaluate(channel.totalBytes, it) }
        ?.takeIf { it.level != QuotaAlertLevel.NONE }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(getTransportIcon(channel.transportType)),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = channel.label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${TrafficRateFormatter.formatTotalBytes(channel.totalBytes)} (${channel.sharePercent}%)",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface
            )
            Icon(
                painter = painterResource(R.drawable.ic_symbol_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.outline
            )
        }
        LinearProgressIndicator(
            progress = { (channel.sharePercent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (channel.category == ChannelCategory.PHYSICAL) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.tertiary
            },
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        Text(
            text = "↓ ${TrafficRateFormatter.formatTotalBytes(channel.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(channel.txBytes)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.outline
        )
        if (quotaEval != null) {
            SimQuotaProgressBanner(eval = quotaEval)
        }
    }
}

@Composable
private fun SimQuotaProgressBanner(eval: com.multiroute.data.SimQuotaEvaluation) {
    val barColor = when (eval.level) {
        QuotaAlertLevel.EXCEEDED -> MaterialTheme.colorScheme.error
        QuotaAlertLevel.WARNING -> Color(0xFFB26A00)
        else -> MaterialTheme.colorScheme.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(
                    R.string.traffic_quota_progress,
                    TrafficRateFormatter.formatTotalBytes(eval.usedBytes),
                    TrafficRateFormatter.formatTotalBytes(eval.quotaBytes),
                    eval.usedPercent
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = if (eval.level != QuotaAlertLevel.NORMAL) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = barColor
            )
            if (eval.level == QuotaAlertLevel.WARNING || eval.level == QuotaAlertLevel.EXCEEDED) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = barColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = stringResource(
                            if (eval.level == QuotaAlertLevel.EXCEEDED) R.string.traffic_quota_badge_exceeded
                            else R.string.traffic_quota_badge_warning
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = barColor,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
        LinearProgressIndicator(
            progress = { (eval.usedPercent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
}

@Composable
private fun SimQuotaConfigDialog(
    simOptions: List<Pair<String, String>>,
    quotas: Map<String, SimTrafficQuota>,
    onSave: (String, SimTrafficQuota) -> Unit,
    onClear: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val allTargets = remember(simOptions) {
        listOf(SimTrafficQuotaPolicy.DEFAULT_KEY to "") + simOptions
    }
    var selectedKey by remember { mutableStateOf(simOptions.firstOrNull()?.first ?: SimTrafficQuotaPolicy.DEFAULT_KEY) }
    val existing = quotas[selectedKey] ?: SimTrafficQuota()
    var startDayInput by remember(selectedKey, quotas) { mutableStateOf(existing.billingStartDay.toString()) }
    var quotaGbInput by remember(selectedKey, quotas) {
        mutableStateOf(
            if (existing.monthlyQuotaMb <= 0L) "0"
            else String.format(Locale.US, "%.2f", existing.monthlyQuotaMb / 1024.0).trimEnd('0').trimEnd('.')
        )
    }
    var warnPercent by remember(selectedKey, quotas) { mutableStateOf(existing.warnPercent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.traffic_quota_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.traffic_quota_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allTargets.forEach { (key, label) ->
                        val chipLabel = if (key == SimTrafficQuotaPolicy.DEFAULT_KEY) {
                            stringResource(R.string.traffic_quota_default_profile)
                        } else label
                        FilterChip(
                            selected = selectedKey == key,
                            onClick = { selectedKey = key },
                            label = { Text(chipLabel, maxLines = 1) }
                        )
                    }
                }
                OutlinedTextField(
                    value = startDayInput,
                    onValueChange = { v -> startDayInput = v.filter { it.isDigit() }.take(2) },
                    label = { Text(stringResource(R.string.traffic_quota_start_day_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (selectedKey != SimTrafficQuotaPolicy.DEFAULT_KEY) {
                    OutlinedTextField(
                        value = quotaGbInput,
                        onValueChange = { v -> quotaGbInput = v.filter { it.isDigit() || it == '.' }.take(8) },
                        label = { Text(stringResource(R.string.traffic_quota_limit_gb_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.traffic_quota_warn_threshold),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(70, 80, 90).forEach { pct ->
                            FilterChip(
                                selected = warnPercent == pct,
                                onClick = { warnPercent = pct },
                                label = { Text("${pct}%") }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val day = (startDayInput.toIntOrNull() ?: 1).coerceIn(1, 31)
                    val mb = if (selectedKey == SimTrafficQuotaPolicy.DEFAULT_KEY) {
                        0L
                    } else {
                        ((quotaGbInput.toDoubleOrNull() ?: 0.0) * 1024.0).toLong().coerceAtLeast(0L)
                    }
                    onSave(selectedKey, SimTrafficQuota(day, mb, warnPercent))
                }
            ) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (quotas.containsKey(selectedKey)) {
                    TextButton(onClick = { onClear(selectedKey) }) {
                        Text(stringResource(R.string.traffic_quota_clear), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        }
    )
}

@Composable
private fun AppUsageRow(
    app: AppUsageSummary,
    appItem: com.multiroute.model.AppItem?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (appItem != null) {
            AppIcon(drawable = appItem.icon, size = 32.dp)
        } else {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = app.label.take(1).uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = appItem?.appName ?: app.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (appItem == null && app.uid >= 0 && app.label != "UID ${app.uid}") {
                    SystemUidBadge(uid = app.uid)
                }
                if (app.verification != null) {
                    VerificationStatusPill(state = app.verification)
                }
            }
            val topCh = app.channels.firstOrNull()?.channelLabel
            val sub = if (topCh != null) {
                "↓ ${TrafficRateFormatter.formatTotalBytes(app.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(app.txBytes)} · $topCh"
            } else {
                "↓ ${TrafficRateFormatter.formatTotalBytes(app.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(app.txBytes)}"
            }
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = TrafficRateFormatter.formatTotalBytes(app.totalBytes),
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            painter = painterResource(R.drawable.ic_symbol_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.outline
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelDetailSheet(
    channel: ChannelUsageSummary,
    simQuotas: Map<String, SimTrafficQuota>,
    apps: List<com.multiroute.data.ChannelAppUsage>,
    trend: List<TrafficTrendPoint>,
    hotspotClients: List<com.multiroute.hotspot.HotspotClientTraffic>,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onDismiss: () -> Unit,
    onSelectApp: (String) -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    painter = painterResource(getTransportIcon(channel.transportType)),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channel.label,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val catRes = when (channel.category) {
                        ChannelCategory.PHYSICAL -> R.string.traffic_cat_physical
                        ChannelCategory.VPN -> R.string.traffic_cat_vpn
                        ChannelCategory.HOTSPOT -> R.string.traffic_cat_hotspot
                    }
                    Text(
                        text = "${stringResource(catRes)} · ${channel.interfaceName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_download_short),
                    value = TrafficRateFormatter.formatTotalBytes(channel.rxBytes),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_upload_short),
                    value = TrafficRateFormatter.formatTotalBytes(channel.txBytes),
                    accent = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_sort_total),
                    value = TrafficRateFormatter.formatTotalBytes(channel.totalBytes),
                    accent = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
            }

            if (trend.any { it.totalBytes > 0L }) {
                InteractiveTrendBarChart(points = trend)
            }

            if (channel.category == ChannelCategory.PHYSICAL &&
                channel.transportType.equals("cellular", ignoreCase = true)
            ) {
                val quota = SimTrafficQuotaPolicy.findQuotaForChannel(simQuotas, channel.key, channel.simSubId)
                val eval = quota?.let { SimTrafficQuotaPolicy.evaluate(channel.totalBytes, it) }
                    ?.takeIf { it.level != QuotaAlertLevel.NONE }
                if (eval != null) {
                    SimQuotaProgressBanner(eval = eval)
                }
            }

            if (hotspotClients.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.traffic_hotspot_clients_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        hotspotClients.forEachIndexed { idx, client ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = client.mac,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "↓ ${TrafficRateFormatter.formatTotalBytes(client.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(client.txBytes)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.traffic_channel_apps_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            if (apps.isEmpty()) {
                Text(
                    text = stringResource(R.string.traffic_no_app_data),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            } else {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        apps.forEachIndexed { idx, app ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            val appItem = installedByRuleKey[app.appKey] ?: installedByUid[app.uid]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectApp(app.appKey) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (appItem != null) {
                                    AppIcon(drawable = appItem.icon, size = 28.dp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = appItem?.appName ?: app.label,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            modifier = Modifier.weight(1f, fill = false),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (appItem == null && app.uid >= 0 && app.label != "UID ${app.uid}") {
                                            SystemUidBadge(uid = app.uid)
                                        }
                                    }
                                    Text(
                                        text = "↓ ${TrafficRateFormatter.formatTotalBytes(app.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(app.txBytes)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                                Text(
                                    text = "${TrafficRateFormatter.formatTotalBytes(app.totalBytes)} (${app.sharePercent}%)",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppDetailSheet(
    app: AppUsageSummary,
    appItem: com.multiroute.model.AppItem?,
    trend: List<TrafficTrendPoint>,
    uidInspectionState: UidProcessInspectionState,
    onInspectUid: (Int) -> Unit,
    onClearUidInspection: () -> Unit,
    onDismiss: () -> Unit,
    onSelectChannel: (String) -> Unit,
    onEditRoutingRule: (() -> Unit)?
) {
    val shouldInspectUid = app.uid >= 0 && (SystemUidCatalog.isSystemOrSpecialUid(app.uid) || appItem == null)
    if (shouldInspectUid) {
        LaunchedEffect(app.uid) {
            onInspectUid(app.uid)
        }
        DisposableEffect(app.uid) {
            onDispose { onClearUidInspection() }
        }
    }
    val sysUidInfo = remember(app.uid) { SystemUidCatalog.find(app.uid) }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (appItem != null) {
                    AppIcon(drawable = appItem.icon, size = 40.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = appItem?.appName ?: app.label,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (app.verification != null) {
                            VerificationStatusPill(state = app.verification)
                        }
                    }
                    val subtitle = when {
                        app.uid >= 0 && app.appKey == "uid:${app.uid}" && sysUidInfo != null ->
                            "UID ${app.uid} · ${sysUidInfo.posixName}"
                        app.uid >= 0 && app.appKey == "uid:${app.uid}" ->
                            "UID ${app.uid}"
                        app.uid >= 0 ->
                            "${app.appKey} · UID ${app.uid}"
                        else -> app.appKey
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_download_short),
                    value = TrafficRateFormatter.formatTotalBytes(app.rxBytes),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_upload_short),
                    value = TrafficRateFormatter.formatTotalBytes(app.txBytes),
                    accent = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_sort_total),
                    value = TrafficRateFormatter.formatTotalBytes(app.totalBytes),
                    accent = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
            }

            val fgBgTotal = app.foregroundBytes + app.backgroundBytes
            if (fgBgTotal > 0L) {
                val fgRatio = (app.foregroundBytes.toFloat() / fgBgTotal.toFloat()).coerceIn(0f, 1f)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.traffic_fg_bg_title),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LinearProgressIndicator(
                            progress = { fgRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${stringResource(R.string.traffic_fg_label)} ${TrafficRateFormatter.formatTotalBytes(app.foregroundBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${stringResource(R.string.traffic_bg_label)} ${TrafficRateFormatter.formatTotalBytes(app.backgroundBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }

            if (trend.any { it.totalBytes > 0L }) {
                InteractiveTrendBarChart(points = trend)
            }

            Text(
                text = stringResource(R.string.traffic_app_channels_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.channels.forEachIndexed { idx, ch ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectChannel(ch.channelKey) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(getTransportIcon(ch.transportType)),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ch.channelLabel,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "↓ ${TrafficRateFormatter.formatTotalBytes(ch.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(ch.txBytes)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            Text(
                                text = "${TrafficRateFormatter.formatTotalBytes(ch.totalBytes)} (${ch.sharePercent}%)",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }

            if (shouldInspectUid) {
                SystemUidProcessInspectionCard(
                    uid = app.uid,
                    sysUidInfo = sysUidInfo,
                    inspectionState = uidInspectionState,
                    onRefresh = { onInspectUid(app.uid) }
                )
            }

            if (onEditRoutingRule != null) {
                Button(
                    onClick = onEditRoutingRule,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_tune),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.traffic_edit_routing_rule))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TrafficStatMetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun InteractiveTrendBarChart(
    points: List<TrafficTrendPoint>
) {
    val rxColor = MaterialTheme.colorScheme.primary
    val txColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val selectedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val maxTotal = points.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
    var selectedIdx by remember(points) { mutableStateOf<Int?>(null) }

    val scrollable = points.size > 12
    val scrollState = rememberScrollState()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val barRow: @Composable () -> Unit = {
            Row(
                modifier = if (scrollable) {
                    Modifier.horizontalScroll(scrollState)
                } else {
                    Modifier.fillMaxWidth()
                },
                horizontalArrangement = Arrangement.spacedBy(if (scrollable) 6.dp else 4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                points.forEachIndexed { idx, pt ->
                    val isSelected = selectedIdx == idx
                    val slotModifier = if (scrollable) {
                        Modifier.width(34.dp)
                    } else {
                        Modifier.weight(1f)
                    }
                    Column(
                        modifier = slotModifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) selectedTrackColor else Color.Transparent)
                            .clickable {
                                selectedIdx = if (isSelected) null else idx
                            }
                            .padding(vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Canvas(
                            modifier = Modifier
                                .width(14.dp)
                                .height(88.dp)
                        ) {
                            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset.Zero,
                                size = Size(size.width, size.height),
                                cornerRadius = corner
                            )
                            if (pt.totalBytes > 0L) {
                                val totalRatio = (pt.totalBytes.toFloat() / maxTotal.toFloat()).coerceIn(0.05f, 1f)
                                val totalHeight = size.height * totalRatio
                                val rxRatio = pt.rxBytes.toFloat() / pt.totalBytes.toFloat()
                                val rxHeight = totalHeight * rxRatio
                                val txHeight = (totalHeight - rxHeight).coerceAtLeast(0f)
                                if (txHeight > 0f) {
                                    drawRoundRect(
                                        color = txColor,
                                        topLeft = Offset(0f, size.height - totalHeight),
                                        size = Size(size.width, txHeight),
                                        cornerRadius = corner
                                    )
                                }
                                if (rxHeight > 0f) {
                                    drawRoundRect(
                                        color = rxColor,
                                        topLeft = Offset(0f, size.height - rxHeight),
                                        size = Size(size.width, rxHeight),
                                        cornerRadius = corner
                                    )
                                }
                            }
                        }
                        val showLabel = !scrollable || idx % 2 == 0 || isSelected
                        Text(
                            text = if (showLabel) pt.label else "",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }
        }
        barRow()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChartLegendDot(color = rxColor, label = stringResource(R.string.traffic_download_short))
                ChartLegendDot(color = txColor, label = stringResource(R.string.traffic_upload_short))
            }
            val selectedPoint = selectedIdx?.let { points.getOrNull(it) }
            Text(
                text = if (selectedPoint != null) {
                    "${selectedPoint.label} · ↓ ${TrafficRateFormatter.formatTotalBytes(selectedPoint.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(selectedPoint.txBytes)}"
                } else {
                    stringResource(R.string.traffic_tap_bar_hint)
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = if (selectedPoint != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VerificationStatusPill(state: AppEgressVerificationState) {
    val (textRes, dotColor, bgColor) = when (state) {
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
    Surface(shape = RoundedCornerShape(6.dp), color = bgColor) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = dotColor
            )
        }
    }
}

@Composable
private fun SystemUidBadge(uid: Int) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = "UID $uid",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun SystemUidProcessInspectionCard(
    uid: Int,
    sysUidInfo: com.multiroute.util.SystemUidInfo?,
    inspectionState: UidProcessInspectionState,
    onRefresh: () -> Unit
) {
    val isLoading = inspectionState is UidProcessInspectionState.Loading && inspectionState.uid == uid
    val loaded: UidProcessInspectionResult? = (inspectionState as? UidProcessInspectionState.Loaded)
        ?.result
        ?.takeIf { it.uid == uid }
    var expandOtherProcesses by remember(uid) { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.traffic_uid_inspect_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_refresh),
                            contentDescription = stringResource(R.string.traffic_uid_inspect_refresh_cd),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (sysUidInfo != null) {
                Text(
                    text = stringResource(sysUidInfo.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (loaded == null) {
                if (isLoading) {
                    Text(
                        text = stringResource(R.string.traffic_uid_inspect_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            } else if (!loaded.hasRootAccess) {
                Text(
                    text = stringResource(R.string.traffic_uid_inspect_need_root),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            } else {
                if (!loaded.socketProbeAvailable) {
                    Text(
                        text = stringResource(R.string.traffic_uid_inspect_no_ss),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    Text(
                        text = stringResource(R.string.traffic_uid_inspect_sockets_header),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (loaded.activeSocketProcesses.isEmpty()) {
                        Text(
                            text = stringResource(R.string.traffic_uid_inspect_no_sockets),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            loaded.activeSocketProcesses.forEachIndexed { idx, proc ->
                                if (idx > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                }
                                ActiveSocketProcessRow(proc = proc)
                            }
                        }
                    }
                }

                if (loaded.associatedPackages.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_uid_inspect_packages_header),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = loaded.associatedPackages.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val distinctOtherNames = remember(loaded.otherRunningProcesses) {
                    loaded.otherRunningProcesses.map { it.name }.distinct()
                }
                if (loaded.activeSocketProcesses.isEmpty() && distinctOtherNames.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_uid_inspect_other_procs_header),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val shown = distinctOtherNames.take(6)
                    val extra = (distinctOtherNames.size - shown.size).coerceAtLeast(0)
                    val summary = if (extra > 0) {
                        "${shown.joinToString(", ")} (+$extra)"
                    } else {
                        shown.joinToString(", ")
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (loaded.kernelThreadCount > 0) {
                        Text(
                            text = stringResource(R.string.traffic_uid_inspect_other_procs_note, loaded.kernelThreadCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else if (loaded.totalOtherRunningProcessCount > 0) {
                    Text(
                        text = stringResource(
                            R.string.traffic_uid_inspect_other_procs_collapsed,
                            loaded.totalOtherRunningProcessCount
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { expandOtherProcesses = !expandOtherProcesses }
                            .padding(vertical = 2.dp)
                    )
                    if (expandOtherProcesses) {
                        val shown = distinctOtherNames.take(12)
                        val extra = (distinctOtherNames.size - shown.size).coerceAtLeast(0)
                        val summary = if (extra > 0) {
                            "${shown.joinToString(", ")} (+$extra)"
                        } else {
                            shown.joinToString(", ")
                        }
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (loaded.kernelThreadCount > 0) {
                            Text(
                                text = stringResource(R.string.traffic_uid_inspect_other_procs_note, loaded.kernelThreadCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.traffic_uid_inspect_disclaimer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun ActiveSocketProcessRow(proc: UidActiveSocketProcess) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = proc.processName,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (proc.pid > 0) {
                Text(
                    text = "PID ${proc.pid}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline
                )
            }
            val badgeColor = if (proc.hasExternalActivity) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline
            }
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = badgeColor.copy(alpha = 0.14f)
            ) {
                Text(
                    text = stringResource(
                        if (proc.hasExternalActivity) R.string.traffic_uid_inspect_external
                        else R.string.traffic_uid_inspect_loopback
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        val parts = buildList {
            if (proc.tcpCount > 0) add("TCP ${proc.tcpCount}")
            if (proc.udpCount > 0) add("UDP ${proc.udpCount}")
            if (proc.listenCount > 0) add("LISTEN ${proc.listenCount}")
            if (proc.samplePorts.isNotEmpty()) {
                add(stringResource(R.string.traffic_uid_inspect_ports, proc.samplePorts.joinToString(",")))
            }
        }
        if (parts.isNotEmpty()) {
            Text(
                text = parts.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (proc.tcpRxBytes > 0L || proc.tcpTxBytes > 0L) {
            Text(
                text = stringResource(
                    R.string.traffic_uid_inspect_tcp_bytes,
                    TrafficRateFormatter.formatTotalBytes(proc.tcpRxBytes),
                    TrafficRateFormatter.formatTotalBytes(proc.tcpTxBytes)
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
