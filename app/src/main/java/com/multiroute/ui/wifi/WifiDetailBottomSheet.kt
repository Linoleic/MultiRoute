package com.multiroute.ui.wifi

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.wifi.WifiScanItem
import com.multiroute.wifi.WifiSelectionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiDetailBottomSheet(
    item: WifiScanItem,
    isSecondaryConnected: Boolean = false,
    isConnecting: Boolean,
    isHotspotEnabled: Boolean = false,
    hotspotBand: String? = null,
    @androidx.annotation.StringRes hotspotBandRes: Int? = null,
    hotspotFreq: Int = 0,
    onDismiss: () -> Unit,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onOpenSystemWifi: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.85f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (item.isPrimary || item.isSecondary) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    WifiSignalIcon(
                        level = item.level,
                        tint = if (item.isPrimary || item.isSecondary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        badgeText = when {
                            item.isSecondary -> "2"
                            item.isPrimary && isSecondaryConnected -> "1"
                            else -> null
                        },
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = item.ssid,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.isSecure) {
                            Icon(painterResource(R.drawable.ic_symbol_lock), contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                    Text(
                        text = when {
                            item.isPrimary -> stringResource(R.string.wifi_i18n_primary_channel_default)
                            item.isSecondary -> stringResource(R.string.wifi_i18n_secondary_channel_active)
                            item.isSaved -> stringResource(R.string.wifi_i18n_saved_system_network)
                            else -> stringResource(R.string.wifi_i18n_nearby_hotspot)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.isPrimary || item.isSecondary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            // Details List
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailInfoRow(
                    icon = R.drawable.ic_symbol_fingerprint,
                    label = stringResource(R.string.dual_wifi_detail_bssid),
                    value = item.bssid
                )

                DetailInfoRow(
                    icon = R.drawable.ic_symbol_wifi_tethering,
                    label = stringResource(R.string.dual_wifi_detail_freq),
                    value = "${scanBandLabel(item.frequencyMhz)} • ${item.frequencyMhz} MHz • ${stringResource(R.string.dual_wifi_param_channel)} ${if (item.channel > 0) item.channel.toString() else stringResource(R.string.wifi_i18n_channel_unknown)}"
                )

                DetailInfoRow(
                    icon = R.drawable.ic_symbol_speed,
                    label = stringResource(R.string.dual_wifi_detail_rssi),
                    value = "${item.rssi} dBm · ${signalQualityLabel(item.level)}"
                )

                DetailInfoRow(
                    icon = R.drawable.ic_symbol_security,
                    label = stringResource(R.string.dual_wifi_detail_security),
                    value = item.capabilities.replace("[", "").replace("]", " ").trim()
                )

                DetailInfoRow(
                    icon = R.drawable.ic_symbol_key,
                    label = stringResource(R.string.dual_wifi_detail_saved),
                    value = stringResource(if (item.isSaved) R.string.dual_wifi_saved_configuration else R.string.dual_wifi_unsaved_configuration)
                )

                val diag = item.systemDiagnostics
                if (diag != null && diag.hasAnyTag) {
                    @OptIn(ExperimentalLayoutApi::class)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.dual_wifi_detail_system_tags),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (diag.allowAutojoin) {
                                true -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_autojoin_on),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                false -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_autojoin_off),
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                null -> Unit
                            }
                            when (diag.isMetered) {
                                true -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_metered),
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                false -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_unmetered),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                null -> Unit
                            }
                            if (diag.isUserSelected == true) {
                                WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_user_selected),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            when (diag.selectionState) {
                                WifiSelectionState.ENABLED -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_selection_enabled),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                WifiSelectionState.TEMPORARILY_DISABLED -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_selection_temp_disabled),
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                                WifiSelectionState.PERMANENTLY_DISABLED -> WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_selection_perm_disabled),
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                                null -> Unit
                            }
                            if (diag.noInternetExpected == true) {
                                WifiDiagTag(
                                    text = stringResource(R.string.dual_wifi_tag_no_internet),
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                if (isHotspotEnabled) {
                    DetailInfoRow(
                        icon = R.drawable.ic_symbol_wifi_tethering,
                        label = stringResource(R.string.dual_wifi_hotspot_active_title),
                        value = stringResource(
                            R.string.dual_wifi_hotspot_conflict_desc,
                            hotspotBandLabel(hotspotFreq, hotspotBand, hotspotBandRes) ?: stringResource(R.string.wifi_i18n_unknown_band)
                        ),
                        isWarning = true
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Action Button
            when {
                item.isSecondary -> {
                    Button(
                        onClick = {
                            onDisconnectClick()
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(painterResource(R.drawable.ic_symbol_link_off), contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.dual_wifi_disconnect))
                    }
                }
                item.isPrimary -> {
                    OutlinedButton(
                        onClick = {
                            onOpenSystemWifi()
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(painterResource(R.drawable.ic_symbol_settings), contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.dual_wifi_open_system_wifi))
                    }
                }
                else -> {
                    Button(
                        onClick = {
                            onConnectClick()
                            onDismiss()
                        },
                        enabled = !isConnecting,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (isHotspotEnabled) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else ButtonDefaults.buttonColors()
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.dual_wifi_connecting, item.ssid))
                        } else {
                            Icon(painterResource(R.drawable.ic_symbol_wifi_find), contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (isHotspotEnabled) stringResource(R.string.wifi_i18n_hotspot_running_connect_later)
                                else if (item.isSaved) stringResource(R.string.wifi_i18n_connect_one_tap_secondary)
                                else stringResource(R.string.wifi_i18n_connect_as_secondary)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailInfoRow(
    @DrawableRes icon: Int,
    label: String,
    value: String,
    isWarning: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(18.dp).padding(top = 2.dp),
            tint = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isWarning) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun WifiDiagTag(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
