package com.multiroute.automation

import com.multiroute.adb.AdbMode
import com.multiroute.hotspot.TetherType
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.ScenarioProfile
import com.multiroute.util.ScenarioEngine

object AutomationProtocol {
    const val ACTION_AUTOMATION = "io.github.linoleic.multiroute.ACTION_AUTOMATION"
    const val PROVIDER_AUTHORITY = "io.github.linoleic.multiroute.automation"
    const val PROVIDER_URI = "content://$PROVIDER_AUTHORITY"

    const val ROOT_UID = 0
    const val SHELL_UID = 2000

    const val EXTRA_COMMAND = "cmd"
    const val EXTRA_TOKEN = "token"

    const val KEY_PAUSED = "paused"
    const val KEY_TOGGLE = "toggle"
    const val KEY_MODE = "mode"
    const val KEY_ID = "id"
    const val KEY_NAME = "name"
    const val KEY_ACTION = "action"
    const val KEY_PACKAGE = "package"
    const val KEY_RULE_KEY = "rule_key"
    const val KEY_TARGET = "target"
    const val KEY_DISABLED = "disabled"
    const val KEY_BLOCKED = "blocked"
    const val KEY_ENABLED = "enabled"
    const val KEY_PORT = "port"
    const val KEY_TYPE = "type"
    const val KEY_VPN_KILL_SWITCH = "vpn_kill_switch"
    const val KEY_EFFECTIVE = "effective"
    const val KEY_ALL = "all"
    const val KEY_CONFIRM = "confirm"

    const val RESULT_OK = "ok"
    const val RESULT_CODE = "code"
    const val RESULT_MESSAGE = "message"
    const val RESULT_DATA = "data"

    const val CMD_SET_PAUSE = "set_pause"
    const val CMD_SET_SCENARIO = "set_scenario"
    const val CMD_SET_APP_ROUTE = "set_app_route"
    const val CMD_SET_APP_BLOCK = "set_app_block"
    const val CMD_SET_APP_IPV6 = "set_app_ipv6"
    const val CMD_SYNC_RULES = "sync_rules"
    const val CMD_SET_WIRELESS_ADB = "set_wireless_adb"
    const val CMD_SET_HOTSPOT = "set_hotspot"
    const val CMD_SET_HOTSPOT_UPSTREAM = "set_hotspot_upstream"
    const val CMD_GET_STATUS = "get_status"
    const val CMD_LIST_CHANNELS = "list_channels"
    const val CMD_LIST_RULES = "list_rules"
    const val CMD_LIST_SCENARIOS = "list_scenarios"
    const val CMD_GET_DIAGNOSTICS = "get_diagnostics"
    const val CMD_PROBE_CHANNEL = "probe_channel"
    const val CMD_RESET_APP = "reset_app"
    const val CMD_GET_APP_TRAFFIC = "get_app_traffic"

    /** User-facing control commands shown under the primary group. */
    val TEMPLATE_COMMANDS = listOf(
        CMD_SET_PAUSE,
        CMD_SET_SCENARIO,
        CMD_SET_APP_ROUTE,
        CMD_SET_APP_BLOCK,
        CMD_SET_APP_IPV6,
        CMD_SYNC_RULES,
        CMD_SET_WIRELESS_ADB,
        CMD_SET_HOTSPOT,
        CMD_SET_HOTSPOT_UPSTREAM,
        CMD_GET_STATUS
    )

    /** Developer, diagnostic, and regression-testing commands shown under the secondary group. */
    val DEV_COMMANDS = listOf(
        CMD_LIST_CHANNELS,
        CMD_LIST_RULES,
        CMD_LIST_SCENARIOS,
        CMD_GET_DIAGNOSTICS,
        CMD_PROBE_CHANNEL,
        CMD_RESET_APP,
        CMD_GET_APP_TRAFFIC
    )

    val ALL_COMMANDS = TEMPLATE_COMMANDS + DEV_COMMANDS

