package com.multiroute.automation

import android.content.Context
import com.multiroute.adb.AdbActionResult
import com.multiroute.adb.WirelessAdbController
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.RuleTarget
import com.multiroute.data.ScenarioStore
import com.multiroute.hotspot.HotspotController
import com.multiroute.hotspot.HotspotPolicyReconciler
import com.multiroute.hotspot.HotspotPolicyStore
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.EgressStackResult
import com.multiroute.model.ScenarioObservation
import com.multiroute.model.ScenarioTrigger
import com.multiroute.tile.TileRefreshHelper
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnTargets
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object AutomationEvents {
    private val _mutations = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val mutations = _mutations.asSharedFlow()

    fun notifyChanged() {
        _mutations.tryEmit(Unit)
    }
}

data class AutomationExecutionResult(
    val ok: Boolean,
    val code: String,
    val message: String,
    val dataJson: String? = null
) {
    fun toJsonString(): String = JSONObject().apply {
        put(AutomationProtocol.RESULT_OK, ok)
        put(AutomationProtocol.RESULT_CODE, code)
        put(AutomationProtocol.RESULT_MESSAGE, message)
        if (dataJson != null) {
            runCatching { JSONObject(dataJson) }
                .onSuccess { put(AutomationProtocol.RESULT_DATA, it) }
                .onFailure { put(AutomationProtocol.RESULT_DATA, dataJson) }
        }
    }.toString()
}

object AutomationCommandExecutor {

