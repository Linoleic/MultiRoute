package com.multiroute.ui.traffic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.multiroute.R
import com.multiroute.data.ChannelCategory
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.data.TrafficTimeRange
import com.multiroute.theme.RoutingDimensions
import com.multiroute.ui.common.AutoSizeDialogTitle
import com.multiroute.ui.main.MainScreenViewModel
import com.multiroute.ui.main.MainUiState
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.NetworkUtils
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficPoint
import com.multiroute.util.VpnTargets
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlinx.coroutines.launch

internal enum class TrafficSubView {
    OVERVIEW,
    CHANNELS,
    APPS
}

internal data class TrafficLayoutSpec(
    val isWide: Boolean,
    val gridColumns: Int,
    val showInlineSearch: Boolean,
    val overviewTopAppsLimit: Int,
    val overviewTopChannelsLimit: Int,
    val overviewLiveChannelsLimit: Int
)

internal fun resolveTrafficLayoutSpec(availableWidthDp: Float): TrafficLayoutSpec {
    val isWide = availableWidthDp >= 760f
    val cols = when {
        availableWidthDp >= 1200f -> 3
        isWide -> 2
        else -> 1
    }
    return TrafficLayoutSpec(
        isWide = isWide,
        gridColumns = cols,
        showInlineSearch = isWide,
        overviewTopAppsLimit = if (isWide) 10 else 5,
        overviewTopChannelsLimit = if (isWide) 6 else 3,
        overviewLiveChannelsLimit = if (isWide) 6 else 4
    )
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
                        val tag = if (range == TrafficTimeRange.CUSTOM && dashboard.customRange != null) {
                            dashboard.customRange!!.filenameTag()
                        } else {
                            "${range.name.lowercase(Locale.US)}-$stamp"
                        }
                        csvLauncher.launch("multiroute-traffic-$tag.csv")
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


@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TrafficStatsTab(
    uiState: MainUiState,
    viewModel: MainScreenViewModel,
    isActiveTab: Boolean = true
) {
    val range by viewModel.trafficTimeRange.collectAsState()
    val customRange by viewModel.customTrafficDateRange.collectAsState()
    val dashboard by viewModel.trafficDashboard.collectAsState()
    val simQuotas by viewModel.simTrafficQuotas.collectAsState()
    val isRefreshing by viewModel.isRefreshingTrafficHistory.collectAsState()
    val channelTraffic by viewModel.channelTraffic.collectAsState()
    val liveProcessSnapshot by viewModel.liveProcessSnapshot.collectAsState()
    val liveBidirectionalSnapshot by viewModel.liveBidirectionalSnapshot.collectAsState()
    val hotspotState by viewModel.hotspotController.state.collectAsState()

    var isRealtimeMode by rememberSaveable { mutableStateOf(true) }
    var isRealtimePaused by rememberSaveable { mutableStateOf(false) }
    var showDateRangePicker by rememberSaveable { mutableStateOf(false) }
    var showRouteEscapeSheet by rememberSaveable { mutableStateOf(false) }
    var subView by rememberSaveable { mutableStateOf(TrafficSubView.OVERVIEW) }
    var inspectedChannelKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedAppKey by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedLiveChannelIface by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectedLiveProcess by remember { mutableStateOf<LiveProcessTrafficEntry?>(null) }

    LaunchedEffect(isActiveTab) {
        if (isActiveTab) {
            viewModel.refreshTrafficHistory(captureNow = true)
        }
    }

    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(isActiveTab, isRealtimeMode, isRealtimePaused, lifecycle) {
        if (!isActiveTab || !isRealtimeMode || isRealtimePaused) return@LaunchedEffect
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { viewModel.observeChannelTraffic() }
            launch { viewModel.observeLiveProcessTraffic() }
        }
    }

    val physicalSpeedHistory = remember { mutableStateListOf<TrafficPoint>() }
    LaunchedEffect(channelTraffic, isActiveTab, isRealtimeMode, isRealtimePaused) {
        if (!isActiveTab || !isRealtimeMode || isRealtimePaused || channelTraffic.isEmpty()) return@LaunchedEffect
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

    val context = LocalContext.current
    val channelLabelsByIface = remember(uiState.channels) {
        uiState.channels.associate { ch ->
            val label = if (VpnTargets.isVpn(ch.id)) {
                NetworkUtils.savedTargetLabel(context, ch.id)
            } else {
                NetworkUtils.channelLabel(context, ch)
            }
            ch.interfaceName to label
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

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val layoutSpec = remember(maxWidth) { resolveTrafficLayoutSpec(maxWidth.value) }
        Column(
            modifier = Modifier
                .widthIn(max = if (layoutSpec.isWide) 1440.dp else 820.dp)
                .fillMaxSize()
                .padding(horizontal = RoutingDimensions.contentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Animated 5-slot sliding-pill time-range switcher (Realtime | Today | 7d | 30d | Cycle) + calendar button
            val timeOptions = listOf(
                null to R.string.traffic_range_realtime,
                TrafficTimeRange.TODAY to R.string.traffic_range_today,
                TrafficTimeRange.DAYS_7 to R.string.traffic_range_7d_short,
                TrafficTimeRange.DAYS_30 to R.string.traffic_range_30d_short,
                TrafficTimeRange.BILLING_CYCLE to R.string.traffic_range_billing_short
            )
            val isCustomActive = !isRealtimeMode && range == TrafficTimeRange.CUSTOM && customRange != null
            val selectedRangeIndex = when {
                isRealtimeMode -> 0
                isCustomActive -> -1
                else -> timeOptions.indexOfFirst { it.first == range }.coerceAtLeast(1)
            }
            val calendarHaptic = LocalHapticFeedback.current
            val calendarBg by animateColorAsState(
                targetValue = if (isCustomActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                animationSpec = tween(180),
                label = "calendar_btn_bg"
            )
            val calendarTint by animateColorAsState(
                targetValue = if (isCustomActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = tween(180),
                label = "calendar_btn_tint"
            )
            val timeRangeRow: @Composable (Modifier) -> Unit = { rowModifier ->
                Row(
                    modifier = rowModifier,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedTimeRangeBar(
                        options = timeOptions,
                        selectedIndex = selectedRangeIndex,
                        onSelect = { idx ->
                            val target = timeOptions[idx].first
                            if (target == null) {
                                isRealtimeMode = true
                            } else {
                                isRealtimeMode = false
                                viewModel.setTrafficTimeRange(target)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                calendarHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showDateRangePicker = true
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = calendarBg
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_date_range),
                                contentDescription = stringResource(R.string.traffic_custom_range_cd),
                                modifier = Modifier.size(18.dp),
                                tint = calendarTint
                            )
                        }
                    }
                }
            }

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
            val subViewBar: @Composable (Modifier) -> Unit = { barModifier ->
                ButtonGroup(
                    overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                    modifier = barModifier,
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
            }

            if (layoutSpec.isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    timeRangeRow(Modifier.weight(1.35f))
                    subViewBar(Modifier.weight(1f))
                }
            } else {
                timeRangeRow(Modifier.fillMaxWidth().padding(top = 6.dp))
            }

            AnimatedVisibility(
                visible = isCustomActive,
                enter = expandVertically(
                    spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(tween(200)),
                exit = shrinkVertically(
                    spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
                ) + fadeOut(tween(150))
            ) {
                val activeCustom = customRange ?: return@AnimatedVisibility
                val dateFmt = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US) }
                val rangeLabel = if (activeCustom.isSingleDay) {
                    activeCustom.startDate.format(dateFmt)
                } else {
                    "${activeCustom.startDate.format(dateFmt)} – ${activeCustom.endDate.format(dateFmt)}"
                }
                val bannerText = if (activeCustom.isSingleDay) {
                    rangeLabel
                } else {
                    stringResource(
                        R.string.traffic_custom_range_banner_days,
                        rangeLabel,
                        activeCustom.dayCount.toInt()
                    )
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            calendarHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showDateRangePicker = true
                        },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_date_range),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        AnimatedContent(
                            targetState = bannerText,
                            modifier = Modifier.weight(1f),
                            transitionSpec = {
                                (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 6 })
                                    .togetherWith(fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 6 })
                                    .using(null)
                            },
                            label = "custom_range_banner_text"
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1
                            )
                        }
                        IconButton(
                            onClick = {
                                calendarHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.clearCustomTrafficDateRange()
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_close),
                                contentDescription = stringResource(R.string.traffic_custom_range_clear_cd),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            if (!layoutSpec.isWide) {
                subViewBar(Modifier.fillMaxWidth())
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
                                bidirectionalSnapshot = liveBidirectionalSnapshot,
                                channelLabelsByIface = channelLabelsByIface,
                                isPaused = isRealtimePaused,
                                animatePulse = isActiveTab && !isRealtimePaused,
                                onTogglePause = { isRealtimePaused = !isRealtimePaused },
                                installedByUid = installedByUid,
                                onSwitchToChannels = { subView = TrafficSubView.CHANNELS },
                                onSwitchToProcesses = { subView = TrafficSubView.APPS },
                                onOpenChannelDetail = { ch -> inspectedLiveChannelIface = ch.interfaceName },
                                onOpenEscapeSheet = { showRouteEscapeSheet = true },
                                onInspectProcess = { inspectedLiveProcess = it },
                                layoutSpec = layoutSpec
                            )
                            TrafficSubView.CHANNELS -> LiveTrafficChannelsView(
                                channels = uiState.channels,
                                channelTraffic = channelTraffic,
                                bidirectionalSnapshot = liveBidirectionalSnapshot,
                                isPaused = isRealtimePaused,
                                animatePulse = isActiveTab && !isRealtimePaused,
                                onOpenChannelDetail = { ch -> inspectedLiveChannelIface = ch.interfaceName },
                                layoutSpec = layoutSpec
                            )
                            TrafficSubView.APPS -> LiveTrafficProcessesView(
                                processSnapshot = liveProcessSnapshot,
                                bidirectionalSnapshot = liveBidirectionalSnapshot,
                                channelLabelsByIface = channelLabelsByIface,
                                installedByUid = installedByUid,
                                isPaused = isRealtimePaused,
                                onTogglePause = { isRealtimePaused = !isRealtimePaused },
                                onInspectProcess = { inspectedLiveProcess = it },
                                layoutSpec = layoutSpec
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
                                    onSwitchView = { subView = it },
                                    layoutSpec = layoutSpec
                                )
                                TrafficSubView.CHANNELS -> ChannelsSubView(
                                    dashboard = dashboard,
                                    simQuotas = simQuotas,
                                    onOpenChannel = { inspectedChannelKey = it },
                                    layoutSpec = layoutSpec
                                )
                                TrafficSubView.APPS -> AppsSubView(
                                    dashboard = dashboard,
                                    installedByRuleKey = installedByRuleKey,
                                    installedByUid = installedByUid,
                                    onOpenApp = { inspectedAppKey = it },
                                    layoutSpec = layoutSpec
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

    val inspectedLiveCh = inspectedLiveChannelIface?.let { iface ->
        uiState.channels.firstOrNull { it.interfaceName == iface }
    }
    LaunchedEffect(inspectedLiveCh?.interfaceName, inspectedLiveCh?.isHotspot, isRealtimeMode, isRealtimePaused) {
        if (!isRealtimeMode || isRealtimePaused || inspectedLiveCh?.isHotspot != true) return@LaunchedEffect
        while (isActive) {
            viewModel.hotspotController.refresh(includeConfig = false)
            delay(2_000L)
        }
    }
    if (inspectedLiveCh != null) {
        val scopedHotspotClients = if (inspectedLiveCh.isHotspot) {
            val onlineHotspotClients = hotspotState.clients.filter { it.isOnline }
            onlineHotspotClients.filter { it.iface == inspectedLiveCh.interfaceName }
                .ifEmpty { onlineHotspotClients }
        } else {
            emptyList()
        }
        LiveChannelDetailSheet(
            channel = inspectedLiveCh,
            channelStats = channelTraffic[inspectedLiveCh.interfaceName],
            liveApps = if (inspectedLiveCh.isHotspot) {
                emptyList()
            } else {
                liveBidirectionalSnapshot.byInterface[inspectedLiveCh.interfaceName].orEmpty()
            },
            channelLabelsByIface = channelLabelsByIface,
            installedByUid = installedByUid,
            isPaused = isRealtimePaused,
            hotspotClients = scopedHotspotClients,
            hotspotClientTraffic = hotspotState.clientTraffic,
            hotspotPolicies = hotspotState.savedPolicies,
            hotspotClientStatsEnabled = hotspotState.settings.clientStatsEnabled,
            onOpenHotspotSettings = {
                inspectedLiveChannelIface = null
                viewModel.openHotspotSettings()
            },
            onDismiss = { inspectedLiveChannelIface = null },
            onSelectApp = { appRate ->
                inspectedLiveChannelIface = null
                val targetProc = appRate.processEntry ?: liveBidirectionalSnapshot.fusedProcesses
                    .firstOrNull { it.uid == appRate.uid }
                    ?: LiveProcessTrafficEntry(
                        pid = appRate.pid,
                        uid = appRate.uid,
                        processName = appRate.label,
                        rxBytesPerSec = appRate.rxBytesPerSec,
                        txBytesPerSec = appRate.txBytesPerSec,
                        openTcpRxBytes = appRate.totalBytes,
                        openTcpTxBytes = 0L,
                        tcpCount = 0,
                        udpCount = 0,
                        listenCount = 0,
                        hasExternalActivity = true,
                        connections = emptyList()
                    )
                inspectedLiveProcess = targetProc
            }
        )
    }

    if (showRouteEscapeSheet && liveBidirectionalSnapshot.escapingApps.isNotEmpty()) {
        LiveRouteEscapeSheet(
            escapingApps = liveBidirectionalSnapshot.escapingApps,
            channelLabelsByIface = channelLabelsByIface,
            installedByUid = installedByUid,
            onResetStats = {
                viewModel.resetAppTrafficStats()
                showRouteEscapeSheet = false
            },
            onEditAppRule = { appItem ->
                showRouteEscapeSheet = false
                viewModel.openAppSheet(appItem)
            },
            onInspectUid = { uid ->
                showRouteEscapeSheet = false
                val targetProc = liveBidirectionalSnapshot.fusedProcesses.firstOrNull { it.uid == uid }
                    ?: LiveProcessTrafficEntry(
                        pid = -uid.coerceAtLeast(1),
                        uid = uid,
                        processName = installedByUid[uid]?.appName ?: "UID $uid",
                        rxBytesPerSec = liveBidirectionalSnapshot.byUid[uid]?.totalRxBytesPerSec ?: 0L,
                        txBytesPerSec = liveBidirectionalSnapshot.byUid[uid]?.totalTxBytesPerSec ?: 0L,
                        openTcpRxBytes = liveBidirectionalSnapshot.byUid[uid]?.totalBytes ?: 0L,
                        openTcpTxBytes = 0L,
                        tcpCount = 0,
                        udpCount = 0,
                        listenCount = 0,
                        hasExternalActivity = true,
                        connections = emptyList()
                    )
                inspectedLiveProcess = targetProc
            },
            onDismiss = { showRouteEscapeSheet = false }
        )
    }

    val liveProc = inspectedLiveProcess
    if (liveProc != null) {
        val appItem = installedByUid[liveProc.uid]
        LiveProcessConnectionsSheet(
            process = liveProc,
            appItem = appItem,
            egressState = liveBidirectionalSnapshot.byUid[liveProc.uid],
            channelLabelsByIface = channelLabelsByIface,
            onEditRule = if (appItem != null) {
                {
                    inspectedLiveProcess = null
                    viewModel.openAppSheet(appItem)
                }
            } else null,
            onResetStats = { viewModel.resetAppTrafficStats() },
            onDismiss = { inspectedLiveProcess = null }
        )
    }

    if (showDateRangePicker) {
        val defaultBillingDay = remember(simQuotas) {
            SimTrafficQuotaPolicy.effectiveBillingStartDay(simQuotas)
        }
        TrafficDateRangePickerDialog(
            initialRange = customRange,
            billingStartDay = defaultBillingDay,
            onApply = { selected ->
                isRealtimeMode = false
                showDateRangePicker = false
                viewModel.setCustomTrafficDateRange(selected)
            },
            onDismiss = { showDateRangePicker = false }
        )
    }
}


internal fun TrafficTimeRange.displayOrder(): Int = when (this) {
    TrafficTimeRange.TODAY -> 0
    TrafficTimeRange.DAYS_7 -> 1
    TrafficTimeRange.DAYS_30 -> 2
    TrafficTimeRange.BILLING_CYCLE -> 3
    TrafficTimeRange.ALL -> 4
    TrafficTimeRange.CUSTOM -> 5
}


@Composable
private fun AnimatedTimeRangeBar(
    options: List<Pair<TrafficTimeRange?, Int>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val hasSelection = selectedIndex in options.indices
    var wasSelected by remember { mutableStateOf(hasSelection) }
    val slotProgress = remember { Animatable(if (hasSelection) selectedIndex.toFloat() else 0f) }

    LaunchedEffect(selectedIndex, hasSelection) {
        if (hasSelection) {
            if (!wasSelected) {
                slotProgress.snapTo(selectedIndex.toFloat())
            } else {
                slotProgress.animateTo(
                    targetValue = selectedIndex.toFloat(),
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)
                )
            }
        }
        wasSelected = hasSelection
    }

    val indicatorAlpha by animateFloatAsState(
        targetValue = if (hasSelection) 1f else 0f,
        animationSpec = tween(180),
        label = "time_range_indicator_alpha"
    )
    val indicatorScale by animateFloatAsState(
        targetValue = if (hasSelection) 1f else 0.92f,
        animationSpec = tween(180),
        label = "time_range_indicator_scale"
    )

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

            Surface(
                modifier = Modifier
                    .offset(x = slotWidth * slotProgress.value)
                    .width(slotWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = indicatorScale
                        scaleY = indicatorScale
                    },
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = indicatorAlpha)
            ) {}

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                options.forEachIndexed { idx, (_, labelRes) ->
                    val isSelected = hasSelection && idx == selectedIndex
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