    val READ_ONLY_COMMANDS = setOf(
        CMD_GET_STATUS,
        CMD_LIST_CHANNELS,
        CMD_LIST_RULES,
        CMD_LIST_SCENARIOS,
        CMD_GET_DIAGNOSTICS,
        CMD_PROBE_CHANNEL,
        CMD_GET_APP_TRAFFIC
    )

    fun isReadOnlyCommand(cmd: String): Boolean = cmd.trim().lowercase() in READ_ONLY_COMMANDS
}

enum class AutomationSource(val wireName: String) {
    PROVIDER("provider"),
    BROADCAST("broadcast")
}

data class AutomationAuthResult(
    val allowed: Boolean,
    val code: String,
    val message: String,
    val usedRootExempt: Boolean = false
)

fun authorizeAutomationRequest(
    enabled: Boolean,
    source: AutomationSource,
    callingUid: Int,
    allowRootWithoutToken: Boolean,
    tokenValid: Boolean
): AutomationAuthResult {
    if (!enabled) {
        return AutomationAuthResult(false, "disabled", "Automation API is disabled")
    }
    if (source == AutomationSource.PROVIDER &&
        allowRootWithoutToken &&
        (callingUid == AutomationProtocol.ROOT_UID || callingUid == AutomationProtocol.SHELL_UID)
    ) {
        return AutomationAuthResult(true, "ok", "Authorized via privileged UID", usedRootExempt = true)
    }
    return if (tokenValid) {
        AutomationAuthResult(true, "ok", "Authorized via token")
    } else {
        AutomationAuthResult(false, "invalid_token", "Missing or invalid automation token")
    }
}

sealed interface AutomationCommand {
    val name: String

    data class SetPause(val paused: Boolean?, val toggle: Boolean) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_PAUSE
    }

    data class SetScenario(
        val mode: ScenarioEngine.SelectionMode,
        val id: String?,
        val nameArg: String?,
        val action: ScenarioAction
    ) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_SCENARIO
    }

    data class SetAppRoute(val ruleKey: String, val target: String) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_APP_ROUTE
    }

    data class SetAppBlock(val ruleKey: String, val blocked: Boolean) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_APP_BLOCK
    }

    data class SetAppIpv6(val ruleKey: String, val disabled: Boolean) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_APP_IPV6
    }

    data object SyncRules : AutomationCommand {
        override val name = AutomationProtocol.CMD_SYNC_RULES
    }

    data class SetWirelessAdb(
        val enabled: Boolean,
        val mode: AdbMode?,
        val port: Int?
    ) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_WIRELESS_ADB
    }

    data class SetHotspot(val enabled: Boolean, val type: TetherType) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_HOTSPOT
    }

    data class SetHotspotUpstream(val target: String, val vpnKillSwitch: Boolean?) : AutomationCommand {
        override val name = AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM
    }

    data object GetStatus : AutomationCommand {
        override val name = AutomationProtocol.CMD_GET_STATUS
    }

    data object ListChannels : AutomationCommand {
        override val name = AutomationProtocol.CMD_LIST_CHANNELS
    }

    data class ListRules(
        val ruleKey: String? = null,
        val includeEffective: Boolean = true
    ) : AutomationCommand {
        override val name = AutomationProtocol.CMD_LIST_RULES
    }

    data object ListScenarios : AutomationCommand {
        override val name = AutomationProtocol.CMD_LIST_SCENARIOS
    }

    data object GetDiagnostics : AutomationCommand {
        override val name = AutomationProtocol.CMD_GET_DIAGNOSTICS
    }

    data class ProbeChannel(val target: String? = null) : AutomationCommand {
        override val name = AutomationProtocol.CMD_PROBE_CHANNEL
    }

    data class ResetApp(
        val ruleKey: String? = null,
        val resetAll: Boolean = false
    ) : AutomationCommand {
        override val name = AutomationProtocol.CMD_RESET_APP
    }

    data class GetAppTraffic(val ruleKey: String) : AutomationCommand {
        override val name = AutomationProtocol.CMD_GET_APP_TRAFFIC
    }
}

