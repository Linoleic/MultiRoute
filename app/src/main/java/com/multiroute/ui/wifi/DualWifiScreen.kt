package com.multiroute.ui.wifi

import com.multiroute.ui.common.AutoSizeDialogTitle

import androidx.annotation.DrawableRes
import com.multiroute.theme.AppMotion
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.multiroute.R
import com.multiroute.wifi.DualWifiBandHelper
import com.multiroute.wifi.DualWifiCapability
import com.multiroute.wifi.DualWifiStatus
import com.multiroute.wifi.WifiScanItem
import kotlinx.coroutines.launch

internal enum class DualWifiScanFilter {
    ALL,
    SAVED,
    NO_CONFLICT
}

internal fun filterWifiScanResults(
    items: List<WifiScanItem>,
    filter: DualWifiScanFilter,
    primaryFreq: Int,
    allowDual5gHbs: Boolean
): List<WifiScanItem> = when (filter) {
    DualWifiScanFilter.ALL -> items
    DualWifiScanFilter.SAVED -> items.filter { it.isSaved || it.isPrimary || it.isSecondary }
    DualWifiScanFilter.NO_CONFLICT -> items.filter {
        it.isPrimary || it.isSecondary || primaryFreq <= 0 ||
            !DualWifiBandHelper.isBandConflicted(it.frequencyMhz, primaryFreq, allowDual5gHbs)
    }
}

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
    var passwordVisible by remember(uiState.pendingPasswordItem) { mutableStateOf(false) }
    var selectedDetailItem by remember { mutableStateOf<WifiScanItem?>(null) }
    var scanFilter by remember { mutableStateOf(DualWifiScanFilter.ALL) }
    val coroutineScope = rememberCoroutineScope()

    val singleScroll = listState ?: rememberLazyListState()
    val managementContent: LazyListScope.() -> Unit = {
        item {
            Spacer(modifier = Modifier.height(4.dp))
        }

        // 1. 双通道总控与软硬件支持详情卡片
        item {
            DualWifiOverviewCard(
                status = status,
                selectedScheme = uiState.selectedScheme,
                onSelectScheme = { viewModel.onSelectScheme(it) },
                isActivating = uiState.isActivating,
                isDeactivating = uiState.isDeactivating,
                onActivateClick = { viewModel.activateDualWifi() },
                onDeactivateClick = { viewModel.deactivateDualWifi() },
                onClearBlocklist = { viewModel.clearBlocklist() },
                detailsExpanded = uiState.supportDetailsExpanded,
                onToggleDetails = { viewModel.setSupportDetailsExpanded(!uiState.supportDetailsExpanded) },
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
                            TextButton(
                                onClick = {
                                    viewModel.setSupportDetailsExpanded(true)
                                    coroutineScope.launch { singleScroll.animateScrollToItem(0) }
                                }
                            ) {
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
        val allowDual5gHbs = status.capability.dual5gHbsSupported != false
        val filteredResults = filterWifiScanResults(
            items = status.scanResults,
            filter = scanFilter,
            primaryFreq = status.primaryFreq,
            allowDual5gHbs = allowDual5gHbs
        )
        // 3. 附近可用 Wi-Fi 列表标题与扫描按钮
        stickyHeader(key = "scan-header") {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.dual_wifi_scan_title),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (status.scanResults.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                AnimatedContent(
                                    targetState = filteredResults.size,
                                    transitionSpec = { AppMotion.content() },
                                    label = "scan-count"
                                ) { count ->
                                    Text(
                                        text = "$count",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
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
                            Text(stringResource(R.string.dual_wifi_scan_btn), fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        if (status.scanResults.isNotEmpty()) {
            item(key = "scan-filters") {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val filters = listOf(
                        DualWifiScanFilter.ALL to stringResource(R.string.dual_wifi_filter_all),
                        DualWifiScanFilter.SAVED to stringResource(R.string.dual_wifi_filter_saved),
                        DualWifiScanFilter.NO_CONFLICT to stringResource(R.string.dual_wifi_filter_no_conflict)
                    )
                    filters.forEach { (filter, label) ->
                        FilterChip(
                            selected = scanFilter == filter,
                            onClick = { scanFilter = filter },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }
        }

        // 4. Wi-Fi 扫描结果列表
        if (filteredResults.isEmpty()) {
            item(key = "scan-empty") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = AppMotion.itemFade(),
                            fadeOutSpec = AppMotion.itemFade(),
                            placementSpec = AppMotion.itemPlacement()
                        ),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                status.isScanning -> stringResource(R.string.dual_wifi_scanning)
                                status.scanResults.isNotEmpty() -> stringResource(R.string.dual_wifi_filter_empty)
                                else -> stringResource(R.string.dual_wifi_no_scan_results)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredResults, key = { "${it.ssid}_${it.bssid}_${it.frequencyMhz}" }) { item ->
                WifiScanRow(
                    item = item,
                    primaryFreq = status.primaryFreq,
                    allowDual5gHbs = allowDual5gHbs,
                    isSecondaryConnected = status.secondaryConnected,
                    isConnecting = status.isConnecting && (status.connectingBssid == item.bssid || (status.connectingBssid == null && status.connectingSsid == item.ssid)),
                    isHotspotEnabled = status.isHotspotEnabled,
                    hotspotFreq = status.hotspotFreq,
                    modifier = Modifier.animateItem(
                        fadeInSpec = AppMotion.itemFade(),
                        fadeOutSpec = AppMotion.itemFade(),
                        placementSpec = AppMotion.itemPlacement()
                    ),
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
                AutoSizeDialogTitle(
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
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    painter = painterResource(
                                        if (passwordVisible) R.drawable.ic_symbol_visibility_off
                                        else R.drawable.ic_symbol_visibility
                                    ),
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.dual_wifi_password_hide
                                        else R.string.dual_wifi_password_show
                                    )
                                )
                            }
                        },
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
private fun DualWifiOverviewCard(
    status: DualWifiStatus,
    selectedScheme: com.multiroute.wifi.DualWifiScheme,
    onSelectScheme: (com.multiroute.wifi.DualWifiScheme) -> Unit,
    isActivating: Boolean,
    isDeactivating: Boolean,
    onActivateClick: () -> Unit,
    onDeactivateClick: () -> Unit,
    onClearBlocklist: () -> Unit,
    detailsExpanded: Boolean,
    onToggleDetails: () -> Unit,
    isAutoReconnect: Boolean,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onOpenSystemWifi: () -> Unit,
    onDisconnectSecondary: () -> Unit
) {
    val capability = status.capability
    val dualWifiActive = status.isDualWifiActive
    val schemeLabel = schemeBadge(capability.effectiveScheme)
    val hwLabel = stringResource(
        if (capability.hardwareSupported) R.string.wifi_i18n_hardware_supported
        else R.string.wifi_i18n_hardware_unsupported
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Header Row: Status + Primary Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    painter = painterResource(
                        if (dualWifiActive) R.drawable.ic_symbol_check_circle_filled
                        else if (capability.hardwareSupported) R.drawable.ic_symbol_wifi
                        else R.drawable.ic_symbol_tune
                    ),
                    contentDescription = null,
                    tint = if (dualWifiActive || capability.hardwareSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dual_wifi_status_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.dual_wifi_support_summary, schemeLabel, hwLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (capability.hardwareSupported) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                when {
                    isDeactivating -> OutlinedButton(
                        onClick = {},
                        enabled = false,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.dual_wifi_feature_disabling), fontSize = 12.sp)
                    }
                    isActivating -> Button(
                        onClick = {},
                        enabled = false,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.dual_wifi_activating), fontSize = 12.sp)
                    }
                    dualWifiActive -> OutlinedButton(
                        onClick = onDeactivateClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.dual_wifi_feature_disable), fontSize = 12.sp)
                    }
                    else -> Button(
                        onClick = onActivateClick,
                        enabled = capability.hardwareSupported,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(stringResource(R.string.dual_wifi_feature_enable), fontSize = 12.sp)
                    }
                }
            }

            // 2. Primary & Secondary Wi-Fi Channel Tiles
            val primMeta = listOfNotNull(
                status.primaryIface ?: if (status.primaryIp != null) "wlan0" else null,
                if (status.primaryFreq > 0) "${status.primaryFreq} MHz" else null,
                status.primaryIp
            ).joinToString(" · ").ifEmpty { null }

            val primLevel = when {
                status.primaryRssi >= -55 -> 4
                status.primaryRssi >= -65 -> 3
                status.primaryRssi >= -75 -> 2
                status.primaryRssi >= -85 -> 1
                status.primarySsid != null -> 3
                else -> 0
            }

            ChannelTile(
                label = stringResource(R.string.dual_wifi_primary_label),
                title = status.primarySsid ?: stringResource(R.string.dual_wifi_not_connected),
                subtitle = primMeta,
                accentColor = MaterialTheme.colorScheme.primary,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                iconContent = {
                    WifiSignalIcon(
                        level = primLevel,
                        tint = MaterialTheme.colorScheme.primary,
                        badgeText = if (status.secondaryConnected) "1" else null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingAction = {
                    TextButton(
                        onClick = onOpenSystemWifi,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(stringResource(R.string.dual_wifi_open_system_wifi), fontSize = 12.sp)
                    }
                }
            )

            val secTitle = when {
                status.secondaryConnected -> status.secondarySsid
                status.isConnecting -> status.connectingSsid ?: status.secondaryObtainingIpSsid
                status.secondaryObtainingIp -> status.secondaryObtainingIpSsid
                else -> null
            } ?: stringResource(R.string.dual_wifi_not_connected)

            val secMeta = when {
                status.secondaryConnected -> listOfNotNull(
                    status.secondaryIface ?: if (status.secondaryIp != null) "wlan1" else null,
                    if (status.secondaryFreq > 0) "${status.secondaryFreq} MHz" else null,
                    status.secondaryIp
                ).joinToString(" · ").ifEmpty { null }
                status.secondaryObtainingIp -> stringResource(R.string.dual_wifi_obtaining_ip)
                status.isConnecting && !status.connectingSsid.isNullOrBlank() ->
                    stringResource(R.string.dual_wifi_connecting, status.connectingSsid)
                else -> null
            }

            val secLevel = when {
                status.secondaryRssi >= -55 -> 4
                status.secondaryRssi >= -65 -> 3
                status.secondaryRssi >= -75 -> 2
                status.secondaryRssi >= -85 -> 1
                else -> 3
            }

            ChannelTile(
                label = stringResource(R.string.dual_wifi_secondary_label),
                title = secTitle,
                subtitle = secMeta,
                subtitleColor = if (status.secondaryObtainingIp || status.isConnecting) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                accentColor = if (status.secondaryConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                containerColor = if (status.secondaryConnected) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                iconContent = {
                    if (status.secondaryConnected) {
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
                },
                trailingAction = if (status.secondaryConnected) {
                    {
                        TextButton(
                            onClick = onDisconnectSecondary,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.dual_wifi_disconnect),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                } else null
            )

            // 3. Auto-Reconnect Switch Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // 4. Collapsible Support Details & Scheme Footer
            Surface(
                onClick = onToggleDetails,
                shape = RoundedCornerShape(10.dp),
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_tune),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.wifi_i18n_support_details),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(if (detailsExpanded) R.string.wifi_i18n_hide_details else R.string.wifi_i18n_show_details),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        painter = painterResource(
                            if (detailsExpanded) R.drawable.ic_symbol_expand_less
                            else R.drawable.ic_symbol_expand_more
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            AnimatedVisibility(visible = detailsExpanded, enter = AppMotion.expand(), exit = AppMotion.collapse()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Connection Scheme Selector
                    SchemeSelectorContent(
                        selectedScheme = selectedScheme,
                        onSelectScheme = onSelectScheme
                    )

                    // Compact Hardware & Runtime Diagnostics
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.dual_wifi_diag_section),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                            val chipsetLabel = if (capability.wifiChipsetRes != 0) stringResource(capability.wifiChipsetRes) else capability.wifiChipset
                            val socSuffix = if (capability.romInfo.socModel.isNotEmpty()) stringResource(R.string.wifi_i18n_soc_suffix, capability.romInfo.socModel) else ""
                            val hbsText = capability.dual5gHbsSupported?.let { supported ->
                                stringResource(if (supported) R.string.wifi_i18n_dual_5g_hbs_supported else R.string.wifi_i18n_dual_5g_hbs_unsupported)
                            }
                            CompactDiagRow(
                                label = stringResource(R.string.dual_wifi_diag_hardware),
                                value = listOfNotNull(
                                    "$chipsetLabel$socSuffix",
                                    "${capability.primaryIface ?: "wlan0"} + ${capability.secondaryIface ?: "wlan1"}",
                                    hbsText
                                ).joinToString("\n")
                            )

                            val effectiveRomLabel = if (capability.romInfo.isCustomRomOnOemHardware) {
                                stringResource(R.string.wifi_i18n_rom_custom_oem, capability.romInfo.manufacturer)
                            } else {
                                romLabel(capability.romInfo.romType)
                            }
                            val slaveText = stringResource(
                                if (capability.romInfo.hasSlaveWifiService) R.string.wifi_i18n_slave_service_found
                                else R.string.wifi_i18n_slave_service_missing
                            )
                            val resText = capability.romInfo.wifiResourcesPackage?.let {
                                stringResource(R.string.wifi_i18n_wifi_resources_pkg, it)
                            } ?: stringResource(R.string.wifi_i18n_wifi_resources_none)
                            CompactDiagRow(
                                label = stringResource(R.string.dual_wifi_diag_rom),
                                value = listOf(
                                    stringResource(R.string.wifi_i18n_system_environment, effectiveRomLabel, capability.romInfo.model, capability.romInfo.androidVersion),
                                    slaveText,
                                    resText
                                ).joinToString("\n")
                            )

                            val isXiaomi = capability.effectiveScheme == com.multiroute.wifi.DualWifiScheme.XIAOMI_SLAVE
                            val isRootDirect = capability.effectiveScheme == com.multiroute.wifi.DualWifiScheme.ROOT_DIRECT
                            val overlayStatus = when {
                                isXiaomi -> stringResource(R.string.wifi_i18n_oem_builtin)
                                isRootDirect -> stringResource(R.string.wifi_i18n_no_overlay_root)
                                capability.configEnabled -> stringResource(R.string.wifi_i18n_enabled)
                                else -> stringResource(R.string.wifi_i18n_disabled)
                            }
                            val modeStatus = stringResource(
                                if (capability.modeActive) R.string.wifi_i18n_mode_2_status
                                else R.string.wifi_i18n_single_internet_status
                            )
                            CompactDiagRow(
                                label = stringResource(R.string.dual_wifi_diag_overlay_mode),
                                value = "$overlayStatus\n$modeStatus"
                            )

                            val secLinkText = if (status.secondaryConnected) {
                                listOfNotNull(
                                    status.secondarySsid,
                                    status.secondaryIp,
                                    if (status.secondaryFreq > 0) "${status.secondaryFreq} MHz" else null,
                                    if (status.secondaryRssi < 0) "${status.secondaryRssi} dBm" else null
                                ).joinToString(" · ")
                            } else {
                                stringResource(R.string.wifi_i18n_idle_interface)
                            }
                            CompactDiagRow(
                                label = stringResource(R.string.dual_wifi_diag_secondary_link),
                                value = "${status.secondaryIface ?: capability.secondaryIface ?: "wlan1"}: $secLinkText"
                            )
                        }
                    }

                    // Maintenance Action
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = onClearBlocklist,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_cleaning_services),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.dual_wifi_clear_blocklist),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Text(
                            text = stringResource(R.string.dual_wifi_clear_blocklist_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelTile(
    label: String,
    title: String,
    subtitle: String?,
    accentColor: Color,
    containerColor: Color,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    iconContent: @Composable () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                iconContent()
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            trailingAction?.invoke()
        }
    }
}

@Composable
private fun CompactDiagRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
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
    modifier: Modifier = Modifier,
    onCardClick: () -> Unit,
    onConnectClick: () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = when {
                item.isSecondary -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                item.isPrimary -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                else -> MaterialTheme.colorScheme.surfaceContainerLow
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.ssid,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.isSecure) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_lock),
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ScanMetaPill(
                        text = scanBandLabel(item.frequencyMhz),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val isSameBandConflict = remember(item.frequencyMhz, primaryFreq, allowDual5gHbs) {
                        !item.isPrimary && com.multiroute.wifi.DualWifiBandHelper.isBandConflicted(
                            item.frequencyMhz,
                            primaryFreq,
                            allowDual5gHbs
                        )
                    }

                    if (isHotspotEnabled && !item.isPrimary && !item.isSecondary) {
                        ScanMetaPill(
                            text = stringResource(R.string.dual_wifi_hotspot_conflict_badge),
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    } else if (isSameBandConflict) {
                        ScanMetaPill(
                            text = stringResource(R.string.dual_wifi_band_conflict),
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    } else if (primaryFreq > 0 && !item.isPrimary && !item.isSecondary) {
                        ScanMetaPill(
                            text = stringResource(R.string.dual_wifi_band_recommended),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }

                    if (item.isSaved) {
                        ScanMetaPill(
                            text = stringResource(R.string.dual_wifi_saved_badge),
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            when {
                item.isPrimary -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = stringResource(R.string.wifi_i18n_primary_wifi_short),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                item.isSecondary -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = stringResource(R.string.wifi_i18n_secondary_wifi_short),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                isConnecting -> {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                else -> {
                    FilledTonalButton(
                        onClick = onConnectClick,
                        modifier = Modifier.widthIn(max = 132.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = if (isHotspotEnabled) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else ButtonDefaults.filledTonalButtonColors()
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
private fun ScanMetaPill(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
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
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.dual_wifi_scheme_title),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.dual_wifi_scheme_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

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
                    MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (isSelected)
                    androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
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
