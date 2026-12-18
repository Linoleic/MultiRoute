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
    ACTIVE_RATE_ONLY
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


private fun formatLiveProcessSubtitle(proc: LiveProcessTrafficEntry, appItem: AppItem?): String {
    val pkg = appItem?.packageName
    val procDisplay = when {
        pkg != null && proc.processName == pkg -> null
        pkg != null && proc.processName.startsWith("$pkg:") -> proc.processName.removePrefix(pkg)
        else -> proc.processName
    }
    return buildList {
        if (procDisplay != null) add(procDisplay)
        add("PID ${proc.pid}")
        if (proc.tcpCount > 0) add("TCP ${proc.tcpCount}")
        if (proc.udpCount > 0) add("UDP ${proc.udpCount}")
        if (proc.listenCount > 0) add("LISTEN ${proc.listenCount}")
    }.joinToString(" · ")
}


@Composable
internal fun LiveTrafficProcessesView(
    processSnapshot: LiveProcessSnapshot,
    installedByUid: Map<Int, AppItem>,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    onInspectProcess: (LiveProcessTrafficEntry) -> Unit
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var filterMode by rememberSaveable { mutableStateOf(LiveProcessFilterMode.EXTERNAL_ONLY) }
    var sortMode by rememberSaveable { mutableStateOf(LiveProcessSortMode.ACTIVE) }
    var showSortMenu by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    var prevProcOrder by remember(sortMode, filterMode) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(sortMode, filterMode) {
        listState.scrollToItem(0)
    }

    val filtered = remember(processSnapshot.processes, searchQuery, filterMode, sortMode, installedByUid) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val base = processSnapshot.processes.asSequence()
            .filter { proc ->
                when (filterMode) {
                    LiveProcessFilterMode.EXTERNAL_ONLY -> proc.hasExternalActivity
                    LiveProcessFilterMode.ALL_WITH_LISTEN -> true
                    LiveProcessFilterMode.ACTIVE_RATE_ONLY -> proc.combinedBytesPerSec > 0L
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
            else -> Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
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
    onClick: () -> Unit
) {
    val sysInfo = remember(proc.uid) { SystemUidCatalog.find(proc.uid) }
    val primaryTitle = appItem?.appName
        ?: sysInfo?.let { stringResource(it.titleRes) }
        ?: proc.processName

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
                        text = proc.processName.take(1).uppercase(Locale.ROOT),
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
            val socketSummary = remember(proc, appItem) {
                formatLiveProcessSubtitle(proc, appItem)
            }
            Text(
                text = socketSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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

