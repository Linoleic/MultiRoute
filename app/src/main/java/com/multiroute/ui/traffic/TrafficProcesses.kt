package com.multiroute.ui.traffic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.model.AppItem
import com.multiroute.ui.main.AppIcon
import com.multiroute.ui.main.RollingMetricText
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.LiveAppEgressState
import com.multiroute.util.LiveBidirectionalSnapshot
import com.multiroute.util.LiveEscapeSeverity
import com.multiroute.util.LiveProcessSnapshot
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.LiveRankStabilizer
import com.multiroute.util.LiveSocketConnection
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import java.util.Locale

private enum class LiveProcessFilterMode {
    EXTERNAL_ONLY,
    ALL_WITH_LISTEN,
    ACTIVE_RATE_ONLY,
    ROUTED_OR_ESCAPING
}


private enum class LiveProcessSortMode {
    ACTIVE,
    TOTAL_SPEED,
    RX_SPEED,
    TX_SPEED,
    OPEN_BYTES,
    CONNECTIONS
}


internal fun LiveProcessTrafficEntry.stableKey(): String =
    if (pid > 0) "$pid:$uid" else "$pid:$uid:$processName"


private val COMPACT_PAREN_REGEX = Regex("""\s*(?:\([^)]*\)|（[^）]*）)""")

/**
 * Compacts verbose channel labels for narrow inline pills in process rows
 * (e.g. `"SIM 2 · 中国电信（默认数据卡）"` -> `"SIM 2 · 中国电信"`,
 * `"WLAN (wlan0) · F5G"` -> `"WLAN · F5G"`).
 */
internal fun compactLiveChannelBadgeLabel(fullLabel: String): String {
    val stripped = fullLabel.replace(COMPACT_PAREN_REGEX, " ")
    return stripped
        .split('·')
        .map { it.trim().replace(Regex("""\s+"""), " ") }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifEmpty { fullLabel.trim() }
}

private fun formatLiveProcessCompactSubtitle(
    proc: LiveProcessTrafficEntry,
    appItem: AppItem?,
    hasChannelBadge: Boolean
): String {
    val pkg = appItem?.packageName
    val subProcess = when {
        appItem == null -> null
        proc.processName == pkg -> null
        pkg != null && proc.processName.startsWith("$pkg:") -> proc.processName.removePrefix(pkg)
        else -> proc.processName
    }
    val parts = buildList {
        if (subProcess != null) add(subProcess)
        if (proc.tcpCount > 0) add("TCP ${proc.tcpCount}")
        if (proc.udpCount > 0) add("UDP ${proc.udpCount}")
        if (proc.listenCount > 0) add("LISTEN ${proc.listenCount}")
    }
    if (parts.isNotEmpty()) return parts.joinToString(" · ")
    return if (hasChannelBadge) "" else "PID ${proc.pid}"
}


