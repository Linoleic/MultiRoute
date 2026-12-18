package com.multiroute.ui.traffic

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.data.AppUsageSummary
import com.multiroute.data.ChannelCategory
import com.multiroute.data.ChannelUsageSummary
import com.multiroute.data.QuotaAlertLevel
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.data.TrafficTrendPoint
import com.multiroute.model.AppItem
import com.multiroute.ui.main.AppIcon
import com.multiroute.ui.main.getTransportIcon
import com.multiroute.util.NetStatsParser
import com.multiroute.util.StaticUidAttribution
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelDetailSheet(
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
                val eval = quota?.let {
                    SimTrafficQuotaPolicy.evaluate(channel.billingCycleUsageBytes ?: channel.totalBytes, it)
                }?.takeIf { it.level != QuotaAlertLevel.NONE }
                if (eval != null) {
                    SimQuotaProgressBanner(eval = eval)
                }
            }

            if (channel.category == ChannelCategory.HOTSPOT) {
                Text(
                    text = stringResource(R.string.traffic_hotspot_clients_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (hotspotClients.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_live_hotspot_no_clients),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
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
            } else {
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
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDetailSheet(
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

