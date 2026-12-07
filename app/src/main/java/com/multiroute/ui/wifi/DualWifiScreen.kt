package com.multiroute.ui.wifi

import androidx.annotation.DrawableRes
import com.multiroute.theme.AppMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.multiroute.R
import com.multiroute.wifi.DualWifiCapability
import com.multiroute.wifi.DualWifiStatus
import com.multiroute.wifi.WifiScanItem

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DualWifiScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    listState: androidx.compose.foundation.lazy.LazyListState? = null,
    viewModel: DualWifiViewModel = viewModel()
) {
    LaunchedEffect(viewModel) { viewModel.ensureInitialized() }
    val uiState by viewModel.uiState.collectAsState()
    val status = uiState.status

    var passwordInput by remember(uiState.pendingPasswordItem) { mutableStateOf("") }
    var selectedDetailItem by remember { mutableStateOf<WifiScanItem?>(null) }

    val singleScroll = listState ?: rememberLazyListState()
    val managementContent: LazyListScope.() -> Unit = {
        item {
            Spacer(modifier = Modifier.height(4.dp))
        }

        // 1. 连接方案选择与软硬件支持状态
        item {
            DualWifiSupportCard(
                status = status,
                selectedScheme = uiState.selectedScheme,
                onSelectScheme = { viewModel.onSelectScheme(it) },
                isActivating = uiState.isActivating,
                isDeactivating = uiState.isDeactivating,
                onActivateClick = { viewModel.activateDualWifi() },
                onDeactivateClick = { viewModel.deactivateDualWifi() },
                onClearBlocklist = { viewModel.clearBlocklist() },
                detailsExpanded = uiState.supportDetailsExpanded,
                onToggleDetails = { viewModel.setSupportDetailsExpanded(!uiState.supportDetailsExpanded) }
            )
        }

        // 4. 当前双 Wi-Fi 通道状态卡片
        item {
            ActiveChannelsCard(
                status = status,
                isAutoReconnect = uiState.isAutoReconnect,
                onToggleAutoReconnect = { viewModel.setAutoReconnect(it) },
                onOpenSystemWifi = { viewModel.openSystemWifiSettings() },
                onDisconnectSecondary = { viewModel.disconnectSecondary() }
            )
        }

        // 激活反馈卡片
        uiState.activationResult?.let { msg ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_info),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.clearActivationResult() }) {
                            Icon(painterResource(R.drawable.ic_symbol_close), contentDescription = "Close", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // 提示信息卡片 (如清理限制)
        uiState.infoMessage?.let { msg ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (uiState.needsSystemWifiSettings) R.drawable.ic_symbol_info
                                    else R.drawable.ic_symbol_check_circle_filled
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { viewModel.clearInfoMessage() }) {
                                Icon(painterResource(R.drawable.ic_symbol_close), contentDescription = "Close", modifier = Modifier.size(18.dp))
                            }
                        }
                        if (uiState.needsSystemWifiSettings) {
                            TextButton(onClick = { viewModel.openSystemWifiSettings() }, modifier = Modifier.align(Alignment.End)) {
                                Text(stringResource(R.string.dual_wifi_open_system_wifi))
                            }
                        }
                    }
                }
            }
        }

        // 错误提示卡片
        status.errorMessage?.let { errorMsg ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = errorMsg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { viewModel.clearErrorMessage() }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_close),
                                    contentDescription = stringResource(R.string.dual_wifi_dismiss_error),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { viewModel.setSupportDetailsExpanded(true) }) {
                                Text(
                                    text = stringResource(R.string.dual_wifi_switch_scheme),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            if (viewModel.hasSavedSecondaryWifi() && !status.isConnecting && !status.secondaryConnected) {
                                TextButton(onClick = { viewModel.retryLastSecondaryWifi() }) {
                                    Text(
                                        text = stringResource(R.string.dual_wifi_retry_connect),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

    }
    val scanContent: LazyListScope.() -> Unit = {
        // 3. 附近可用 Wi-Fi 列表标题与扫描按钮
        stickyHeader(key = "scan-header") {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.dual_wifi_scan_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    OutlinedButton(
                        onClick = { viewModel.scanNetworks() },
                        enabled = !status.isScanning,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        if (status.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.dual_wifi_scanning), fontSize = 13.sp)
                        } else {
                            Icon(painterResource(R.drawable.ic_symbol_wifi), contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.dual_wifi_scan_btn), fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // 4. Wi-Fi 扫描结果列表
        if (status.scanResults.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (status.isScanning) stringResource(R.string.dual_wifi_scanning)
                            else stringResource(R.string.dual_wifi_no_scan_results),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            val allowDual5gHbs = status.capability.dual5gHbsSupported != false
            items(status.scanResults, key = { "${it.ssid}_${it.bssid}_${it.frequencyMhz}" }) { item ->
                WifiScanRow(
                    item = item,
                    primaryFreq = status.primaryFreq,
                    allowDual5gHbs = allowDual5gHbs,
                    isSecondaryConnected = status.secondaryConnected,
                    isConnecting = status.isConnecting && (status.connectingBssid == item.bssid || (status.connectingBssid == null && status.connectingSsid == item.ssid)),
                    isHotspotEnabled = status.isHotspotEnabled,
                    hotspotFreq = status.hotspotFreq,
                    onCardClick = { selectedDetailItem = item },
                    onConnectClick = { viewModel.onSelectScanItem(item) }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    val content: @Composable (PaddingValues) -> Unit = { padding ->
        Box(modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(state = singleScroll, modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                managementContent()
                scanContent()
            }
        }
    }
    if (embedded) content(PaddingValues(0.dp))
    else Scaffold(modifier = modifier.fillMaxSize(), topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.dual_wifi_title), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = stringResource(R.string.dual_wifi_subtitle), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_arrow_back),
                            contentDescription = stringResource(R.string.ui_cancel)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            viewModel.checkCapability()
                        },
                        enabled = !status.isScanning
                    ) {
                        if (status.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_refresh),
                                contentDescription = stringResource(R.string.dual_wifi_recheck)
                            )
                        }
                    }
                }
            )
    }, content = content)

    // 密码输入对话框
    uiState.pendingPasswordItem?.let { item ->
        val sameBandWarning24 = stringResource(R.string.wifi_i18n_same_band_warning_24)
        val sameBandWarning5 = stringResource(R.string.wifi_i18n_same_band_warning_5)
        val dual5gUnsupportedWarning = stringResource(R.string.wifi_i18n_dual_5g_unsupported_warning)
        val allowDual5gHbs = status.capability.dual5gHbsSupported != false
        val conflictNotice = remember(item.frequencyMhz, status.primaryFreq, allowDual5gHbs) {
            when {
                status.primaryFreq <= 0 -> null
                com.multiroute.wifi.DualWifiBandHelper.isDual5gUnsupportedConflict(
                    item.frequencyMhz,
                    status.primaryFreq,
                    allowDual5gHbs
                ) -> dual5gUnsupportedWarning
                com.multiroute.wifi.DualWifiBandHelper.isBandConflicted(
                    item.frequencyMhz,
                    status.primaryFreq,
                    allowDual5gHbs
                ) -> if (status.primaryFreq in 2400..2500) sameBandWarning24 else sameBandWarning5
                else -> null
            }
        }

        AlertDialog(
            onDismissRequest = {
                passwordInput = ""
                viewModel.dismissPasswordDialog()
            },
            title = {
                Text(
                    text = "${stringResource(R.string.dual_wifi_dialog_title)}: ${item.ssid}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${scanBandLabel(item.frequencyMhz)} • RSSI: ${item.rssi} dBm",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (conflictNotice != null) {
                        Text(
                            text = conflictNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text(stringResource(R.string.dual_wifi_dialog_password_hint)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pass = passwordInput
                        passwordInput = ""
                        viewModel.confirmSecondaryPassword(item, pass)
                    },
                    enabled = passwordInput.isNotEmpty()
                ) {
                    Text(stringResource(R.string.dual_wifi_dialog_connect))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        passwordInput = ""
                        viewModel.dismissPasswordDialog()
                    }
                ) {
                    Text(stringResource(R.string.dual_wifi_dialog_cancel))
                }
            }
        )
    }

    // 详细信息查看 BottomSheet
    selectedDetailItem?.let { item ->
        WifiDetailBottomSheet(
            item = item,
            isSecondaryConnected = status.secondaryConnected,
            isConnecting = status.isConnecting && (status.connectingBssid == item.bssid || (status.connectingBssid == null && status.connectingSsid == item.ssid)),
            isHotspotEnabled = status.isHotspotEnabled,
            hotspotBand = status.hotspotBand,
            hotspotBandRes = status.hotspotBandRes,
            hotspotFreq = status.hotspotFreq,
            onDismiss = { selectedDetailItem = null },
            onConnectClick = { viewModel.onSelectScanItem(item) },
            onDisconnectClick = { viewModel.disconnectSecondary() },
            onOpenSystemWifi = { viewModel.openSystemWifiSettings() }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DualWifiSupportCard(
    status: DualWifiStatus,
    selectedScheme: com.multiroute.wifi.DualWifiScheme,
    onSelectScheme: (com.multiroute.wifi.DualWifiScheme) -> Unit,
    isActivating: Boolean,
    isDeactivating: Boolean,
    onActivateClick: () -> Unit,
    onDeactivateClick: () -> Unit,
    onClearBlocklist: () -> Unit,
    detailsExpanded: Boolean,
    onToggleDetails: () -> Unit
) {
    val capability = status.capability
    val dualWifiActive = status.isDualWifiActive
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Keep the default card compact: hardware support is the only diagnostic shown until expanded.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(
                        if (capability.hardwareSupported) R.drawable.ic_symbol_check_circle_filled
                        else R.drawable.ic_symbol_tune
                    ),
                    contentDescription = null,
                    tint = if (capability.hardwareSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = stringResource(R.string.wifi_i18n_support_details),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (capability.hardwareSupported)
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = stringResource(if (capability.hardwareSupported) R.string.wifi_i18n_hardware_supported else R.string.wifi_i18n_hardware_unsupported),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (capability.hardwareSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onToggleDetails) {
                    Text(stringResource(if (detailsExpanded) R.string.wifi_i18n_hide_details else R.string.wifi_i18n_show_details))
                }
                when {
                    isDeactivating -> OutlinedButton(onClick = {}, enabled = false) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.dual_wifi_feature_disabling))
                    }
                    isActivating -> Button(onClick = {}, enabled = false) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.dual_wifi_activating))
                    }
                    dualWifiActive -> OutlinedButton(onClick = onDeactivateClick) {
                        Text(stringResource(R.string.dual_wifi_feature_disable))
                    }
                    else -> Button(onClick = onActivateClick, enabled = capability.hardwareSupported) {
                        Text(stringResource(R.string.dual_wifi_feature_enable))
                    }
                }
            }

            AnimatedVisibility(visible = detailsExpanded, enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    // 1. 硬件并发能力 (STA + STA 并发)
                    DiagnosticItemRow(
                        icon = R.drawable.ic_symbol_memory,
                        title = stringResource(R.string.wifi_i18n_hardware_concurrency),
                        statusText = stringResource(if (capability.hardwareSupported) R.string.wifi_i18n_hardware_supported else R.string.wifi_i18n_hardware_unsupported),
                        isOk = capability.hardwareSupported,
                        details = buildList {
                            val chipsetLabel = if (capability.wifiChipsetRes != 0) stringResource(capability.wifiChipsetRes) else capability.wifiChipset
                            add(stringResource(R.string.wifi_i18n_chipset, chipsetLabel, if (capability.romInfo.socModel.isNotEmpty()) stringResource(R.string.wifi_i18n_soc_suffix, capability.romInfo.socModel) else ""))
                            add(stringResource(R.string.wifi_i18n_interfaces, capability.primaryIface ?: "wlan0", capability.secondaryIface ?: "wlan1"))
                            if (capability.dual5gHbsSupported != null) {
                                add(
                                    stringResource(
                                        if (capability.dual5gHbsSupported) R.string.wifi_i18n_dual_5g_hbs_supported
                                        else R.string.wifi_i18n_dual_5g_hbs_unsupported
                                    )
                                )
                            }
                            add(stringResource(if (capability.hardwareSupported) R.string.wifi_i18n_arch_supported else R.string.wifi_i18n_arch_unsupported))
                        }
                    )

                    // 2. 系统定制环境与方案
                    DiagnosticItemRow(
                        icon = R.drawable.ic_symbol_phone_android,
                        title = stringResource(R.string.wifi_i18n_system_scheme),
                        statusText = schemeBadge(capability.effectiveScheme),
                        isOk = true,
                        details = buildList {
                            val effectiveRomLabel = if (capability.romInfo.isCustomRomOnOemHardware) {
                                stringResource(R.string.wifi_i18n_rom_custom_oem, capability.romInfo.manufacturer)
                            } else {
                                romLabel(capability.romInfo.romType)
                            }
                            add(stringResource(R.string.wifi_i18n_system_environment, effectiveRomLabel, capability.romInfo.model, capability.romInfo.androidVersion))
                            add(when (capability.effectiveScheme) {
                                com.multiroute.wifi.DualWifiScheme.XIAOMI_SLAVE -> stringResource(R.string.wifi_i18n_mechanism_xiaomi)
                                com.multiroute.wifi.DualWifiScheme.AOSP_OVERLAY -> stringResource(R.string.wifi_i18n_mechanism_aosp)
                                com.multiroute.wifi.DualWifiScheme.ROOT_DIRECT -> stringResource(R.string.wifi_i18n_mechanism_root)
                                com.multiroute.wifi.DualWifiScheme.AUTO -> stringResource(R.string.wifi_i18n_mechanism_auto)
                            })
                            add(stringResource(
                                if (capability.romInfo.hasSlaveWifiService) R.string.wifi_i18n_slave_service_found
                                else R.string.wifi_i18n_slave_service_missing
                            ))
                            add(
                                capability.romInfo.wifiResourcesPackage?.let {
                                    stringResource(R.string.wifi_i18n_wifi_resources_pkg, it)
                                } ?: stringResource(R.string.wifi_i18n_wifi_resources_none)
                            )
                        },
                        content = {
                            SchemeSelectorContent(
                                selectedScheme = selectedScheme,
                                onSelectScheme = onSelectScheme
                            )
                        }
                    )

                    // 3. 系统多网络配置 Overlay
                    val isXiaomi = capability.effectiveScheme == com.multiroute.wifi.DualWifiScheme.XIAOMI_SLAVE
                    val isRootDirect = capability.effectiveScheme == com.multiroute.wifi.DualWifiScheme.ROOT_DIRECT
                    DiagnosticItemRow(
                        icon = R.drawable.ic_symbol_layers,
                        title = stringResource(R.string.wifi_i18n_overlay_title),
                        statusText = when {
                            isXiaomi -> stringResource(R.string.wifi_i18n_oem_builtin)
                            isRootDirect -> stringResource(R.string.wifi_i18n_no_overlay_root)
                            capability.configEnabled -> stringResource(R.string.wifi_i18n_enabled)
                            else -> stringResource(R.string.wifi_i18n_disabled)
                        },
                        isOk = isXiaomi || isRootDirect || capability.configEnabled,
                        details = buildList {
                            if (isRootDirect) {
                                add(stringResource(R.string.wifi_i18n_direct_channel))
                                add(stringResource(R.string.wifi_i18n_direct_ready))
                            } else {
                                add(stringResource(R.string.wifi_i18n_config_switch, capability.configEnabled))
                                add(stringResource(R.string.wifi_i18n_current_state, stringResource(if (capability.configEnabled) R.string.wifi_i18n_overlay_enabled_detail else R.string.wifi_i18n_disabled)))
                            }
                        }
                    )

                    // 4. 并发运行工作模式 (Multi-AP 并发)
                    DiagnosticItemRow(
                        icon = R.drawable.ic_symbol_hub,
                        title = stringResource(R.string.wifi_i18n_concurrency_mode),
                        statusText = stringResource(if (capability.modeActive) R.string.wifi_i18n_mode_active else R.string.wifi_i18n_inactive),
                        isOk = capability.modeActive,
                        details = buildList {
                            add(stringResource(R.string.wifi_i18n_running_mode))
                            add(stringResource(if (capability.modeActive) R.string.wifi_i18n_mode_2_status else R.string.wifi_i18n_single_internet_status))
                        }
                    )

                    // 5. 副 Wi-Fi 物理层链路
                    val secLinked = status.secondaryConnected
                    DiagnosticItemRow(
                        icon = R.drawable.ic_symbol_wifi_tethering,
                        title = stringResource(R.string.wifi_i18n_secondary_physical_link, status.secondaryIface ?: capability.secondaryIface ?: "wlan1"),
                        statusText = stringResource(if (secLinked) R.string.wifi_i18n_link_active else R.string.wifi_i18n_link_ready),
                        isOk = secLinked,
                        details = buildList {
                            if (secLinked) {
                                status.secondarySsid?.let { add(stringResource(R.string.wifi_i18n_network_label, it)) }
                                status.secondaryIp?.let { add("IP: $it") }
                                if (status.secondaryFreq > 0) add(stringResource(R.string.wifi_i18n_frequency_label, status.secondaryFreq))
                                if (status.secondaryRssi < 0) add(stringResource(R.string.wifi_i18n_signal_label, status.secondaryRssi))
                            } else {
                                add(stringResource(R.string.wifi_i18n_idle_interface))
                            }
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    // 清理网络临时限制按钮
                    OutlinedButton(
                        onClick = onClearBlocklist,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_cleaning_services),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(
                                text = stringResource(R.string.dual_wifi_clear_blocklist),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Text(
                                text = stringResource(R.string.dual_wifi_clear_blocklist_desc),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                }
            }
        }
    }
}