enum class ScenarioAction(val wireName: String) {
    REPLACE("replace"),
    ADD("add"),
    REMOVE("remove"),
    TOGGLE("toggle")
}

sealed interface ParseCommandResult {
    data class Valid(val command: AutomationCommand) : ParseCommandResult
    data class Invalid(val code: String, val message: String) : ParseCommandResult
}

data class ScenarioMutationResult(
    val ok: Boolean,
    val code: String = "ok",
    val message: String = "",
    val mode: ScenarioEngine.SelectionMode = ScenarioEngine.SelectionMode.AUTOMATIC,
    val manualIds: Set<String> = emptySet(),
    val matchedProfileName: String? = null
)

fun normalizeRouteTarget(raw: String): String {
    val trimmed = raw.trim()
    return when (trimmed.lowercase()) {
        "default" -> CHANNEL_DEFAULT
        "block", CHANNEL_BLOCK -> CHANNEL_BLOCK
        "wifi_only", "wifi-only", CHANNEL_WIFI_ONLY -> CHANNEL_WIFI_ONLY
        "vpn_only", "vpn-only", CHANNEL_VPN_ONLY -> CHANNEL_VPN_ONLY
        else -> trimmed
    }
}

private fun parseStrictBoolean(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
    "true", "1", "on", "yes" -> true
    "false", "0", "off", "no" -> false
    else -> null
}

