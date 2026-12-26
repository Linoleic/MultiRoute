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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.data.AppUsageSummary
import com.multiroute.data.TrafficDashboardSnapshot
import com.multiroute.model.AppItem
import com.multiroute.ui.main.AppIcon
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import java.util.Locale

private enum class AppSortMode {
    TOTAL,
    RX,
    TX
}


@Composable
internal fun AppsSubView(
    dashboard: TrafficDashboardSnapshot,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onOpenApp: (String) -> Unit,
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var selectedChannelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var routedOnly by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(AppSortMode.TOTAL) }
    var showSortMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(dashboard.range, dashboard.customRange, sortMode, selectedChannelFilter, routedOnly) {
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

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
        // Keep the toolbar and collapsible search bar inside a spacing-free Column so the 8dp gap
        // animates together with the search bar height instead of snapping when removed.
        Column(modifier = Modifier.fillMaxWidth()) {
        // Single compact toolbar row: Search icon + scrollable filter pills + sort dropdown pill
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
                                    text = stringResource(R.string.traffic_search_apps_hint),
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
        } else if (layoutSpec.gridColumns > 1) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(layoutSpec.gridColumns),
                state = gridState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(filteredApps, key = { app -> app.appKey }) { app ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(180),
                            placementSpec = spring(
                                dampingRatio = 0.85f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            fadeOutSpec = tween(150)
                        )
                    ) {
                        Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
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
        } else {
            Surface(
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
                    item(key = "__apps_top_anchor__") {
                        Spacer(Modifier.height(0.dp))
                    }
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
internal fun AppUsageRow(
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

