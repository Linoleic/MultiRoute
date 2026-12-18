package com.multiroute.ui.traffic

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.hotspot.HotspotClient
import com.multiroute.hotspot.HotspotClientPolicy
import com.multiroute.hotspot.HotspotClientTraffic
import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.main.AppIcon
import com.multiroute.ui.main.RollingMetricText
import com.multiroute.ui.main.getTransportIcon
import com.multiroute.util.AppTrafficStatsParser
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.LiveAppEgressState
import com.multiroute.util.LiveChannelAppRate
import com.multiroute.util.LiveEscapeSeverity
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.NetworkUtils
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.VpnTargets

internal fun resolveLiveInterfaceDisplayName(
    interfaceName: String,
    channelLabelsByIface: Map<String, String>,
    otherTemplate: String
): String {
    if (interfaceName == AppTrafficStatsParser.OTHER_INTERFACE_KEY) {
        return String.format(otherTemplate, "other")
    }
    return channelLabelsByIface[interfaceName] ?: interfaceName
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveChannelDetailSheet(
    channel: NetworkChannel,
    channelStats: ChannelTrafficStats?,
    liveApps: List<LiveChannelAppRate>,
    channelLabelsByIface: Map<String, String>,
    installedByUid: Map<Int, AppItem>,
    isPaused: Boolean,
    hotspotClients: List<HotspotClient> = emptyList(),
    hotspotClientTraffic: Map<String, HotspotClientTraffic> = emptyMap(),
    hotspotPolicies: Map<String, HotspotClientPolicy> = emptyMap(),
    hotspotClientStatsEnabled: Boolean = false,
    onOpenHotspotSettings: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSelectApp: (LiveChannelAppRate) -> Unit
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val channelLabel = remember(channel.id, channel.interfaceName) {
        if (VpnTargets.isVpn(channel.id)) NetworkUtils.savedTargetLabel(context, channel.id)
        else NetworkUtils.channelLabel(context, channel)
    }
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
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    painter = painterResource(getTransportIcon(if (channel.isHotspot) "hotspot" else channel.transportType)),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channelLabel,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = channel.interfaceName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                LiveDualSpeedColumn(stats = channelStats, rxColor = rxColor, txColor = txColor)
            }

            LiveSpeedAreaChart(
                history = channelStats?.history.orEmpty(),
                rxColor = rxColor,
                txColor = txColor,
                height = 104.dp,
                showXAxis = true,
                isPaused = isPaused
            )

            if (channel.isHotspot) {
                LiveHotspotClientsSection(
                    clients = hotspotClients,
                    clientTraffic = hotspotClientTraffic,
                    policies = hotspotPolicies,
                    clientStatsEnabled = hotspotClientStatsEnabled,
                    rxColor = rxColor,
                    txColor = txColor,
                    onOpenHotspotSettings = onOpenHotspotSettings
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_channel_apps_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (liveApps.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.traffic_live_channel_app_count, liveApps.size),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                if (liveApps.isEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.traffic_live_channel_no_apps),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            liveApps.forEachIndexed { idx, entry ->
                                if (idx > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                                val appItem = installedByUid[entry.uid]
                                val sysInfo = remember(entry.uid) { SystemUidCatalog.find(entry.uid) }
                                val displayName = appItem?.appName
                                    ?: sysInfo?.let { stringResource(it.titleRes) }
                                    ?: entry.label
                                val sourceTag = if (entry.fromKernelStats) {
                                    stringResource(R.string.traffic_live_channel_kernel_tag)
                                } else {
                                    stringResource(R.string.traffic_live_channel_socket_tag)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectApp(entry) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (appItem != null) {
                                        AppIcon(drawable = appItem.icon, size = 28.dp)
                                    } else {
                                        Surface(
                                            modifier = Modifier.size(28.dp),
                                            shape = RoundedCornerShape(7.dp),
                                            color = if (entry.isEscapingHere) {
                                                MaterialTheme.colorScheme.errorContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHighest
                                            }
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Text(
                                                    text = displayName.take(1).uppercase(),
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                    color = if (entry.isEscapingHere) {
                                                        MaterialTheme.colorScheme.onErrorContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = displayName,
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier.weight(1f, fill = false),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (entry.isEscapingHere) {
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = MaterialTheme.colorScheme.errorContainer
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.traffic_live_escape_active_badge),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                        val expectedSuffix = if (entry.isEscapingHere && !entry.expectedInterface.isNullOrBlank()) {
                                            val otherTemplate = stringResource(R.string.traffic_live_other_interface)
                                            val expectedName = resolveLiveInterfaceDisplayName(
                                                entry.expectedInterface,
                                                channelLabelsByIface,
                                                otherTemplate
                                            )
                                            " · " + stringResource(R.string.traffic_live_expected_channel, expectedName)
                                        } else {
                                            ""
                                        }
                                        Text(
                                            text = "$sourceTag · ${TrafficRateFormatter.formatTotalBytes(entry.totalBytes)}$expectedSuffix",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                            color = if (entry.isEscapingHere) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (entry.combinedBytesPerSec > 0L) {
                                        Column(horizontalAlignment = Alignment.End) {
                                            RollingMetricText(
                                                formattedText = TrafficRateFormatter.formatSpeed(entry.rxBytesPerSec),
                                                rawValue = entry.rxBytesPerSec,
                                                prefix = "↓ ",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = rxColor
                                            )
                                            RollingMetricText(
                                                formattedText = TrafficRateFormatter.formatSpeed(entry.txBytesPerSec),
                                                rawValue = entry.txBytesPerSec,
                                                prefix = "↑ ",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = txColor
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = TrafficRateFormatter.formatTotalBytes(entry.totalBytes),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LiveHotspotClientsSection(
    clients: List<HotspotClient>,
    clientTraffic: Map<String, HotspotClientTraffic>,
    policies: Map<String, HotspotClientPolicy>,
    clientStatsEnabled: Boolean,
    rxColor: Color,
    txColor: Color,
    onOpenHotspotSettings: (() -> Unit)?
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.traffic_live_hotspot_clients_title),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
        if (clients.isNotEmpty()) {
            Text(
                text = stringResource(R.string.traffic_live_hotspot_client_count, clients.size),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    if (clients.isEmpty()) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_hotspot_no_clients),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f)
                )
                if (onOpenHotspotSettings != null) {
                    TextButton(onClick = onOpenHotspotSettings) {
                        Text(
                            text = stringResource(R.string.traffic_live_hotspot_open_settings),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    } else {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val sortedClients = remember(clients, clientTraffic) {
                    clients.sortedWith(
                        compareByDescending<HotspotClient> {
                            val t = clientTraffic[it.mac]
                            (t?.rxSpeedBps ?: 0L) + (t?.txSpeedBps ?: 0L)
                        }.thenByDescending {
                            val t = clientTraffic[it.mac]
                            (t?.rxBytes ?: 0L) + (t?.txBytes ?: 0L)
                        }.thenBy { it.mac }
                    )
                }
                sortedClients.forEachIndexed { idx, client ->
                    if (idx > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                    val policy = policies[client.mac]
                    val traffic = clientTraffic[client.mac]
                    val displayName = policy?.alias?.takeIf { it.isNotBlank() }
                        ?: client.hostname?.takeIf { it.isNotBlank() }
                        ?: client.ipv4?.takeIf { it.isNotBlank() }
                        ?: client.mac
                    val subtitleParts = buildList {
                        client.ipv4?.takeIf { it.isNotBlank() && it != displayName }?.let { add(it) }
                        if (displayName != client.mac) add(client.mac)
                        if (traffic != null && (traffic.rxBytes > 0L || traffic.txBytes > 0L)) {
                            add("↓ ${TrafficRateFormatter.formatTotalBytes(traffic.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(traffic.txBytes)}")
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (subtitleParts.isNotEmpty()) {
                                Text(
                                    text = subtitleParts.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (traffic != null && (traffic.rxSpeedBps > 0L || traffic.txSpeedBps > 0L)) {
                            Column(horizontalAlignment = Alignment.End) {
                                RollingMetricText(
                                    formattedText = TrafficRateFormatter.formatSpeed(traffic.rxSpeedBps),
                                    rawValue = traffic.rxSpeedBps,
                                    prefix = "↓ ",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = rxColor
                                )
                                RollingMetricText(
                                    formattedText = TrafficRateFormatter.formatSpeed(traffic.txSpeedBps),
                                    rawValue = traffic.txSpeedBps,
                                    prefix = "↑ ",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = txColor
                                )
                            }
                        } else if (traffic != null) {
                            Text(
                                text = TrafficRateFormatter.formatTotalBytes(traffic.rxBytes + traffic.txBytes),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        if (!clientStatsEnabled && onOpenHotspotSettings != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_hotspot_stats_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenHotspotSettings) {
                    Text(
                        text = stringResource(R.string.traffic_live_hotspot_open_settings),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveRouteEscapeSheet(
    escapingApps: List<LiveAppEgressState>,
    channelLabelsByIface: Map<String, String>,
    installedByUid: Map<Int, AppItem>,
    onResetStats: () -> Unit,
    onEditAppRule: (AppItem) -> Unit,
    onInspectUid: (Int) -> Unit,
    onDismiss: () -> Unit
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_escape_sheet_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onResetStats,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_escape_reset_btn),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Text(
                text = stringResource(R.string.traffic_live_escape_sheet_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val otherTemplate = stringResource(R.string.traffic_live_other_interface)
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    escapingApps.forEachIndexed { idx, appState ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val appItem = installedByUid[appState.uid]
                        val sysInfo = remember(appState.uid) { SystemUidCatalog.find(appState.uid) }
                        val title = appItem?.appName
                            ?: sysInfo?.let { stringResource(it.titleRes) }
                            ?: "UID ${appState.uid}"
                        val isActive = appState.escapeSeverity == LiveEscapeSeverity.ACTIVE_ESCAPE
                        val badgeBg = if (isActive) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        }
                        val badgeFg = if (isActive) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        }
                        val expectedName = appState.expectedInterface?.let {
                            resolveLiveInterfaceDisplayName(it, channelLabelsByIface, otherTemplate)
                        } ?: "--"
                        val actualIfaces = appState.channels
                            .filter { !it.isExpected }
                            .ifEmpty { appState.channels }
                            .joinToString(", ") { ch ->
                                "${resolveLiveInterfaceDisplayName(ch.interfaceName, channelLabelsByIface, otherTemplate)} (${ch.sharePercent}%)"
                            }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onInspectUid(appState.uid) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (appItem != null) {
                                AppIcon(drawable = appItem.icon, size = 32.dp)
                            } else {
                                SystemUidBadge(uid = appState.uid)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        modifier = Modifier.weight(1f, fill = false),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(shape = RoundedCornerShape(4.dp), color = badgeBg) {
                                        Text(
                                            text = stringResource(
                                                if (isActive) R.string.traffic_live_escape_active_badge
                                                else R.string.traffic_live_escape_mixed_badge
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeFg,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                            maxLines = 1
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        R.string.traffic_live_escape_expected_actual,
                                        expectedName,
                                        actualIfaces
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = if (isActive) MaterialTheme.colorScheme.error else Color(0xFFB26A00),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (appState.escapeCombinedBytesPerSec > 0L) {
                                    Text(
                                        text = stringResource(
                                            R.string.traffic_live_escape_rate,
                                            TrafficRateFormatter.formatSpeed(appState.escapeCombinedBytesPerSec)
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            if (appItem != null) {
                                TextButton(onClick = { onEditAppRule(appItem) }) {
                                    Text(
                                        text = stringResource(R.string.traffic_live_escape_edit_rule),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