fun parseAutomationCommand(commandName: String?, params: Map<String, String>): ParseCommandResult {
    val cmd = commandName?.trim()?.lowercase().orEmpty()
    if (cmd.isEmpty()) {
        return ParseCommandResult.Invalid("missing_command", "Missing command name")
    }
    return when (cmd) {
        AutomationProtocol.CMD_SET_PAUSE -> {
            val toggle = parseStrictBoolean(params[AutomationProtocol.KEY_TOGGLE]) == true
            val pausedRaw = params[AutomationProtocol.KEY_PAUSED]
            val paused = if (pausedRaw != null) {
                parseStrictBoolean(pausedRaw)
                    ?: return ParseCommandResult.Invalid("invalid_param", "Invalid 'paused' boolean")
            } else null
            if (!toggle && paused == null) {
                return ParseCommandResult.Invalid("missing_param", "Provide 'paused=true|false' or 'toggle=true'")
            }
            ParseCommandResult.Valid(AutomationCommand.SetPause(paused = paused, toggle = toggle))
        }

        AutomationProtocol.CMD_SET_SCENARIO -> {
            val modeRaw = params[AutomationProtocol.KEY_MODE]?.trim()?.lowercase()
            val id = params[AutomationProtocol.KEY_ID]?.trim()?.takeIf { it.isNotEmpty() }
            val nameArg = params[AutomationProtocol.KEY_NAME]?.trim()?.takeIf { it.isNotEmpty() }
            val mode = when (modeRaw) {
                "auto", "automatic" -> ScenarioEngine.SelectionMode.AUTOMATIC
                "manual" -> ScenarioEngine.SelectionMode.MANUAL
                "disabled", "off" -> ScenarioEngine.SelectionMode.DISABLED
                null, "" -> if (id != null || nameArg != null) {
                    ScenarioEngine.SelectionMode.MANUAL
                } else {
                    return ParseCommandResult.Invalid("missing_param", "Provide 'mode=auto|manual|disabled' or scenario 'id'/'name'")
                }
                else -> return ParseCommandResult.Invalid("invalid_param", "Invalid scenario mode: $modeRaw")
            }
            val actionRaw = params[AutomationProtocol.KEY_ACTION]?.trim()?.lowercase()
            val action = when (actionRaw) {
                null, "", "replace" -> ScenarioAction.REPLACE
                "add" -> ScenarioAction.ADD
                "remove", "del" -> ScenarioAction.REMOVE
                "toggle" -> ScenarioAction.TOGGLE
                else -> return ParseCommandResult.Invalid("invalid_param", "Invalid scenario action: $actionRaw")
            }
            ParseCommandResult.Valid(AutomationCommand.SetScenario(mode, id, nameArg, action))
        }

        AutomationProtocol.CMD_SET_APP_ROUTE -> {
            val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                ?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'package' or 'rule_key'")
            val targetRaw = params[AutomationProtocol.KEY_TARGET]?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'target'")
            ParseCommandResult.Valid(AutomationCommand.SetAppRoute(ruleKey, normalizeRouteTarget(targetRaw)))
        }

        AutomationProtocol.CMD_SET_APP_BLOCK -> {
            val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                ?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'package' or 'rule_key'")
            val blocked = parseStrictBoolean(params[AutomationProtocol.KEY_BLOCKED])
                ?: return ParseCommandResult.Invalid("invalid_param", "Missing or invalid 'blocked=true|false'")
            ParseCommandResult.Valid(AutomationCommand.SetAppBlock(ruleKey, blocked))
        }

        AutomationProtocol.CMD_SET_APP_IPV6 -> {
            val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                ?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'package' or 'rule_key'")
            val disabled = parseStrictBoolean(params[AutomationProtocol.KEY_DISABLED])
                ?: return ParseCommandResult.Invalid("invalid_param", "Missing or invalid 'disabled=true|false'")
            ParseCommandResult.Valid(AutomationCommand.SetAppIpv6(ruleKey, disabled))
        }

        AutomationProtocol.CMD_SYNC_RULES -> ParseCommandResult.Valid(AutomationCommand.SyncRules)

        AutomationProtocol.CMD_SET_WIRELESS_ADB -> {
            val enabled = parseStrictBoolean(params[AutomationProtocol.KEY_ENABLED])
                ?: return ParseCommandResult.Invalid("invalid_param", "Missing or invalid 'enabled=true|false'")
            val mode = when (val modeRaw = params[AutomationProtocol.KEY_MODE]?.trim()?.lowercase()) {
                null, "" -> null
                "tls" -> AdbMode.TLS
                "tcp" -> AdbMode.TCP
                else -> return ParseCommandResult.Invalid("invalid_param", "Invalid ADB mode: $modeRaw")
            }
            val portRaw = params[AutomationProtocol.KEY_PORT]?.trim()?.takeIf { it.isNotEmpty() }
            val port = if (portRaw != null) {
                portRaw.toIntOrNull()?.takeIf { it in 1024..65535 }
                    ?: return ParseCommandResult.Invalid("invalid_param", "Port must be 1024..65535")
            } else null
            ParseCommandResult.Valid(AutomationCommand.SetWirelessAdb(enabled, mode, port))
        }

        AutomationProtocol.CMD_SET_HOTSPOT -> {
            val enabled = parseStrictBoolean(params[AutomationProtocol.KEY_ENABLED])
                ?: return ParseCommandResult.Invalid("invalid_param", "Missing or invalid 'enabled=true|false'")
            val type = when (val typeRaw = params[AutomationProtocol.KEY_TYPE]?.trim()?.lowercase()) {
                null, "", "wifi" -> TetherType.WIFI
                "usb" -> TetherType.USB
                else -> return ParseCommandResult.Invalid("invalid_param", "Invalid tether type: $typeRaw")
            }
            ParseCommandResult.Valid(AutomationCommand.SetHotspot(enabled, type))
        }

        AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> {
            val target = params[AutomationProtocol.KEY_TARGET]?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'target'")
            val ksRaw = params[AutomationProtocol.KEY_VPN_KILL_SWITCH]
            val killSwitch = if (ksRaw != null) {
                parseStrictBoolean(ksRaw)
                    ?: return ParseCommandResult.Invalid("invalid_param", "Invalid 'vpn_kill_switch' boolean")
            } else null
            ParseCommandResult.Valid(AutomationCommand.SetHotspotUpstream(target, killSwitch))
        }

        AutomationProtocol.CMD_GET_STATUS -> ParseCommandResult.Valid(AutomationCommand.GetStatus)

        AutomationProtocol.CMD_LIST_CHANNELS -> ParseCommandResult.Valid(AutomationCommand.ListChannels)

        AutomationProtocol.CMD_LIST_RULES -> {
            val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                ?.trim()?.takeIf { it.isNotEmpty() }
            val effectiveRaw = params[AutomationProtocol.KEY_EFFECTIVE]
            val includeEffective = if (effectiveRaw != null) {
                parseStrictBoolean(effectiveRaw)
                    ?: return ParseCommandResult.Invalid("invalid_param", "Invalid 'effective' boolean")
            } else true
            ParseCommandResult.Valid(AutomationCommand.ListRules(ruleKey = ruleKey, includeEffective = includeEffective))
        }

        AutomationProtocol.CMD_LIST_SCENARIOS -> ParseCommandResult.Valid(AutomationCommand.ListScenarios)

        AutomationProtocol.CMD_GET_DIAGNOSTICS -> ParseCommandResult.Valid(AutomationCommand.GetDiagnostics)

        AutomationProtocol.CMD_PROBE_CHANNEL -> {
            val target = params[AutomationProtocol.KEY_TARGET]?.trim()?.takeIf { it.isNotEmpty() }
            ParseCommandResult.Valid(AutomationCommand.ProbeChannel(target = target))
        }

        AutomationProtocol.CMD_RESET_APP -> {
            val allRaw = params[AutomationProtocol.KEY_ALL]
            val resetAll = if (allRaw != null) {
                parseStrictBoolean(allRaw)
                    ?: return ParseCommandResult.Invalid("invalid_param", "Invalid 'all' boolean")
            } else false
            if (resetAll) {
                val confirmed = parseStrictBoolean(params[AutomationProtocol.KEY_CONFIRM]) == true
                if (!confirmed) {
                    return ParseCommandResult.Invalid("confirm_required", "Clearing all rules requires 'confirm=true'")
                }
                ParseCommandResult.Valid(AutomationCommand.ResetApp(ruleKey = null, resetAll = true))
            } else {
                val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                    ?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return ParseCommandResult.Invalid("missing_param", "Provide 'package'/'rule_key' or 'all=true&confirm=true'")
                ParseCommandResult.Valid(AutomationCommand.ResetApp(ruleKey = ruleKey, resetAll = false))
            }
        }

        AutomationProtocol.CMD_GET_APP_TRAFFIC -> {
            val ruleKey = (params[AutomationProtocol.KEY_RULE_KEY] ?: params[AutomationProtocol.KEY_PACKAGE])
                ?.trim()?.takeIf { it.isNotEmpty() }
                ?: return ParseCommandResult.Invalid("missing_param", "Missing 'package' or 'rule_key'")
            ParseCommandResult.Valid(AutomationCommand.GetAppTraffic(ruleKey = ruleKey))
        }

        else -> ParseCommandResult.Invalid("unknown_command", "Unknown command: $cmd")
    }
}

