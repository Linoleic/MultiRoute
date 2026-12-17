package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.NetStatsParser
import com.multiroute.util.TrafficPoint
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.multiroute.util.StaticUidAttribution
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class TrafficSubView {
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

internal fun Modifier.consumeHorizontalNestedScroll(): Modifier = nestedScroll(
    object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource
        ): Offset = Offset(x = available.x, y = 0f)

        override suspend fun onPostFling(
            consumed: Velocity,
            available: Velocity
        ): Velocity = Velocity(x = available.x, y = 0f)
    }
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TrafficStatsTab(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val range by viewModel.trafficTimeRange.collectAsState()
    val dashboard by viewModel.trafficDashboard.collectAsState()
    val simQuotas by viewModel.simTrafficQuotas.collectAsState()
    val isRefreshing by viewModel.isRefreshingTrafficHistory.collectAsState()
    val channelTraffic by viewModel.channelTraffic.collectAsState()
    val liveProcessSnapshot by viewModel.liveProcessSnapshot.collectAsState()

    var isRealtimeMode by rememberSaveable { mutableStateOf(true) }
    var isRealtimePaused by rememberSaveable { mutableStateOf(false) }
    var subView by rememberSaveable { mutableStateOf(TrafficSubView.OVERVIEW) }
    var inspectedChannelKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedAppKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedLiveProcess by remember { mutableStateOf<LiveProcessTrafficEntry?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshTrafficHistory(captureNow = true)
    }

    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(isRealtimeMode, isRealtimePaused, lifecycle) {
        if (!isRealtimeMode || isRealtimePaused) return@LaunchedEffect
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { viewModel.observeChannelTraffic() }
            launch { viewModel.observeLiveProcessTraffic() }
        }
    }

    val physicalSpeedHistory = remember { mutableStateListOf<TrafficPoint>() }
    LaunchedEffect(channelTraffic, isRealtimeMode, isRealtimePaused) {
        if (!isRealtimeMode || isRealtimePaused || channelTraffic.isEmpty()) return@LaunchedEffect
        var rx = 0L
        var tx = 0L
        var hasAnySample = false
        for (ch in uiState.channels) {
            if (ch.isVpn || ch.isHotspot) continue
            val st = channelTraffic[ch.interfaceName] ?: continue
            if (st.hasSpeedSample) {
                hasAnySample = true
                rx += st.rxBytesPerSec
                tx += st.txBytesPerSec
            }
        }
        if (hasAnySample) {
            if (physicalSpeedHistory.size >= ChannelTrafficTracker.DEFAULT_HISTORY_POINTS) {
                physicalSpeedHistory.removeAt(0)
            }
            physicalSpeedHistory.add(TrafficPoint(rxBytesPerSec = rx, txBytesPerSec = tx))
        }
    }

    val installedByRuleKey = remember(uiState.routing.baseApps) {
        uiState.routing.baseApps.associateBy { it.ruleKey }
    }
    val installedByUid = remember(uiState.routing.baseApps) {
        uiState.routing.baseApps
            .groupBy { it.uid }
            .mapNotNull { (uid, items) ->
                if (items.size == 1 && SystemUidCatalog.find(uid) == null) uid to items.first() else null
            }
            .toMap()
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
            // Animated 5-slot sliding-pill time-range switcher (Realtime | Today | 7d | 30d | Cycle)
            val timeOptions = listOf(
                null to R.string.traffic_range_realtime,
                TrafficTimeRange.TODAY to R.string.traffic_range_today,
                TrafficTimeRange.DAYS_7 to R.string.traffic_range_7d_short,
                TrafficTimeRange.DAYS_30 to R.string.traffic_range_30d_short,
                TrafficTimeRange.BILLING_CYCLE to R.string.traffic_range_billing_short
            )
            AnimatedTimeRangeBar(
                options = timeOptions,
                selectedIndex = if (isRealtimeMode) 0 else timeOptions.indexOfFirst { it.first == range }.coerceAtLeast(1),
                onSelect = { idx ->
                    val target = timeOptions[idx].first
                    if (target == null) {
                        isRealtimeMode = true
                    } else {
                        isRealtimeMode = false
                        viewModel.setTrafficTimeRange(target)
                    }
                },
                modifier = Modifier.padding(top = 6.dp)
            )

            // 3-segment view switcher: Overview | Channels | (Apps or Processes)
            val toggleColors = ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            val thirdLabelRes = if (isRealtimeMode) R.string.traffic_tab_processes else R.string.traffic_tab_apps
            val tabs = listOf(
                Triple(TrafficSubView.OVERVIEW, R.string.traffic_tab_overview, ButtonGroupDefaults.connectedLeadingButtonShapes()),
                Triple(TrafficSubView.CHANNELS, R.string.traffic_tab_channels, ButtonGroupDefaults.connectedMiddleButtonShapes()),
                Triple(TrafficSubView.APPS, thirdLabelRes, ButtonGroupDefaults.connectedTrailingButtonShapes())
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
                                AnimatedContent(
                                    targetState = labelRes,
                                    transitionSpec = {
                                        fadeIn(tween(180)).togetherWith(fadeOut(tween(130)))
                                    },
                                    label = "subview_tab_label"
                                ) { targetLabelRes ->
                                    Text(
                                        text = stringResource(targetLabelRes),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }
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

            AnimatedContent(
                targetState = isRealtimeMode,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val toHistorical = !targetState && initialState
                    val slideIn = slideInHorizontally(
                        animationSpec = tween(220, easing = FastOutSlowInEasing)
                    ) { if (toHistorical) it / 14 else -it / 14 } + fadeIn(tween(220))
                    val slideOut = slideOutHorizontally(
                        animationSpec = tween(160, easing = FastOutSlowInEasing)
                    ) { if (toHistorical) -it / 14 else it / 14 } + fadeOut(tween(150))
                    slideIn togetherWith slideOut
                },
                label = "traffic_mode"
            ) { realtime ->
                if (realtime) {
                    AnimatedContent(
                        targetState = subView,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            val forward = targetState.ordinal > initialState.ordinal
                            val slideIn = slideInHorizontally(
                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                            ) { if (forward) it / 14 else -it / 14 } + fadeIn(tween(220))
                            val slideOut = slideOutHorizontally(
                                animationSpec = tween(160, easing = FastOutSlowInEasing)
                            ) { if (forward) -it / 14 else it / 14 } + fadeOut(tween(150))
                            slideIn togetherWith slideOut
                        },
                        label = "live_subview"
                    ) { targetView ->
                        when (targetView) {
                            TrafficSubView.OVERVIEW -> LiveTrafficOverviewView(
                                channels = uiState.channels,
                                channelTraffic = channelTraffic,
                                physicalSpeedHistory = physicalSpeedHistory,
                                processSnapshot = liveProcessSnapshot,
                                isPaused = isRealtimePaused,
                                onTogglePause = { isRealtimePaused = !isRealtimePaused },
                                installedByUid = installedByUid,
                                onSwitchToChannels = { subView = TrafficSubView.CHANNELS },
                                onSwitchToProcesses = { subView = TrafficSubView.APPS },
                                onInspectProcess = { inspectedLiveProcess = it }
                            )
                            TrafficSubView.CHANNELS -> LiveTrafficChannelsView(
                                channels = uiState.channels,
                                channelTraffic = channelTraffic,
                                isPaused = isRealtimePaused
                            )
                            TrafficSubView.APPS -> LiveTrafficProcessesView(
                                processSnapshot = liveProcessSnapshot,
                                installedByUid = installedByUid,
                                isPaused = isRealtimePaused,
                                onTogglePause = { isRealtimePaused = !isRealtimePaused },
                                onInspectProcess = { inspectedLiveProcess = it }
                            )
                        }
                    }
                } else {
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = { viewModel.refreshTrafficHistory(captureNow = true) },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        AnimatedContent(
                            targetState = subView,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                val forward = targetState.ordinal > initialState.ordinal
                                val slideIn = slideInHorizontally(
                                    animationSpec = tween(220, easing = FastOutSlowInEasing)
                                ) { if (forward) it / 14 else -it / 14 } + fadeIn(tween(220))
                                val slideOut = slideOutHorizontally(
                                    animationSpec = tween(160, easing = FastOutSlowInEasing)
                                ) { if (forward) -it / 14 else it / 14 } + fadeOut(tween(150))
                                slideIn togetherWith slideOut
                            },
                            label = "traffic_subview"
                        ) { targetView ->
                            when (targetView) {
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
                }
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

    val liveProc = inspectedLiveProcess
    if (liveProc != null) {
        LiveProcessConnectionsSheet(
            process = liveProc,
            appItem = installedByUid[liveProc.uid],
            onDismiss = { inspectedLiveProcess = null }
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
    var selectedTrendIdx by remember(dashboard.overallTrend) { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Unified Hero card: totals + dashed-grid trend chart
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val selectedPoint = selectedTrendIdx?.let { dashboard.overallTrend.getOrNull(it) }
                val displayTotal = selectedPoint?.totalBytes ?: dashboard.totalPhysicalBytes
                val displayRx = selectedPoint?.rxBytes ?: dashboard.totalPhysicalRxBytes
                val displayTx = selectedPoint?.txBytes ?: dashboard.totalPhysicalTxBytes

                val selectedLabelText = if (selectedPoint != null) {
                    stringResource(R.string.traffic_selected_slot_label, selectedPoint.label)
                } else {
                    stringResource(R.string.traffic_physical_total)
                }
                val totalDisplayText = TrafficRateFormatter.formatTotalBytes(displayTotal)
                val rxTxDisplayText = "↓ ${TrafficRateFormatter.formatTotalBytes(displayRx)} · ↑ ${TrafficRateFormatter.formatTotalBytes(displayTx)}"

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedContent(
                        targetState = selectedLabelText to (selectedPoint != null),
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 5 })
                                .togetherWith(fadeOut(tween(130)) + slideOutVertically(tween(130)) { -it / 5 })
                                .using(null)
                        },
                        contentAlignment = Alignment.CenterStart,
                        label = "hero_eyebrow"
                    ) { (text, isSlot) ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isSlot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = if (isSlot) {
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { selectedTrendIdx = null }
                            } else {
                                Modifier
                            }
                        )
                    }
                    val (rxLegendColor, txLegendColor) = rememberTrafficSemanticColors()
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChartLegendDot(
                            color = rxLegendColor,
                            label = stringResource(R.string.traffic_download_short)
                        )
                        ChartLegendDot(
                            color = txLegendColor,
                            label = stringResource(R.string.traffic_upload_short)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    AnimatedContent(
                        targetState = totalDisplayText,
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 4 })
                                .togetherWith(fadeOut(tween(130)) + slideOutVertically(tween(130)) { -it / 4 })
                                .using(null)
                        },
                        contentAlignment = Alignment.CenterStart,
                        label = "hero_total"
                    ) { formatted ->
                        Text(
                            text = formatted,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    AnimatedContent(
                        targetState = rxTxDisplayText,
                        transitionSpec = {
                            fadeIn(tween(180)).togetherWith(fadeOut(tween(130)))
                                .using(null)
                        },
                        contentAlignment = Alignment.CenterEnd,
                        label = "hero_rx_tx"
                    ) { formatted ->
                        Text(
                            text = formatted,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }

                if (dashboard.overallTrend.isNotEmpty()) {
                    InteractiveTrendBarChart(
                        points = dashboard.overallTrend,
                        selectedIdx = selectedTrendIdx,
                        onSelectIdx = { selectedTrendIdx = it },
                        showInlineHeaderReadout = false,
                        chartHeight = 124.dp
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
                        color = MaterialTheme.colorScheme.outline
                    )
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

private fun TrafficTimeRange.displayOrder(): Int = when (this) {
    TrafficTimeRange.TODAY -> 0
    TrafficTimeRange.DAYS_7 -> 1
    TrafficTimeRange.DAYS_30 -> 2
    TrafficTimeRange.BILLING_CYCLE -> 3
    TrafficTimeRange.ALL -> 4
}

@Composable
private fun ChannelsSubView(
    dashboard: TrafficDashboardSnapshot,
    simQuotas: Map<String, SimTrafficQuota>,
    onOpenChannel: (String) -> Unit
) {
    AnimatedContent(
        targetState = dashboard.range,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val forward = targetState.displayOrder() > initialState.displayOrder()
            val enter = slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) {
                if (forward) it / 16 else -it / 16
            } + fadeIn(tween(200))
            val exit = slideOutHorizontally(tween(150, easing = FastOutSlowInEasing)) {
                if (forward) -it / 16 else it / 16
            } + fadeOut(tween(140))
            enter togetherWith exit
        },
        label = "channels_range"
    ) { _ ->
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
}

@Composable
private fun AppsSubView(
    dashboard: TrafficDashboardSnapshot,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onOpenApp: (String) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var selectedChannelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var routedOnly by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(AppSortMode.TOTAL) }
    var showSortMenu by remember { mutableStateOf(false) }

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
        // Single compact toolbar row: Search icon + scrollable filter pills + sort dropdown pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val searchActive = searchExpanded || searchQuery.isNotEmpty()
            Surface(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable {
                        if (searchExpanded && searchQuery.isEmpty()) {
                            searchExpanded = false
                        } else {
                            searchExpanded = !searchExpanded
                        }
                    },
                shape = CircleShape,
                color = if (searchActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_search),
                        contentDescription = stringResource(R.string.traffic_search_cd),
                        modifier = Modifier.size(18.dp),
                        tint = if (searchActive) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .consumeHorizontalNestedScroll()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactFilterPill(
                    label = stringResource(R.string.traffic_filter_all_short),
                    selected = selectedChannelFilter == null && !routedOnly,
                    onClick = {
                        selectedChannelFilter = null
                        routedOnly = false
                    }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_filter_routed_short),
                    selected = routedOnly,
                    onClick = { routedOnly = !routedOnly }
                )
                channelOptions.forEach { ch ->
                    CompactFilterPill(
                        label = ch.label,
                        selected = selectedChannelFilter == ch.key,
                        onClick = {
                            selectedChannelFilter = if (selectedChannelFilter == ch.key) null else ch.key
                        }
                    )
                }
            }

            Box {
                val currentSortRes = when (sortMode) {
                    AppSortMode.TOTAL -> R.string.traffic_sort_total
                    AppSortMode.RX -> R.string.traffic_sort_rx
                    AppSortMode.TX -> R.string.traffic_sort_tx
                }
                Surface(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSortMenu = true },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(currentSortRes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_arrow_drop_down),
                            contentDescription = stringResource(R.string.traffic_sort_cd),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    listOf(
                        AppSortMode.TOTAL to R.string.traffic_sort_total,
                        AppSortMode.RX to R.string.traffic_sort_rx,
                        AppSortMode.TX to R.string.traffic_sort_tx
                    ).forEach { (mode, labelRes) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(labelRes)) },
                            trailingIcon = if (sortMode == mode) {
                                {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_symbol_check),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else null,
                            onClick = {
                                sortMode = mode
                                showSortMenu = false
                            }
                        )
                    }
                }
            }
        }

        val searchFocusRequester = remember { FocusRequester() }
        LaunchedEffect(searchExpanded) {
            if (searchExpanded) {
                runCatching { searchFocusRequester.requestFocus() }
            }
        }

        AnimatedVisibility(
            visible = searchExpanded || searchQuery.isNotEmpty(),
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
            ) + fadeIn(tween(180)),
            exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(tween(140))
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_search),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.traffic_search_apps_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                        )
                    }
                    IconButton(
                        onClick = {
                            searchQuery = ""
                            searchExpanded = false
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_close),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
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
                        Column(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(
                                    dampingRatio = 0.85f,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                fadeOutSpec = tween(150)
                            )
                        ) {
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
        var barAppeared by remember(channel.key) { mutableStateOf(false) }
        LaunchedEffect(channel.key) { barAppeared = true }
        val targetShare = (channel.sharePercent / 100f).coerceIn(0f, 1f)
        val animatedShare by animateFloatAsState(
            targetValue = if (barAppeared) targetShare else 0f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "channel_share_${channel.key}"
        )
        LinearProgressIndicator(
            progress = { animatedShare },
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
        var quotaAppeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { quotaAppeared = true }
        val targetQuota = (eval.usedPercent / 100f).coerceIn(0f, 1f)
        val animatedQuota by animateFloatAsState(
            targetValue = if (quotaAppeared) targetQuota else 0f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "sim_quota_progress"
        )
        LinearProgressIndicator(
            progress = { animatedQuota },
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
            Text(
                text = "↓ ${TrafficRateFormatter.formatTotalBytes(app.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(app.txBytes)}",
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

            val (sheetRxColor, sheetTxColor) = rememberTrafficSemanticColors()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_download_short),
                    value = TrafficRateFormatter.formatTotalBytes(channel.rxBytes),
                    accent = sheetRxColor,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_upload_short),
                    value = TrafficRateFormatter.formatTotalBytes(channel.txBytes),
                    accent = sheetTxColor,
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
    onDismiss: () -> Unit,
    onSelectChannel: (String) -> Unit,
    onEditRoutingRule: (() -> Unit)?
) {
    val context = LocalContext.current
    val staticAttribution by produceState<StaticUidAttribution?>(initialValue = null, key1 = app.uid) {
        value = if (NetStatsParser.isTrackableUid(app.uid)) {
            withContext(Dispatchers.IO) {
                SystemUidCatalog.resolveStaticAttribution(context, app.uid)
            }
        } else {
            null
        }
    }
    val sysUidInfo = remember(app.uid) { SystemUidCatalog.find(app.uid) }
    val showStaticAttribution = NetStatsParser.isTrackableUid(app.uid) && (
        SystemUidCatalog.isSystemOrSpecialUid(app.uid) ||
            appItem == null ||
            (staticAttribution?.totalPackageCount ?: 0) > 1
        )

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
                        app.uid < 0 && sysUidInfo != null ->
                            sysUidInfo.posixName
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

            val (appRxColor, appTxColor) = rememberTrafficSemanticColors()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_download_short),
                    value = TrafficRateFormatter.formatTotalBytes(app.rxBytes),
                    accent = appRxColor,
                    modifier = Modifier.weight(1f)
                )
                TrafficStatMetricBox(
                    label = stringResource(R.string.traffic_upload_short),
                    value = TrafficRateFormatter.formatTotalBytes(app.txBytes),
                    accent = appTxColor,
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
                        var fgAppeared by remember(app.appKey) { mutableStateOf(false) }
                        LaunchedEffect(app.appKey) { fgAppeared = true }
                        val animatedFgRatio by animateFloatAsState(
                            targetValue = if (fgAppeared) fgRatio else 0f,
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            label = "fg_bg_ratio"
                        )
                        LinearProgressIndicator(
                            progress = { animatedFgRatio },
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

            if (showStaticAttribution) {
                StaticUidAttributionCard(
                    attribution = staticAttribution ?: StaticUidAttribution(
                        uid = app.uid,
                        systemInfo = sysUidInfo,
                        totalPackageCount = 0,
                        internetPackages = emptyList()
                    )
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
internal fun CompactFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun selectTrendAxisIndices(count: Int): List<Int> {
    if (count <= 0) return emptyList()
    if (count == 1) return listOf(0)
    if (count <= 7) return (0 until count).toList()
    if (count == 12) return listOf(0, 3, 6, 9, 11)
    return listOf(0, count / 4, count / 2, (count * 3) / 4, count - 1).distinct()
}

internal fun computeStaggeredBarProgress(globalProgress: Float, index: Int, count: Int): Float {
    if (count <= 1) return globalProgress.coerceIn(0f, 1f)
    val staggerBudget = 0.35f
    val barSpan = 1f - staggerBudget
    val start = (index.toFloat() / (count - 1).toFloat()) * staggerBudget
    return ((globalProgress - start) / barSpan).coerceIn(0f, 1f)
}

@Composable
internal fun rememberTrafficSemanticColors(): Pair<Color, Color> {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (isDark) {
        Color(0xFF60A5FA) to Color(0xFFFB923C)
    } else {
        Color(0xFF2563EB) to Color(0xFFEA580C)
    }
}

@Composable
private fun InteractiveTrendBarChart(
    points: List<TrafficTrendPoint>,
    selectedIdx: Int? = null,
    onSelectIdx: ((Int?) -> Unit)? = null,
    showInlineHeaderReadout: Boolean = true,
    chartHeight: Dp = 124.dp
) {
    if (points.isEmpty()) return

    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val guideColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
    val selectedBgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    val maxTotal = points.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
    val haptic = LocalHapticFeedback.current

    var internalSelectedIdx by remember(points) { mutableStateOf<Int?>(null) }
    val activeIdx = if (onSelectIdx != null) selectedIdx else internalSelectedIdx
    val setActiveIdx: (Int?) -> Unit = onSelectIdx ?: { internalSelectedIdx = it }
    val currentActiveIdx by rememberUpdatedState(activeIdx)
    val currentSetActiveIdx by rememberUpdatedState(setActiveIdx)

    val pointsSignature = remember(points) { points.map { "${it.key}:${it.totalBytes}" } }
    val growProgress = remember { Animatable(0f) }
    LaunchedEffect(pointsSignature) {
        growProgress.snapTo(0f)
        growProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    var lastKnownSlot by remember(points) { mutableFloatStateOf(0f) }
    LaunchedEffect(activeIdx) {
        if (activeIdx != null) {
            lastKnownSlot = activeIdx.toFloat()
        }
    }
    val animatedCursorSlot by animateFloatAsState(
        targetValue = activeIdx?.toFloat() ?: lastKnownSlot,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "chart_cursor_slot"
    )
    val cursorAlpha by animateFloatAsState(
        targetValue = if (activeIdx != null) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "chart_cursor_alpha"
    )
    val nonSelectedAlpha by animateFloatAsState(
        targetValue = if (activeIdx != null) 0.35f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "chart_dim_alpha"
    )

    val yAxisWidth = 58.dp
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val barPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showInlineHeaderReadout) {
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
                val selectedPoint = activeIdx?.let { points.getOrNull(it) }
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(chartHeight)
                    .pointerInput(points) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = down.position
                            var mode = 0 // 0 = undecided, 1 = scrubbing, -1 = verticalScroll
                            var dragged = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!dragged) {
                                        val slotW = size.width.toFloat() / points.size.toFloat()
                                        val idx = (change.position.x / slotW).toInt().coerceIn(0, points.lastIndex)
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentSetActiveIdx(if (currentActiveIdx == idx) null else idx)
                                    }
                                    break
                                }

                                val dx = change.position.x - startPos.x
                                val dy = change.position.y - startPos.y
                                if (mode == 0) {
                                    if (kotlin.math.abs(dx) > 6f && kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                        mode = 1
                                        dragged = true
                                    } else if (kotlin.math.abs(dy) > 12f && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                                        mode = -1
                                        break
                                    }
                                }

                                if (mode == 1) {
                                    change.consume()
                                    val slotW = size.width.toFloat() / points.size.toFloat()
                                    val idx = (change.position.x / slotW).toInt().coerceIn(0, points.lastIndex)
                                    if (idx != currentActiveIdx) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentSetActiveIdx(idx)
                                    }
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val topPad = 6.dp.toPx()
                    val plotH = (h - topPad).coerceAtLeast(1f)

                    // 3 horizontal dashed reference gridlines (100%, 50%, 0%)
                    listOf(topPad, topPad + plotH * 0.5f, h - 0.5f).forEach { y ->
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }

                    val slotW = w / points.size.toFloat()
                    val barW = (slotW * 0.56f).coerceIn(3.5.dp.toPx(), 11.dp.toPx())
                    val topCorner = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                    val bottomCorner = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    val globalProg = growProgress.value

                    if (cursorAlpha > 0.01f) {
                        val cursorSlotLeft = animatedCursorSlot * slotW
                        val cursorCenterX = cursorSlotLeft + slotW * 0.5f
                        drawRect(
                            color = selectedBgColor.copy(alpha = selectedBgColor.alpha * cursorAlpha),
                            topLeft = Offset(cursorSlotLeft, topPad),
                            size = Size(slotW, plotH)
                        )
                        drawLine(
                            color = guideColor.copy(alpha = guideColor.alpha * cursorAlpha),
                            start = Offset(cursorCenterX, topPad),
                            end = Offset(cursorCenterX, h),
                            strokeWidth = 1.3.dp.toPx()
                        )
                    }

                    points.forEachIndexed { idx, pt ->
                        if (pt.totalBytes <= 0L) return@forEachIndexed
                        val barProg = FastOutSlowInEasing.transform(
                            computeStaggeredBarProgress(globalProg, idx, points.size)
                        )
                        if (barProg <= 0.01f) return@forEachIndexed

                        val slotLeft = idx * slotW
                        val centerX = slotLeft + slotW * 0.5f
                        val barLeft = centerX - barW * 0.5f
                        val isSelected = activeIdx == idx
                        val alpha = if (isSelected) 1f else nonSelectedAlpha

                        val totalRatio = (pt.totalBytes.toFloat() / maxTotal.toFloat()).coerceIn(0.03f, 1f)
                        val totalH = plotH * totalRatio * barProg
                        val rxRatio = pt.rxBytes.toFloat() / pt.totalBytes.toFloat()
                        val rxH = totalH * rxRatio
                        val txH = (totalH - rxH).coerceAtLeast(0f)

                        barPath.reset()
                        barPath.addRoundRect(
                            RoundRect(
                                left = barLeft,
                                top = h - totalH,
                                right = barLeft + barW,
                                bottom = h,
                                topLeftCornerRadius = topCorner,
                                topRightCornerRadius = topCorner,
                                bottomLeftCornerRadius = bottomCorner,
                                bottomRightCornerRadius = bottomCorner
                            )
                        )
                        clipPath(barPath) {
                            if (rxH > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            rxColor.copy(alpha = alpha),
                                            rxColor.copy(alpha = alpha * 0.68f)
                                        ),
                                        startY = h - rxH,
                                        endY = h
                                    ),
                                    topLeft = Offset(barLeft, h - rxH),
                                    size = Size(barW, rxH)
                                )
                            }
                            if (txH > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            txColor.copy(alpha = alpha),
                                            txColor.copy(alpha = alpha * 0.78f)
                                        ),
                                        startY = h - totalH,
                                        endY = h - rxH
                                    ),
                                    topLeft = Offset(barLeft, h - totalH),
                                    size = Size(barW, txH)
                                )
                            }
                        }

                        if (isSelected && cursorAlpha > 0.01f) {
                            drawCircle(
                                color = rxColor.copy(alpha = cursorAlpha),
                                radius = 2.8.dp.toPx(),
                                center = Offset(centerX, (h - totalH - 4.dp.toPx()).coerceAtLeast(3.dp.toPx()))
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .height(chartHeight)
                    .padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(maxTotal),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(maxTotal / 2L),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "0",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        val axisIndices = remember(points) { selectTrendAxisIndices(points.size) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = yAxisWidth),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            axisIndices.forEach { idx ->
                val isSelected = activeIdx == idx
                Text(
                    text = points[idx].label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum",
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun AnimatedTimeRangeBar(
    options: List<Pair<TrafficTimeRange?, Int>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val safeIndex = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp)
        ) {
            val slotWidth = maxWidth / options.size.coerceAtLeast(1)
            val indicatorOffset by animateDpAsState(
                targetValue = slotWidth * safeIndex,
                animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
                label = "time_range_indicator"
            )

            Surface(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(slotWidth)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {}

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                options.forEachIndexed { idx, (_, labelRes) ->
                    val isSelected = idx == safeIndex
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(180),
                        label = "time_range_text_$idx"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .clickable {
                                if (!isSelected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(idx)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = textColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChartLegendDot(color: Color, label: String) {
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
internal fun SystemUidBadge(uid: Int) {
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
private fun StaticUidAttributionCard(attribution: StaticUidAttribution) {
    val sysInfo = attribution.systemInfo
    val isSingleFixed = (sysInfo?.isMultiProcessShared == false &&
        (sysInfo.fixedProcessName != null || attribution.totalPackageCount == 1)) ||
        (sysInfo == null && attribution.totalPackageCount == 1)
    val isShared = sysInfo?.isMultiProcessShared == true || attribution.totalPackageCount > 1

    var expandAllPackages by remember(attribution.uid) { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .animateContentSize(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.traffic_uid_attr_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (isSingleFixed || isShared) {
                    val badgeColor = if (isSingleFixed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = badgeColor.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = stringResource(
                                if (isSingleFixed) R.string.traffic_uid_attr_badge_fixed
                                else R.string.traffic_uid_attr_badge_shared
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (sysInfo?.fixedProcessName != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_uid_attr_fixed_process, sysInfo.fixedProcessName),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (sysInfo != null) {
                Text(
                    text = stringResource(sysInfo.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (attribution.totalPackageCount > 0) {
                val internetPkgs = attribution.internetPackages
                val headerText = if (internetPkgs.size == attribution.totalPackageCount) {
                    stringResource(R.string.traffic_uid_attr_packages_all, attribution.totalPackageCount)
                } else {
                    stringResource(
                        R.string.traffic_uid_attr_packages_internet,
                        internetPkgs.size,
                        attribution.totalPackageCount
                    )
                }
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (internetPkgs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_uid_attr_packages_no_internet, attribution.totalPackageCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    val displayed = if (expandAllPackages) internetPkgs else internetPkgs.take(6)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        displayed.forEach { pkg ->
                            val line = if (!pkg.appLabel.isNullOrBlank() && pkg.appLabel != pkg.packageName) {
                                "${pkg.appLabel} (${pkg.packageName})"
                            } else {
                                pkg.packageName
                            }
                            Text(
                                text = "• $line",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (internetPkgs.size > 6) {
                        Text(
                            text = if (expandAllPackages) {
                                stringResource(R.string.traffic_uid_attr_collapse)
                            } else {
                                stringResource(R.string.traffic_uid_attr_expand_all, internetPkgs.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { expandAllPackages = !expandAllPackages }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = stringResource(
                    if (isSingleFixed) R.string.traffic_uid_attr_note_fixed
                    else R.string.traffic_uid_attr_note_shared
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
