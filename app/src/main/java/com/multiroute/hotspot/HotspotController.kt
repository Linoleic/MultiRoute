package com.multiroute.hotspot

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.multiroute.R
import com.multiroute.model.NetworkChannel
import com.multiroute.util.SuHelper
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates SoftAP configuration, tethering toggles, connected client discovery,
 * per-client blocking/routing, whole-hotspot VPN sharing, traffic accounting, client isolation,
 * and optional fixed TTL.
 */
internal class HotspotController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val channelsProvider: () -> List<NetworkChannel>,
    private val onEnvironmentChanged: () -> Unit
) {
    companion object {
        private const val MARKER_TETHER_START = "__MR_TETHER_START__"
        private const val MARKER_CAPS_START = "__MR_CAPS_START__"
        private const val MARKER_ADDR_START = "__MR_ADDR_START__"
        private const val MARKER_LEASES_START = "__MR_LEASES_START__"
        private const val MARKER_NETDEV_START = "__MR_NETDEV_START__"
        private const val MARKER_TTL_START = "__MR_TTL_START__"
        private const val MARKER_WIFI_CAPS_START = "__MR_WIFI_CAPS_START__"
        private const val MARKER_STATS_START = "__MR_STATS_START__"

        suspend fun setTetheringEnabledHeadless(
            context: Context,
            type: TetherType,
            enabled: Boolean
        ): Result<Unit> = withContext(Dispatchers.IO) {
            val action = if (enabled) "start-tethering" else "stop-tethering"
            val result = runHotspotBridge(context.applicationContext, action, type.wireName, timeoutSeconds = 12)
            result.exceptionOrNull()?.let { return@withContext Result.failure(it) }
            val deadline = SystemClock.elapsedRealtime() + 2_500
            do {
                val lines = SuHelper.executeShellWithOutput("/system/bin/dumpsys tethering", timeoutSeconds = 2)
                if (HotspotClientParser.tetheringActive(lines, type) == enabled) {
                    return@withContext Result.success(Unit)
                }
                delay(200)
            } while (SystemClock.elapsedRealtime() < deadline)
            Result.failure(IllegalStateException("tethering_state_unconfirmed"))
        }

        internal fun runHotspotBridge(
            context: Context,
            vararg args: String,
            timeoutSeconds: Long
        ): Result<List<String>> {
            val apkPath = context.applicationInfo.sourceDir
            if (apkPath.contains('\'')) {
                return Result.failure(IllegalStateException("Unsupported APK path"))
            }
            val escapedArgs = args.joinToString(" ") { arg ->
                "'" + arg.replace("'", "'\"'\"'") + "'"
            }
            val cmd = "/system/bin/env CLASSPATH='$apkPath' /system/bin/app_process /system/bin " +
                "com.multiroute.hotspot.HotspotBridge $escapedArgs 2>&1"
            val lines = runCatching {
                SuHelper.executeShellWithOutput(cmd, timeoutSeconds = timeoutSeconds)
            }.getOrElse { t ->
                return Result.failure(t)
            }
            return HotspotBridgeOutputParser.parse(args, lines)
        }
    }

    @Volatile
    private var cachedChannelCaps: SoftApCapabilities? = null

    private val _state = MutableStateFlow(
        HotspotManagementState(
            savedPolicies = HotspotPolicyStore.loadPolicies(application),
            settings = HotspotPolicyStore.loadSettings(application)
        )
    )
    val state: StateFlow<HotspotManagementState> = _state.asStateFlow()

    private val refreshMutex = Mutex()

    private var lastTotalSampleAtMs = 0L
    private var lastTotalRxBytes = 0L
    private var lastTotalTxBytes = 0L
    private var lastClientSampleAtMs = 0L
    private val lastClientBytes = mutableMapOf<String, Pair<Long, Long>>()

    fun refresh(includeConfig: Boolean = false) {
        scope.launch {
            refreshInternal(includeConfig = includeConfig)
        }
    }

    suspend fun refreshInternal(includeConfig: Boolean = false) = refreshMutex.withLock {
        _state.update { it.copy(isRefreshing = true, errorMessage = null) }
        val savedPolicies = HotspotPolicyStore.loadPolicies(application)
        val settings = HotspotPolicyStore.loadSettings(application)
        val nowMs = SystemClock.elapsedRealtime()

        val ttlProbedAlready = HotspotPolicyReconciler.isTtlProbed()
        val fetchWifiCaps = includeConfig || cachedChannelCaps == null
        val snapshot = withContext(Dispatchers.IO) {
            val baseCmd = buildString {
                append("echo $MARKER_TETHER_START; /system/bin/dumpsys tethering 2>/dev/null; ")
                append("echo $MARKER_CAPS_START; /system/bin/cmd wifi get-softap-supported-features 2>/dev/null; ")
                append("echo $MARKER_ADDR_START; /system/bin/ip -o -4 addr show 2>/dev/null; ")
                append("echo $MARKER_LEASES_START; cat /data/misc/dhcp/dnsmasq.leases 2>/dev/null || true; ")
                append("echo $MARKER_NETDEV_START; cat /proc/net/dev 2>/dev/null || true")
                if (!ttlProbedAlready) {
                    append("; echo $MARKER_TTL_START; cat /proc/net/ip_tables_targets 2>/dev/null || true")
                }
                if (fetchWifiCaps) {
                    append("; echo $MARKER_WIFI_CAPS_START; /system/bin/dumpsys wifi 2>/dev/null | /system/bin/grep -E 'mCurrentSoftApCapability|mSoftApCountryCode|mCurrentSoftApInfoMap' 2>/dev/null || true")
                }
            }
            val baseLines = runCatching {
                SuHelper.executeShellWithOutput(baseCmd, timeoutSeconds = 8)
            }.getOrDefault(emptyList())

            val tetherLines = HotspotPolicyReconciler.sectionLines(baseLines, MARKER_TETHER_START, MARKER_CAPS_START)
            val capsLines = HotspotPolicyReconciler.sectionLines(baseLines, MARKER_CAPS_START, MARKER_ADDR_START)
            val addrLines = HotspotPolicyReconciler.sectionLines(baseLines, MARKER_ADDR_START, MARKER_LEASES_START)
            val leaseFileLines = HotspotPolicyReconciler.sectionLines(baseLines, MARKER_LEASES_START, MARKER_NETDEV_START)
            val netDevEndMarker = when {
                !ttlProbedAlready -> MARKER_TTL_START
                fetchWifiCaps -> MARKER_WIFI_CAPS_START
                else -> null
            }
            val netDevLines = HotspotPolicyReconciler.sectionLines(
                baseLines,
                MARKER_NETDEV_START,
                netDevEndMarker
            )
            if (!ttlProbedAlready) {
                val ttlLines = HotspotPolicyReconciler.sectionLines(
                    baseLines,
                    MARKER_TTL_START,
                    if (fetchWifiCaps) MARKER_WIFI_CAPS_START else null
                )
                HotspotPolicyReconciler.updateTtlSupported(HotspotTrafficParser.parseTtlTargetSupported(ttlLines))
            }

            val baseCaps = HotspotClientParser.parseSoftApCapabilities(capsLines)
            val wifiCapsLines = if (fetchWifiCaps) {
                HotspotPolicyReconciler.sectionLines(baseLines, MARKER_WIFI_CAPS_START, null)
            } else {
                emptyList()
            }
            val capabilities = if (fetchWifiCaps && wifiCapsLines.isNotEmpty()) {
                HotspotClientParser.parseSoftApCapabilityChannels(wifiCapsLines, baseCaps).also {
                    cachedChannelCaps = it
                }
            } else {
                val cached = cachedChannelCaps
                if (cached != null) {
                    baseCaps.copy(
                        supportedChannels24g = cached.supportedChannels24g,
                        supportedChannels5g = cached.supportedChannels5g,
                        supportedChannels6g = cached.supportedChannels6g,
                        countryCode = cached.countryCode
                    )
                } else {
                    baseCaps
                }
            }

            val tetheredInterfaces = HotspotClientParser.parseTetheredInterfaces(tetherLines, addrLines)
            val bpfOffloadEnabled = HotspotClientParser.parseBpfOffloadEnabled(tetherLines)
            val leases = HotspotClientParser.parseDhcpLeases(tetherLines + leaseFileLines)
            val ifaceTraffic = HotspotTrafficParser.parseInterfaceTraffic(
                netDevLines,
                tetheredInterfaces.mapTo(mutableSetOf()) { it.iface }
            )

            var rawStatsLines: List<String> = emptyList()
            val radioInfoByIface = linkedMapOf<String, List<SoftApRadioInfo>>()
            val clients = if (tetheredInterfaces.isNotEmpty()) {
                val clientCmd = buildString {
                    tetheredInterfaces.forEach { entry ->
                        val safeIface = entry.iface
                        append("echo ${HotspotPolicyReconciler.MARKER_NEIGH_PREFIX}$safeIface; ")
                        append("/system/bin/ip -4 neigh show dev $safeIface 2>/dev/null; ")
                        append("/system/bin/ip -6 neigh show dev $safeIface 2>/dev/null; ")
                        if (entry.type == TetherType.WIFI) {
                            append("echo ${HotspotPolicyReconciler.MARKER_IW_PREFIX}$safeIface; ")
                            append("if [ -x /system/bin/iw ]; then /system/bin/iw dev $safeIface station dump 2>/dev/null; fi; ")
                            append("echo ${HotspotPolicyReconciler.MARKER_IW_INFO_PREFIX}$safeIface; ")
                            append("if [ -x /system/bin/iw ]; then ")
                            append("if [ -d /sys/class/net/$safeIface/brif ]; then ")
                            append("for m in /sys/class/net/$safeIface/brif/*; do [ -e \"\$m\" ] && /system/bin/iw dev \"\${m##*/}\" info 2>/dev/null; done; ")
                            append("else /system/bin/iw dev $safeIface info 2>/dev/null; fi; ")
                            append("fi; ")
                        }
                    }
                    if (settings.clientStatsEnabled) {
                        append("echo $MARKER_STATS_START; ")
                        append(HotspotPolicyRuleBuilder.buildStatsReadCommand())
                    }
                }
                val clientLines = runCatching {
                    SuHelper.executeShellWithOutput(clientCmd, timeoutSeconds = 5)
                }.getOrDefault(emptyList())
                val statsMarkerIdx = clientLines.indexOfFirst { it.trim() == MARKER_STATS_START }
                val discoveryLines = if (statsMarkerIdx >= 0) clientLines.subList(0, statsMarkerIdx) else clientLines
                if (statsMarkerIdx >= 0 && statsMarkerIdx + 1 < clientLines.size) {
                    rawStatsLines = clientLines.subList(statsMarkerIdx + 1, clientLines.size)
                }
                parseRadioInfoSections(discoveryLines, tetheredInterfaces, wifiCapsLines, radioInfoByIface)
                HotspotPolicyReconciler.buildMergedClients(tetheredInterfaces, discoveryLines, leases)
            } else {
                emptyList()
            }

            val softApConfig = if (includeConfig || _state.value.softApConfig == null) {
                fetchSoftApConfig()
            } else {
                _state.value.softApConfig
            }

            RefreshSnapshot(
                tetheredInterfaces = tetheredInterfaces,
                radioInfoByIface = radioInfoByIface,
                bpfOffloadEnabled = bpfOffloadEnabled,
                capabilities = capabilities,
                clients = clients,
                softApConfig = softApConfig,
                totalRxBytes = ifaceTraffic.first,
                totalTxBytes = ifaceTraffic.second,
                rawStatsLines = rawStatsLines
            )
        }

        val wifiActive = snapshot.tetheredInterfaces.any { it.type == TetherType.WIFI }
        val usbActive = snapshot.tetheredInterfaces.any { it.type == TetherType.USB }

        val (totalRxSpeed, totalTxSpeed) = computeTotalSpeeds(
            rxBytes = snapshot.totalRxBytes,
            txBytes = snapshot.totalTxBytes,
            hasTethered = snapshot.tetheredInterfaces.isNotEmpty(),
            nowMs = nowMs
        )

        val clientTrafficMap = if (settings.clientStatsEnabled && snapshot.clients.isNotEmpty()) {
            computeClientTraffic(snapshot.clients, snapshot.rawStatsLines, nowMs)
        } else {
            lastClientSampleAtMs = 0L
            lastClientBytes.clear()
            emptyMap()
        }

        _state.update {
            it.copy(
                tetheredInterfaces = snapshot.tetheredInterfaces,
                radioInfoByIface = snapshot.radioInfoByIface,
                wifiTetheringActive = wifiActive,
                usbTetheringActive = usbActive,
                bpfOffloadEnabled = snapshot.bpfOffloadEnabled,
                softApConfig = snapshot.softApConfig,
                softApCapabilities = snapshot.capabilities,
                clients = snapshot.clients,
                savedPolicies = savedPolicies,
                settings = settings,
                ttlTargetSupported = HotspotPolicyReconciler.isTtlTargetSupportedCached(),
                clientTraffic = clientTrafficMap,
                totalRxBytes = snapshot.totalRxBytes,
                totalTxBytes = snapshot.totalTxBytes,
                totalRxSpeedBps = totalRxSpeed,
                totalTxSpeedBps = totalTxSpeed,
                isRefreshing = false
            )
        }

        reconcileClientPolicies(
            tetheredInterfaces = snapshot.tetheredInterfaces,
            clients = snapshot.clients,
            policies = savedPolicies,
            settings = settings,
            force = false
        )
        reconcileStatsChain(
            clients = if (snapshot.tetheredInterfaces.isNotEmpty()) snapshot.clients else emptyList(),
            enabled = settings.clientStatsEnabled,
            force = false
        )
    }

    fun setTetheringEnabled(type: TetherType, enabled: Boolean) {
        scope.launch {
            _state.update {
                it.copy(
                    isTogglingWifi = if (type == TetherType.WIFI) true else it.isTogglingWifi,
                    isTogglingUsb = if (type == TetherType.USB) true else it.isTogglingUsb,
                    errorMessage = null,
                    statusMessage = null
                )
            }
            val action = if (enabled) "start-tethering" else "stop-tethering"
            val result = withContext(Dispatchers.IO) {
                runHotspotBridge(action, type.wireName, timeoutSeconds = 12)
            }
            val rawErr = result.exceptionOrNull()?.message
            val errKey = mapBridgeErrorKey(rawErr)
            val (statusMsg, errorMsg) = when {
                enabled && errKey == "already_active" ->
                    application.getString(R.string.hotspot_err_already_active) to null
                rawErr != null -> null to localizedBridgeError(errKey, rawErr)
                else -> null to null
            }
            _state.update {
                it.copy(
                    isTogglingWifi = if (type == TetherType.WIFI) false else it.isTogglingWifi,
                    isTogglingUsb = if (type == TetherType.USB) false else it.isTogglingUsb,
                    statusMessage = statusMsg,
                    errorMessage = errorMsg
                )
            }
            DualWifiManager.refreshConnectionState(application)
            onEnvironmentChanged()
            refreshInternal(includeConfig = false)
        }
    }

    fun saveSoftApConfig(config: SoftApConfig, restartIfActive: Boolean = false) {
        scope.launch {
            val validationError = HotspotClientParser.validateSoftApConfig(config)
            if (validationError != null) {
                val msg = when (validationError) {
                    "invalid_ssid_length" -> application.getString(R.string.hotspot_err_invalid_ssid)
                    "invalid_passphrase_length" -> application.getString(R.string.hotspot_err_invalid_passphrase)
                    "invalid_shutdown_timeout" -> application.getString(R.string.hotspot_err_invalid_timeout)
                    "invalid_channel" -> application.getString(R.string.hotspot_err_invalid_channel)
                    else -> application.getString(R.string.hotspot_err_invalid_config)
                }
                _state.update { it.copy(errorMessage = msg) }
                return@launch
            }

            _state.update { it.copy(isSavingConfig = true, errorMessage = null, statusMessage = null) }
            val result = withContext(Dispatchers.IO) {
                val json = HotspotClientParser.encodeSoftApConfigJson(config)
                val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                runHotspotBridge("set-config", b64, timeoutSeconds = 8)
            }
            if (result.isSuccess) {
                val shouldRestart = restartIfActive &&
                    (_state.value.wifiTetheringActive || DualWifiManager.status.value.isHotspotEnabled)
                var restartErr: String? = null
                if (shouldRestart) {
                    val restartRes = withContext(Dispatchers.IO) {
                        val stopRes = runHotspotBridge("stop-tethering", TetherType.WIFI.wireName, timeoutSeconds = 10)
                        if (stopRes.isFailure) return@withContext stopRes
                        delay(800L)
                        runHotspotBridge("start-tethering", TetherType.WIFI.wireName, timeoutSeconds = 12)
                    }
                    if (restartRes.isFailure) {
                        val raw = restartRes.exceptionOrNull()?.message
                        restartErr = raw?.let { localizedBridgeError(mapBridgeErrorKey(it), it) }
                            ?: application.getString(R.string.hotspot_err_timeout)
                    }
                    DualWifiManager.refreshConnectionState(application)
                    onEnvironmentChanged()
                }
                val refreshedConfig = withContext(Dispatchers.IO) { fetchSoftApConfig() } ?: config
                _state.update {
                    it.copy(
                        isSavingConfig = false,
                        softApConfig = refreshedConfig,
                        statusMessage = if (restartErr == null) {
                            application.getString(
                                if (shouldRestart) R.string.hotspot_config_saved_restarted_hint
                                else R.string.hotspot_config_saved_hint
                            )
                        } else null,
                        errorMessage = restartErr
                    )
                }
                if (shouldRestart) {
                    refreshInternal(includeConfig = false)
                }
            } else {
                _state.update {
                    it.copy(
                        isSavingConfig = false,
                        errorMessage = result.exceptionOrNull()?.message
                            ?: application.getString(R.string.hotspot_err_save_failed)
                    )
                }
            }
        }
    }

    fun setVpnShareTarget(vpnIface: String) {
        updateSettingsAndApply { it.copy(vpnShareTarget = vpnIface.trim()) }
    }

    fun setVpnKillSwitchEnabled(enabled: Boolean) {
        updateSettingsAndApply { it.copy(vpnKillSwitchEnabled = enabled) }
    }

    fun setClientStatsEnabled(enabled: Boolean) {
        scope.launch {
            val updated = _state.value.settings.copy(clientStatsEnabled = enabled)
            HotspotPolicyStore.saveSettings(application, updated)
            _state.update { it.copy(settings = updated) }
            val current = _state.value
            reconcileClientPolicies(
                tetheredInterfaces = current.tetheredInterfaces,
                clients = current.clients,
                policies = current.savedPolicies,
                settings = updated,
                force = true
            )
            reconcileStatsChain(
                clients = if (current.tetheredInterfaces.isNotEmpty()) current.clients else emptyList(),
                enabled = enabled,
                force = true
            )
            if (enabled) {
                refreshInternal(includeConfig = false)
            } else {
                lastClientSampleAtMs = 0L
                lastClientBytes.clear()
                _state.update { it.copy(clientTraffic = emptyMap()) }
            }
        }
    }

    fun resetClientStats() {
        scope.launch {
            withContext(Dispatchers.IO) {
                SuHelper.executeCommand(HotspotPolicyRuleBuilder.buildStatsResetCommand())
            }
            lastClientSampleAtMs = 0L
            lastClientBytes.clear()
            _state.update { it.copy(clientTraffic = emptyMap()) }
            refreshInternal(includeConfig = false)
        }
    }

    fun setFixedTtl(enabled: Boolean, value: Int = 64) {
        updateSettingsAndApply {
            it.copy(
                fixedTtlEnabled = enabled && HotspotPolicyReconciler.isTtlTargetSupportedCached(),
                fixedTtlValue = value.coerceIn(1, 255)
            )
        }
    }

    fun setClientIsolationEnabled(enabled: Boolean) {
        updateSettingsAndApply { it.copy(clientIsolationEnabled = enabled) }
    }

    fun setIpMode(mode: HotspotIpMode) {
        updateSettingsAndApply { it.copy(ipMode = mode) }
    }

    fun setClientBlocked(mac: String, blocked: Boolean) {
        updatePolicyAndApply(mac) { it.copy(blocked = blocked) }
    }

    fun setClientRouteTarget(mac: String, target: String) {
        updatePolicyAndApply(mac) { it.copy(routeTarget = target.ifBlank { "default" }) }
    }

    fun setClientAlias(mac: String, alias: String) {
        val updated = HotspotPolicyStore.updatePolicy(application, mac) { it.copy(alias = alias.trim()) }
        _state.update { it.copy(savedPolicies = updated) }
    }

    fun removePolicy(mac: String) {
        scope.launch {
            val updated = HotspotPolicyStore.removePolicy(application, mac)
            _state.update { it.copy(savedPolicies = updated) }
            val current = _state.value
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, current.settings, force = true)
        }
    }

    fun clearAllPolicies() {
        scope.launch {
            val updated = HotspotPolicyStore.clearAll(application)
            _state.update { it.copy(savedPolicies = updated) }
            val current = _state.value
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, current.settings, force = true)
        }
    }

    fun clearMessages() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    internal fun mapBridgeErrorKey(raw: String?): String? = when {
        raw == null -> null
        raw.contains("tethering_failed_code_18") -> "already_active"
        raw.contains("tethering_failed_code_3") -> "unsupported"
        raw.contains("tethering_failed_code_11") -> "entitlement"
        raw.contains("tethering_failed_code_14") -> "permission"
        raw.contains("startTethering_timeout") -> "timeout"
        raw.contains("setSoftApConfiguration_returned_false") -> "save_failed"
        else -> null
    }

    private fun localizedBridgeError(key: String?, raw: String): String = when (key) {
        "already_active" -> application.getString(R.string.hotspot_err_already_active)
        "unsupported" -> application.getString(R.string.hotspot_err_unsupported)
        "entitlement" -> application.getString(R.string.hotspot_err_entitlement)
        "permission" -> application.getString(R.string.hotspot_err_permission)
        "timeout" -> application.getString(R.string.hotspot_err_timeout)
        "save_failed" -> application.getString(R.string.hotspot_err_save_failed)
        else -> raw
    }

    private fun updateSettingsAndApply(transform: (HotspotSettings) -> HotspotSettings) {
        scope.launch {
            val updated = transform(_state.value.settings)
            HotspotPolicyStore.saveSettings(application, updated)
            _state.update { it.copy(settings = updated, errorMessage = null) }
            val current = _state.value
            reconcileClientPolicies(
                tetheredInterfaces = current.tetheredInterfaces,
                clients = current.clients,
                policies = current.savedPolicies,
                settings = updated,
                force = true
            )
            runCatching { SuHelper.publishConfiguredRouteInterfaces(application) }
        }
    }

    private fun updatePolicyAndApply(
        mac: String,
        transform: (HotspotClientPolicy) -> HotspotClientPolicy
    ) {
        scope.launch {
            val updated = HotspotPolicyStore.updatePolicy(application, mac, transform)
            _state.update { it.copy(savedPolicies = updated, errorMessage = null) }
            val current = _state.value
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, current.settings, force = true)
            runCatching { SuHelper.publishConfiguredRouteInterfaces(application) }
        }
    }

    private suspend fun reconcileClientPolicies(
        tetheredInterfaces: List<TetheredInterface>,
        clients: List<HotspotClient>,
        policies: Map<String, HotspotClientPolicy>,
        settings: HotspotSettings,
        force: Boolean
    ) {
        _state.update { it.copy(isApplyingPolicies = true) }
        val channels = channelsProvider()
        val res = HotspotPolicyReconciler.reconcilePolicies(
            tetheredInterfaces = tetheredInterfaces,
            clients = clients,
            policies = policies,
            settings = settings,
            channels = channels,
            force = force,
            vpnCidrPassthroughs = HotspotPolicyReconciler.resolveVpnCidrPassthroughSpecs(application, channels)
        )
        _state.update {
            it.copy(
                isApplyingPolicies = false,
                ttlTargetSupported = res.ttlSupported,
                activePolicyCount = if (res.ok) res.activePolicyCount else it.activePolicyCount,
                vpnShareActiveIface = if (res.ok) res.vpnShareActiveIface else it.vpnShareActiveIface,
                vpnKillSwitchActive = if (res.ok) res.vpnKillSwitchActive else it.vpnKillSwitchActive
            )
        }
    }

    private suspend fun reconcileStatsChain(
        clients: List<HotspotClient>,
        enabled: Boolean,
        force: Boolean
    ) {
        HotspotPolicyReconciler.reconcileStatsChain(clients = clients, enabled = enabled, force = force)
    }

    private fun computeTotalSpeeds(
        rxBytes: Long,
        txBytes: Long,
        hasTethered: Boolean,
        nowMs: Long
    ): Pair<Long, Long> {
        if (!hasTethered) {
            lastTotalSampleAtMs = 0L
            lastTotalRxBytes = 0L
            lastTotalTxBytes = 0L
            return 0L to 0L
        }
        val prevAt = lastTotalSampleAtMs
        val prevRx = lastTotalRxBytes
        val prevTx = lastTotalTxBytes
        lastTotalSampleAtMs = nowMs
        lastTotalRxBytes = rxBytes
        lastTotalTxBytes = txBytes
        if (prevAt <= 0L || nowMs <= prevAt || rxBytes < prevRx || txBytes < prevTx) {
            return 0L to 0L
        }
        val dtMs = nowMs - prevAt
        val rxBps = ((rxBytes - prevRx) * 1000L) / dtMs
        val txBps = ((txBytes - prevTx) * 1000L) / dtMs
        return rxBps to txBps
    }

    private fun computeClientTraffic(
        clients: List<HotspotClient>,
        rawStatsLines: List<String>,
        nowMs: Long
    ): Map<String, HotspotClientTraffic> {
        val ipToMac = buildMap {
            for (client in clients) {
                client.ipv4?.let { put(it, client.mac) }
                client.ipv6Addresses.forEach { put(it, client.mac) }
            }
        }
        val parsed = HotspotTrafficParser.parseClientStats(rawStatsLines, ipToMac)
        val prevAt = lastClientSampleAtMs
        val dtMs = if (prevAt > 0L && nowMs > prevAt) nowMs - prevAt else 0L
        val result = linkedMapOf<String, HotspotClientTraffic>()

        for (client in clients) {
            val (rx, tx) = parsed[client.mac] ?: (0L to 0L)
            val prev = lastClientBytes[client.mac]
            val rxSpeed = if (dtMs > 0L && prev != null && rx >= prev.first) {
                ((rx - prev.first) * 1000L) / dtMs
            } else 0L
            val txSpeed = if (dtMs > 0L && prev != null && tx >= prev.second) {
                ((tx - prev.second) * 1000L) / dtMs
            } else 0L
            result[client.mac] = HotspotClientTraffic(
                mac = client.mac,
                rxBytes = rx,
                txBytes = tx,
                rxSpeedBps = rxSpeed,
                txSpeedBps = txSpeed
            )
            lastClientBytes[client.mac] = rx to tx
        }
        lastClientSampleAtMs = nowMs
        return result
    }

    private fun fetchSoftApConfig(): SoftApConfig? {
        val result = runHotspotBridge("get-config", timeoutSeconds = 6)
        val line = result.getOrNull()?.firstOrNull { it.trim().startsWith("{") } ?: return null
        return HotspotClientParser.parseSoftApConfigJson(line)
    }

    private fun runHotspotBridge(vararg args: String, timeoutSeconds: Long): Result<List<String>> =
        Companion.runHotspotBridge(application, *args, timeoutSeconds = timeoutSeconds)

    private fun parseRadioInfoSections(
        discoveryLines: List<String>,
        tetheredInterfaces: List<TetheredInterface>,
        wifiCapsLines: List<String>,
        out: MutableMap<String, List<SoftApRadioInfo>>
    ) {
        val infoLinesByIface = mutableMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (line in discoveryLines) {
            when {
                line.startsWith(HotspotPolicyReconciler.MARKER_IW_INFO_PREFIX) -> {
                    val iface = line.removePrefix(HotspotPolicyReconciler.MARKER_IW_INFO_PREFIX).trim()
                    current = infoLinesByIface.getOrPut(iface) { mutableListOf() }
                }
                line.startsWith(HotspotPolicyReconciler.MARKER_NEIGH_PREFIX) ||
                    line.startsWith(HotspotPolicyReconciler.MARKER_IW_PREFIX) -> {
                    current = null
                }
                else -> current?.add(line)
            }
        }
        val wifiIfaces = tetheredInterfaces.filter { it.type == TetherType.WIFI }.map { it.iface }
        val dumpsysFallback by lazy {
            if (wifiCapsLines.isNotEmpty()) HotspotClientParser.parseDumpsysSoftApRadioInfo(wifiCapsLines)
            else emptyList()
        }
        for (iface in wifiIfaces) {
            val parsed = HotspotClientParser.parseIwDevInfo(infoLinesByIface[iface].orEmpty(), iface)
            if (parsed.isNotEmpty()) {
                out[iface] = parsed
            } else if (dumpsysFallback.isNotEmpty()) {
                out[iface] = dumpsysFallback
            }
        }
    }

    private data class RefreshSnapshot(
        val tetheredInterfaces: List<TetheredInterface>,
        val radioInfoByIface: Map<String, List<SoftApRadioInfo>>,
        val bpfOffloadEnabled: Boolean,
        val capabilities: SoftApCapabilities,
        val clients: List<HotspotClient>,
        val softApConfig: SoftApConfig?,
        val totalRxBytes: Long,
        val totalTxBytes: Long,
        val rawStatsLines: List<String>
    )
}