fun resolveScenarioMutation(
    profiles: List<ScenarioProfile>,
    currentMode: ScenarioEngine.SelectionMode,
    currentManualIds: Set<String>,
    cmd: AutomationCommand.SetScenario
): ScenarioMutationResult {
    return when (cmd.mode) {
        ScenarioEngine.SelectionMode.AUTOMATIC -> ScenarioMutationResult(
            ok = true,
            mode = ScenarioEngine.SelectionMode.AUTOMATIC,
            manualIds = currentManualIds,
            message = "Switched to automatic scenarios"
        )
        ScenarioEngine.SelectionMode.DISABLED -> ScenarioMutationResult(
            ok = true,
            mode = ScenarioEngine.SelectionMode.DISABLED,
            manualIds = currentManualIds,
            message = "Scenarios disabled"
        )
        ScenarioEngine.SelectionMode.MANUAL -> {
            if (cmd.id == null && cmd.nameArg == null) {
                return ScenarioMutationResult(
                    ok = true,
                    mode = ScenarioEngine.SelectionMode.MANUAL,
                    manualIds = currentManualIds,
                    message = "Switched to manual mode"
                )
            }
            val matched = when {
                cmd.id != null -> profiles.firstOrNull { it.id == cmd.id }
                    ?: return ScenarioMutationResult(
                        ok = false,
                        code = "scenario_not_found",
                        message = "Scenario id not found: ${cmd.id}"
                    )
                else -> {
                    val nameTarget = cmd.nameArg!!
                    val exactMatches = profiles.filter { it.name == nameTarget }
                    val candidates = exactMatches.ifEmpty {
                        profiles.filter { it.name.equals(nameTarget, ignoreCase = true) }
                    }
                    when (candidates.size) {
                        0 -> return ScenarioMutationResult(
                            ok = false,
                            code = "scenario_not_found",
                            message = "Scenario name not found: $nameTarget"
                        )
                        1 -> candidates.single()
                        else -> return ScenarioMutationResult(
                            ok = false,
                            code = "ambiguous_scenario_name",
                            message = "Multiple scenarios match '$nameTarget'; pass 'id' instead"
                        )
                    }
                }
            }
            val baseIds = if (currentMode == ScenarioEngine.SelectionMode.MANUAL) currentManualIds else emptySet()
            val nextIds = when (cmd.action) {
                ScenarioAction.REPLACE -> setOf(matched.id)
                ScenarioAction.ADD -> baseIds + matched.id
                ScenarioAction.REMOVE -> baseIds - matched.id
                ScenarioAction.TOGGLE -> if (matched.id in baseIds) baseIds - matched.id else baseIds + matched.id
            }
            ScenarioMutationResult(
                ok = true,
                mode = ScenarioEngine.SelectionMode.MANUAL,
                manualIds = nextIds,
                matchedProfileName = matched.name,
                message = "Scenario '${matched.name}' (${cmd.action.wireName}) applied"
            )
        }
    }
}

