package com.multiroute.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.multiroute.R
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.ChannelEgressDetail
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.common.EgressDetailView
import com.multiroute.theme.AppMotion
import com.multiroute.theme.RoutingDimensions
import com.multiroute.util.ChannelFailoverResolver
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.NetworkUtils
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.flow.StateFlow


@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChannelsTestSheet(
    uiState: MainUiState,
    healthMap: Map<String, ChannelHealthStatus>,
    onChangeServer: (TestServerDialogTab) -> Unit,
    onRun: () -> Unit,
    onProbeHealth: () -> Unit,
    onTestSingle: (NetworkChannel) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val busy = uiState.isTesting || uiState.isTestingSingleChannel || uiState.isProbingHealth
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.channel_egress_tests), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.channel_egress_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val (probe204Label, _) = appProbeSummary(
                context = context,
                savedProbe = uiState.failoverProbeUrl,
                cpState = uiState.captivePortalState
            )
            val directName = uiState.testServerConfig.displayName(context)
            val vpnEffectiveServer = uiState.testServerConfig.effectiveForChannel(isVpn = true)
            val showVpnSummary = uiState.channels.any { it.isVpn } &&
                vpnEffectiveServer.activeUrl != uiState.testServerConfig.activeUrl
            val endpointsSummary = if (showVpnSummary) {
                stringResource(
                    R.string.channel_egress_endpoints_summary_with_vpn,
                    directName,
                    vpnEffectiveServer.displayName(context),
                    probe204Label
                )
            } else {
                stringResource(
                    R.string.channel_egress_endpoints_summary,
                    directName,
                    probe204Label
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { onChangeServer(TestServerDialogTab.DIRECT) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_symbol_tune),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_egress), style = MaterialTheme.typography.labelMedium)
                    Text(
                        endpointsSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    stringResource(R.string.ui_change),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (uiState.channels.isEmpty()) {
                Text(
                    stringResource(R.string.ui_no_active_network),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        uiState.channels.forEachIndexed { index, channel ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                            val rawResult = uiState.testResults[channel.id]
                            val egressDetail = uiState.egressDetails[channel.id]
                            val failed = NetworkUtils.isFailure(rawResult)
                            val info = rawResult?.startsWith(NetworkUtils.INFO_PREFIX) == true
                            val summary = rawResult?.let { NetworkUtils.splitEgressLatency(it) }
                            val health = healthMap[channel.id]
                            val isRowTesting = channel.id in uiState.testingChannelIds
                            val isRowProbingHealth = channel.id in uiState.probingHealthChannelIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(getTransportIcon(channel.transportType)),
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = NetworkUtils.channelLabel(context, channel),
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f, fill = false),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!channel.isHotspot && isRowProbingHealth) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 1.8.dp
                                            )
                                        } else if (!channel.isHotspot && health != null) {
                                            ChannelHealthBadge(status = health)
                                        } else if (summary?.latencyMs != null && !isRowTesting) {
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "${summary.latencyMs} ms",
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFeatureSettings = "tnum"
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                        }
                                    }
                                    when {
                                        isRowTesting -> Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(12.dp),
                                                strokeWidth = 1.8.dp
                                            )
                                            Text(
                                                text = stringResource(R.string.channel_egress_probing),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        summary != null && egressDetail != null && !egressDetail.isAllFailed && !egressDetail.isHotspotInfo -> EgressDetailView(
                                            detail = egressDetail,
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                            secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        summary != null -> Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(
                                                    when {
                                                        failed -> R.drawable.ic_symbol_error
                                                        info -> R.drawable.ic_symbol_info
                                                        else -> R.drawable.ic_symbol_check_circle_filled
                                                    }
                                                ),
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = when {
                                                    failed -> MaterialTheme.colorScheme.error
                                                    info -> MaterialTheme.colorScheme.tertiary
                                                    else -> MaterialTheme.colorScheme.primary
                                                }
                                            )
                                            Text(
                                                text = NetworkUtils.egressResultLabel(context, summary.detail),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = when {
                                                    failed -> MaterialTheme.colorScheme.error
                                                    info -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        else -> Text(
                                            text = stringResource(R.string.channel_egress_not_tested),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                }
                                if (!channel.isHotspot) {
                                    IconButton(
                                        onClick = { onTestSingle(channel) },
                                        enabled = !busy && !isRowTesting && !isRowProbingHealth,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        if (isRowTesting || isRowProbingHealth) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_symbol_refresh),
                                                contentDescription = stringResource(
                                                    R.string.channel_egress_retest_cd,
                                                    channel.interfaceName
                                                ),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onRun,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && uiState.channels.isNotEmpty(),
                shapes = ButtonDefaults.shapes()
            ) {
                if (uiState.isTesting) {
                    CircularWavyProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ui_testing_channels))
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_travel_explore),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ui_test_channels))
                }
            }
            if (uiState.channels.any { !it.isHotspot }) {
                OutlinedButton(
                    onClick = onProbeHealth,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                ) {
                    if (uiState.isProbingHealth) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_speed),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.channel_health_quick_204))
                }
            }
        }
    }
}

