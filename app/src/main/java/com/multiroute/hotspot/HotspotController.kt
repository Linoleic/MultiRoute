package com.multiroute.hotspot

import android.app.Application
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
 * and per-client blocking/routing enforcement.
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
        private const val MARKER_NEIGH_PREFIX = "__MR_NEIGH__:"
        private const val MARKER_IW_PREFIX = "__MR_IW__:"
    }

    private val _state = MutableStateFlow(
        HotspotManagementState(savedPolicies = HotspotPolicyStore.loadPolicies(application))
    )
    val state: StateFlow<HotspotManagementState> = _state.asStateFlow()

    private val refreshMutex = Mutex()
    private val policyMutex = Mutex()
    private var lastAppliedSignature: String? = null

    fun refresh(includeConfig: Boolean = false) {
        scope.launch {
            refreshInternal(includeConfig = includeConfig)
        }
    }

    suspend fun refreshInternal(includeConfig: Boolean = false) = refreshMutex.withLock {
        _state.update { it.copy(isRefreshing = true, errorMessage = null) }
        val savedPolicies = HotspotPolicyStore.loadPolicies(application)
        val snapshot = withContext(Dispatchers.IO) {
            val baseCmd = buildString {
                append("echo $MARKER_TETHER_START; /system/bin/dumpsys tethering 2>/dev/null; ")
                append("echo $MARKER_CAPS_START; /system/bin/cmd wifi get-softap-supported-features 2>/dev/null; ")
                append("echo $MARKER_ADDR_START; /system/bin/ip -o -4 addr show 2>/dev/null; ")
                append("echo $MARKER_LEASES_START; cat /data/misc/dhcp/dnsmasq.leases 2>/dev/null || true")
            }
            val baseLines = runCatching {
                SuHelper.executeShellWithOutput(baseCmd, timeoutSeconds = 6)
            }.getOrDefault(emptyList())

            val tetherLines = sectionLines(baseLines, MARKER_TETHER_START, MARKER_CAPS_START)
            val capsLines = sectionLines(baseLines, MARKER_CAPS_START, MARKER_ADDR_START)
            val addrLines = sectionLines(baseLines, MARKER_ADDR_START, MARKER_LEASES_START)
            val leaseFileLines = sectionLines(baseLines, MARKER_LEASES_START, null)

            val tetheredInterfaces = HotspotClientParser.parseTetheredInterfaces(tetherLines, addrLines)
            val bpfOffloadEnabled = HotspotClientParser.parseBpfOffloadEnabled(tetherLines)
            val capabilities = HotspotClientParser.parseSoftApCapabilities(capsLines)
            val leases = HotspotClientParser.parseDhcpLeases(tetherLines + leaseFileLines)

            val clients = if (tetheredInterfaces.isNotEmpty()) {
                val clientCmd = tetheredInterfaces.joinToString(" ") { entry ->
                    val safeIface = entry.iface
                    "echo ${MARKER_NEIGH_PREFIX}$safeIface; " +
                        "/system/bin/ip -4 neigh show dev $safeIface 2>/dev/null; " +
                        "/system/bin/ip -6 neigh show dev $safeIface 2>/dev/null; " +
                        if (entry.type == TetherType.WIFI) {
                            "echo ${MARKER_IW_PREFIX}$safeIface; " +
                                "if [ -x /system/bin/iw ]; then /system/bin/iw dev $safeIface station dump 2>/dev/null; fi; "
                        } else ""
                }
                val clientLines = runCatching {
                    SuHelper.executeShellWithOutput(clientCmd, timeoutSeconds = 5)
                }.getOrDefault(emptyList())
                buildMergedClients(tetheredInterfaces, clientLines, leases)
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
                softApConfig = softApConfig
            )
        }

        val wifiActive = snapshot.tetheredInterfaces.any { it.type == TetherType.WIFI }
        val usbActive = snapshot.tetheredInterfaces.any { it.type == TetherType.USB }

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
                isRefreshing = false
            )
        }

        reconcileClientPolicies(
            tetheredInterfaces = snapshot.tetheredInterfaces,
            clients = snapshot.clients,
            policies = savedPolicies,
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
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, force = true)
        }
    }

    fun clearAllPolicies() {
        scope.launch {
            val updated = HotspotPolicyStore.clearAll(application)
            _state.update { it.copy(savedPolicies = updated) }
            val current = _state.value
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, force = true)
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

    private fun updatePolicyAndApply(
        mac: String,
        transform: (HotspotClientPolicy) -> HotspotClientPolicy
    ) {
        scope.launch {
            val updated = HotspotPolicyStore.updatePolicy(application, mac, transform)
            _state.update { it.copy(savedPolicies = updated, errorMessage = null) }
            val current = _state.value
            reconcileClientPolicies(current.tetheredInterfaces, current.clients, updated, force = true)
        }
    }

    private suspend fun reconcileClientPolicies(
        tetheredInterfaces: List<TetheredInterface>,
        clients: List<HotspotClient>,
        policies: Map<String, HotspotClientPolicy>,
        force: Boolean
    ) {
        policyMutex.withLock {
            val channels = channelsProvider()
            val blocks = mutableListOf<HotspotPolicyRuleBuilder.ClientBlockSpec>()
            val routes = mutableListOf<HotspotPolicyRuleBuilder.ClientRouteSpec>()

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
                    val resolvedTarget = resolveTargetInterface(policy.routeTarget, channels)
                    val ipv4 = client.ipv4
                    if (resolvedTarget != null && !ipv4.isNullOrBlank()) {
                        routes += HotspotPolicyRuleBuilder.ClientRouteSpec(
                            mac = mac,
                            ipv4 = ipv4,
                            downstreamIface = client.iface,
                            targetIface = resolvedTarget,
                            blockIpv6Leak = true
                        )
                    }
                }
            }

            val signature = buildString {
                append(tetheredInterfaces.joinToString(",") { "${it.iface}:${it.ipv4Subnet.orEmpty()}" })
                append("|B:")
                append(blocks.joinToString(",") { "${it.mac}@${it.downstreamIface}" })
                append("|R:")
                append(routes.joinToString(",") { "${it.mac}@${it.downstreamIface}=${it.ipv4}->${it.targetIface}" })
            }
            val activeCount = blocks.size + routes.size
            if (!force && signature == lastAppliedSignature) {
                _state.update { it.copy(activePolicyCount = activeCount) }
                return@withLock
            }

            _state.update { it.copy(isApplyingPolicies = true) }
            val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
                tetheredInterfaces = tetheredInterfaces,
                blocks = blocks,
                routes = routes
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
                    activePolicyCount = if (ok) activeCount else it.activePolicyCount
                )
            }
        }
    }

    private fun resolveTargetInterface(target: String, channels: List<NetworkChannel>): String? {
        val trimmed = target.trim()
        if (trimmed.isEmpty() || trimmed.equals("default", ignoreCase = true)) return null
        val physical = channels.filter {
            !it.isVpn && !it.isHotspot && !RouteRuleBuilder.isTunnelInterface(it.interfaceName)
        }
        HotspotUpstreamPolicy.subscriptionIdOf(trimmed)?.let { subId ->
            return physical.firstOrNull { it.subscriptionId == subId }?.interfaceName
        }
        if (CellularTargets.isSim(trimmed)) {
            return physical.firstOrNull { it.id == trimmed || it.subscriptionKey == trimmed }?.interfaceName
        }
        return physical.firstOrNull {
            it.interfaceName.equals(trimmed, ignoreCase = true) || it.id.equals(trimmed, ignoreCase = true)
        }?.interfaceName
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
        val softApConfig: SoftApConfig?
    )
}