object AutomationTemplateBuilder {
    fun buildContentCallCommand(
        command: String,
        params: Map<String, String>,
        includeToken: Boolean,
        token: String
    ): String {
        val parts = mutableListOf(
            "content call",
            "--uri ${AutomationProtocol.PROVIDER_URI}",
            "--method $command"
        )
        params.forEach { (k, v) ->
            if (v.isNotBlank()) {
                parts += "--extra $k:s:${shellQuoteIfNeeded(v)}"
            }
        }
        if (includeToken && token.isNotBlank()) {
            parts += "--extra ${AutomationProtocol.EXTRA_TOKEN}:s:$token"
        }
        return parts.joinToString(" ")
    }

    fun buildAdbShellCommand(
        command: String,
        params: Map<String, String>,
        includeToken: Boolean,
        token: String
    ): String {
        val inner = buildContentCallCommand(command, params, includeToken, token)
        val escaped = inner
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
        return "adb shell su -c \"$escaped\""
    }

    fun buildTaskerIntentSpec(
        command: String,
        params: Map<String, String>,
        token: String
    ): String {
        val lines = mutableListOf(
            "Action: ${AutomationProtocol.ACTION_AUTOMATION}",
            "Package: io.github.linoleic.multiroute",
            "Class: com.multiroute.automation.AutomationReceiver",
            "Target: Broadcast Receiver",
            "Extra: ${AutomationProtocol.EXTRA_COMMAND}:$command",
            "Extra: ${AutomationProtocol.EXTRA_TOKEN}:$token"
        )
        params.forEach { (k, v) ->
            if (v.isNotBlank()) {
                lines += "Extra: $k:$v"
            }
        }
        return lines.joinToString("\n")
    }

    private fun shellQuoteIfNeeded(value: String): String {
        if (value.matches(Regex("[A-Za-z0-9._:@/-]+"))) return value
        return "'" + value.replace("'", "'\\''") + "'"
    }
}
