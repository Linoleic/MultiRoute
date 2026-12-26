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
import com.multiroute.model.ScenarioObservation
import com.multiroute.tile.TileRefreshHelper
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnTargets
import com.multiroute.wifi.DualWifiManager
import kotlinx.coroutines.Dispatchers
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
                if (!RouteConfigProvider.isValidRuleKey(command.ruleKey)) {
                    return@withContext AutomationExecutionResult(false, "invalid_rule_key", "Invalid package/rule_key: ${command.ruleKey}")
                }
                if (!RouteConfigProvider.isValidChannelId(command.target)) {
                    return@withContext AutomationExecutionResult(false, "invalid_target", "Invalid target: ${command.target}")
                }
                val secondary = if ('@' in command.ruleKey) SuHelper.listSecondaryUserInstalls() else emptyList()
                val uid = SuHelper.resolveUidForRuleKey(appCtx, command.ruleKey, secondary)
                if (!RouteRuleBuilder.isValidUid(uid)) {
                    return@withContext AutomationExecutionResult(false, "app_not_found", "App not found: ${command.ruleKey}")
                }
                RouteConfigProvider.setTargetChannel(appCtx, RuleTarget(command.ruleKey, uid), command.target)
                val synced = SuHelper.syncAllRouteRules(appCtx)
                AutomationEvents.notifyChanged()
                AutomationExecutionResult(
                    synced,
                    if (synced) "ok" else "sync_failed",
                    "${command.ruleKey} -> ${command.target}"
                )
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
                    put("configuredAppsCount", RouteConfigProvider.getAllRules(appCtx).size)
                    put("onlineChannels", JSONArray(channels.filterNot { it.isHotspot }.map { it.interfaceName }))
                    put("hotspotActive", hotspotStatus.isHotspotEnabled)
                    put("hotspotUpstream", hotspotStatus.hotspotUpstreamTarget)
                    put("hotspotVpnShare", hotspotSettings.vpnShareTarget)
                    put("wirelessAdbEnabled", WirelessAdbController.policy(appCtx).mode.name.lowercase())
                }.toString()
                AutomationExecutionResult(true, "ok", "Status retrieved", dataJson = data)
            }
        }
    }
}