    suspend fun execute(
        context: Context,
        command: AutomationCommand
    ): AutomationExecutionResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        when (command) {
            is AutomationCommand.SetPause -> {
                val nextPaused = if (command.toggle) {
                    !ScenarioStore.isRoutingPaused(appCtx)
                } else {
                    command.paused!!
                }
                ScenarioStore.setRoutingPaused(appCtx, nextPaused)
                val synced = SuHelper.syncAllRouteRules(appCtx)
                TileRefreshHelper.requestRoutingTileUpdate(appCtx)
                AutomationEvents.notifyChanged()
                val msg = if (nextPaused) "Routing paused" else "Routing resumed"
                AutomationExecutionResult(synced, if (synced) "ok" else "sync_failed", msg)
            }

            is AutomationCommand.SetScenario -> {
                val profiles = ScenarioStore.load(appCtx)
                val result = resolveScenarioMutation(
                    profiles = profiles,
                    currentMode = ScenarioStore.getMode(appCtx),
                    currentManualIds = ScenarioStore.getManualIds(appCtx),
                    cmd = command
                )
                if (!result.ok) {
                    return@withContext AutomationExecutionResult(false, result.code, result.message)
                }
                ScenarioStore.setMode(appCtx, result.mode)
                if (result.mode == ScenarioEngine.SelectionMode.MANUAL) {
                    ScenarioStore.setManualIds(appCtx, result.manualIds)
                }
                val synced = SuHelper.syncAllRouteRules(appCtx)
                TileRefreshHelper.requestRoutingTileUpdate(appCtx)
                AutomationEvents.notifyChanged()
                AutomationExecutionResult(synced, if (synced) "ok" else "sync_failed", result.message)
            }

            is AutomationCommand.SetAppRoute -> {
                if (!RouteConfigProvider.isValidChannelId(command.target)) {
                    return@withContext AutomationExecutionResult(false, "invalid_target", "Invalid target: ${command.target}")
                }
                if (command.target == com.multiroute.model.CHANNEL_BLOCK) {
                    return@withContext applyIndependentBlock(appCtx, command.ruleKey, true)
                }
                if (!RouteConfigProvider.isValidRuleKey(command.ruleKey)) {
                    return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: ${command.ruleKey}")
                }
                val secondary = if ('@' in command.ruleKey) SuHelper.listSecondaryUserInstalls() else emptyList()
                val uid = SuHelper.resolveUidForRuleKey(appCtx, command.ruleKey, secondary)
                if (!RouteRuleBuilder.isValidUid(uid)) {
                    return@withContext AutomationExecutionResult(false, "app_not_found", "App not found: ${command.ruleKey}")
                }
                // Route target changes leave the independent block state untouched.
                RouteConfigProvider.setTargetChannel(appCtx, RuleTarget(command.ruleKey, uid), command.target)
                val synced = SuHelper.syncAllRouteRules(appCtx)
                AutomationEvents.notifyChanged()
                AutomationExecutionResult(
                    synced,
                    if (synced) "ok" else "sync_failed",
                    "${command.ruleKey} -> ${command.target}"
                )
            }

            is AutomationCommand.SetAppBlock -> {
                return@withContext applyIndependentBlock(appCtx, command.ruleKey, command.blocked)
            }

            is AutomationCommand.SetAppIpv6 -> {
                if (!RouteConfigProvider.isValidRuleKey(command.ruleKey)) {
                    return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: ${command.ruleKey}")
                }
                RouteConfigProvider.setIpv6Disabled(appCtx, command.ruleKey, command.disabled)
                val synced = SuHelper.syncAllRouteRules(appCtx)
                AutomationEvents.notifyChanged()
                AutomationExecutionResult(
                    synced,
                    if (synced) "ok" else "sync_failed",
                    "${command.ruleKey} ipv6_disabled=${command.disabled}"
                )
            }

            is AutomationCommand.SyncRules -> {
                val synced = SuHelper.syncAllRouteRules(appCtx)
                AutomationEvents.notifyChanged()
                AutomationExecutionResult(synced, if (synced) "ok" else "sync_failed", if (synced) "Rules synced" else "Rule sync failed")
            }

            is AutomationCommand.SetWirelessAdb -> {
                val currentPolicy = WirelessAdbController.policy(appCtx)
                val res = WirelessAdbController.setEnabled(
                    context = appCtx,
                    enabled = command.enabled,
                    mode = command.mode ?: currentPolicy.mode,
                    customPort = command.port ?: currentPolicy.customPort,
                    disableAutomationOnOff = false
                )
                TileRefreshHelper.requestWirelessAdbTileUpdate(appCtx)
                AutomationEvents.notifyChanged()
                val ok = if (command.enabled) res == AdbActionResult.READY else res == AdbActionResult.OFF
                AutomationExecutionResult(ok, if (ok) "ok" else res.name.lowercase(), "Wireless ADB: ${res.name}")
            }

            is AutomationCommand.SetHotspot -> {
                val result = HotspotController.setTetheringEnabledHeadless(appCtx, command.type, command.enabled)
                DualWifiManager.refreshConnectionState(appCtx)
                AutomationEvents.notifyChanged()
                result.fold(
                    onSuccess = {
                        AutomationExecutionResult(true, "ok", "Hotspot ${command.type.wireName}=${command.enabled}")
                    },
                    onFailure = { err ->
                        AutomationExecutionResult(false, "hotspot_failed", err.message ?: "Hotspot command failed")
                    }
                )
            }

            is AutomationCommand.SetHotspotUpstream -> {
                val target = command.target.trim()
                val isValid = target == CHANNEL_DEFAULT ||
                    target == "cellular" ||
                    HotspotUpstreamPolicy.subscriptionIdOf(target) != null ||
                    VpnTargets.isVpn(target) ||
                    RouteRuleBuilder.isValidInterfaceName(target)
                if (!isValid) {
                    return@withContext AutomationExecutionResult(false, "invalid_target", "Invalid hotspot upstream: $target")
                }
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val matchedVpn = channels.firstOrNull {
                    it.isVpn && (it.id == target || it.interfaceName == target)
                }
                if (VpnTargets.isVpn(target) || matchedVpn != null) {
                    val vpnTarget = matchedVpn?.id ?: target
                    val current = HotspotPolicyStore.loadSettings(appCtx)
                    HotspotPolicyStore.saveSettings(
                        appCtx,
                        current.copy(
                            vpnShareTarget = vpnTarget,
                            vpnKillSwitchEnabled = command.vpnKillSwitch ?: current.vpnKillSwitchEnabled
                        )
                    )
                    HotspotPolicyReconciler.reconcileFromBackground(appCtx, force = true, routeChannels = channels)
                    AutomationEvents.notifyChanged()
                    AutomationExecutionResult(true, "ok", "Hotspot VPN share -> $vpnTarget")
                } else {
                    val current = HotspotPolicyStore.loadSettings(appCtx)
                    if (current.vpnShareTarget.isNotEmpty() || command.vpnKillSwitch != null) {
                        HotspotPolicyStore.saveSettings(
                            appCtx,
                            current.copy(
                                vpnShareTarget = "",
                                vpnKillSwitchEnabled = command.vpnKillSwitch ?: current.vpnKillSwitchEnabled
                            )
                        )
                    }
                    DualWifiManager.setHotspotUpstream(target)
                    HotspotPolicyReconciler.reconcileFromBackground(appCtx, force = true, routeChannels = channels)
                    AutomationEvents.notifyChanged()
                    AutomationExecutionResult(true, "ok", "Hotspot upstream -> $target")
                }
            }

            is AutomationCommand.GetStatus -> {
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val profiles = ScenarioStore.load(appCtx)
                val mode = ScenarioStore.getMode(appCtx)
                val manualIds = ScenarioStore.getManualIds(appCtx)
                val paused = ScenarioStore.isRoutingPaused(appCtx)
                val obs = ScenarioObservation.fromChannels(channels)
                val evaluation = ScenarioEngine.resolve(
                    base = emptyMap(),
                    profiles = profiles,
                    observation = obs,
                    mode = mode,
                    manualIds = manualIds
                )
                val hotspotSettings = HotspotPolicyStore.loadSettings(appCtx)
                val hotspotStatus = DualWifiManager.status.value
                val data = JSONObject().apply {
                    put("routingPaused", paused)
                    put(
                        "scenarioMode",
                        when (mode) {
                            ScenarioEngine.SelectionMode.MANUAL -> ScenarioStore.MODE_MANUAL
                            ScenarioEngine.SelectionMode.DISABLED -> ScenarioStore.MODE_DISABLED
                            ScenarioEngine.SelectionMode.AUTOMATIC -> ScenarioStore.MODE_AUTOMATIC
                        }
                    )
                    put("manualScenarioIds", JSONArray(manualIds.sorted()))
                    put("activeScenarios", JSONArray(evaluation.activeNames))
                    put("blockedAppsCount", RouteConfigProvider.getInternetBlockedRuleKeys(appCtx).size)
                    put("configuredAppsCount", RouteConfigProvider.getAllRules(appCtx).size)
                    put("onlineChannels", JSONArray(channels.filterNot { it.isHotspot }.map { it.interfaceName }))
                    put("hotspotActive", hotspotStatus.isHotspotEnabled)
                    put("hotspotUpstream", hotspotStatus.hotspotUpstreamTarget)
                    put("hotspotVpnShare", hotspotSettings.vpnShareTarget)
                    put("wirelessAdbMode", WirelessAdbController.policy(appCtx).mode.name.lowercase())
                }.toString()
                AutomationExecutionResult(true, "ok", "Status retrieved", dataJson = data)
            }

            is AutomationCommand.ListChannels -> {
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val arr = JSONArray()
                channels.forEach { ch ->
                    arr.put(JSONObject().apply {
                        put("id", ch.id)
                        put("interfaceName", ch.interfaceName)
                        put("transportType", ch.transportType)
                        put("shortName", ch.shortName)
                        put("ssid", ch.ssid ?: JSONObject.NULL)
                        put("frequencyMhz", ch.frequencyMhz)
                        put("ipAddress", ch.ipAddress ?: JSONObject.NULL)
                        put("allIpAddresses", JSONArray(ch.allIpAddresses))
                        put("gateway", ch.gateway ?: JSONObject.NULL)
                        put("dnsServers", JSONArray(ch.dnsServers))
                        put("mtu", ch.mtu)
                        put("isMetered", ch.isMetered)
                        put("isDefault", ch.isDefault)
                        put("isValidated", ch.isValidated)
                        put("isHotspot", ch.isHotspot)
                        put("isVpn", ch.isVpn)
                        put("vpnOwnerUid", ch.vpnOwnerUid)
                        put("vpnOwnerPackage", ch.vpnOwnerPackage ?: JSONObject.NULL)
                        put("vpnAppLabel", ch.vpnAppLabel ?: JSONObject.NULL)
                        put("underlyingIface", ch.underlyingIface ?: JSONObject.NULL)
                        put("vpnHasDefaultRoute", ch.vpnHasDefaultRoute)
                        put("cellularLabel", ch.cellularLabel ?: JSONObject.NULL)
                        put("subscriptionId", ch.subscriptionId)
                        put("cellularSlot", ch.cellularSlot)
                        put("isDefaultDataSim", ch.isDefaultDataSim)
                        put("cellularRestricted", ch.cellularRestricted)
                    })
                }
                val data = JSONObject().apply {
                    put("count", arr.length())
                    put("channels", arr)
                }.toString()
                AutomationExecutionResult(true, "ok", "Listed ${arr.length()} channel(s)", dataJson = data)
            }

            is AutomationCommand.ListRules -> {
                if (command.ruleKey != null && !RouteConfigProvider.isValidRuleKey(command.ruleKey)) {
                    return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: ${command.ruleKey}")
                }
                val baseRules = RouteConfigProvider.getAllRules(appCtx)
                val ipv6Disabled = RouteConfigProvider.getIpv6DisabledRuleKeys(appCtx)
                val blocks = RouteConfigProvider.getInternetBlockedRuleKeys(appCtx)
                val paused = ScenarioStore.isRoutingPaused(appCtx)
                val profiles = if (command.includeEffective) ScenarioStore.load(appCtx) else emptyList()

                val allKeys = if (command.ruleKey != null) {
                    listOf(command.ruleKey)
                } else {
                    buildSet {
                        addAll(baseRules.keys)
                        addAll(ipv6Disabled)
                        addAll(blocks)
                        if (command.includeEffective) {
                            profiles.forEach { addAll(it.overrides.keys) }
                        }
                    }.toSortedSet().toList()
                }
                val needsSecondary = allKeys.any { '@' in it } || (command.includeEffective &&
                    (baseRules.keys.any { '@' in it } || blocks.any { '@' in it } ||
                        profiles.any { profile -> profile.overrides.keys.any { '@' in it } }))
                val scan = if (needsSecondary) SuHelper.querySecondaryUserInstalls() else null
                if (scan?.succeeded == false) {
                    return@withContext AutomationExecutionResult(false, "scan_failed", "Profile scan incomplete")
                }
                val secondary = scan?.installs.orEmpty()

                val uidByKey = LinkedHashMap<String, Int>()
                allKeys.forEach { key ->
                    uidByKey[key] = SuHelper.resolveUidForRuleKey(appCtx, key, secondary)
                }

                val resolution = if (command.includeEffective) {
                    val baseByUid = LinkedHashMap<Int, String>()
                    baseRules.forEach { (key, target) ->
                        val uid = uidByKey[key] ?: SuHelper.resolveUidForRuleKey(appCtx, key, secondary)
                        if (RouteRuleBuilder.isValidUid(uid)) {
                            baseByUid[uid] = target
                        }
                    }
                    SuHelper.resolveScenarioProfile(appCtx, baseByUid, secondary)
                } else null

                val arr = JSONArray()
                allKeys.forEach { key ->
                    val uid = uidByKey[key] ?: -1
                    val baseTarget = baseRules[key] ?: CHANNEL_DEFAULT
                    val effectiveTarget = if (resolution != null && RouteRuleBuilder.isValidUid(uid)) {
                        resolution.effectiveRules[uid] ?: CHANNEL_DEFAULT
                    } else {
                        when {
                            !RouteRuleBuilder.isValidUid(uid) -> CHANNEL_DEFAULT
                            key in blocks -> com.multiroute.model.CHANNEL_BLOCK
                            paused -> CHANNEL_DEFAULT
                            else -> baseTarget
                        }
                    }
                    arr.put(JSONObject().apply {
                        put("ruleKey", key)
                        put("uid", uid)
                        put("baseTarget", baseTarget)
                        put("effectiveTarget", effectiveTarget)
                        put("internetBlocked", key in blocks)
                        put("ipv6Disabled", key in ipv6Disabled)
                    })
                }
                val data = JSONObject().apply {
                    put("routingPaused", paused)
                    put("activeScenarios", JSONArray(resolution?.activeNames.orEmpty()))
                    put("count", arr.length())
                    put("rules", arr)
                }.toString()
                AutomationExecutionResult(true, "ok", "Listed ${arr.length()} rule(s)", dataJson = data)
            }

            is AutomationCommand.ListScenarios -> {
                val profiles = ScenarioStore.load(appCtx)
                val mode = ScenarioStore.getMode(appCtx)
                val manualIds = ScenarioStore.getManualIds(appCtx)
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val obs = ScenarioObservation.fromChannels(channels)
                val activeIds = ScenarioEngine.selectProfiles(profiles, obs, mode, manualIds).map { it.id }.toSet()

                val arr = JSONArray()
                profiles.forEach { profile ->
                    val (triggerType, triggerDetail) = when (val t = profile.trigger) {
                        is ScenarioTrigger.Always -> "always" to JSONObject.NULL
                        is ScenarioTrigger.Manual -> "manual" to JSONObject.NULL
                        is ScenarioTrigger.CellularOnly -> "cellular_only" to JSONObject.NULL
                        is ScenarioTrigger.SsidMatch -> "ssid" to JSONObject().put("ssids", JSONArray(t.ssids))
                        is ScenarioTrigger.WifiLinkCount -> "wifi_links" to JSONObject().apply {
                            put("min", t.min)
                            put("max", t.max ?: JSONObject.NULL)
                        }
                    }
                    arr.put(JSONObject().apply {
                        put("id", profile.id)
                        put("name", profile.name)
                        put("enabled", profile.enabled)
                        put("priority", profile.priority)
                        put("triggerType", triggerType)
                        put("triggerDetail", triggerDetail)
                        put("vpnCondition", profile.vpnCondition.name.lowercase())
                        put("vpnFilterMode", profile.vpnFilterMode.name.lowercase())
                        put("vpnFilterPackages", JSONArray(profile.vpnFilterPackages.sorted()))
                        put("bypassBaseRules", profile.bypassBaseRules)
                        put("overridesCount", profile.overrides.size)
                        put("matchesCurrentObservation", ScenarioEngine.matches(profile, obs))
                        put("isActive", profile.id in activeIds)
                    })
                }
                val data = JSONObject().apply {
                    put("mode", when (mode) {
                        ScenarioEngine.SelectionMode.MANUAL -> ScenarioStore.MODE_MANUAL
                        ScenarioEngine.SelectionMode.DISABLED -> ScenarioStore.MODE_DISABLED
                        ScenarioEngine.SelectionMode.AUTOMATIC -> ScenarioStore.MODE_AUTOMATIC
                    })
                    put("manualScenarioIds", JSONArray(manualIds.sorted()))
                    put("count", arr.length())
                    put("scenarios", arr)
                }.toString()
                AutomationExecutionResult(true, "ok", "Listed ${arr.length()} scenario(s)", dataJson = data)
            }

            is AutomationCommand.GetDiagnostics -> {
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val rootAvailable = SuHelper.isRootAvailable()
                val moduleState = SuHelper.getModuleState(appCtx)
                val beacon = moduleState.beacon
                val ipv6Caps = SuHelper.probeIpv6Capabilities()
                val activePhysicalIfaces = channels.filter { !it.isVpn && !it.isHotspot }.map { it.interfaceName }
                val tproxy = runCatching { SuHelper.getTransparentProxyDiagnostics(activePhysicalIfaces) }.getOrNull()
                val failover = SuHelper.activeFailoverMap.value
                val paused = ScenarioStore.isRoutingPaused(appCtx)

                val data = JSONObject().apply {
                    put("rootAvailable", rootAvailable)
                    put("routingPaused", paused)
                    put("moduleState", JSONObject().apply {
                        put("status", moduleState.status.name.lowercase())
                        put("isLoadedInSystemServer", moduleState.isLoadedInSystemServer)
                        put("isFullyOperational", moduleState.isFullyOperational)
                        put("beaconVersionCode", beacon?.moduleVersionCode ?: JSONObject.NULL)
                        put("beaconBuildId", beacon?.buildId ?: JSONObject.NULL)
                        put("beaconStage", beacon?.stage ?: JSONObject.NULL)
                        put("beaconPid", beacon?.systemServerPid ?: JSONObject.NULL)
                    })
                    put("ipv6Capabilities", JSONObject().apply {
                        put("probed", ipv6Caps.probed)
                        put("ip6Rule", ipv6Caps.ip6Rule)
                        put("ip6RuleDport", ipv6Caps.ip6RuleDport)
                        put("ip6tablesFilter", ipv6Caps.ip6tablesFilter)
                        put("ip6tablesMangle", ipv6Caps.ip6tablesMangle)
                        put("ip6tablesNat", ipv6Caps.ip6tablesNat)
                        put("canDisableIpv6PerApp", ipv6Caps.canDisableIpv6PerApp)
                        put("canIpv6DnsDnat", ipv6Caps.canIpv6DnsDnat)
                        put("primaryDnsMode", ipv6Caps.primaryDnsMode.name.lowercase())
                    })
                    put("transparentProxy", if (tproxy == null) JSONObject.NULL else JSONObject().apply {
                        put("hasActiveEvidence", tproxy.hasActiveEvidence)
                        put("prefersMihomoFormat", tproxy.prefersMihomoFormat)
                        put("detectedProcesses", JSONArray(tproxy.detectedProcesses.sorted()))
                        put("cgroupStatus", tproxy.cgroupHooks.status.name.lowercase())
                        put("singBoxHookCount", tproxy.cgroupHooks.singBoxHookCount)
                        put("singBoxSocketProgramHeld", tproxy.cgroupHooks.singBoxSocketProgramHeld)
                        put("socketStatus", tproxy.establishedSockets.status.name.lowercase())
                        put("establishedSockets", tproxy.establishedSockets.establishedCount)
                        val ifaceArr = JSONArray()
                        tproxy.interfaces.forEach { ev ->
                            ifaceArr.put(JSONObject().apply {
                                put("interfaceName", ev.interfaceName)
                                put("checked", ev.checked)
                                put("singBoxLocalTcPresent", ev.singBoxLocalTcPresent)
                                put("unattributedBpfPresent", ev.unattributedBpfPresent)
                                put("platformBpfPresent", ev.platformBpfPresent)
                            })
                        }
                        put("interfaces", ifaceArr)
                    })
                    put("activeFailoverMap", JSONObject().apply {
                        failover.forEach { (from, to) -> put(from, to) }
                    })
                }.toString()
                AutomationExecutionResult(true, "ok", "Diagnostics retrieved", dataJson = data)
            }

            is AutomationCommand.ProbeChannel -> {
                val allChannels = runCatching { NetworkUtils.getActiveChannels(appCtx) }
                    .getOrDefault(emptyList())
                    .filterNot { it.isHotspot }
                val targets = if (command.target != null) {
                    val matched = allChannels.filter { it.id == command.target || it.interfaceName == command.target }
                    if (matched.isEmpty()) {
                        return@withContext AutomationExecutionResult(false, "channel_not_found", "Channel not found: ${command.target}")
                    }
                    matched
                } else {
                    allChannels
                }
                val probeResults = coroutineScope {
                    targets.map { ch ->
                        async {
                            val healthDeferred = async { NetworkUtils.probeSingleChannelHealth(appCtx, ch) }
                            val egressDeferred = async { NetworkUtils.testSingleChannelEgress(appCtx, ch) }
                            Triple(ch, healthDeferred.await(), egressDeferred.await())
                        }
                    }.awaitAll()
                }
                val arr = JSONArray()
                probeResults.forEach { (ch, health, egress) ->
                    arr.put(JSONObject().apply {
                        put("id", ch.id)
                        put("interfaceName", ch.interfaceName)
                        put("transportType", ch.transportType)
                        put("reachable", health.reachable)
                        put("rttMs", health.rttMs ?: JSONObject.NULL)
                        put("hasLocalIpv6", egress.hasLocalIpv6)
                        put("ipv4", egress.ipv4?.toJson() ?: JSONObject.NULL)
                        put("ipv6", egress.ipv6?.toJson() ?: JSONObject.NULL)
                        put("ipv4Error", egress.ipv4Error ?: JSONObject.NULL)
                        put("ipv6Error", egress.ipv6Error ?: JSONObject.NULL)
                    })
                }
                val data = JSONObject().apply {
                    put("count", arr.length())
                    put("results", arr)
                }.toString()
                AutomationExecutionResult(true, "ok", "Probed ${arr.length()} channel(s)", dataJson = data)
            }

            is AutomationCommand.ResetApp -> {
                if (command.resetAll) {
                    RouteConfigProvider.clearAllRules(appCtx)
                    RouteConfigProvider.setInternetBlocked(appCtx, RouteConfigProvider.getInternetBlockedRuleKeys(appCtx), false)
                    RouteConfigProvider.setIpv6DisabledRuleKeys(appCtx, emptySet())
                    val synced = SuHelper.syncAllRouteRules(appCtx)
                    TileRefreshHelper.requestRoutingTileUpdate(appCtx)
                    AutomationEvents.notifyChanged()
                    AutomationExecutionResult(
                        synced,
                        if (synced) "ok" else "sync_failed",
                        "Reset app routes, independent Internet blocks and IPv6 restrictions"
                    )
                } else {
                    val ruleKey = command.ruleKey!!
                    if (!RouteConfigProvider.isValidRuleKey(ruleKey)) {
                        return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: $ruleKey")
                    }
                    val secondary = if ('@' in ruleKey) SuHelper.listSecondaryUserInstalls() else emptyList()
                    val uid = SuHelper.resolveUidForRuleKey(appCtx, ruleKey, secondary)
                    val hadRule = ruleKey in RouteConfigProvider.getAllRules(appCtx) ||
                        ruleKey in RouteConfigProvider.getInternetBlockedRuleKeys(appCtx)
                    val hadIpv6 = ruleKey in RouteConfigProvider.getIpv6DisabledRuleKeys(appCtx)
                    if (!RouteRuleBuilder.isValidUid(uid) && !hadRule && !hadIpv6) {
                        return@withContext AutomationExecutionResult(false, "app_not_found", "App not found: $ruleKey")
                    }
                    RouteConfigProvider.setTargetChannel(appCtx, RuleTarget(ruleKey, uid), CHANNEL_DEFAULT)
                    RouteConfigProvider.setInternetBlocked(appCtx, listOf(ruleKey), false)
                    RouteConfigProvider.setIpv6Disabled(appCtx, ruleKey, false)
                    val synced = SuHelper.syncAllRouteRules(appCtx)
                    AutomationEvents.notifyChanged()
                    val data = JSONObject().apply {
                        put("ruleKey", ruleKey)
                        put("target", CHANNEL_DEFAULT)
                        put("ipv6Disabled", false)
                    }.toString()
                    AutomationExecutionResult(synced, if (synced) "ok" else "sync_failed", "Reset $ruleKey", dataJson = data)
                }
            }

            is AutomationCommand.GetAppTraffic -> {
                val ruleKey = command.ruleKey
                if (!RouteConfigProvider.isValidRuleKey(ruleKey)) {
                    return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: $ruleKey")
                }
                val secondary = if ('@' in ruleKey) SuHelper.listSecondaryUserInstalls() else emptyList()
                val uid = SuHelper.resolveUidForRuleKey(appCtx, ruleKey, secondary)
                if (!RouteRuleBuilder.isValidUid(uid)) {
                    return@withContext AutomationExecutionResult(false, "app_not_found", "App not found: $ruleKey")
                }
                val channels = runCatching { NetworkUtils.getActiveChannels(appCtx) }.getOrDefault(emptyList())
                val baseRule = RouteConfigProvider.getTargetChannel(appCtx, ruleKey)
                val baseByUid = if (baseRule != CHANNEL_DEFAULT) mapOf(uid to baseRule) else emptyMap()
                val resolution = SuHelper.resolveScenarioProfile(appCtx, baseByUid)
                val effectiveTarget = resolution.effectiveRules[uid]
                val expectedIface = effectiveTarget?.let { target ->
                    channels.firstOrNull { it.id == target || it.interfaceName == target }?.interfaceName
                        ?: target.takeIf { RouteRuleBuilder.isValidInterfaceName(it) }
                }
                val stats = SuHelper.readAppTrafficStats(expectedIface?.let { mapOf(uid to it) } ?: emptyMap())
                val snapshot = stats[uid]
                val breakdownArr = JSONArray()
                snapshot?.breakdown?.forEach { row ->
                    breakdownArr.put(JSONObject().apply {
                        put("interfaceName", row.interfaceName)
                        put("bytes", row.bytes)
                        put("txBytes", row.txBytes)
                        put("rxBytes", row.rxBytes)
                        put("packets", row.packets)
                        put("txPackets", row.txPackets)
                        put("rxPackets", row.rxPackets)
                        put("sharePercent", row.sharePercent)
                    })
                }
                val verification = (snapshot?.verification ?: AppEgressVerificationState.NO_TRAFFIC).name
                val data = JSONObject().apply {
                    put("ruleKey", ruleKey)
                    put("uid", uid)
                    put("expectedInterface", expectedIface ?: JSONObject.NULL)
                    put("verification", verification)
                    put("totalBytes", snapshot?.totalBytes ?: 0L)
                    put("txBytes", snapshot?.txBytes ?: 0L)
                    put("rxBytes", snapshot?.rxBytes ?: 0L)
                    put("totalPackets", snapshot?.totalPackets ?: 0L)
                    put("breakdown", breakdownArr)
                }.toString()
                AutomationExecutionResult(true, "ok", "Traffic stats retrieved for $ruleKey", dataJson = data)
            }
        }
    }

    private fun EgressStackResult.toJson(): JSONObject = JSONObject().apply {
        put("ip", ip)
        put("location", location)
        put("asnOrg", asnOrg)
        put("latencyMs", latencyMs)
        put("serverName", serverName)
        put("usedFallback", usedFallback)
    }

    private suspend fun applyIndependentBlock(context: Context, ruleKey: String, blocked: Boolean): AutomationExecutionResult {
        if (!RouteConfigProvider.isValidRuleKey(ruleKey)) {
            return AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: $ruleKey")
        }
        val secondary = if ('@' in ruleKey) SuHelper.listSecondaryUserInstalls() else emptyList()
        val uid = SuHelper.resolveUidForRuleKey(context, ruleKey, secondary)
        if (!RouteRuleBuilder.isValidUid(uid)) {
            return AutomationExecutionResult(false, "app_not_found", "App not found: $ruleKey")
        }
        RouteConfigProvider.setInternetBlocked(context, listOf(ruleKey), blocked)
        val synced = SuHelper.syncAllRouteRules(context)
        AutomationEvents.notifyChanged()
        val caps = if (synced && blocked) SuHelper.probeIpv6Capabilities() else null
        val partial = caps != null && (!caps.probed || !caps.ip6Rule)
        return AutomationExecutionResult(
            synced && !partial,
            when {
                !synced -> "sync_failed"
                partial -> "ipv6_block_unverified"
                else -> "ok"
            },
            if (partial) "Block saved, IPv6 blocking unavailable or unverified"
            else "$ruleKey blocked=$blocked"
        )
    }
}
