package com.multiroute.ui.main

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.multiroute.R
import com.multiroute.cellular.CellularSubscriptions
import com.multiroute.cellular.DualSimController
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.ScenarioStore
import com.multiroute.data.TestServerManager
import com.multiroute.model.ChannelEgressDetail
import com.multiroute.model.NetworkChannel
import com.multiroute.util.AndroidVpnGateway
import com.multiroute.util.ChannelDnsAnalyzer
import com.multiroute.util.ChannelDnsDiagnosticResult
import com.multiroute.util.ChannelDnsProber
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelHealthTracker
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.Ipv6KernelCapabilities
import com.multiroute.util.NetworkUtils
import com.multiroute.util.SuHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates system network monitoring, environment diagnostics, egress channel probing,
 * live interface throughput sampling, dual-SIM cellular control, and routing toggles.
 */
internal class EnvironmentAndChannelDelegate(
    private val application: Application,
    private val scope: CoroutineScope,
    private val uiStateFlow: MutableStateFlow<MainUiState>,
    private val cellularControlStateFlow: MutableStateFlow<CellularControlUiState>,
    private val channelTrafficFlow: MutableStateFlow<Map<String, ChannelTrafficStats>>,
    private val channelHealthFlow: MutableStateFlow<Map<String, ChannelHealthStatus>>,
    private val channelDnsFlow: MutableStateFlow<Map<String, ChannelDnsDiagnosticResult>>,
    private val onRefreshScenario: () -> Unit,
    private val onRulesMigrated: () -> Unit = {}
) {
    private val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val trafficTracker = ChannelTrafficTracker()
    private val healthTracker = ChannelHealthTracker()
    private val linkStateTracker = com.multiroute.hook.HookPolicyHelpers.LinkStateFingerprintTracker<Network>()
    private var lastNetworkChangeTime = 0L
    private var recoveryJob: Job? = null
    private var vpnChannelRefreshJob: Job? = null
    private var bgSyncChannelRefreshJob: Job? = null
    private var transparentProxyRefreshJob: Job? = null
    private var lastTransparentProxyRefreshMs: Long? = null
    private var environmentRefreshCount = 0

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handleNetworkAvailable()
        }

        override fun onLost(network: Network) {
            linkStateTracker.onLost(network)
            handleNetworkLost()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val hasDefaultRoute = linkProperties.routes.any { it.isDefaultRoute }
            val key = buildForegroundLinkKey(
                iface = linkProperties.interfaceName,
                addresses = linkProperties.linkAddresses.map { it.toString() },
                hasDefaultRoute = hasDefaultRoute,
                dnsServers = linkProperties.dnsServers.mapNotNull { it.hostAddress }
            )
            if (linkStateTracker.onLinkProperties(network, key)) {
                handleNetworkChanged()
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val rawSsid = if (Build.VERSION.SDK_INT >= 29) {
                (networkCapabilities.transportInfo as? WifiInfo)?.ssid
            } else {
                null
            }
            val key = buildForegroundCapabilityKey(
                hasWifi = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                hasCellular = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                hasVpn = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                isValidated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                isNotRestricted = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
                rawSsid = rawSsid
            )
            if (linkStateTracker.onCapabilities(network, key)) {
                handleNetworkChanged()
            }
        }
    }

    // VPN interface availability/loss changes refresh scenario state and resync routing rules;
    // in-place capability changes on the same VPN interface only refresh the UI snapshot.
    private val vpnChannelCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshVpnChannels()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            refreshVpnChannels()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            refreshVpnChannels()
        }

        override fun onLost(network: Network) {
            refreshVpnChannels()
        }
    }

    private suspend fun loadActiveChannels(): Pair<List<NetworkChannel>, NetworkChannel?> = withContext(Dispatchers.IO) {
        val active = NetworkUtils.getActiveChannels(application)
        active to AndroidVpnGateway.findSupportedVpn(application, active)
    }

    private fun refreshVpnChannels() {
        vpnChannelRefreshJob?.cancel()
        vpnChannelRefreshJob = scope.launch {
            delay(350L)
            try {
                val previousVpnFingerprint = buildVpnTopologyFingerprint(uiStateFlow.value.channelProbe.channels)
                val (channels, supportedVpn) = loadActiveChannels()
                uiStateFlow.update {
                    it.copy(channelProbe = it.channelProbe.copy(channels = channels, supportedAndroidVpn = supportedVpn))
                }
                onRefreshScenario()
                val newVpnFingerprint = buildVpnTopologyFingerprint(channels)
                if (previousVpnFingerprint != newVpnFingerprint) {
                    withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainViewModel", "Could not refresh VPN channels", e)
            }
        }
    }

    fun registerNetworkCallbacks() {
        try {
            val request = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .build()
            connectivityManager?.registerNetworkCallback(request, networkCallback)
        } catch (_: Exception) {
            try {
                val request = NetworkRequest.Builder().build()
                connectivityManager?.registerNetworkCallback(request, networkCallback)
            } catch (_: Exception) {}
        }

        try {
            val vpnRequest = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .build()
            connectivityManager?.registerNetworkCallback(vpnRequest, vpnChannelCallback, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {}
    }

    fun refreshChannelsFromBackgroundSync() {
        bgSyncChannelRefreshJob?.cancel()
        bgSyncChannelRefreshJob = scope.launch {
            delay(250L)
            try {
                val (channels, supportedVpn) = loadActiveChannels()
                uiStateFlow.update {
                    it.copy(channelProbe = it.channelProbe.copy(channels = channels, supportedAndroidVpn = supportedVpn))
                }
                onRefreshScenario()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainViewModel", "Could not refresh channels after background sync", e)
            }
        }
    }

    fun unregisterNetworkCallbacks() {
        try {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        try {
            connectivityManager?.unregisterNetworkCallback(vpnChannelCallback)
        } catch (_: Exception) {}
        vpnChannelRefreshJob?.cancel()
        bgSyncChannelRefreshJob?.cancel()
        transparentProxyRefreshJob?.cancel()
    }

    fun refreshTransparentProxyDiagnostics(force: Boolean = false) {
        if (transparentProxyRefreshJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastTransparentProxyRefreshMs?.let { now - it < 5_000L } == true) return
        transparentProxyRefreshJob = scope.launch {
            try {
                val activeInterfaces = uiStateFlow.value.channels
                    .filter { !it.isVpn && !it.isHotspot }
                    .map { it.interfaceName }
                val snapshot = SuHelper.getTransparentProxyDiagnostics(activeInterfaces)
                uiStateFlow.update { it.copy(env = it.env.copy(transparentProxyDiagnostics = snapshot)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiStateFlow.update { it.copy(env = it.env.copy(transparentProxyDiagnostics = null)) }
                Log.w("MainViewModel", "Could not read transparent proxy diagnostics", e)
            } finally {
                lastTransparentProxyRefreshMs = SystemClock.elapsedRealtime()
            }
        }
    }

    suspend fun observeChannelTraffic() {
        trafficTracker.resetBaseline()
        var firstDeltaPending = true
        var lastPersistAtMs = 0L
        while (currentCoroutineContext().isActive) {
            val startedAt = SystemClock.elapsedRealtime()
            val snapshot = uiStateFlow.value
            val rootKnownDenied = snapshot.env.diagnosticInfo != null && !snapshot.env.isRootGranted
            val activeIfaces = snapshot.channelProbe.channels.map { it.interfaceName }

            if (rootKnownDenied || activeIfaces.isEmpty()) {
                trafficTracker.resetBaseline()
                channelTrafficFlow.value = emptyMap()
                firstDeltaPending = true
                delay(1000L)
                continue
            }

            val sampled = withContext(Dispatchers.IO) {
                trafficTracker.sample(activeIfaces)
            }
            currentCoroutineContext().ensureActive()
            channelTrafficFlow.value = sampled
            if (sampled.isNotEmpty() && startedAt - lastPersistAtMs >= 30_000L) {
                lastPersistAtMs = startedAt
                scope.launch(Dispatchers.IO) {
                    com.multiroute.data.TrafficSnapshotCollector.captureAndPersist(
                        context = application,
                        activeChannels = snapshot.channelProbe.channels
                    )
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val interval = if (firstDeltaPending && sampled.isNotEmpty()) {
                firstDeltaPending = false
                600L
            } else {
                1000L
            }
            delay((interval - elapsed).coerceAtLeast(250L))
        }
    }

    private fun handleNetworkLost() {
        // Hard failure: Disconnected or out of range. If auto failover is enabled,
        // cancel any pending recovery debounce and trigger immediate rule resync.
        recoveryJob?.cancel()
        val now = System.currentTimeMillis()
        if (now - lastNetworkChangeTime < 300L) return
        lastNetworkChangeTime = now
        scope.launch {
            try {
                val (activeChannels, supportedVpn) = loadActiveChannels()
                uiStateFlow.update {
                    it.copy(channelProbe = it.channelProbe.copy(channels = activeChannels, supportedAndroidVpn = supportedVpn))
                }
                onRefreshScenario()
                withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
            } catch (_: Exception) {}
        }
    }

    private fun handleNetworkAvailable() {
        val holdOffSecs = RouteConfigProvider.getFailoverHoldOffSeconds(application)
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            val hasScenarios = ScenarioStore.load(application).isNotEmpty()
            val isFailover = RouteConfigProvider.isAutoFailoverEnabled(application)
            if ((isFailover || hasScenarios) && holdOffSecs > 0) {
                delay(holdOffSecs * 1000L)
            }
            try {
                val (activeChannels, supportedVpn) = loadActiveChannels()
                uiStateFlow.update {
                    it.copy(channelProbe = it.channelProbe.copy(channels = activeChannels, supportedAndroidVpn = supportedVpn))
                }
                onRefreshScenario()
                withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
            } catch (_: Exception) {}
        }
    }

    private fun handleNetworkChanged() {
        if (recoveryJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (now - lastNetworkChangeTime < 1500L) return
        lastNetworkChangeTime = now
        scope.launch {
            try {
                val (activeChannels, supportedVpn) = loadActiveChannels()
                uiStateFlow.update {
                    it.copy(channelProbe = it.channelProbe.copy(channels = activeChannels, supportedAndroidVpn = supportedVpn))
                }
                onRefreshScenario()
                withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
            } catch (_: Exception) {}
        }
    }

    fun loadTestServerConfig() {
        val config = TestServerManager.getConfig(application)
        uiStateFlow.update { it.copy(channelProbe = it.channelProbe.copy(testServerConfig = config)) }
    }

    fun updateTestServerConfig(
        presetId: String,
        customUrl: String? = null,
        vpnPresetId: String? = null,
        vpnCustomUrl: String? = null
    ) {
        val newConfig = TestServerManager.saveConfig(application, presetId, customUrl, vpnPresetId, vpnCustomUrl)
        uiStateFlow.update {
            it.copy(
                channelProbe = it.channelProbe.copy(testServerConfig = newConfig),
                navigation = it.navigation.copy(showTestServerDialog = false),
                snackBarMessage = application.getString(R.string.vm_test_node_set, newConfig.displayName(application))
            )
        }
    }

    fun refreshEnvironment() {
        scope.launch {
            environmentRefreshCount++
            uiStateFlow.update {
                it.copy(
                    env = it.env.copy(isEnvironmentRefreshing = true, environmentRefreshFailed = false)
                )
            }
            try {
                val diag = withContext(Dispatchers.IO) { SuHelper.getDiagnosticInfo(application) }
                if (diag.isRootGranted) {
                    trafficTracker.clearProcCooldown()
                }
                val captivePortalState = withContext(Dispatchers.IO) {
                    readCaptivePortalState(diag.isRootGranted)
                }
                val (activeChannels, supportedVpn) = loadActiveChannels()
                val migrated = withContext(Dispatchers.IO) {
                    SuHelper.migrateLegacyVpnTargets(application, activeChannels)
                }
                healthTracker.retainChannels(activeChannels.map { it.id }.toSet())
                channelHealthFlow.value = healthTracker.snapshot()
                val activeIds = activeChannels.map { it.id }.toSet()
                channelDnsFlow.update { current -> current.filterKeys { it in activeIds } }

                uiStateFlow.update { state ->
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            channels = activeChannels,
                            supportedAndroidVpn = supportedVpn,
                            channelBackups = RouteConfigProvider.getChannelBackupMap(application),
                            activeFailovers = SuHelper.activeFailoverMap.value
                        ),
                        env = state.env.copy(
                            isRootGranted = diag.isRootGranted,
                            isMobileDataAlwaysOn = diag.mobileDataAlwaysOn,
                            isKeepSlaveWifiScreenOff = diag.isKeepSlaveWifiScreenOff,
                            isDnsFollowsChannel = RouteConfigProvider.isDnsFollowsChannel(application),
                            isAutoFailoverEnabled = RouteConfigProvider.isAutoFailoverEnabled(application),
                            failoverHoldOffSeconds = RouteConfigProvider.getFailoverHoldOffSeconds(application),
                            isFailoverProbeInternet = RouteConfigProvider.isFailoverProbeInternet(application),
                            failoverProbeUrl = RouteConfigProvider.getFailoverProbeUrl(application),
                            isChannelHealthAutoProbeEnabled = RouteConfigProvider.isChannelHealthAutoProbeEnabled(application),
                            isMultiVpnEnabled = RouteConfigProvider.isMultiVpnEnabled(application),
                            multiVpnSecondaryPackages = RouteConfigProvider.getMultiVpnSecondaryPackages(application),
                            multiVpnCidrPassthroughPackages = RouteConfigProvider.getMultiVpnCidrPassthroughPackages(application),
                            multiVpnCidrHotspotPackages = RouteConfigProvider.getMultiVpnCidrHotspotPackages(application),
                            multiVpnCidrOverrides = RouteConfigProvider.getMultiVpnCidrOverrides(application),
                            isVpnHideEnabled = RouteConfigProvider.isVpnHideEnabled(application),
                            vpnHidePackages = RouteConfigProvider.getVpnHidePackages(application),
                            captivePortalState = captivePortalState,
                            diagnosticInfo = diag,
                            environmentRefreshFailed = false
                        )
                    )
                }
                onRefreshScenario()
                if (migrated) onRulesMigrated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiStateFlow.update {
                    it.copy(env = it.env.copy(environmentRefreshFailed = true))
                }
                Log.e("MainViewModel", "Error refreshing environment", e)
            } finally {
                environmentRefreshCount--
                uiStateFlow.update {
                    it.copy(env = it.env.copy(isEnvironmentRefreshing = environmentRefreshCount > 0))
                }
            }
        }
    }

    fun openLogsDialog() {
        val loadingMsg = application.getString(R.string.vm_log_loading)
        uiStateFlow.update {
            it.copy(
                navigation = it.navigation.copy(
                    showLogsDialog = true,
                    isLoadingLogs = true,
                    logsContent = loadingMsg,
                    redactedLogsContent = loadingMsg
                )
            )
        }
        scope.launch {
            try {
                val report = withContext(Dispatchers.IO) { SuHelper.getDiagnosticReport(application) }
                uiStateFlow.update {
                    it.copy(
                        navigation = it.navigation.copy(
                            isLoadingLogs = false,
                            logsContent = report.raw,
                            redactedLogsContent = report.redacted
                        )
                    )
                }
            } catch (e: Exception) {
                val failedMsg = application.getString(R.string.vm_log_failed, e.message ?: "")
                uiStateFlow.update {
                    it.copy(
                        navigation = it.navigation.copy(
                            isLoadingLogs = false,
                            logsContent = failedMsg,
                            redactedLogsContent = failedMsg
                        )
                    )
                }
            }
        }
    }

    fun closeLogsDialog() {
        uiStateFlow.update { it.copy(navigation = it.navigation.copy(showLogsDialog = false)) }
    }

    private fun readCaptivePortalState(isRootGranted: Boolean): com.multiroute.util.CaptivePortalPolicy.SystemCaptivePortalState =
        com.multiroute.util.CaptivePortalPolicy.readSystemState(
            context = application,
            includeDeviceConfig = isRootGranted
        )

    fun applyCaptivePortalPreset(preset: com.multiroute.util.CaptivePortalPolicy.Preset) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                SuHelper.executeCommand(com.multiroute.util.CaptivePortalPolicy.buildApplyCommand(preset))
            }
            com.multiroute.util.DiagnosticEventLog.record(
                "CaptivePortal",
                "Preset=${preset.id} result=${if (ok) "ok" else "failed"}",
                level = if (ok) "I" else "W"
            )
            val updated = withContext(Dispatchers.IO) {
                readCaptivePortalState(uiStateFlow.value.isRootGranted)
            }
            uiStateFlow.update { state ->
                state.copy(
                    env = state.env.copy(captivePortalState = updated),
                    snackBarMessage = application.getString(
                        if (ok) R.string.settings_captive_portal_applied
                        else R.string.settings_captive_portal_failed
                    )
                )
            }
        }
    }

    fun applyCustomCaptivePortalUrl(rawUrl: String): Boolean {
        val cmd = com.multiroute.util.CaptivePortalPolicy.buildApplyCustomCommand(rawUrl) ?: return false
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                SuHelper.executeCommand(cmd)
            }
            com.multiroute.util.DiagnosticEventLog.record(
                "CaptivePortal",
                "Preset=custom result=${if (ok) "ok" else "failed"}",
                level = if (ok) "I" else "W"
            )
            val updated = withContext(Dispatchers.IO) {
                readCaptivePortalState(uiStateFlow.value.isRootGranted)
            }
            uiStateFlow.update { state ->
                state.copy(
                    env = state.env.copy(captivePortalState = updated),
                    snackBarMessage = application.getString(
                        if (ok) R.string.settings_captive_portal_applied
                        else R.string.settings_captive_portal_failed
                    )
                )
            }
        }
        return true
    }

    fun testSingleChannel(channel: NetworkChannel) {
        scope.launch {
            uiStateFlow.update { state ->
                state.copy(
                    channelProbe = state.channelProbe.copy(
                        isTestingSingleChannel = true,
                        testingChannelIds = state.channelProbe.testingChannelIds + channel.id,
                        probingHealthChannelIds = if (channel.isHotspot) {
                            state.channelProbe.probingHealthChannelIds
                        } else {
                            state.channelProbe.probingHealthChannelIds + channel.id
                        }
                    )
                )
            }
            try {
                val config = uiStateFlow.value.channelProbe.testServerConfig
                val detail = if (channel.isHotspot) {
                    ChannelEgressDetail(isHotspotInfo = true)
                } else {
                    coroutineScope {
                        val healthDeferred = async { NetworkUtils.probeSingleChannelHealth(application, channel) }
                        val egressDeferred = async {
                            NetworkUtils.testSingleChannelEgress(
                                context = application,
                                channel = channel,
                                config = config
                            )
                        }
                        val healthRes = healthDeferred.await()
                        if (healthRes.reachable) {
                            healthTracker.recordSample(
                                channelId = channel.id,
                                interfaceName = channel.interfaceName,
                                rttMs = healthRes.rttMs,
                                succeeded = true
                            )
                            channelHealthFlow.value = healthTracker.snapshot()
                        }
                        uiStateFlow.update { state ->
                            state.copy(
                                channelProbe = state.channelProbe.copy(
                                    probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channel.id
                                )
                            )
                        }
                        val egressDetail = egressDeferred.await()
                        if (!healthRes.reachable && egressDetail.isAllFailed) {
                            healthTracker.recordSample(
                                channelId = channel.id,
                                interfaceName = channel.interfaceName,
                                rttMs = null,
                                succeeded = false
                            )
                            channelHealthFlow.value = healthTracker.snapshot()
                        }
                        egressDetail
                    }
                }
                val result = detail.toLegacySummaryString()
                uiStateFlow.update { state ->
                    val updated = state.channelProbe.testResults.toMutableMap()
                    updated[channel.id] = result
                    val updatedDetails = state.channelProbe.egressDetails.toMutableMap()
                    updatedDetails[channel.id] = detail
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            testResults = updated,
                            egressDetails = updatedDetails,
                            testingChannelIds = state.channelProbe.testingChannelIds - channel.id
                        ),
                        snackBarMessage = application.getString(R.string.vm_egress_done, channel.interfaceName)
                    )
                }
            } catch (e: Exception) {
                uiStateFlow.update {
                    it.copy(
                        snackBarMessage = application.getString(R.string.vm_egress_failed, channel.interfaceName, e.message ?: "")
                    )
                }
            } finally {
                uiStateFlow.update { state ->
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            isTestingSingleChannel = false,
                            testingChannelIds = state.channelProbe.testingChannelIds - channel.id,
                            probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channel.id
                        )
                    )
                }
            }
        }
    }

    fun runChannelTests() {
        scope.launch {
            val currentChannels = uiStateFlow.value.channelProbe.channels.ifEmpty {
                NetworkUtils.getActiveChannels(application)
            }
            val activeIds = currentChannels.filterNot { it.isHotspot }.map { it.id }.toSet()
            uiStateFlow.update {
                it.copy(
                    channelProbe = it.channelProbe.copy(
                        isTesting = true,
                        testResults = emptyMap(),
                        egressDetails = emptyMap(),
                        testingChannelIds = activeIds,
                        probingHealthChannelIds = activeIds
                    )
                )
            }
            try {
                val results = NetworkUtils.testChannelsConcurrently(
                    context = application,
                    channels = currentChannels,
                    config = uiStateFlow.value.channelProbe.testServerConfig,
                    onChannelHealth = { channelId, iface, res ->
                        healthTracker.recordSample(
                            channelId = channelId,
                            interfaceName = iface,
                            rttMs = res.rttMs,
                            succeeded = res.reachable
                        )
                        channelHealthFlow.value = healthTracker.snapshot()
                        uiStateFlow.update { state ->
                            state.copy(
                                channelProbe = state.channelProbe.copy(
                                    probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channelId
                                )
                            )
                        }
                    },
                    onChannelDetail = { channelId, detail ->
                        uiStateFlow.update { state ->
                            val updatedDetails = state.channelProbe.egressDetails.toMutableMap()
                            updatedDetails[channelId] = detail
                            state.copy(
                                channelProbe = state.channelProbe.copy(egressDetails = updatedDetails)
                            )
                        }
                    },
                    onChannelResult = { channelId, result ->
                        uiStateFlow.update { state ->
                            val updated = state.channelProbe.testResults.toMutableMap()
                            updated[channelId] = result
                            state.copy(
                                channelProbe = state.channelProbe.copy(
                                    testResults = updated,
                                    testingChannelIds = state.channelProbe.testingChannelIds - channelId,
                                    probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channelId
                                )
                            )
                        }
                    }
                )
                channelHealthFlow.value = healthTracker.snapshot()
                uiStateFlow.update {
                    it.copy(
                        channelProbe = it.channelProbe.copy(testResults = results),
                        snackBarMessage = application.getString(R.string.vm_diag_done)
                    )
                }
            } catch (e: Exception) {
                uiStateFlow.update {
                    it.copy(snackBarMessage = application.getString(R.string.vm_diag_failed, e.message ?: ""))
                }
            } finally {
                uiStateFlow.update {
                    it.copy(
                        channelProbe = it.channelProbe.copy(
                            isTesting = false,
                            testingChannelIds = emptySet(),
                            probingHealthChannelIds = emptySet()
                        )
                    )
                }
            }
            refreshEnvironment()
        }
    }

    fun toggleDnsFollowsChannel() {
        scope.launch {
            val next = !uiStateFlow.value.env.isDnsFollowsChannel
            RouteConfigProvider.setDnsFollowsChannel(application, next)
            uiStateFlow.update { it.copy(env = it.env.copy(isDnsFollowsChannel = next)) }
            SuHelper.syncAllRouteRules(application)
            refreshEnvironment()
        }
    }

    fun toggleAutoFailover() {
        scope.launch {
            val next = !uiStateFlow.value.env.isAutoFailoverEnabled
            RouteConfigProvider.setAutoFailoverEnabled(application, next)
            uiStateFlow.update { it.copy(env = it.env.copy(isAutoFailoverEnabled = next)) }
            refreshEnvironment()
        }
    }

    fun updateFailoverHoldOffSeconds(seconds: Int) {
        scope.launch {
            val safeSecs = seconds.coerceIn(1, 15)
            RouteConfigProvider.setFailoverHoldOffSeconds(application, safeSecs)
            uiStateFlow.update { it.copy(env = it.env.copy(failoverHoldOffSeconds = safeSecs)) }
            refreshEnvironment()
        }
    }

    fun toggleFailoverProbeInternet() {
        scope.launch {
            val next = !uiStateFlow.value.env.isFailoverProbeInternet
            RouteConfigProvider.setFailoverProbeInternet(application, next)
            uiStateFlow.update { it.copy(env = it.env.copy(isFailoverProbeInternet = next)) }
            withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
            refreshEnvironment()
        }
    }

    fun updateFailoverProbeUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!RouteConfigProvider.setFailoverProbeUrl(application, trimmed)) return false
        uiStateFlow.update { it.copy(env = it.env.copy(failoverProbeUrl = trimmed)) }
        if (uiStateFlow.value.env.isAutoFailoverEnabled && uiStateFlow.value.env.isFailoverProbeInternet) {
            scope.launch {
                withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
                refreshEnvironment()
            }
        }
        return true
    }

    fun toggleChannelHealthAutoProbe() {
        val next = !uiStateFlow.value.env.isChannelHealthAutoProbeEnabled
        RouteConfigProvider.setChannelHealthAutoProbeEnabled(application, next)
        uiStateFlow.update {
            it.copy(env = it.env.copy(isChannelHealthAutoProbeEnabled = next))
        }
    }

    fun setMultiVpnEnabled(enabled: Boolean) {
        scope.launch {
            RouteConfigProvider.setMultiVpnEnabled(application, enabled)
            uiStateFlow.update { it.copy(env = it.env.copy(isMultiVpnEnabled = enabled)) }
            withContext(Dispatchers.IO) {
                SuHelper.syncMultiVpnConfig(application)
                if (RouteConfigProvider.getMultiVpnCidrPassthroughPackages(application).isNotEmpty()) {
                    SuHelper.syncAllRouteRules(application)
                }
                if (RouteConfigProvider.getMultiVpnCidrHotspotPackages(application).isNotEmpty()) {
                    com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(application, force = true)
                }
            }
            refreshEnvironment()
        }
    }

    fun setMultiVpnSecondaryPackages(packages: Set<String>) {
        scope.launch {
            RouteConfigProvider.setMultiVpnSecondaryPackages(application, packages)
            val saved = RouteConfigProvider.getMultiVpnSecondaryPackages(application)
            uiStateFlow.update { it.copy(env = it.env.copy(multiVpnSecondaryPackages = saved)) }
            withContext(Dispatchers.IO) {
                SuHelper.syncMultiVpnConfig(application)
                if (RouteConfigProvider.getMultiVpnCidrPassthroughPackages(application).isNotEmpty()) {
                    SuHelper.syncAllRouteRules(application)
                }
                if (RouteConfigProvider.getMultiVpnCidrHotspotPackages(application).isNotEmpty()) {
                    com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(application, force = true)
                }
            }
            refreshEnvironment()
        }
    }

    fun setMultiVpnCidrPassthrough(packageName: String, enabled: Boolean) {
        scope.launch {
            val current = RouteConfigProvider.getMultiVpnCidrPassthroughPackages(application).toMutableSet()
            if (enabled) current.add(packageName) else current.remove(packageName)
            RouteConfigProvider.setMultiVpnCidrPassthroughPackages(application, current)
            val saved = RouteConfigProvider.getMultiVpnCidrPassthroughPackages(application)
            uiStateFlow.update { it.copy(env = it.env.copy(multiVpnCidrPassthroughPackages = saved)) }
            withContext(Dispatchers.IO) {
                SuHelper.syncAllRouteRules(application)
                if (RouteConfigProvider.getMultiVpnCidrHotspotPackages(application).isNotEmpty()) {
                    com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(application, force = true)
                }
            }
            refreshEnvironment()
        }
    }

    fun setMultiVpnCidrHotspot(packageName: String, enabled: Boolean) {
        scope.launch {
            val current = RouteConfigProvider.getMultiVpnCidrHotspotPackages(application).toMutableSet()
            if (enabled) current.add(packageName) else current.remove(packageName)
            RouteConfigProvider.setMultiVpnCidrHotspotPackages(application, current)
            val saved = RouteConfigProvider.getMultiVpnCidrHotspotPackages(application)
            uiStateFlow.update { it.copy(env = it.env.copy(multiVpnCidrHotspotPackages = saved)) }
            withContext(Dispatchers.IO) {
                com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(application, force = true)
            }
            refreshEnvironment()
        }
    }

    fun setMultiVpnCidrOverride(
        packageName: String,
        extraCidrs: List<String>,
        excludeCidrs: List<String>
    ) {
        scope.launch {
            val current = RouteConfigProvider.getMultiVpnCidrOverrides(application).toMutableMap()
            val cfg = com.multiroute.util.VpnIntranetPassthroughPolicy.CidrOverrideConfig(
                extraCidrs = extraCidrs,
                excludeCidrs = excludeCidrs
            )
            if (cfg.isEmpty) current.remove(packageName) else current[packageName] = cfg
            RouteConfigProvider.setMultiVpnCidrOverrides(application, current)
            val saved = RouteConfigProvider.getMultiVpnCidrOverrides(application)
            uiStateFlow.update { it.copy(env = it.env.copy(multiVpnCidrOverrides = saved)) }
            withContext(Dispatchers.IO) {
                SuHelper.syncAllRouteRules(application)
                if (RouteConfigProvider.getMultiVpnCidrHotspotPackages(application).isNotEmpty()) {
                    com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(application, force = true)
                }
            }
            refreshEnvironment()
        }
    }

    fun setVpnHideEnabled(enabled: Boolean) {
        scope.launch {
            RouteConfigProvider.setVpnHideEnabled(application, enabled)
            uiStateFlow.update { it.copy(env = it.env.copy(isVpnHideEnabled = enabled)) }
            withContext(Dispatchers.IO) { SuHelper.syncVpnHideConfig(application) }
            refreshEnvironment()
        }
    }

    fun setVpnHidePackages(packages: Set<String>) {
        scope.launch {
            RouteConfigProvider.setVpnHidePackages(application, packages)
            val saved = RouteConfigProvider.getVpnHidePackages(application)
            uiStateFlow.update { it.copy(env = it.env.copy(vpnHidePackages = saved)) }
            withContext(Dispatchers.IO) { SuHelper.syncVpnHideConfig(application) }
            refreshEnvironment()
        }
    }

    suspend fun observeChannelHealth() {
        while (currentCoroutineContext().isActive &&
            RouteConfigProvider.isChannelHealthAutoProbeEnabled(application)
        ) {
            val channels = uiStateFlow.value.channelProbe.channels
            if (channels.isNotEmpty() && !uiStateFlow.value.channelProbe.isProbingHealth) {
                runChannelsHealthProbe(channels)
            }
            delay(12_000L)
        }
    }

    fun probeChannelsHealthNow() {
        if (uiStateFlow.value.channelProbe.isProbingHealth) return
        scope.launch {
            val currentChannels = uiStateFlow.value.channelProbe.channels.ifEmpty {
                withContext(Dispatchers.IO) { NetworkUtils.getActiveChannels(application) }
            }
            runChannelsHealthProbe(currentChannels)
        }
    }

    fun probeSingleChannelDns(channel: NetworkChannel) {
        if (channel.isHotspot || channel.id in uiStateFlow.value.channelProbe.probingDnsChannelIds) return
        scope.launch {
            uiStateFlow.update { state ->
                state.copy(
                    channelProbe = state.channelProbe.copy(
                        probingDnsChannelIds = state.channelProbe.probingDnsChannelIds + channel.id
                    )
                )
            }
            try {
                val snapshot = uiStateFlow.value
                val channels = snapshot.channels
                val defaultChannel = channels.firstOrNull { it.isDefault }
                val defaultEgressIp = defaultChannel?.let { channelDnsFlow.value[it.id]?.primaryEgressIp }
                val isDnsFollows = snapshot.isDnsFollowsChannel
                val ipv6Caps = snapshot.diagnosticInfo?.ipv6Capabilities ?: Ipv6KernelCapabilities()

                val result = ChannelDnsProber.probeChannel(
                    context = application,
                    channel = channel,
                    defaultChannel = defaultChannel,
                    defaultChannelEgressIp = defaultEgressIp,
                    isDnsFollowsChannel = isDnsFollows,
                    ipv6Capabilities = ipv6Caps
                )

                val defaultHasV6 = defaultChannel?.dnsServers?.any { ':' in it } == true
                channelDnsFlow.update { current ->
                    val updated = current.toMutableMap()
                    updated[channel.id] = result
                    if (channel.isDefault) {
                        val newDefaultEgress = result.primaryEgressIp
                        val channelMap = channels.associateBy { it.id }
                        for ((id, existing) in current) {
                            if (id == channel.id) continue
                            val ch = channelMap[id] ?: continue
                            updated[id] = ChannelDnsAnalyzer.refreshCrossChannelFindings(
                                result = existing,
                                isDefaultChannel = ch.isDefault,
                                isVpnChannel = ch.isVpn,
                                isDnsFollowsChannel = isDnsFollows,
                                ipv6Capabilities = ipv6Caps,
                                defaultChannelHasIpv6Dns = defaultHasV6,
                                defaultChannelEgressIp = newDefaultEgress
                            )
                        }
                    }
                    updated
                }
            } finally {
                uiStateFlow.update { state ->
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            probingDnsChannelIds = state.channelProbe.probingDnsChannelIds - channel.id
                        )
                    )
                }
            }
        }
    }

    fun probeSingleChannelHealth(channel: NetworkChannel) {
        if (channel.isHotspot || uiStateFlow.value.channelProbe.isProbingHealth) return
        scope.launch {
            uiStateFlow.update { state ->
                state.copy(
                    channelProbe = state.channelProbe.copy(
                        isProbingHealth = true,
                        probingHealthChannelIds = state.channelProbe.probingHealthChannelIds + channel.id
                    )
                )
            }
            try {
                val res = NetworkUtils.probeSingleChannelHealth(application, channel)
                healthTracker.recordSample(
                    channelId = channel.id,
                    interfaceName = channel.interfaceName,
                    rttMs = res.rttMs,
                    succeeded = res.reachable
                )
                channelHealthFlow.value = healthTracker.snapshot()
            } finally {
                uiStateFlow.update { state ->
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            isProbingHealth = false,
                            probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channel.id
                        )
                    )
                }
            }
        }
    }

    private suspend fun runChannelsHealthProbe(channels: List<NetworkChannel>) {
        val probeable = channels.filterNot { it.isHotspot }
        if (probeable.isEmpty()) return
        val probeIds = probeable.map { it.id }.toSet()
        uiStateFlow.update {
            it.copy(
                channelProbe = it.channelProbe.copy(
                    isProbingHealth = true,
                    probingHealthChannelIds = probeIds
                )
            )
        }
        try {
            NetworkUtils.probeChannelsHealth(application, probeable) { channelId, iface, res ->
                healthTracker.recordSample(
                    channelId = channelId,
                    interfaceName = iface,
                    rttMs = res.rttMs,
                    succeeded = res.reachable
                )
                channelHealthFlow.value = healthTracker.snapshot()
                uiStateFlow.update { state ->
                    state.copy(
                        channelProbe = state.channelProbe.copy(
                            probingHealthChannelIds = state.channelProbe.probingHealthChannelIds - channelId
                        )
                    )
                }
            }
            healthTracker.retainChannels(channels.map { it.id }.toSet())
            channelHealthFlow.value = healthTracker.snapshot()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            uiStateFlow.update {
                it.copy(
                    channelProbe = it.channelProbe.copy(
                        isProbingHealth = false,
                        probingHealthChannelIds = emptySet()
                    )
                )
            }
        }
    }

    fun setChannelBackup(sourceChannelId: String, backupChannelId: String?) {
        val ok = RouteConfigProvider.setChannelBackup(application, sourceChannelId, backupChannelId)
        if (!ok) {
            uiStateFlow.update {
                it.copy(snackBarMessage = application.getString(R.string.channel_backup_cycle_error))
            }
            return
        }
        val updatedMap = RouteConfigProvider.getChannelBackupMap(application)
        uiStateFlow.update {
            it.copy(
                channelProbe = it.channelProbe.copy(channelBackups = updatedMap),
                snackBarMessage = application.getString(R.string.channel_backup_saved)
            )
        }
        scope.launch {
            withContext(Dispatchers.IO) { SuHelper.syncAllRouteRules(application) }
        }
    }

    fun toggleKeepSlaveWifiScreenOff() {
        scope.launch {
            val next = !uiStateFlow.value.env.isKeepSlaveWifiScreenOff
            RouteConfigProvider.setKeepSlaveWifiScreenOffByUser(application, next)
            SuHelper.setKeepSlaveWifiScreenOff(application, next)
            uiStateFlow.update {
                it.copy(
                    env = it.env.copy(isKeepSlaveWifiScreenOff = next),
                    snackBarMessage = application.getString(if (next) R.string.vm_keep_on else R.string.vm_keep_off)
                )
            }
            refreshEnvironment()
        }
    }

    fun toggleMobileDataAlwaysOn() {
        if (!uiStateFlow.value.env.supportsCellularData) return
        scope.launch {
            val current = uiStateFlow.value.env.isMobileDataAlwaysOn
            val success = if (current) {
                SuHelper.disableMobileDataAlwaysOn(application)
            } else {
                SuHelper.enableMobileDataAlwaysOn(application)
            }
            if (success) {
                refreshEnvironment()
                uiStateFlow.update {
                    it.copy(
                        snackBarMessage = application.getString(if (!current) R.string.vm_cellular_on else R.string.vm_cellular_off)
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ Cellular Control

    suspend fun refreshCellularControlState() {
        if (cellularControlStateFlow.value.isBusy) return
        try {
            val running = DualSimController.detailedStatus()
            val mode = running.configuredMode
            var subscriptions = CellularSubscriptions.read(application)
            if (DualSimController.recoverRunningDaemonIfOffline(application, mode, subscriptions)) {
                CellularSubscriptions.invalidate()
                subscriptions = CellularSubscriptions.read(application)
            }
            val latestStatus = if (mode != 0) DualSimController.detailedStatus() else running
            val autoStart = RouteConfigProvider.isSecondaryCellularAutoStartEnabled(application)
            val savedPreferred = RouteConfigProvider.getSecondaryCellularPreferredMode(application)
            val current = cellularControlStateFlow.value
            if (current.isBusy) return
            cellularControlStateFlow.value = current.copy(
                mode = latestStatus.configuredMode,
                effectiveMode = latestStatus.effectiveMode,
                subscriptions = subscriptions,
                preferredMode = if (latestStatus.configuredMode != 0) latestStatus.configuredMode else savedPreferred,
                autoStartOnBoot = autoStart,
                isLoaded = true,
                inventoryError = CellularSubscriptions.lastError
            )
            if (subscriptions != current.subscriptions) refreshEnvironment()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            val current = cellularControlStateFlow.value
            cellularControlStateFlow.value = current.copy(
                isLoaded = true,
                inventoryError = CellularSubscriptions.lastError
            )
        }
    }

    fun reloadCellularPreferences() {
        val autoStart = RouteConfigProvider.isSecondaryCellularAutoStartEnabled(application)
        val savedPreferred = RouteConfigProvider.getSecondaryCellularPreferredMode(application)
        cellularControlStateFlow.update { current ->
            current.copy(
                autoStartOnBoot = autoStart,
                preferredMode = if (current.mode == 0) savedPreferred else current.preferredMode
            )
        }
    }

    fun setCellularDetailsExpanded(expanded: Boolean) {
        cellularControlStateFlow.update { it.copy(detailsExpanded = expanded) }
    }

    fun setCellularAutoStartOnBoot(enabled: Boolean) {
        RouteConfigProvider.setSecondaryCellularAutoStartEnabled(application, enabled)
        cellularControlStateFlow.update { it.copy(autoStartOnBoot = enabled) }
        scope.launch(Dispatchers.IO) {
            DualSimController.syncBootAutoStartScript(application)
        }
    }

    fun setCellularPreferredMode(mode: Int) {
        if (mode !in 1..3) return
        val current = cellularControlStateFlow.value
        if (current.mode != 0 || current.isBusy) return
        RouteConfigProvider.setSecondaryCellularPreferredMode(application, mode)
        cellularControlStateFlow.update { it.copy(preferredMode = mode) }
        scope.launch(Dispatchers.IO) {
            DualSimController.syncBootAutoStartScript(application)
        }
    }

    fun selectCellularMode(mode: Int) {
        val current = cellularControlStateFlow.value
        if (mode !in 0..3 || current.isBusy) return
        if (mode != 0 && (current.subscriptions.size != 2 ||
                current.subscriptions.singleOrNull { !it.isDefault } == null)) return

        cellularControlStateFlow.update { it.copy(isBusy = true, hasFailed = false) }
        scope.launch {
            try {
                val succeeded = DualSimController.select(application, mode)
                val actual = DualSimController.detailedStatus()
                val actualMode = actual.configuredMode
                if (actualMode in 1..3) {
                    RouteConfigProvider.setSecondaryCellularPreferredMode(application, actualMode)
                    DualSimController.syncBootAutoStartScript(application)
                }
                cellularControlStateFlow.update { latest ->
                    latest.copy(
                        mode = actualMode,
                        effectiveMode = actual.effectiveMode,
                        preferredMode = if (actualMode != 0) actualMode else latest.preferredMode,
                        hasFailed = !succeeded,
                        isLoaded = true
                    )
                }
                refreshEnvironment()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cellularControlStateFlow.update { it.copy(hasFailed = true) }
            } finally {
                cellularControlStateFlow.update { it.copy(isBusy = false) }
            }
        }
    }
}

internal fun buildForegroundCapabilityKey(
    hasWifi: Boolean,
    hasCellular: Boolean,
    hasVpn: Boolean,
    hasInternet: Boolean,
    isValidated: Boolean,
    isNotRestricted: Boolean,
    rawSsid: String?
): String {
    val ssid = if (hasWifi) {
        rawSsid?.trim()?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }.orEmpty()
    } else {
        ""
    }
    return "$hasWifi|$hasCellular|$hasVpn|$hasInternet|$isValidated|$isNotRestricted|$ssid"
}

internal fun buildForegroundLinkKey(
    iface: String?,
    addresses: List<String>,
    hasDefaultRoute: Boolean,
    dnsServers: List<String>
): String = buildString {
    append(iface.orEmpty())
    append('|')
    append(addresses.sorted().joinToString(","))
    append('|')
    append(hasDefaultRoute)
    append('|')
    append(dnsServers.sorted().joinToString(","))
}

internal fun buildVpnTopologyFingerprint(channels: Collection<NetworkChannel>): Set<String> =
    channels.asSequence()
        .filter { it.isVpn }
        .map { ch ->
            buildString {
                append(ch.interfaceName).append('|')
                append(ch.interfaceIndex).append('|')
                append(ch.vpnOwnerUid).append('|')
                append(ch.vpnOwnerPackage.orEmpty()).append('|')
                append(ch.allIpAddresses.sorted().joinToString(",")).append('|')
                append(ch.vpnRoutePrefixes.sorted().joinToString(",")).append('|')
                append(ch.dnsServers.sorted().joinToString(","))
            }
        }
        .toSet()
