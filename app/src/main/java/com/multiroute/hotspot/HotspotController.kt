package com.multiroute.hotspot

import android.app.Application
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.multiroute.R
import com.multiroute.cellular.CellularTargets
import com.multiroute.model.NetworkChannel
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * per-client blocking/routing, whole-hotspot VPN sharing, traffic accounting, and optional TTL.
 */
internal class HotspotController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val channelsProvider: () -> List<NetworkChannel>,
    private val onEnvironmentChanged: () -> Unit
) {
    companion object {
        private const val TAG = "HotspotController"
        private const val MARKER_TETHER_START = "__MR_TETHER_START__"
        private const val MARKER_CAPS_START = "__MR_CAPS_START__"
        private const val MARKER_ADDR_START = "__MR_ADDR_START__"
        private const val MARKER_LEASES_START = "__MR_LEASES_START__"
        private const val MARKER_NETDEV_START = "__MR_NETDEV_START__"
        private const val MARKER_TTL_START = "__MR_TTL_START__"
        private const val MARKER_NEIGH_PREFIX = "__MR_NEIGH__:"
        private const val MARKER_IW_PREFIX = "__MR_IW__:"
        private const val MARKER_STATS_START = "__MR_STATS_START__"
    }

    private val _state = MutableStateFlow(
        HotspotManagementState(
            savedPolicies = HotspotPolicyStore.loadPolicies(application),
            settings = HotspotPolicyStore.loadSettings(application)
        )
    )
    val state: StateFlow<HotspotManagementState> = _state.asStateFlow()

    private val refreshMutex = Mutex()
    private val policyMutex = Mutex()
    private val statsMutex = Mutex()

    private var lastAppliedSignature: String? = null
    private var lastStatsSignature: String? = null
    private var ttlProbed = false
    private var ttlSupportedCache = false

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

        val snapshot = withContext(Dispatchers.IO) {
            val baseCmd = buildString {
                append("echo $MARKER_TETHER_START; /system/bin/dumpsys tethering 2>/dev/null; ")
                append("echo $MARKER_CAPS_START; /system/bin/cmd wifi get-softap-supported-features 2>/dev/null; ")
                append("echo $MARKER_ADDR_START; /system/bin/ip -o -4 addr show 2>/dev/null; ")
                append("echo $MARKER_LEASES_START; cat /data/misc/dhcp/dnsmasq.leases 2>/dev/null || true; ")
                append("echo $MARKER_NETDEV_START; cat /proc/net/dev 2>/dev/null || true")
                if (!ttlProbed) {
                    append("; echo $MARKER_TTL_START; cat /proc/net/ip_tables_targets 2>/dev/null || true")
                }
            }
            val baseLines = runCatching {
                SuHelper.executeShellWithOutput(baseCmd, timeoutSeconds = 6)
            }.getOrDefault(emptyList())

            val tetherLines = sectionLines(baseLines, MARKER_TETHER_START, MARKER_CAPS_START)
            val capsLines = sectionLines(baseLines, MARKER_CAPS_START, MARKER_ADDR_START)
            val addrLines = sectionLines(baseLines, MARKER_ADDR_START, MARKER_LEASES_START)
            val leaseFileLines = sectionLines(baseLines, MARKER_LEASES_START, MARKER_NETDEV_START)
            val netDevLines = sectionLines(
                baseLines,
                MARKER_NETDEV_START,
                if (!ttlProbed) MARKER_TTL_START else null
            )
            if (!ttlProbed) {
                val ttlLines = sectionLines(baseLines, MARKER_TTL_START, null)
                ttlSupportedCache = HotspotTrafficParser.parseTtlTargetSupported(ttlLines)
                ttlProbed = true
            }

            val tetheredInterfaces = HotspotClientParser.parseTetheredInterfaces(tetherLines, addrLines)
            val bpfOffloadEnabled = HotspotClientParser.parseBpfOffloadEnabled(tetherLines)
            val capabilities = HotspotClientParser.parseSoftApCapabilities(capsLines)
            val leases = HotspotClientParser.parseDhcpLeases(tetherLines + leaseFileLines)
            val ifaceTraffic = HotspotTrafficParser.parseInterfaceTraffic(
                netDevLines,
                tetheredInterfaces.mapTo(mutableSetOf()) { it.iface }
            )

            var rawStatsLines: List<String> = emptyList()
            val clients = if (tetheredInterfaces.isNotEmpty()) {
                val clientCmd = buildString {
                    tetheredInterfaces.forEach { entry ->
                        val safeIface = entry.iface
                        append("echo ${MARKER_NEIGH_PREFIX}$safeIface; ")
                        append("/system/bin/ip -4 neigh show dev $safeIface 2>/dev/null; ")
                        append("/system/bin/ip -6 neigh show dev $safeIface 2>/dev/null; ")
                        if (entry.type == TetherType.WIFI) {
                            append("echo ${MARKER_IW_PREFIX}$safeIface; ")
                            append("if [ -x /system/bin/iw ]; then /system/bin/iw dev $safeIface station dump 2>/dev/null; fi; ")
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
                buildMergedClients(tetheredInterfaces, discoveryLines, leases)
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
                wifiTetheringActive = wifiActive,
                usbTetheringActive = usbActive,
                bpfOffloadEnabled = snapshot.bpfOffloadEnabled,
                softApConfig = snapshot.softApConfig,
                softApCapabilities = snapshot.capabilities,
                clients = snapshot.clients,
                savedPolicies = savedPolicies,
                settings = settings,
                ttlTargetSupported = ttlSupportedCache,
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

    fun saveSoftApConfig(config: SoftApConfig) {
        scope.launch {
            val validationError = HotspotClientParser.validateSoftApConfig(config)
            if (validationError != null) {
                val msg = when (validationError) {
                    "invalid_ssid_length" -> application.getString(R.string.hotspot_err_invalid_ssid)
                    "invalid_passphrase_length" -> application.getString(R.string.hotspot_err_invalid_passphrase)
                    "invalid_shutdown_timeout" -> application.getString(R.string.hotspot_err_invalid_timeout)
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
                val refreshedConfig = withContext(Dispatchers.IO) { fetchSoftApConfig() } ?: config
                _state.update {
                    it.copy(
                        isSavingConfig = false,
                        softApConfig = refreshedConfig,
                        statusMessage = application.getString(R.string.hotspot_config_saved_hint)
                    )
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
                fixedTtlEnabled = enabled && ttlSupportedCache,
                fixedTtlValue = value.coerceIn(1, 255)
            )
        }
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
        }
    }

    private suspend fun reconcileClientPolicies(
        tetheredInterfaces: List<TetheredInterface>,
        clients: List<HotspotClient>,
        policies: Map<String, HotspotClientPolicy>,
        settings: HotspotSettings,
        force: Boolean
    ) {
        policyMutex.withLock {
            val channels = channelsProvider()
            val blocks = mutableListOf<HotspotPolicyRuleBuilder.ClientBlockSpec>()
            val routes = mutableListOf<HotspotPolicyRuleBuilder.ClientRouteSpec>()

            val vpnShareChannel = settings.vpnShareTarget.takeIf { it.isNotBlank() }?.let { target ->
                channels.firstOrNull { ch ->
                    (ch.isVpn || RouteRuleBuilder.isTunnelInterface(ch.interfaceName)) &&
                        (ch.interfaceName.equals(target, ignoreCase = true) || ch.id.equals(target, ignoreCase = true))
                }
            }
            val vpnShareSpec = if (tetheredInterfaces.isNotEmpty() && vpnShareChannel != null) {
                HotspotPolicyRuleBuilder.VpnShareSpec(
                    vpnIface = vpnShareChannel.interfaceName,
                    vpnDnsIpv4 = vpnShareChannel.dnsServers.firstOrNull { RouteRuleBuilder.isValidPrefix("$it/32") }
                )
            } else {
                null
            }

            if (tetheredInterfaces.isNotEmpty()) {
                val clientsByMac = clients.associateBy { it.mac }
                for ((mac, policy) in policies) {
                    val client = clientsByMac[mac] ?: continue
                    if (policy.blocked) {
                        blocks += HotspotPolicyRuleBuilder.ClientBlockSpec(
                            mac = mac,
                            downstreamIface = client.iface
                        )
                        continue
                    }
                    val resolved = resolveTargetInterface(policy.routeTarget, channels)
                    val ipv4 = client.ipv4
                    if (resolved != null && !ipv4.isNullOrBlank()) {
                        routes += HotspotPolicyRuleBuilder.ClientRouteSpec(
                            mac = mac,
                            ipv4 = ipv4,
                            downstreamIface = client.iface,
                            targetIface = resolved.iface,
                            blockIpv6Leak = resolved.isVpn || vpnShareSpec != null,
                            isVpnTarget = resolved.isVpn,
                            vpnDnsIpv4 = resolved.ipv4Dns
                        )
                    }
                }
            }

            val effectiveTtl = if (settings.fixedTtlEnabled && ttlSupportedCache && tetheredInterfaces.isNotEmpty()) {
                settings.fixedTtlValue.coerceIn(1, 255)
            } else {
                null
            }

            val signature = buildString {
                append(tetheredInterfaces.joinToString(",") { "${it.iface}:${it.ipv4Subnet.orEmpty()}" })
                append("|V:")
                append(vpnShareSpec?.let { "${it.vpnIface}:${it.vpnDnsIpv4.orEmpty()}" }.orEmpty())
                append("|S:").append(settings.clientStatsEnabled)
                append("|T:").append(effectiveTtl ?: 0)
                append("|B:")
                append(blocks.joinToString(",") { "${it.mac}@${it.downstreamIface}" })
                append("|R:")
                append(routes.joinToString(",") { "${it.mac}@${it.downstreamIface}=${it.ipv4}->${it.targetIface}:${it.isVpnTarget}" })
            }
            val activeCount = blocks.size + routes.size +
                (if (vpnShareSpec != null) 1 else 0) +
                (if (effectiveTtl != null) 1 else 0)

            if (!force && signature == lastAppliedSignature) {
                _state.update {
                    it.copy(
                        activePolicyCount = activeCount,
                        vpnShareActiveIface = vpnShareSpec?.vpnIface
                    )
                }
                return@withLock
            }

            _state.update { it.copy(isApplyingPolicies = true) }
            val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
                tetheredInterfaces = tetheredInterfaces,
                blocks = blocks,
                routes = routes,
                vpnShare = vpnShareSpec,
                fixedTtlValue = effectiveTtl,
                keepBpfOffloadDisabled = settings.clientStatsEnabled
            )
            val ok = withContext(Dispatchers.IO) {
                SuHelper.executeCommand(script)
            }
            if (ok) {
                lastAppliedSignature = signature
            } else {
                Log.w(TAG, "Failed to apply hotspot client policy script")
            }
            _state.update {
                it.copy(
                    isApplyingPolicies = false,
                    activePolicyCount = if (ok) activeCount else it.activePolicyCount,
                    vpnShareActiveIface = if (ok) vpnShareSpec?.vpnIface else it.vpnShareActiveIface
                )
            }
        }
    }

    private suspend fun reconcileStatsChain(
        clients: List<HotspotClient>,
        enabled: Boolean,
        force: Boolean
    ) {
        statsMutex.withLock {
            val effectiveEnabled = enabled && clients.isNotEmpty()
            val signature = if (!effectiveEnabled) {
                "OFF"
            } else {
                clients.sortedBy { it.mac }.joinToString(",") {
                    "${it.mac}@${it.iface}:${it.ipv4.orEmpty()}:${it.ipv6Addresses.joinToString("+")}"
                }
            }
            if (!force && signature == lastStatsSignature) return@withLock

            val commands = HotspotPolicyRuleBuilder.buildStatsAccountingCommands(clients, effectiveEnabled)
            val ok = withContext(Dispatchers.IO) {
                SuHelper.executeCommand(commands.joinToString(" "))
            }
            if (ok) {
                lastStatsSignature = signature
            }
        }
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

    private data class ResolvedTarget(
        val iface: String,
        val isVpn: Boolean,
        val ipv4Dns: String?
    )

    private fun resolveTargetInterface(target: String, channels: List<NetworkChannel>): ResolvedTarget? {
        val trimmed = target.trim()
        if (trimmed.isEmpty() || trimmed.equals("default", ignoreCase = true)) return null
        val eligible = channels.filter { !it.isHotspot }

        HotspotUpstreamPolicy.subscriptionIdOf(trimmed)?.let { subId ->
            val ch = eligible.firstOrNull { it.subscriptionId == subId } ?: return null
            return ResolvedTarget(ch.interfaceName, isVpn = false, ipv4Dns = null)
        }
        if (CellularTargets.isSim(trimmed)) {
            val ch = eligible.firstOrNull { it.id == trimmed || it.subscriptionKey == trimmed } ?: return null
            return ResolvedTarget(ch.interfaceName, isVpn = false, ipv4Dns = null)
        }
        val matched = eligible.firstOrNull {
            it.interfaceName.equals(trimmed, ignoreCase = true) || it.id.equals(trimmed, ignoreCase = true)
        } ?: return null
        val isVpn = matched.isVpn || RouteRuleBuilder.isTunnelInterface(matched.interfaceName)
        val vpnDns = if (isVpn) {
            matched.dnsServers.firstOrNull { RouteRuleBuilder.isValidPrefix("$it/32") }
        } else null
        return ResolvedTarget(matched.interfaceName, isVpn = isVpn, ipv4Dns = vpnDns)
    }

    private fun fetchSoftApConfig(): SoftApConfig? {
        val result = runHotspotBridge("get-config", timeoutSeconds = 6)
        val line = result.getOrNull()?.firstOrNull { it.trim().startsWith("{") } ?: return null
        return HotspotClientParser.parseSoftApConfigJson(line)
    }

    private fun runHotspotBridge(vararg args: String, timeoutSeconds: Long): Result<List<String>> {
        val apkPath = application.applicationInfo.sourceDir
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
        val errLine = lines.firstOrNull { it.trim().startsWith("ERR:") }
        if (errLine != null) {
            return Result.failure(IllegalStateException(errLine.trim().removePrefix("ERR:")))
        }
        return Result.success(lines)
    }

    private fun buildMergedClients(
        tetheredInterfaces: List<TetheredInterface>,
        clientLines: List<String>,
        leases: Map<String, Pair<String?, String?>>
    ): List<HotspotClient> {
        val neighByIface = mutableMapOf<String, MutableList<String>>()
        val iwByIface = mutableMapOf<String, MutableList<String>>()
        var currentTarget: MutableList<String>? = null

        for (line in clientLines) {
            when {
                line.startsWith(MARKER_NEIGH_PREFIX) -> {
                    val iface = line.removePrefix(MARKER_NEIGH_PREFIX).trim()
                    currentTarget = neighByIface.getOrPut(iface) { mutableListOf() }
                }
                line.startsWith(MARKER_IW_PREFIX) -> {
                    val iface = line.removePrefix(MARKER_IW_PREFIX).trim()
                    currentTarget = iwByIface.getOrPut(iface) { mutableListOf() }
                }
                else -> currentTarget?.add(line)
            }
        }

        val allClients = mutableListOf<HotspotClient>()
        for (entry in tetheredInterfaces) {
            val neighbors = HotspotClientParser.parseNeighbors(
                lines = neighByIface[entry.iface].orEmpty(),
                iface = entry.iface,
                tetherType = entry.type
            )
            val stations = if (entry.type == TetherType.WIFI) {
                HotspotClientParser.parseIwStationDump(iwByIface[entry.iface].orEmpty())
            } else emptyMap()
            val merged = HotspotClientParser.mergeClients(
                neighbors = neighbors,
                leases = emptyMap(),
                stations = stations,
                iface = entry.iface,
                tetherType = entry.type
            ).map { client ->
                val lease = leases[client.mac]
                if (lease != null) {
                    client.copy(
                        ipv4 = client.ipv4 ?: lease.first,
                        hostname = client.hostname ?: lease.second
                    )
                } else client
            }
            allClients.addAll(merged)
        }
        return allClients.sortedWith(
            compareByDescending<HotspotClient> { it.isOnline }
                .thenBy { it.tetherType.ordinal }
                .thenBy { it.hostname.orEmpty().lowercase() }
                .thenBy { it.ipv4.orEmpty() }
                .thenBy { it.mac }
        )
    }

    private fun sectionLines(lines: List<String>, startMarker: String, endMarker: String?): List<String> {
        val startIdx = lines.indexOfFirst { it.trim() == startMarker }
        if (startIdx < 0) return emptyList()
        val endIdx = if (endMarker != null) {
            val idx = lines.indexOfFirst { it.trim() == endMarker }
            if (idx > startIdx) idx else lines.size
        } else lines.size
        return lines.subList(startIdx + 1, endIdx)
    }

    private data class RefreshSnapshot(
        val tetheredInterfaces: List<TetheredInterface>,
        val bpfOffloadEnabled: Boolean,
        val capabilities: SoftApCapabilities,
        val clients: List<HotspotClient>,
        val softApConfig: SoftApConfig?,
        val totalRxBytes: Long,
        val totalTxBytes: Long,
        val rawStatsLines: List<String>
    )
}
