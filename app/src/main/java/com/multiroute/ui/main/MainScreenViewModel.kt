package com.multiroute.ui.main

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multiroute.data.ConfigTransfer
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.RuleTarget
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.data.TrafficAppDescriptor
import com.multiroute.data.TrafficCsvExporter
import com.multiroute.data.TrafficDashboardSnapshot
import com.multiroute.data.TrafficFusionEngine
import com.multiroute.data.TrafficFusionRepository
import com.multiroute.data.TrafficHistoryStore
import com.multiroute.data.TrafficHistorySummary
import com.multiroute.data.TrafficSnapshotCollector
import com.multiroute.data.CustomDateRange
import com.multiroute.data.TrafficTimeRange
import com.multiroute.data.AppTrafficMeta
import com.multiroute.service.TrafficSnapshotScheduler
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioTrigger
import com.multiroute.model.ScenarioVpnCondition
import com.multiroute.tile.TileRefreshHelper
import com.multiroute.util.AppTrafficSnapshot
import com.multiroute.util.ChannelDnsDiagnosticResult
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.LiveBidirectionalSnapshot
import com.multiroute.util.LiveBidirectionalTrafficTracker
import com.multiroute.util.LiveProcessSnapshot
import com.multiroute.util.LiveProcessTrafficMonitor
import com.multiroute.util.LiveProcessTrafficTracker
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.SystemUidCatalog
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Presentation ViewModel serving as a thin Facade for the MainScreen tabs and overlays.
 * Business domains are delegated to cohesive controllers:
 * - [AppRoutingDelegate]: App scanning, searching, selection, and rule binding
 * - [ScenarioDelegate]: Profile management, condition evaluation, and overrides
 * - [ConfigTransferDelegate]: Backup JSON export, validation, and transactional import
 * - [EnvironmentAndChannelDelegate]: Network status monitoring, diagnostics, egress tests, and cellular SIM control
 */
class MainScreenViewModel(application: Application) : AndroidViewModel(application) {