@Composable
internal fun LiveTrafficProcessesView(
    processSnapshot: LiveProcessSnapshot,
    bidirectionalSnapshot: LiveBidirectionalSnapshot = LiveBidirectionalSnapshot(),
    channelLabelsByIface: Map<String, String> = emptyMap(),
    installedByUid: Map<Int, AppItem>,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    onInspectProcess: (LiveProcessTrafficEntry) -> Unit,
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var filterMode by rememberSaveable { mutableStateOf(LiveProcessFilterMode.EXTERNAL_ONLY) }
    var sortMode by rememberSaveable { mutableStateOf(LiveProcessSortMode.ACTIVE) }
    var showSortMenu by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    var prevProcOrder by remember(sortMode, filterMode) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(sortMode, filterMode) {
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

    val sourceProcesses = remember(bidirectionalSnapshot.fusedProcesses, processSnapshot.processes) {
        bidirectionalSnapshot.fusedProcesses.ifEmpty { processSnapshot.processes }
    }
    val filtered = remember(sourceProcesses, bidirectionalSnapshot.byUid, searchQuery, filterMode, sortMode, installedByUid) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val base = sourceProcesses.asSequence()
            .filter { proc ->
                when (filterMode) {
                    LiveProcessFilterMode.EXTERNAL_ONLY -> proc.hasExternalActivity
                    LiveProcessFilterMode.ALL_WITH_LISTEN -> true
                    LiveProcessFilterMode.ACTIVE_RATE_ONLY -> proc.combinedBytesPerSec > 0L
                    LiveProcessFilterMode.ROUTED_OR_ESCAPING -> {
                        val egress = bidirectionalSnapshot.byUid[proc.uid]
                        egress != null && (egress.expectedInterface != null || egress.escapeSeverity != LiveEscapeSeverity.NONE)
                    }
                }
            }
            .filter { proc ->
                if (q.isEmpty()) return@filter true
                val appItem = installedByUid[proc.uid]
                val sysName = SystemUidCatalog.find(proc.uid)?.let { context.getString(it.titleRes) }.orEmpty()
                proc.processName.lowercase(Locale.ROOT).contains(q) ||
                    (appItem?.appName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    (appItem?.packageName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    sysName.lowercase(Locale.ROOT).contains(q) ||
                    proc.pid.toString().contains(q) ||
                    proc.uid.toString().contains(q)
            }
            .toList()

        val secondaryCmp = compareByDescending<LiveProcessTrafficEntry> { it.lastActiveAtMs }
            .thenByDescending { it.hasExternalActivity }
            .thenByDescending { it.openTcpRxBytes + it.openTcpTxBytes }
            .thenByDescending { it.tcpCount + it.udpCount + it.listenCount }
            .thenBy { it.pid }

        when (sortMode) {
            LiveProcessSortMode.ACTIVE -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.combinedBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.TOTAL_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.combinedBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.RX_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.rxBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.TX_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.txBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.OPEN_BYTES -> base.sortedWith(
                compareByDescending<LiveProcessTrafficEntry> { it.openTcpRxBytes + it.openTcpTxBytes }
                    .thenByDescending { it.combinedBytesPerSec }
                    .thenBy { it.pid }
            )
            LiveProcessSortMode.CONNECTIONS -> base.sortedWith(
                compareByDescending<LiveProcessTrafficEntry> { it.tcpCount + it.udpCount + it.listenCount }
                    .thenByDescending { it.combinedBytesPerSec }
                    .thenBy { it.pid }
            )
        }
    }
    SideEffect {
        prevProcOrder = filtered.map { it.stableKey() }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Keep the toolbar and collapsible search bar inside a spacing-free Column so the 8dp gap
        // animates together with the search bar height instead of snapping when removed.
        Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (layoutSpec.showInlineSearch) {
                Surface(
                    modifier = Modifier
                        .widthIn(min = 180.dp, max = 260.dp)
                        .height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_search),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.traffic_live_search_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_close),
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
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
                    label = stringResource(R.string.traffic_live_filter_external),
                    selected = filterMode == LiveProcessFilterMode.EXTERNAL_ONLY,
                    onClick = { filterMode = LiveProcessFilterMode.EXTERNAL_ONLY }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_all),
                    selected = filterMode == LiveProcessFilterMode.ALL_WITH_LISTEN,
                    onClick = { filterMode = LiveProcessFilterMode.ALL_WITH_LISTEN }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_active),
                    selected = filterMode == LiveProcessFilterMode.ACTIVE_RATE_ONLY,
                    onClick = { filterMode = LiveProcessFilterMode.ACTIVE_RATE_ONLY }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_routed),
                    selected = filterMode == LiveProcessFilterMode.ROUTED_OR_ESCAPING,
                    onClick = { filterMode = LiveProcessFilterMode.ROUTED_OR_ESCAPING }
                )
            }

            Box {
                val currentSortRes = when (sortMode) {
                    LiveProcessSortMode.ACTIVE -> R.string.traffic_live_sort_active
                    LiveProcessSortMode.TOTAL_SPEED -> R.string.traffic_live_sort_speed
                    LiveProcessSortMode.RX_SPEED -> R.string.traffic_live_sort_rx
                    LiveProcessSortMode.TX_SPEED -> R.string.traffic_live_sort_tx
                    LiveProcessSortMode.OPEN_BYTES -> R.string.traffic_live_sort_bytes
                    LiveProcessSortMode.CONNECTIONS -> R.string.traffic_live_sort_connections
                }
                Surface(
                    modifier = Modifier
                        .height(34.dp)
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
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_arrow_drop_down),
                            contentDescription = stringResource(R.string.traffic_sort_cd),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    listOf(
                        LiveProcessSortMode.ACTIVE to R.string.traffic_live_sort_active,
                        LiveProcessSortMode.TOTAL_SPEED to R.string.traffic_live_sort_speed,
                        LiveProcessSortMode.RX_SPEED to R.string.traffic_live_sort_rx,
                        LiveProcessSortMode.TX_SPEED to R.string.traffic_live_sort_tx,
                        LiveProcessSortMode.OPEN_BYTES to R.string.traffic_live_sort_bytes,
                        LiveProcessSortMode.CONNECTIONS to R.string.traffic_live_sort_connections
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

            LivePauseIconButton(isPaused = isPaused, onClick = onTogglePause, size = 34.dp)
        }

        val searchFocusRequester = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        if (!layoutSpec.showInlineSearch) {
            LaunchedEffect(searchExpanded) {
                if (searchExpanded) {
                    runCatching { searchFocusRequester.requestFocus() }
                } else {
                    focusManager.clearFocus()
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
                        .padding(top = 8.dp)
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
                                    text = stringResource(R.string.traffic_live_search_hint),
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
        }
        }

        when {
            !processSnapshot.hasRootAccess -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_need_root),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            !processSnapshot.socketProbeAvailable -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_no_ss),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            filtered.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_no_processes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            layoutSpec.gridColumns > 1 -> LazyVerticalGrid(
                columns = GridCells.Fixed(layoutSpec.gridColumns),
                state = gridState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(
                    items = filtered,
                    key = { proc -> proc.stableKey() }
                ) { proc ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(180),
                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            fadeOutSpec = tween(150)
                        )
                    ) {
                        Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                            LiveProcessRow(
                                proc = proc,
                                appItem = installedByUid[proc.uid],
                                rxColor = rxColor,
                                txColor = txColor,
                                egressState = bidirectionalSnapshot.byUid[proc.uid],
                                channelLabelsByIface = channelLabelsByIface,
                                onClick = { onInspectProcess(proc) }
                            )
                        }
                    }
                }
            }
            else -> Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 10.dp,
                        end = 16.dp,
                        bottom = 10.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current
                    )
                ) {
                    item(key = "__proc_top_anchor__") {
                        Spacer(Modifier.height(0.dp))
                    }
                    itemsIndexed(
                        filtered,
                        key = { _, proc -> proc.stableKey() }
                    ) { idx, proc ->
                        Column(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                fadeOutSpec = tween(150)
                            )
                        ) {
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                            LiveProcessRow(
                                proc = proc,
                                appItem = installedByUid[proc.uid],
                                rxColor = rxColor,
                                txColor = txColor,
                                egressState = bidirectionalSnapshot.byUid[proc.uid],
                                channelLabelsByIface = channelLabelsByIface,
                                onClick = { onInspectProcess(proc) }
                            )
                        }
                    }
                }
            }
        }
    }
}