@Composable
private fun DiagnosticItemRow(
    @DrawableRes icon: Int,
    title: String,
    statusText: String,
    isOk: Boolean,
    details: List<String>,
    content: (@Composable () -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (isOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 26.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                details.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 26.dp),
                horizontalArrangement = Arrangement.Start
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 240.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = if (isOk)
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
                    else
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isOk) R.drawable.ic_symbol_check
                                else R.drawable.ic_symbol_close
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = if (isOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = if (isOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            content?.invoke()
        }
    }
}

@Composable
internal fun WifiSignalIcon(
    level: Int,
    modifier: Modifier = Modifier.size(24.dp),
    tint: Color = LocalContentColor.current,
    badgeText: String? = null
) {
    // Android 16 SettingsLib maps the five signal levels to 0, 1, 2, 2, and 3 lit segments.
    val icon = when {
        level <= 0 -> R.drawable.ic_wifi_strength_0
        level == 1 -> R.drawable.ic_wifi_strength_1
        level <= 3 -> R.drawable.ic_wifi_strength_2
        else -> R.drawable.ic_wifi_strength_3
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.fillMaxSize().padding(end = if (badgeText.isNullOrEmpty()) 0.dp else 2.dp)
        )
        if (!badgeText.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .size(11.dp)
                    .background(tint, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    color = MaterialTheme.colorScheme.surface,
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 8.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ActiveChannelsCard(
    status: com.multiroute.wifi.DualWifiStatus,
    isAutoReconnect: Boolean,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onOpenSystemWifi: () -> Unit,
    onDisconnectSecondary: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.dual_wifi_status_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )

            // 主 Wi-Fi
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        val primLevel = when {
                            status.primaryRssi >= -55 -> 4
                            status.primaryRssi >= -65 -> 3
                            status.primaryRssi >= -75 -> 2
                            status.primaryRssi >= -85 -> 1
                            status.primarySsid != null -> 3
                            else -> 0
                        }
                        WifiSignalIcon(
                            level = primLevel,
                            tint = MaterialTheme.colorScheme.primary,
                            badgeText = if (status.secondaryConnected) "1" else null,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.dual_wifi_primary_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = status.primarySsid ?: stringResource(R.string.dual_wifi_not_connected),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        if (status.primaryIp != null) {
                            Text(
                                text = "${status.primaryIface ?: "wlan0"} • ${status.primaryIp} • ${if (status.primaryFreq > 0) "${status.primaryFreq} MHz" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenSystemWifi,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.dual_wifi_open_system_wifi),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // 副 Wi-Fi
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (status.secondaryConnected)
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                else
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (status.secondaryConnected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (status.secondaryConnected) {
                            val secLevel = when {
                                status.secondaryRssi >= -55 -> 4
                                status.secondaryRssi >= -65 -> 3
                                status.secondaryRssi >= -75 -> 2
                                status.secondaryRssi >= -85 -> 1
                                else -> 3
                            }
                            WifiSignalIcon(
                                level = secLevel,
                                tint = MaterialTheme.colorScheme.secondary,
                                badgeText = "2",
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_wifi_off),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.dual_wifi_secondary_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (status.secondaryConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val secTitle = when {
                            status.secondaryConnected -> status.secondarySsid
                            status.isConnecting -> status.connectingSsid ?: status.secondaryObtainingIpSsid
                            status.secondaryObtainingIp -> status.secondaryObtainingIpSsid
                            else -> null
                        } ?: stringResource(R.string.dual_wifi_not_connected)
                        Text(
                            text = secTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        when {
                            status.secondaryConnected && status.secondaryIp != null -> {
                                Text(
                                    text = "${status.secondaryIface ?: "wlan1"} • ${status.secondaryIp} • ${if (status.secondaryFreq > 0) "${status.secondaryFreq} MHz" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            status.secondaryObtainingIp -> {
                                Text(
                                    text = stringResource(R.string.dual_wifi_obtaining_ip),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            status.isConnecting && !status.connectingSsid.isNullOrBlank() -> {
                                Text(
                                    text = stringResource(R.string.dual_wifi_connecting, status.connectingSsid),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }

                    if (status.secondaryConnected) {
                        OutlinedButton(
                            onClick = onDisconnectSecondary,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.dual_wifi_disconnect),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            // 自动重连开关
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.dual_wifi_auto_reconnect),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                    )
                    Text(
                        text = stringResource(R.string.dual_wifi_auto_reconnect_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isAutoReconnect,
                    onCheckedChange = onToggleAutoReconnect
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiScanRow(
    item: WifiScanItem,
    primaryFreq: Int = 0,
    allowDual5gHbs: Boolean = true,
    isSecondaryConnected: Boolean = false,
    isConnecting: Boolean,
    isHotspotEnabled: Boolean = false,
    hotspotFreq: Int = 0,
    onCardClick: () -> Unit,
    onConnectClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = when {
                item.isSecondary -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
                item.isPrimary -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
                else -> MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Xiaomi style Wi-Fi signal icon
            WifiSignalIcon(
                level = item.level,
                tint = when {
                    item.isSecondary -> MaterialTheme.colorScheme.secondary
                    item.isPrimary -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                badgeText = when {
                    item.isSecondary -> "2"
                    item.isPrimary && isSecondaryConnected -> "1"
                    else -> null
                },
                modifier = Modifier.size(22.dp)
            )

            // SSID and Meta
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.ssid,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.isSecure) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_lock),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    maxItemsInEachRow = 2
                ) {
                    // Band Tag
                    SuggestionChip(
                        onClick = onCardClick,
                        label = { Text(scanBandLabel(item.frequencyMhz), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.height(22.dp)
                    )

                    // Conflict & Recommendation tags
                    val isSameBandConflict = remember(item.frequencyMhz, primaryFreq, allowDual5gHbs) {
                        !item.isPrimary && com.multiroute.wifi.DualWifiBandHelper.isBandConflicted(
                            item.frequencyMhz,
                            primaryFreq,
                            allowDual5gHbs
                        )
                    }

                    if (isHotspotEnabled && !item.isPrimary && !item.isSecondary) {
                        SuggestionChip(
                            onClick = onCardClick,
                            label = {
                                Text(
                                    stringResource(R.string.dual_wifi_hotspot_conflict_badge),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.height(22.dp)
                        )
                    } else if (isSameBandConflict) {
                        SuggestionChip(
                            onClick = onCardClick,
                            label = { Text(stringResource(R.string.dual_wifi_band_conflict), fontSize = 10.sp, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.height(22.dp)
                        )
                    } else if (primaryFreq > 0 && !item.isPrimary && !item.isSecondary) {
                        SuggestionChip(
                            onClick = onCardClick,
                            label = { Text(stringResource(R.string.dual_wifi_band_recommended), fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier.height(22.dp)
                        )
                    }

                    // Saved Tag
                    if (item.isSaved) {
                        SuggestionChip(
                            onClick = onCardClick,
                            label = { Text(stringResource(R.string.dual_wifi_saved_badge), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.height(22.dp)
                        )
                    }
                }
            }

            // Action Button
            when {
                item.isPrimary -> {
                    Badge(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)) {
                        Text(
                            text = stringResource(R.string.wifi_i18n_primary_wifi_short),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                item.isSecondary -> {
                    Badge(containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)) {
                        Text(
                            text = stringResource(R.string.wifi_i18n_secondary_wifi_short),
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                isConnecting -> {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                else -> {
                    Button(
                        onClick = onConnectClick,
                        modifier = Modifier.widthIn(max = 132.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = if (isHotspotEnabled) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else ButtonDefaults.buttonColors()
                    ) {
                        Text(
                            text = if (isHotspotEnabled) stringResource(R.string.dual_wifi_hotspot_conflict_badge)
                            else if (item.isSaved) stringResource(R.string.dual_wifi_quick_connect)
                            else stringResource(R.string.dual_wifi_connect_btn),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun scanBandLabel(frequencyMhz: Int): String = if (frequencyMhz > 0) {
    val resId = com.multiroute.wifi.DualWifiBandHelper.bandLabelRes(frequencyMhz)
    if (resId == R.string.wifi_i18n_frequency_mhz) {
        stringResource(resId, frequencyMhz)
    } else {
        stringResource(resId)
    }
} else {
    "5 GHz"
}

@Composable
internal fun hotspotBandLabel(freq: Int, cachedBand: String?, @androidx.annotation.StringRes bandRes: Int? = null): String? {
    if (freq <= 0) return if (bandRes != null && bandRes != 0 && bandRes != R.string.wifi_i18n_frequency_mhz) stringResource(bandRes) else cachedBand
    val resId = com.multiroute.wifi.DualWifiBandHelper.bandLabelRes(freq)
    return if (resId == R.string.wifi_i18n_frequency_mhz) {
        stringResource(resId, freq)
    } else {
        stringResource(resId)
    }
}

@Composable
fun signalQualityLabel(level: Int): String = stringResource(when (level) {
    4 -> R.string.wifi_i18n_signal_excellent
    3 -> R.string.wifi_i18n_signal_good
    2 -> R.string.wifi_i18n_signal_fair
    1 -> R.string.wifi_i18n_signal_weak
    else -> R.string.wifi_i18n_signal_very_weak
})

@Composable
private fun schemeBadge(scheme: com.multiroute.wifi.DualWifiScheme): String = stringResource(when (scheme) {
    com.multiroute.wifi.DualWifiScheme.AUTO -> R.string.wifi_i18n_auto
    com.multiroute.wifi.DualWifiScheme.AOSP_OVERLAY -> R.string.wifi_i18n_matched_aosp
    com.multiroute.wifi.DualWifiScheme.XIAOMI_SLAVE -> R.string.wifi_i18n_matched_xiaomi
    com.multiroute.wifi.DualWifiScheme.ROOT_DIRECT -> R.string.wifi_i18n_matched_root
})

@Composable
private fun romLabel(type: com.multiroute.wifi.RomType): String = stringResource(type.labelRes)

@Composable
private fun SchemeSelectorContent(
    selectedScheme: com.multiroute.wifi.DualWifiScheme,
    onSelectScheme: (com.multiroute.wifi.DualWifiScheme) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 26.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.dual_wifi_scheme_title),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.dual_wifi_scheme_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

        val schemes = listOf(
            Triple(
                com.multiroute.wifi.DualWifiScheme.AUTO,
                stringResource(R.string.dual_wifi_scheme_auto_title),
                stringResource(R.string.dual_wifi_scheme_auto_desc)
            ),
            Triple(
                com.multiroute.wifi.DualWifiScheme.AOSP_OVERLAY,
                stringResource(R.string.dual_wifi_scheme_aosp_title),
                stringResource(R.string.dual_wifi_scheme_aosp_desc)
            ),
            Triple(
                com.multiroute.wifi.DualWifiScheme.XIAOMI_SLAVE,
                stringResource(R.string.dual_wifi_scheme_xiaomi_title),
                stringResource(R.string.dual_wifi_scheme_xiaomi_desc)
            ),
            Triple(
                com.multiroute.wifi.DualWifiScheme.ROOT_DIRECT,
                stringResource(R.string.dual_wifi_scheme_root_title),
                stringResource(R.string.dual_wifi_scheme_root_desc)
            )
        )

        schemes.forEach { (scheme, title, desc) ->
            val isSelected = selectedScheme == scheme
            Surface(
                onClick = { onSelectScheme(scheme) },
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected)
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                border = if (isSelected)
                    androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSelectScheme(scheme) }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