    private val supportsCellular =
        application.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
            (Build.VERSION.SDK_INT >= 33 && application.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_DATA))

    private val _uiState = MutableStateFlow(
        MainUiState(env = SystemEnvUiState(supportsCellularData = supportsCellular))
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _cellularControlState = MutableStateFlow(
        CellularControlUiState(
            preferredMode = RouteConfigProvider.getSecondaryCellularPreferredMode(application),
            autoStartOnBoot = RouteConfigProvider.isSecondaryCellularAutoStartEnabled(application)
        )
    )
    val cellularControlState: StateFlow<CellularControlUiState> = _cellularControlState.asStateFlow()

    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    private val _channelTraffic = MutableStateFlow<Map<String, ChannelTrafficStats>>(emptyMap())
    val channelTraffic: StateFlow<Map<String, ChannelTrafficStats>> = _channelTraffic.asStateFlow()

    private val _channelHealth = MutableStateFlow<Map<String, ChannelHealthStatus>>(emptyMap())
    val channelHealth: StateFlow<Map<String, ChannelHealthStatus>> = _channelHealth.asStateFlow()

    private val _channelDnsDiagnostics = MutableStateFlow<Map<String, ChannelDnsDiagnosticResult>>(emptyMap())
    val channelDnsDiagnostics: StateFlow<Map<String, ChannelDnsDiagnosticResult>> = _channelDnsDiagnostics.asStateFlow()

    private val _appTrafficStats = MutableStateFlow<Map<Int, AppTrafficSnapshot>>(emptyMap())
    val appTrafficStats: StateFlow<Map<Int, AppTrafficSnapshot>> = _appTrafficStats.asStateFlow()

    private val _trafficTimeRange = MutableStateFlow(TrafficTimeRange.TODAY)
    val trafficTimeRange: StateFlow<TrafficTimeRange> = _trafficTimeRange.asStateFlow()

    private val _customTrafficDateRange = MutableStateFlow<CustomDateRange?>(null)
    val customTrafficDateRange: StateFlow<CustomDateRange?> = _customTrafficDateRange.asStateFlow()

    private var lastPresetTrafficRange: TrafficTimeRange = TrafficTimeRange.TODAY

    private val _trafficHistorySummary = MutableStateFlow(TrafficHistorySummary())
    val trafficHistorySummary: StateFlow<TrafficHistorySummary> = _trafficHistorySummary.asStateFlow()

    private val _isRefreshingTrafficHistory = MutableStateFlow(false)
    val isRefreshingTrafficHistory: StateFlow<Boolean> = _isRefreshingTrafficHistory.asStateFlow()

    private val _trafficDashboard = MutableStateFlow(TrafficDashboardSnapshot())
    val trafficDashboard: StateFlow<TrafficDashboardSnapshot> = _trafficDashboard.asStateFlow()

    private val _simTrafficQuotas = MutableStateFlow(RouteConfigProvider.getSimTrafficQuotas(application))
    val simTrafficQuotas: StateFlow<Map<String, SimTrafficQuota>> = _simTrafficQuotas.asStateFlow()

    private val liveProcessTracker = LiveProcessTrafficTracker()
    private val _liveProcessSnapshot = MutableStateFlow(LiveProcessSnapshot())
    val liveProcessSnapshot: StateFlow<LiveProcessSnapshot> = _liveProcessSnapshot.asStateFlow()

    private val liveBidirectionalTracker = LiveBidirectionalTrafficTracker()
    private val _liveBidirectionalSnapshot = MutableStateFlow(LiveBidirectionalSnapshot())
    val liveBidirectionalSnapshot: StateFlow<LiveBidirectionalSnapshot> = _liveBidirectionalSnapshot.asStateFlow()

    internal val proxyUpstream = ProxyUpstreamController(application, viewModelScope, { _uiState.value.channels }) {
        refreshTransparentProxyDiagnostics(force = true)
    }

    internal val hotspotController = com.multiroute.hotspot.HotspotController(
        application = application,
        scope = viewModelScope,
        channelsProvider = { _uiState.value.channels },
        onEnvironmentChanged = { envDelegate.refreshEnvironment() }
    )

    private val envDelegate: EnvironmentAndChannelDelegate by lazy {
        EnvironmentAndChannelDelegate(
            application = getApplication(),
            scope = viewModelScope,
            uiStateFlow = _uiState,
            cellularControlStateFlow = _cellularControlState,
            channelTrafficFlow = _channelTraffic,
            channelHealthFlow = _channelHealth,
            channelDnsFlow = _channelDnsDiagnostics,
            onRefreshScenario = { scenarioDelegate.refreshScenarioState() },
            onRulesMigrated = {
                appRoutingDelegate.reloadStoredTargets()
                hotspotController.refresh(includeConfig = true)
            }
        )
    }

    private val appRoutingDelegate: AppRoutingDelegate by lazy {
        AppRoutingDelegate(
            application = getApplication(),
            scope = viewModelScope,
            uiStateFlow = _uiState,
            onRefreshEnvironment = { envDelegate.refreshEnvironment() }
        )
    }

    private val scenarioDelegate: ScenarioDelegate by lazy {
        ScenarioDelegate(
            application = getApplication(),
            scope = viewModelScope,
            uiStateFlow = _uiState
        )
    }

    private val configDelegate: ConfigTransferDelegate by lazy {
        ConfigTransferDelegate(
            application = getApplication(),
            scope = viewModelScope,
            uiStateFlow = _uiState,
            onReloadAfterImport = {
                appRoutingDelegate.loadInstalledApps()
                scenarioDelegate.refreshScenarioState()
                envDelegate.loadTestServerConfig()
                envDelegate.reloadCellularPreferences()
                viewModelScope.launch {
                    com.multiroute.cellular.DualSimController.syncBootAutoStartScript(getApplication())
                }
                envDelegate.refreshEnvironment()
                hotspotController.refresh(includeConfig = false)
                val app = getApplication<Application>()
                _simTrafficQuotas.value = RouteConfigProvider.getSimTrafficQuotas(app)
                val bgSnapshotEnabled = RouteConfigProvider.isTrafficBackgroundSnapshotEnabled(app)
                _uiState.update { it.copy(env = it.env.copy(isTrafficBackgroundSnapshotEnabled = bgSnapshotEnabled)) }
                TrafficSnapshotScheduler.syncSchedule(app)
            }
        )
    }

    init {
        viewModelScope.launch {
            proxyUpstream.state.map { it.gatewayAppTargets.keys }.distinctUntilChanged()
                .collect(appRoutingDelegate::setProxyGatewayRuleKeys)
        }
        viewModelScope.launch {
            uiState.map { if (it.routing.filterByEffectiveChannel) it.channels to it.scenario else null }
                .distinctUntilChanged().collect { if (it != null) appRoutingDelegate.filterApps() }
        }
        viewModelScope.launch {
            TileRefreshHelper.routingStateVersion.drop(1).collect {
                scenarioDelegate.refreshScenarioState()
            }
        }
        viewModelScope.launch {
            com.multiroute.automation.AutomationEvents.mutations.collect {
                scenarioDelegate.refreshScenarioState()
                appRoutingDelegate.reloadStoredTargets()
                envDelegate.refreshEnvironment()
                hotspotController.refresh(includeConfig = false)
            }
        }
        viewModelScope.launch {
            SuHelper.activeFailoverMap.collect { failovers ->
                _uiState.update { state ->
                    state.copy(channelProbe = state.channelProbe.copy(activeFailovers = failovers))
                }
            }
        }
        envDelegate.loadTestServerConfig()
        envDelegate.refreshEnvironment()
        envDelegate.registerNetworkCallbacks()
        val bgSnapshotEnabled = RouteConfigProvider.isTrafficBackgroundSnapshotEnabled(application)
        _uiState.update { it.copy(env = it.env.copy(isTrafficBackgroundSnapshotEnabled = bgSnapshotEnabled)) }
        TrafficSnapshotScheduler.syncSchedule(application)
        if (RouteConfigProvider.isSecondaryCellularAutoStartEnabled(application)) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.multiroute.cellular.DualSimController.syncBootAutoStartScript(application)
            }
        }
    }

    fun refreshInstalledApps() = appRoutingDelegate.loadInstalledApps()

    fun pullRefreshInstalledApps() = appRoutingDelegate.loadInstalledApps(userInitiated = true)

    fun clearSearchAndChannelFilter() = appRoutingDelegate.clearSearchAndChannelFilter()

    fun isVpnSelfLoop(channel: NetworkChannel, app: AppItem) = appRoutingDelegate.isVpnSelfLoop(channel, app)

    fun blockedBatchVpnCounts(channels: List<NetworkChannel>, selectedRuleKeys: Set<String>) =
        appRoutingDelegate.blockedBatchVpnCounts(channels, selectedRuleKeys)

    internal fun batchInternetBlockState(selectedRuleKeys: Set<String>) =
        appRoutingDelegate.batchInternetBlockState(selectedRuleKeys)

    override fun onCleared() {
        super.onCleared()
        envDelegate.unregisterNetworkCallbacks()
    }

    // ------------------------------------------------------------------ Cellular Control
    suspend fun observeChannelTraffic() = envDelegate.observeChannelTraffic()

    suspend fun observeLiveProcessTraffic() {
        liveProcessTracker.reset()
        liveBidirectionalTracker.reset()
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val state = _uiState.value
            val expectedMap = resolveExpectedInterfaceMap()
            val procSnapshot = LiveProcessTrafficMonitor.sampleLiveProcesses(liveProcessTracker)
            _liveProcessSnapshot.value = procSnapshot
            val kernelStats = if (state.isRootGranted && expectedMap.isNotEmpty()) {
                SuHelper.readAppTrafficStats(expectedMap).also { _appTrafficStats.value = it }
            } else {
                emptyMap<Int, AppTrafficSnapshot>().also { _appTrafficStats.value = it }
            }
            val appLabels = buildAppMetaMap().mapValues { it.value.label }
            _liveBidirectionalSnapshot.value = liveBidirectionalTracker.update(
                processSnapshot = procSnapshot,
                kernelSnapshots = kernelStats,
                channels = state.channels,
                expectedInterfacesByUid = expectedMap,
                appLabelByUid = appLabels,
                nowMs = procSnapshot.sampledAtMs.takeIf { it > 0L } ?: android.os.SystemClock.elapsedRealtime()
            )
            val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
            val waitMs = (2_000L - elapsed).coerceAtLeast(300L)
            kotlinx.coroutines.delay(waitMs)
        }
    }
    suspend fun observeChannelHealth() = envDelegate.observeChannelHealth()

    private fun resolveExpectedInterfaceMap(): Map<Int, String> {
        val state = _uiState.value
        if (state.scenario.routingPaused) return emptyMap()
        val effective = resolveEffectiveAppTargets(state.routing.baseApps, state.channels, state.scenario).targetsByRuleKey
        return com.multiroute.util.resolveExpectedInterfacesForStats(
            apps = state.routing.baseApps,
            channels = state.channels,
            effectiveTargetsByRuleKey = effective,
            activeFailovers = state.activeFailovers,
            defaultChannelId = CHANNEL_DEFAULT
        )
    }

    fun refreshAppTrafficStats() {
        viewModelScope.launch {
            val state = _uiState.value
            val expectedMap = resolveExpectedInterfaceMap()
            if (!state.isRootGranted || expectedMap.isEmpty()) {
                _appTrafficStats.value = emptyMap()
                return@launch
            }
            _appTrafficStats.value = SuHelper.readAppTrafficStats(expectedMap)
        }
    }

    suspend fun observeAppTrafficStats() {
        while (currentCoroutineContext().isActive) {
            val state = _uiState.value
            val expectedMap = resolveExpectedInterfaceMap()
            if (!state.isRootGranted || expectedMap.isEmpty()) {
                _appTrafficStats.value = emptyMap()
                return
            }
            _appTrafficStats.value = SuHelper.readAppTrafficStats(expectedMap)
            delay(2000L)
        }
    }

    fun resetAppTrafficStats() {
        viewModelScope.launch {
            SuHelper.resetAppTrafficStats()
            liveBidirectionalTracker.reset()
            val state = _uiState.value
            val expectedMap = resolveExpectedInterfaceMap()
            val kernelStats = if (state.isRootGranted && expectedMap.isNotEmpty()) {
                SuHelper.readAppTrafficStats(expectedMap)
            } else {
                emptyMap()
            }
            _appTrafficStats.value = kernelStats
            val procSnapshot = _liveProcessSnapshot.value
            val appLabels = buildAppMetaMap().mapValues { it.value.label }
            _liveBidirectionalSnapshot.value = liveBidirectionalTracker.update(
                processSnapshot = procSnapshot,
                kernelSnapshots = kernelStats,
                channels = state.channels,
                expectedInterfacesByUid = expectedMap,
                appLabelByUid = appLabels,
                nowMs = android.os.SystemClock.elapsedRealtime()
            )
            _uiState.update {
                it.copy(snackBarMessage = getApplication<Application>().getString(com.multiroute.R.string.app_traffic_reset_done))
            }
        }
    }

    private fun buildAppMetaMap(): Map<Int, AppTrafficMeta> {
        val map = LinkedHashMap<Int, AppTrafficMeta>()
        for ((uid, items) in _uiState.value.routing.baseApps.filter { RouteRuleBuilder.isValidUid(it.uid) }.groupBy { it.uid }) {
            if (items.size == 1 && SystemUidCatalog.find(uid) == null) {
                val app = items.first()
                map[uid] = AppTrafficMeta(key = app.ruleKey, uid = uid, label = app.appName)
            }
        }
        return map
    }

    private fun buildAppDescriptorsMap(): Map<Int, TrafficAppDescriptor> {
        val descriptors = _uiState.value.routing.baseApps
            .filter { RouteRuleBuilder.isValidUid(it.uid) }
            .map { TrafficAppDescriptor(appKey = it.ruleKey, uid = it.uid, label = it.appName) }
        return TrafficFusionEngine.filterUniqueSingleOwnerDescriptors(descriptors)
    }

    private suspend fun loadTrafficDashboardLocked(range: TrafficTimeRange): TrafficDashboardSnapshot {
        val app = getApplication<Application>()
        val state = _uiState.value
        val clients = hotspotController.state.value.clientTraffic.values.toList()
        val quotas = _simTrafficQuotas.value
        val billingStartDay = SimTrafficQuotaPolicy.effectiveBillingStartDay(quotas)
        return TrafficFusionRepository.loadDashboard(
            context = app,
            range = range,
            liveChannels = state.channels,
            appDescriptorsByUid = buildAppDescriptorsMap(),
            liveAppStats = _appTrafficStats.value,
            hotspotClients = clients,
            billingCycleStartDay = billingStartDay,
            simQuotas = quotas,
            customRange = if (range == TrafficTimeRange.CUSTOM) _customTrafficDateRange.value else null
        )
    }

    fun saveSimTrafficQuota(key: String, quota: SimTrafficQuota) {
        val app = getApplication<Application>()
        val updated = LinkedHashMap(_simTrafficQuotas.value).apply {
            put(key, SimTrafficQuotaPolicy.sanitizeQuota(quota))
        }
        RouteConfigProvider.setSimTrafficQuotas(app, updated)
        _simTrafficQuotas.value = updated
        viewModelScope.launch {
            _trafficDashboard.value = loadTrafficDashboardLocked(_trafficTimeRange.value)
            _uiState.update {
                it.copy(snackBarMessage = app.getString(com.multiroute.R.string.traffic_quota_saved))
            }
        }
    }

    fun clearSimTrafficQuota(key: String) {
        val app = getApplication<Application>()
        val updated = LinkedHashMap(_simTrafficQuotas.value).apply { remove(key) }
        RouteConfigProvider.setSimTrafficQuotas(app, updated)
        _simTrafficQuotas.value = updated
        viewModelScope.launch {
            _trafficDashboard.value = loadTrafficDashboardLocked(_trafficTimeRange.value)
            _uiState.update {
                it.copy(snackBarMessage = app.getString(com.multiroute.R.string.traffic_quota_saved))
            }
        }
    }

    fun exportTrafficCsvToUri(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val csv = TrafficCsvExporter.export(_trafficDashboard.value)
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error("openOutputStream returned null")
                }.isSuccess
            }
            _uiState.update {
                it.copy(
                    snackBarMessage = app.getString(
                        if (ok) com.multiroute.R.string.traffic_csv_exported
                        else com.multiroute.R.string.traffic_csv_export_failed
                    )
                )
            }
        }
    }

    fun setTrafficTimeRange(range: TrafficTimeRange) {
        if (range != TrafficTimeRange.CUSTOM) {
            lastPresetTrafficRange = range
        }
        _trafficTimeRange.value = range
        viewModelScope.launch {
            val custom = if (range == TrafficTimeRange.CUSTOM) _customTrafficDateRange.value else null
            val summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                TrafficHistoryStore.querySummary(getApplication(), range, customRange = custom)
            }
            _trafficHistorySummary.value = summary
            _trafficDashboard.value = loadTrafficDashboardLocked(range)
        }
    }

    fun setCustomTrafficDateRange(customRange: CustomDateRange) {
        val normalized = CustomDateRange.normalized(customRange.startDate, customRange.endDate)
        _customTrafficDateRange.value = normalized
        _trafficTimeRange.value = TrafficTimeRange.CUSTOM
        viewModelScope.launch {
            val summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                TrafficHistoryStore.querySummary(
                    getApplication(),
                    TrafficTimeRange.CUSTOM,
                    customRange = normalized
                )
            }
            _trafficHistorySummary.value = summary
            _trafficDashboard.value = loadTrafficDashboardLocked(TrafficTimeRange.CUSTOM)
        }
    }

    fun clearCustomTrafficDateRange() {
        setTrafficTimeRange(lastPresetTrafficRange)
    }

    fun refreshTrafficHistory(captureNow: Boolean = true) {
        if (_isRefreshingTrafficHistory.value) return
        viewModelScope.launch {
            _isRefreshingTrafficHistory.value = true
            try {
                val app = getApplication<Application>()
                val state = _uiState.value
                val expectedMap = resolveExpectedInterfaceMap()
                if (captureNow && state.isRootGranted) {
                    TrafficSnapshotCollector.captureAndPersist(
                        context = app,
                        activeChannels = state.channels,
                        appMetaByUid = buildAppMetaMap()
                    )
                }
                if (state.isRootGranted && expectedMap.isNotEmpty()) {
                    _appTrafficStats.value = SuHelper.readAppTrafficStats(expectedMap)
                } else {
                    _appTrafficStats.value = emptyMap()
                }
                val range = _trafficTimeRange.value
                val custom = if (range == TrafficTimeRange.CUSTOM) _customTrafficDateRange.value else null
                _trafficHistorySummary.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    TrafficHistoryStore.querySummary(app, range, customRange = custom)
                }
                _trafficDashboard.value = loadTrafficDashboardLocked(range)
            } finally {
                _isRefreshingTrafficHistory.value = false
            }
        }
    }

    fun clearTrafficHistory() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            TrafficSnapshotCollector.clearAllHistory(app)
            val expectedMap = resolveExpectedInterfaceMap()
            _appTrafficStats.value = if (_uiState.value.isRootGranted && expectedMap.isNotEmpty()) {
                SuHelper.readAppTrafficStats(expectedMap)
            } else {
                emptyMap()
            }
            val range = _trafficTimeRange.value
            val custom = if (range == TrafficTimeRange.CUSTOM) _customTrafficDateRange.value else null
            _trafficHistorySummary.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                TrafficHistoryStore.querySummary(app, range, customRange = custom)
            }
            _trafficDashboard.value = loadTrafficDashboardLocked(range)
            _uiState.update {
                it.copy(snackBarMessage = app.getString(com.multiroute.R.string.traffic_history_cleared))
            }
        }
    }

    fun toggleTrafficBackgroundSnapshot() {
        val app = getApplication<Application>()
        val next = !_uiState.value.isTrafficBackgroundSnapshotEnabled
        RouteConfigProvider.setTrafficBackgroundSnapshotEnabled(app, next)
        _uiState.update { it.copy(env = it.env.copy(isTrafficBackgroundSnapshotEnabled = next)) }
        TrafficSnapshotScheduler.syncSchedule(app)
    }

    fun openTrafficStatsFromChannels() {
        _selectedTab.value = 2
        val current = _uiState.value
        if (current.navigation.requestedNetworkTool != null || current.navigation.networkToolReturnTab != null) {
            _uiState.update {
                it.copy(
                    navigation = it.navigation.copy(
                        selectedTab = 2,
                        requestedNetworkTool = null,
                        networkToolReturnTab = null
                    )
                )
            }
        }
    }
    fun probeChannelsHealthNow() = envDelegate.probeChannelsHealthNow()
    fun probeSingleChannelHealth(channel: NetworkChannel) = envDelegate.probeSingleChannelHealth(channel)
    fun probeSingleChannelDns(channel: NetworkChannel) = envDelegate.probeSingleChannelDns(channel)
    fun toggleChannelHealthAutoProbe() = envDelegate.toggleChannelHealthAutoProbe()
    fun setChannelBackup(sourceChannelId: String, backupChannelId: String?) =
        envDelegate.setChannelBackup(sourceChannelId, backupChannelId)
    suspend fun refreshCellularControlState() = envDelegate.refreshCellularControlState()
    fun setCellularDetailsExpanded(expanded: Boolean) = envDelegate.setCellularDetailsExpanded(expanded)
    fun setCellularPreferredMode(mode: Int) = envDelegate.setCellularPreferredMode(mode)
    fun setCellularAutoStartOnBoot(enabled: Boolean) = envDelegate.setCellularAutoStartOnBoot(enabled)
    fun selectCellularMode(mode: Int) = envDelegate.selectCellularMode(mode)

    // ------------------------------------------------------------------ Navigation & Dialogs
    fun openTestServerDialog(initialTab: TestServerDialogTab = TestServerDialogTab.DIRECT) {
        _uiState.update {
            it.copy(
                navigation = it.navigation.copy(
                    showTestServerDialog = true,
                    testServerDialogInitialTab = initialTab
                )
            )
        }
    }

    fun closeTestServerDialog() {
        _uiState.update { it.copy(navigation = it.navigation.copy(showTestServerDialog = false)) }
    }

    fun updateTestServerConfig(
        presetId: String,
        customUrl: String? = null,
        vpnPresetId: String? = null,
        vpnCustomUrl: String? = null
    ) = envDelegate.updateTestServerConfig(presetId, customUrl, vpnPresetId, vpnCustomUrl)

    fun setSelectedTab(index: Int) {
        val target = index.coerceIn(0, 4)
        _selectedTab.value = target
        val current = _uiState.value
        val needsNavClear = current.navigation.requestedNetworkTool != null ||
            current.navigation.networkToolReturnTab != null
        val needsSelectionExit = target != 0 && current.routing.isSelectionMode
        if (needsNavClear || needsSelectionExit) {
            _uiState.update { state ->
                state.copy(
                    navigation = if (needsNavClear) {
                        state.navigation.copy(
                            selectedTab = target,
                            requestedNetworkTool = null,
                            networkToolReturnTab = null
                        )
                    } else state.navigation,
                    routing = if (needsSelectionExit) {
                        state.routing.copy(
                            isSelectionMode = false,
                            selectedRuleKeys = emptySet(),
                            showBatchAssignSheet = false
                        )
                    } else state.routing
                )
            }
        }
    }

    fun onTabSettled(index: Int) {
        when (index) {
            1 -> refreshTransparentProxyDiagnostics()
            3 -> if (_uiState.value.diagnosticInfo == null) envDelegate.refreshEnvironment()
            4 -> if (_uiState.value.diagnosticInfo == null) envDelegate.refreshEnvironment()
        }
    }

    fun openToolsTabWithReturn(returnTab: Int = 1) {
        _selectedTab.value = 3
        _uiState.update {
            it.copy(
                navigation = it.navigation.copy(
                    selectedTab = 3,
                    requestedNetworkTool = null,
                    networkToolReturnTab = returnTab
                )
            )
        }
    }

    fun openNetworkTool(tool: NetworkTool) {
        _selectedTab.value = 3
        _uiState.update {
            it.copy(
                navigation = it.navigation.copy(
                    selectedTab = 3,
                    requestedNetworkTool = tool,
                    networkToolReturnTab = 1
                )
            )
        }
    }

    fun consumeNetworkToolRequest() {
        _uiState.update { it.copy(navigation = it.navigation.copy(requestedNetworkTool = null)) }
    }

    fun returnFromNetworkTool() {
        val target = _uiState.value.navigation.networkToolReturnTab ?: return
        setSelectedTab(target)
    }

    fun openAppSheet(app: AppItem) {
        _uiState.update { it.copy(navigation = it.navigation.copy(selectedAppForSheet = app)) }
        refreshTransparentProxyDiagnostics()
    }

    fun closeAppSheet() {
        _uiState.update { it.copy(navigation = it.navigation.copy(selectedAppForSheet = null)) }
    }

    fun selectChannelForDetail(channel: NetworkChannel) {
        _uiState.update { it.copy(navigation = it.navigation.copy(selectedChannelForDetail = channel)) }
        refreshTransparentProxyDiagnostics()
    }

    fun closeChannelDetail() {
        _uiState.update { it.copy(navigation = it.navigation.copy(selectedChannelForDetail = null)) }
    }

    fun openLogsDialog() = envDelegate.openLogsDialog()
    fun closeLogsDialog() = envDelegate.closeLogsDialog()
    fun applyCaptivePortalPreset(preset: com.multiroute.util.CaptivePortalPolicy.Preset) =
        envDelegate.applyCaptivePortalPreset(preset)
    fun applyCustomCaptivePortalUrl(rawUrl: String): Boolean =
        envDelegate.applyCustomCaptivePortalUrl(rawUrl)
    fun dismissSnackBar() {
        _uiState.update { it.copy(snackBarMessage = null) }
    }

    // ------------------------------------------------------------------ App Routing & Rules
    fun enterSelectionMode(initialPackage: String? = null) = appRoutingDelegate.enterSelectionMode(initialPackage)
    fun exitSelectionMode() = appRoutingDelegate.exitSelectionMode()
    fun toggleSelectApp(ruleKey: String) = appRoutingDelegate.toggleSelectApp(ruleKey)
    fun selectAllFilteredApps() = appRoutingDelegate.selectAllFilteredApps()
    fun openBatchAssignSheet() {
        appRoutingDelegate.openBatchAssignSheet()
        refreshTransparentProxyDiagnostics()
    }
    fun closeBatchAssignSheet() = appRoutingDelegate.closeBatchAssignSheet()
    fun batchAssignChannel(channelId: String) = appRoutingDelegate.batchAssignChannel(channelId)
    fun batchUnblockInternet() = appRoutingDelegate.batchUnblockInternet()
    fun setSearchQuery(query: String) = appRoutingDelegate.setSearchQuery(query)
    fun toggleShowSystemApps() = appRoutingDelegate.toggleShowSystemApps()
    fun setFilterChannelId(channelId: String?) = appRoutingDelegate.setFilterChannelId(channelId)
    internal fun openTopologyApps(channelId: String) {
        appRoutingDelegate.setTopologyAppFilter(channelId)
        setSelectedTab(0)
    }
    fun updateRouteChannel(app: AppItem, channelId: String) = appRoutingDelegate.updateRouteChannel(app, channelId)
    fun toggleAppIpv6Disabled(app: AppItem) = appRoutingDelegate.toggleAppIpv6Disabled(app)
    internal fun updateVpnUpstream(vpn: NetworkChannel, owner: RuleTarget, channelId: String) =
        appRoutingDelegate.updateVpnUpstream(vpn, owner, channelId)
    fun forceSyncAllRules() = appRoutingDelegate.forceSyncAllRules()
    fun clearAllRules() = appRoutingDelegate.clearAllRules()

    internal fun refreshTransparentProxyDiagnostics(force: Boolean = false) =
        envDelegate.refreshTransparentProxyDiagnostics(force)

    // ------------------------------------------------------------------ Scenarios
    fun openScenarioSheet() = scenarioDelegate.openScenarioSheet()
    fun closeScenarioSheet() = scenarioDelegate.closeScenarioSheet()
    fun openScenarioSaveDialog() = scenarioDelegate.openScenarioSaveDialog()
    fun closeScenarioSaveDialog() = scenarioDelegate.closeScenarioSaveDialog()
    fun toggleScenarioManually(id: String) = scenarioDelegate.toggleScenarioManually(id)
    fun setScenarioManualMode(ids: Set<String>) = scenarioDelegate.setScenarioManualMode(ids)
    fun setScenarioAutomatic() = scenarioDelegate.setScenarioAutomatic()
    fun setScenarioDisabled() = scenarioDelegate.setScenarioDisabled()
    fun setRoutingPaused(paused: Boolean) = scenarioDelegate.setRoutingPaused(paused)
    fun clearManualScenario() = scenarioDelegate.clearManualScenario()
    fun deleteScenario(id: String) = scenarioDelegate.deleteScenario(id)
    fun saveCurrentAssignmentsAsScenario(
        name: String,
        trigger: ScenarioTrigger,
        bypassBaseRules: Boolean = false,
        vpnCondition: ScenarioVpnCondition = ScenarioVpnCondition.ANY,
        vpnFilterMode: com.multiroute.model.ScenarioVpnFilterMode = com.multiroute.model.ScenarioVpnFilterMode.ALL,
        vpnFilterPackages: Set<String> = emptySet()
    ) = scenarioDelegate.saveCurrentAssignmentsAsScenario(
        name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages
    )
    fun openScenarioOverrides(id: String) = scenarioDelegate.openScenarioOverrides(id)
    fun closeScenarioOverrides() = scenarioDelegate.closeScenarioOverrides()
    fun setScenarioOverrides(id: String, ruleKeys: Set<String>, targetValue: String) {
        val state = _uiState.value
        val targetChannel = state.channels.firstOrNull {
            it.id == targetValue || it.interfaceName == targetValue
        }?.takeIf { it.isVpn }
        val allowedKeys = if (targetChannel != null) {
            val appsByKey = state.routing.baseApps.associateBy { it.ruleKey }
            ruleKeys.filter { key ->
                val app = appsByKey[key]
                app == null || !appRoutingDelegate.isVpnSelfLoop(targetChannel, app)
            }.toSet()
        } else {
            ruleKeys
        }
        if (allowedKeys.isEmpty()) {
            if (ruleKeys.isNotEmpty()) {
                _uiState.update {
                    it.copy(snackBarMessage = getApplication<Application>().getString(com.multiroute.R.string.routing_batch_vpn_unavailable))
                }
            }
            return
        }
        scenarioDelegate.setScenarioOverrides(id, allowedKeys, targetValue)
    }
    fun removeScenarioOverride(id: String, ruleKey: String) = scenarioDelegate.removeScenarioOverride(id, ruleKey)
    fun removeScenarioOverrides(id: String, ruleKeys: Set<String>) = scenarioDelegate.removeScenarioOverrides(id, ruleKeys)
    fun moveScenario(id: String, delta: Int) = scenarioDelegate.moveScenario(id, delta)
    fun reorderScenarios(orderedIds: List<String>) = scenarioDelegate.reorderScenarios(orderedIds)
    fun setScenarioEnabled(id: String, enabled: Boolean) = scenarioDelegate.setScenarioEnabled(id, enabled)
    fun openScenarioDetails(id: String) = scenarioDelegate.openScenarioDetails(id)
    fun closeScenarioDetails() = scenarioDelegate.closeScenarioDetails()
    fun saveScenarioDetails(
        id: String,
        name: String,
        trigger: ScenarioTrigger,
        bypassBaseRules: Boolean = false,
        vpnCondition: ScenarioVpnCondition = ScenarioVpnCondition.ANY,
        vpnFilterMode: com.multiroute.model.ScenarioVpnFilterMode = com.multiroute.model.ScenarioVpnFilterMode.ALL,
        vpnFilterPackages: Set<String> = emptySet()
    ) = scenarioDelegate.saveScenarioDetails(
        id, name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages
    )

    // ------------------------------------------------------------------ Config Transfer
    fun exportConfigToFile() = configDelegate.exportConfigToFile()
    fun exportConfigToClipboard() = configDelegate.exportConfigToClipboard()
    fun requestImportFromClipboard() = configDelegate.requestImportFromClipboard()
    fun requestImportFromFile(path: String) = configDelegate.requestImportFromFile(path)
    fun importConfigFromUri(uri: Uri) = configDelegate.importConfigFromUri(uri)
    fun toggleConfigImportSection(section: ConfigTransfer.Section) = configDelegate.toggleConfigImportSection(section)
    fun consumeConfigAppearanceImport() = configDelegate.consumeConfigAppearanceImport()
    fun cancelConfigImport() = configDelegate.cancelConfigImport()
    fun confirmConfigImport() = configDelegate.confirmConfigImport()

    // ------------------------------------------------------------------ Environment & Diagnostics
    fun testSingleChannel(channel: NetworkChannel) = envDelegate.testSingleChannel(channel)
    fun refreshEnvironment() = envDelegate.refreshEnvironment()
    fun runChannelTests() = envDelegate.runChannelTests()
    fun toggleDnsFollowsChannel() = envDelegate.toggleDnsFollowsChannel()
    fun toggleAutoFailover() = envDelegate.toggleAutoFailover()
    fun updateFailoverHoldOffSeconds(seconds: Int) = envDelegate.updateFailoverHoldOffSeconds(seconds)
    fun toggleFailoverProbeInternet() = envDelegate.toggleFailoverProbeInternet()
    fun updateFailoverProbeUrl(url: String): Boolean = envDelegate.updateFailoverProbeUrl(url)
    fun toggleKeepSlaveWifiScreenOff() = envDelegate.toggleKeepSlaveWifiScreenOff()
    fun toggleMobileDataAlwaysOn() = envDelegate.toggleMobileDataAlwaysOn()
    fun setMultiVpnEnabled(enabled: Boolean) = envDelegate.setMultiVpnEnabled(enabled)
    fun setMultiVpnSecondaryPackages(packages: Set<String>) = envDelegate.setMultiVpnSecondaryPackages(packages)
    fun setMultiVpnCidrPassthrough(packageName: String, enabled: Boolean) =
        envDelegate.setMultiVpnCidrPassthrough(packageName, enabled)
    fun setMultiVpnCidrHotspot(packageName: String, enabled: Boolean) =
        envDelegate.setMultiVpnCidrHotspot(packageName, enabled)
    fun setMultiVpnCidrOverride(packageName: String, extraCidrs: List<String>, excludeCidrs: List<String>) =
        envDelegate.setMultiVpnCidrOverride(packageName, extraCidrs, excludeCidrs)
    fun setVpnHideEnabled(enabled: Boolean) = envDelegate.setVpnHideEnabled(enabled)
    fun setVpnHidePackages(packages: Set<String>) = envDelegate.setVpnHidePackages(packages)

    fun setHotspotUpstream(target: String) {
        selectHotspotPhysicalUpstream(target)
    }

    fun selectHotspotPhysicalUpstream(target: String) {
        if (hotspotController.state.value.settings.vpnShareTarget.isNotBlank()) {
            hotspotController.setVpnShareTarget("")
        }
        viewModelScope.launch {
            DualWifiManager.setHotspotUpstream(target)
        }
    }

    fun selectHotspotVpnUpstream(vpnIface: String) {
        hotspotController.setVpnShareTarget(vpnIface)
    }

    fun setHotspotPhysicalFallback(target: String) {
        viewModelScope.launch {
            DualWifiManager.setHotspotUpstream(target)
        }
    }

    fun openHotspotSettings() {
        openNetworkTool(NetworkTool.HOTSPOT)
    }
}
