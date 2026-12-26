package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle
import com.multiroute.ui.common.InlineSwitchRow
import com.multiroute.ui.common.SegmentedSwitchItem

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.multiroute.R
import com.multiroute.hotspot.HotspotClient
import com.multiroute.hotspot.HotspotClientPolicy
import com.multiroute.hotspot.HotspotClientTraffic
import com.multiroute.hotspot.HotspotIpMode
import com.multiroute.hotspot.HotspotManagementState
import com.multiroute.hotspot.SoftApConfig
import com.multiroute.hotspot.SoftApRadioInfo
import com.multiroute.hotspot.TetherType
import com.multiroute.hotspot.WifiQrEncoder
import com.multiroute.model.NetworkChannel
import com.multiroute.theme.AppMotion
import com.multiroute.util.HotspotHookState
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.wifi.DualWifiManager
import com.multiroute.wifi.DualWifiStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


@Composable
internal fun SoftApConfigDialog(
    initial: SoftApConfig,
    capabilities: com.multiroute.hotspot.SoftApCapabilities,
    isWifiHotspotActive: Boolean,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (SoftApConfig, Boolean) -> Unit
) {
    var ssid by rememberSaveable { mutableStateOf(initial.ssid) }
    var passphrase by rememberSaveable { mutableStateOf(initial.passphrase) }
    var securityType by rememberSaveable { mutableIntStateOf(initial.securityType) }
    var bandSelection by rememberSaveable {
        mutableIntStateOf(
            when {
                initial.bands.size > 1 -> 99
                initial.bands.firstOrNull() == SoftApConfig.BAND_ANY_2_5 -> SoftApConfig.BAND_ANY_2_5
                initial.bands.firstOrNull() == SoftApConfig.BAND_5GHZ -> SoftApConfig.BAND_5GHZ
                else -> SoftApConfig.BAND_2GHZ
            }
        )
    }
    var channel24 by rememberSaveable {
        mutableIntStateOf(initial.channels[SoftApConfig.BAND_2GHZ] ?: SoftApConfig.CHANNEL_AUTO)
    }
    var channel5 by rememberSaveable {
        mutableIntStateOf(initial.channels[SoftApConfig.BAND_5GHZ] ?: SoftApConfig.CHANNEL_AUTO)
    }
    var hiddenSsid by rememberSaveable { mutableStateOf(initial.hiddenSsid) }
    var autoShutdown by rememberSaveable { mutableStateOf(initial.autoShutdownEnabled) }
    val presetMinutes = remember { listOf(-1, 5, 10, 15, 30, 60) }
    var timeoutMode by rememberSaveable {
        mutableIntStateOf(
            when {
                initial.shutdownTimeoutMillis <= 0L -> -1
                else -> {
                    val mins = ((initial.shutdownTimeoutMillis + 30_000L) / 60_000L).coerceAtLeast(1L).toInt()
                    if (mins in presetMinutes && mins * 60_000L == initial.shutdownTimeoutMillis) mins else -2
                }
            }
        )
    }
    var customTimeoutText by rememberSaveable {
        mutableStateOf(
            if (initial.shutdownTimeoutMillis > 0L) {
                ((initial.shutdownTimeoutMillis + 30_000L) / 60_000L).coerceAtLeast(1L).toString()
            } else {
                "10"
            }
        )
    }
    val customTimeoutValue = customTimeoutText.toIntOrNull()
    val customTimeoutValid = !autoShutdown || timeoutMode != -2 ||
        (customTimeoutValue != null && customTimeoutValue in SoftApConfig.MIN_SHUTDOWN_TIMEOUT_MINUTES..SoftApConfig.MAX_SHUTDOWN_TIMEOUT_MINUTES)
    var maxClientsText by rememberSaveable { mutableStateOf(initial.maxNumberOfClients.toString()) }
    val maxClientsValue = maxClientsText.toIntOrNull()
    val maxClientsValid = maxClientsValue != null && maxClientsValue in 0..64
    val ssidValid = SoftApConfig.isValidSsid(ssid)
    val passphraseValid = SoftApConfig.isValidPassphrase(securityType, passphrase)
    var showEditPassphrase by rememberSaveable { mutableStateOf(false) }
    var restartAfterSave by rememberSaveable { mutableStateOf(true) }

    val securityOptions = buildList {
        add(SoftApConfig.SECURITY_OPEN to stringResource(R.string.hotspot_config_sec_open))
        add(SoftApConfig.SECURITY_WPA2_PSK to stringResource(R.string.hotspot_config_sec_wpa2))
        if (capabilities.wpa3Supported || initial.securityType == SoftApConfig.SECURITY_WPA3_SAE_TRANSITION) {
            add(SoftApConfig.SECURITY_WPA3_SAE_TRANSITION to stringResource(R.string.hotspot_config_sec_wpa3_trans))
        }
        if (capabilities.wpa3Supported || initial.securityType == SoftApConfig.SECURITY_WPA3_SAE) {
            add(SoftApConfig.SECURITY_WPA3_SAE to stringResource(R.string.hotspot_config_sec_wpa3))
        }
    }

    val bandOptions = buildList {
        add(SoftApConfig.BAND_2GHZ to stringResource(R.string.hotspot_config_band_24))
        add(SoftApConfig.BAND_5GHZ to stringResource(R.string.hotspot_config_band_5))
        add(SoftApConfig.BAND_ANY_2_5 to stringResource(R.string.hotspot_config_band_any_25))
        if (capabilities.bridgedApSupported || initial.bands.size > 1) {
            add(99 to stringResource(R.string.hotspot_config_band_bridged_25))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_config_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it },
                    label = { Text(stringResource(R.string.hotspot_config_ssid_label)) },
                    isError = !ssidValid,
                    supportingText = if (!ssidValid) {
                        { Text(stringResource(R.string.hotspot_config_ssid_error)) }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(stringResource(R.string.hotspot_config_security_label), style = MaterialTheme.typography.labelLarge)
                securityOptions.forEach { (secVal, secLabel) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(securityType == secVal, role = Role.RadioButton) { securityType = secVal }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = securityType == secVal, onClick = null)
                        Text(secLabel, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                if (securityType != SoftApConfig.SECURITY_OPEN) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.hotspot_config_passphrase_label)) },
                        isError = !passphraseValid,
                        supportingText = if (!passphraseValid) {
                            { Text(stringResource(R.string.hotspot_config_passphrase_error)) }
                        } else null,
                        visualTransformation = if (showEditPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEditPassphrase = !showEditPassphrase }) {
                                Icon(
                                    painterResource(
                                        if (showEditPassphrase) R.drawable.ic_symbol_visibility_off
                                        else R.drawable.ic_symbol_visibility
                                    ),
                                    contentDescription = stringResource(R.string.hotspot_cd_toggle_password)
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(stringResource(R.string.hotspot_config_band_label), style = MaterialTheme.typography.labelLarge)
                bandOptions.forEach { (bVal, bLabel) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(bandSelection == bVal, role = Role.RadioButton) { bandSelection = bVal }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = bandSelection == bVal, onClick = null)
                        Text(bLabel, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                val channels24List = remember(capabilities.supportedChannels24g) {
                    capabilities.supportedChannels24g.ifEmpty { (1..11).toList() }
                }
                val channels5List = remember(capabilities.supportedChannels5g) {
                    capabilities.supportedChannels5g.ifEmpty { listOf(36, 40, 44, 48, 149, 153, 157, 161, 165) }
                }
                when (bandSelection) {
                    SoftApConfig.BAND_2GHZ -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_label),
                            channels = channels24List,
                            selected = channel24,
                            markDfs = false,
                            onSelect = { channel24 = it }
                        )
                    }
                    SoftApConfig.BAND_5GHZ -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_label),
                            channels = channels5List,
                            selected = channel5,
                            markDfs = true,
                            onSelect = { channel5 = it }
                        )
                    }
                    99 -> {
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_24_label),
                            channels = channels24List,
                            selected = channel24,
                            markDfs = false,
                            onSelect = { channel24 = it }
                        )
                        ChannelChipPicker(
                            label = stringResource(R.string.hotspot_config_channel_5_label),
                            channels = channels5List,
                            selected = channel5,
                            markDfs = true,
                            onSelect = { channel5 = it }
                        )
                    }
                    SoftApConfig.BAND_ANY_2_5 -> {
                        Text(
                            text = stringResource(R.string.hotspot_config_channel_any_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (bandSelection != SoftApConfig.BAND_ANY_2_5) {
                    val hintText = capabilities.countryCode?.let {
                        stringResource(R.string.hotspot_config_channel_hint_country, it)
                    } ?: stringResource(R.string.hotspot_config_channel_hint)
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = maxClientsText,
                    onValueChange = { input -> maxClientsText = input.filter { it.isDigit() } },
                    label = { Text(stringResource(R.string.hotspot_config_max_clients_label)) },
                    isError = !maxClientsValid,
                    supportingText = if (!maxClientsValid) {
                        { Text(stringResource(R.string.hotspot_config_max_clients_error)) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                InlineSwitchRow(
                    title = stringResource(R.string.hotspot_config_hidden_ssid),
                    checked = hiddenSsid,
                    onCheckedChange = { hiddenSsid = it },
                    icon = R.drawable.ic_symbol_visibility_off
                )

                InlineSwitchRow(
                    title = stringResource(R.string.hotspot_config_auto_shutdown),
                    checked = autoShutdown,
                    onCheckedChange = { autoShutdown = it },
                    icon = R.drawable.ic_symbol_timer
                )

                if (autoShutdown) {
                    Text(
                        text = stringResource(R.string.hotspot_config_timeout_label),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presetMinutes.forEach { preset ->
                            val label = if (preset == -1) {
                                stringResource(R.string.hotspot_config_timeout_default)
                            } else {
                                stringResource(R.string.hotspot_config_timeout_minutes, preset)
                            }
                            FilterChip(
                                selected = timeoutMode == preset,
                                onClick = { timeoutMode = preset },
                                label = { Text(label) }
                            )
                        }
                        FilterChip(
                            selected = timeoutMode == -2,
                            onClick = { timeoutMode = -2 },
                            label = { Text(stringResource(R.string.hotspot_config_timeout_custom)) }
                        )
                    }
                    if (timeoutMode == -2) {
                        OutlinedTextField(
                            value = customTimeoutText,
                            onValueChange = { input -> customTimeoutText = input.filter { it.isDigit() } },
                            label = { Text(stringResource(R.string.hotspot_config_timeout_custom_label)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = !customTimeoutValid,
                            supportingText = if (!customTimeoutValid) {
                                { Text(stringResource(R.string.hotspot_config_timeout_error)) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (isWifiHotspotActive) {
                    InlineSwitchRow(
                        title = stringResource(R.string.hotspot_config_restart_after_save),
                        checked = restartAfterSave,
                        onCheckedChange = { restartAfterSave = it },
                        icon = R.drawable.ic_symbol_refresh
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving && ssidValid && passphraseValid && customTimeoutValid && maxClientsValid,
                onClick = {
                    val bands = when (bandSelection) {
                        99 -> if (initial.bands.size > 1) initial.bands else listOf(SoftApConfig.BAND_2GHZ, SoftApConfig.BAND_5GHZ)
                        SoftApConfig.BAND_ANY_2_5 -> listOf(SoftApConfig.BAND_ANY_2_5)
                        SoftApConfig.BAND_5GHZ -> listOf(SoftApConfig.BAND_5GHZ)
                        else -> listOf(SoftApConfig.BAND_2GHZ)
                    }
                    val resolvedTimeoutMillis = when {
                        !autoShutdown -> initial.shutdownTimeoutMillis
                        timeoutMode == -1 -> SoftApConfig.DEFAULT_SHUTDOWN_TIMEOUT_MILLIS
                        timeoutMode > 0 -> timeoutMode * 60_000L
                        else -> (customTimeoutText.toLongOrNull() ?: 10L) * 60_000L
                    }
                    val channelsMap = when (bandSelection) {
                        99 -> mapOf(
                            SoftApConfig.BAND_2GHZ to channel24,
                            SoftApConfig.BAND_5GHZ to channel5
                        )
                        SoftApConfig.BAND_ANY_2_5 -> mapOf(SoftApConfig.BAND_ANY_2_5 to SoftApConfig.CHANNEL_AUTO)
                        SoftApConfig.BAND_5GHZ -> mapOf(SoftApConfig.BAND_5GHZ to channel5)
                        else -> mapOf(SoftApConfig.BAND_2GHZ to channel24)
                    }
                    onSave(
                        initial.copy(
                            ssid = ssid,
                            passphrase = if (securityType == SoftApConfig.SECURITY_OPEN) "" else passphrase,
                            securityType = securityType,
                            bands = bands,
                            channels = channelsMap,
                            hiddenSsid = hiddenSsid,
                            autoShutdownEnabled = autoShutdown,
                            shutdownTimeoutMillis = resolvedTimeoutMillis,
                            maxNumberOfClients = maxClientsText.toIntOrNull()?.coerceIn(0, 64) ?: 0
                        ),
                        isWifiHotspotActive && restartAfterSave
                    )
                }
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
internal fun SoftApQrDialog(
    config: SoftApConfig,
    onCopyPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val qrMatrix = remember(config.ssid, config.passphrase, config.securityType, config.hiddenSsid) {
        runCatching { WifiQrEncoder.encodeQr(WifiQrEncoder.buildWifiPayload(config)) }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_qr_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (qrMatrix != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        tonalElevation = 0.dp
                    ) {
                        Canvas(
                            modifier = Modifier
                                .padding(14.dp)
                                .size(210.dp)
                        ) {
                            val totalModules = qrMatrix.size + 8 // 4-module quiet zone on each side
                            val cellSize = size.width / totalModules.toFloat()
                            for (y in 0 until qrMatrix.size) {
                                for (x in 0 until qrMatrix.size) {
                                    if (qrMatrix[x, y]) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset((x + 4) * cellSize, (y + 4) * cellSize),
                                            size = Size(cellSize + 0.5f, cellSize + 0.5f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "${config.ssid} · ${securityLabel(config.securityType)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.hotspot_qr_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = if (config.securityType != SoftApConfig.SECURITY_OPEN && config.passphrase.isNotEmpty()) {
            {
                TextButton(onClick = { onCopyPassword(config.passphrase) }) {
                    Text(stringResource(R.string.hotspot_cd_copy_password))
                }
            }
        } else null
    )
}

@Composable
private fun ChannelChipPicker(
    label: String,
    channels: List<Int>,
    selected: Int,
    markDfs: Boolean,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selected == SoftApConfig.CHANNEL_AUTO,
                onClick = { onSelect(SoftApConfig.CHANNEL_AUTO) },
                label = { Text(stringResource(R.string.hotspot_config_channel_auto)) }
            )
            channels.forEach { ch ->
                val chipText = if (markDfs && SoftApConfig.isDfsChannel5g(ch)) {
                    stringResource(R.string.hotspot_config_channel_dfs_suffix, ch)
                } else {
                    ch.toString()
                }
                FilterChip(
                    selected = selected == ch,
                    onClick = { onSelect(ch) },
                    label = { Text(chipText) }
                )
            }
        }
    }
}

@Composable
internal fun HotspotIpModeDialog(
    currentMode: HotspotIpMode,
    onSelect: (HotspotIpMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.hotspot_ip_mode_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HotspotIpMode.entries.forEach { mode ->
                    val selected = mode == currentMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected, role = Role.RadioButton) { onSelect(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Column(
                            modifier = Modifier.padding(start = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = ipModeTitle(mode),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = ipModeDesc(mode),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.hotspot_ip_mode_reconnect_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