@Composable
internal fun LiveProcessRow(
    proc: LiveProcessTrafficEntry,
    appItem: AppItem?,
    rxColor: Color,
    txColor: Color,
    egressState: LiveAppEgressState? = null,
    channelLabelsByIface: Map<String, String> = emptyMap(),
    onClick: () -> Unit
) {
    val sysInfo = remember(proc.uid) { SystemUidCatalog.find(proc.uid) }
    val primaryTitle = appItem?.appName
        ?: proc.processName.takeIf { it.isNotBlank() }
        ?: sysInfo?.let { stringResource(it.titleRes) }
        ?: "UID ${proc.uid}"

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
                        text = primaryTitle.take(1).uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = primaryTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (appItem == null && proc.uid >= 0) {
                    SystemUidBadge(uid = proc.uid)
                }
            }
            val otherTemplate = stringResource(R.string.traffic_live_other_interface)
            val primaryIface = egressState?.primaryInterface
            val socketSummary = remember(proc, appItem, primaryIface) {
                formatLiveProcessCompactSubtitle(proc, appItem, hasChannelBadge = primaryIface != null)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (primaryIface != null) {
                    val chLabel = remember(primaryIface, channelLabelsByIface, otherTemplate) {
                        compactLiveChannelBadgeLabel(
                            resolveLiveInterfaceDisplayName(primaryIface, channelLabelsByIface, otherTemplate)
                        )
                    }
                    val isEscape = egressState.escapeSeverity == LiveEscapeSeverity.ACTIVE_ESCAPE
                    val isMixed = egressState.escapeSeverity == LiveEscapeSeverity.HISTORICAL_MIXED
                    val pillBg = when {
                        isEscape -> MaterialTheme.colorScheme.errorContainer
                        isMixed -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    }
                    val pillFg = when {
                        isEscape -> MaterialTheme.colorScheme.onErrorContainer
                        isMixed -> MaterialTheme.colorScheme.onTertiaryContainer
                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                    }
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = pillBg,
                        modifier = Modifier.widthIn(max = 136.dp)
                    ) {
                        Text(
                            text = if (isEscape) "${stringResource(R.string.traffic_live_escape_active_badge)} · $chLabel" else chLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = pillFg,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (socketSummary.isNotEmpty()) {
                    Text(
                        text = socketSummary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Box(
            modifier = Modifier.heightIn(min = 34.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            if (proc.combinedBytesPerSec > 0L) {
                Column(horizontalAlignment = Alignment.End) {
                    RollingMetricText(
                        formattedText = TrafficRateFormatter.formatSpeed(proc.rxBytesPerSec),
                        rawValue = proc.rxBytesPerSec,
                        prefix = "↓ ",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = rxColor
                    )
                    RollingMetricText(
                        formattedText = TrafficRateFormatter.formatSpeed(proc.txBytesPerSec),
                        rawValue = proc.txBytesPerSec,
                        prefix = "↑ ",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = txColor
                    )
                }
            } else if (proc.openTcpRxBytes > 0L || proc.openTcpTxBytes > 0L) {
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(proc.openTcpRxBytes + proc.openTcpTxBytes),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                Text(
                    text = "--",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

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
internal fun LiveProcessConnectionsSheet(
    process: LiveProcessTrafficEntry,
    appItem: AppItem?,
    egressState: LiveAppEgressState? = null,
    channelLabelsByIface: Map<String, String> = emptyMap(),
    onEditRule: (() -> Unit)? = null,
    onResetStats: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val sysInfo = remember(process.uid) { SystemUidCatalog.find(process.uid) }
    val title = appItem?.appName
        ?: sysInfo?.let { stringResource(it.titleRes) }
        ?: process.processName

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
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${process.processName} · PID ${process.pid} · UID ${process.uid}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (egressState != null && (egressState.channels.isNotEmpty() || egressState.expectedInterface != null)) {
                val otherTemplate = stringResource(R.string.traffic_live_other_interface)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_egress_section_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (onResetStats != null && egressState.escapeSeverity != LiveEscapeSeverity.NONE) {
                            TextButton(
                                onClick = onResetStats,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(stringResource(R.string.traffic_live_escape_reset_btn), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (onEditRule != null) {
                            TextButton(
                                onClick = onEditRule,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(stringResource(R.string.traffic_live_escape_edit_rule), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (egressState.expectedInterface != null) {
                            val expectedName = resolveLiveInterfaceDisplayName(
                                egressState.expectedInterface,
                                channelLabelsByIface,
                                otherTemplate
                            )
                            val statusText = when (egressState.escapeSeverity) {
                                LiveEscapeSeverity.ACTIVE_ESCAPE -> stringResource(R.string.traffic_live_escape_active_badge)
                                LiveEscapeSeverity.HISTORICAL_MIXED -> stringResource(R.string.traffic_live_escape_mixed_badge)
                                LiveEscapeSeverity.NONE -> stringResource(R.string.traffic_live_status_verified)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.traffic_live_expected_channel, expectedName),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = when (egressState.escapeSeverity) {
                                        LiveEscapeSeverity.ACTIVE_ESCAPE -> MaterialTheme.colorScheme.error
                                        LiveEscapeSeverity.HISTORICAL_MIXED -> Color(0xFFB26A00)
                                        LiveEscapeSeverity.NONE -> MaterialTheme.colorScheme.primary
                                    }
                                )
                            }
                        }
                        egressState.channels.forEachIndexed { idx, ch ->
                            if (idx > 0 || egressState.expectedInterface != null) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            }
                            val chLabel = resolveLiveInterfaceDisplayName(
                                ch.interfaceName,
                                channelLabelsByIface,
                                otherTemplate
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "$chLabel (${ch.sharePercent}%)",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = if (!ch.isExpected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (ch.combinedBytesPerSec > 0L) {
                                    Text(
                                        text = "↓ ${TrafficRateFormatter.formatSpeed(ch.rxBytesPerSec)} · ↑ ${TrafficRateFormatter.formatSpeed(ch.txBytesPerSec)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = if (!ch.isExpected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text(
                                        text = TrafficRateFormatter.formatTotalBytes(ch.totalBytes),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (process.openTcpRxBytes > 0L || process.openTcpTxBytes > 0L) {
                Text(
                    text = stringResource(
                        R.string.traffic_live_open_tcp_total,
                        TrafficRateFormatter.formatTotalBytes(process.openTcpRxBytes),
                        TrafficRateFormatter.formatTotalBytes(process.openTcpTxBytes)
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = stringResource(R.string.traffic_live_connections_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    process.connections.forEachIndexed { idx, conn ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        LiveSocketConnectionRow(conn = conn, rxColor = rxColor, txColor = txColor)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}


@Composable
private fun LiveSocketConnectionRow(
    conn: LiveSocketConnection,
    rxColor: Color,
    txColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest
            ) {
                Text(
                    text = "${conn.proto.uppercase(Locale.ROOT)} · ${conn.state}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            if (conn.isLoopbackListen) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_loopback_badge),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (conn.rxBytesPerSec > 0L || conn.txBytesPerSec > 0L) {
                Text(
                    text = "↓ ${TrafficRateFormatter.formatSpeed(conn.rxBytesPerSec)} · ↑ ${TrafficRateFormatter.formatSpeed(conn.txBytesPerSec)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = rxColor
                )
            }
        }
        val endpointText = if (conn.peerPort > 0) {
            ":${conn.localPort} ↔ ${conn.peerAddr}:${conn.peerPort}"
        } else {
            "${conn.localAddr}:${conn.localPort}"
        }
        Text(
            text = endpointText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (conn.rxBytes > 0L || conn.txBytes > 0L) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "↓ ${TrafficRateFormatter.formatTotalBytes(conn.rxBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = rxColor
                )
                Text(
                    text = "↑ ${TrafficRateFormatter.formatTotalBytes(conn.txBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = txColor
                )
            }
        }
    }
}

