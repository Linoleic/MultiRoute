package com.multiroute.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.automation.AutomationAuditEntry
import com.multiroute.automation.AutomationCommand
import com.multiroute.automation.AutomationCommandExecutor
import com.multiroute.automation.AutomationConfigStore
import com.multiroute.automation.AutomationEvents
import com.multiroute.automation.AutomationExecutionResult
import com.multiroute.automation.AutomationProtocol
import com.multiroute.automation.AutomationTemplateBuilder
import com.multiroute.automation.ParseCommandResult
import com.multiroute.automation.parseAutomationCommand
import com.multiroute.ui.common.ExpressiveSegmentedRow
import com.multiroute.ui.common.SegmentedSwitchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AutomationOutputFormat { SHELL, ADB, TASKER }

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AutomationControlPanel(uiState: MainUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var enabled by remember { mutableStateOf(AutomationConfigStore.isEnabled(context)) }
    var allowRootNoToken by remember { mutableStateOf(AutomationConfigStore.isAllowRootWithoutToken(context)) }
    var token by remember { mutableStateOf(AutomationConfigStore.getOrCreateToken(context)) }
    var showToken by remember { mutableStateOf(false) }
    var confirmResetToken by remember { mutableStateOf(false) }
    var auditEntries by remember { mutableStateOf(AutomationConfigStore.loadAuditEntries(context)) }

    var selectedCmd by remember { mutableStateOf(AutomationProtocol.CMD_GET_STATUS) }
    var showCommandPicker by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var outputFormat by remember { mutableStateOf(AutomationOutputFormat.SHELL) }

    var pauseValue by remember { mutableStateOf("toggle") }
    var scenarioMode by remember { mutableStateOf("manual") }
    var scenarioAction by remember { mutableStateOf("replace") }
    var scenarioProfileId by remember { mutableStateOf(uiState.scenario.scenarioProfiles.firstOrNull()?.id) }
    var scenarioName by remember { mutableStateOf("") }
    var targetPkg by remember { mutableStateOf("com.example.app") }
    var routeTarget by remember { mutableStateOf("default") }
    var internetBlocked by remember { mutableStateOf(true) }
    var ipv6Disabled by remember { mutableStateOf(true) }
    var toggleEnabled by remember { mutableStateOf(true) }
    var adbMode by remember { mutableStateOf("") } // "" = keep current, "tls", "tcp"
    var adbPort by remember { mutableStateOf("5555") }
    var tetherType by remember { mutableStateOf("wifi") }
    var hotspotUpstream by remember { mutableStateOf("default") }
    var hotspotKillSwitch by remember { mutableStateOf("") } // "" = default, "true", "false"
    var listRulesFilterApp by remember { mutableStateOf(false) }
    var listRulesEffective by remember { mutableStateOf(true) }
    var probeTarget by remember { mutableStateOf("") } // "" = all non-hotspot channels

    var isRunningTest by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<AutomationExecutionResult?>(null) }
    var testRanWhileDisabled by remember { mutableStateOf(false) }
    var pendingMutatingCommand by remember { mutableStateOf<AutomationCommand?>(null) }

    LaunchedEffect(Unit) {
        AutomationEvents.audit.changes.collect {
            auditEntries = withContext(Dispatchers.IO) { AutomationConfigStore.loadAuditEntries(context) }
        }
    }

    fun copyWithToast(label: String, text: String, toastRes: Int) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(toastRes), Toast.LENGTH_SHORT).show()
    }

    val onlineChannels = remember(uiState.channels) {
        uiState.channels.filterNot { it.isHotspot }
    }
    val hotspotUpstreamOptions = remember(onlineChannels, uiState.supportsCellularData) {
        buildAutomationHotspotUpstreamOptions(onlineChannels, uiState.supportsCellularData)
    }
    val selectedHotspotTarget = resolveAutomationHotspotTarget(hotspotUpstream, hotspotUpstreamOptions)
    val selectedScenarioProfile = resolveAutomationScenarioProfile(
        scenarioProfileId,
        uiState.scenario.scenarioProfiles
    )
    LaunchedEffect(selectedHotspotTarget) {
        if (hotspotUpstream != selectedHotspotTarget) hotspotUpstream = selectedHotspotTarget
    }
    LaunchedEffect(uiState.scenario.scenarioProfiles, scenarioProfileId) {
        val resolved = resolveAutomationScenarioProfile(scenarioProfileId, uiState.scenario.scenarioProfiles)
        if (resolved?.id != scenarioProfileId) {
            scenarioProfileId = resolved?.id
            scenarioName = ""
        }
    }
    val isVpnUpstreamSelected = remember(selectedHotspotTarget, onlineChannels) {
        onlineChannels.any {
            it.isHotspotVpnUpstream() &&
                (it.id.equals(selectedHotspotTarget, true) || it.interfaceName.equals(selectedHotspotTarget, true))
        }
    }

    val customScenarioName = if (uiState.scenario.scenarioProfiles.isEmpty()) scenarioName else ""
    val params = remember(
        selectedCmd,
        pauseValue,
        scenarioMode,
        scenarioAction,
        customScenarioName,
        targetPkg,
        routeTarget,
        internetBlocked,
        ipv6Disabled,
        toggleEnabled,
        adbMode,
        adbPort,
        tetherType,
        selectedHotspotTarget,
        selectedScenarioProfile,
        hotspotKillSwitch,
        listRulesFilterApp,
        listRulesEffective,
        probeTarget,
        isVpnUpstreamSelected
    ) {
        when (selectedCmd) {
            AutomationProtocol.CMD_SET_PAUSE -> {
                if (pauseValue == "toggle") mapOf(AutomationProtocol.KEY_TOGGLE to "true")
                else mapOf(AutomationProtocol.KEY_PAUSED to pauseValue)
            }
            AutomationProtocol.CMD_SET_SCENARIO -> automationScenarioParams(
                scenarioMode, scenarioAction, selectedScenarioProfile, customScenarioName
            )
            AutomationProtocol.CMD_SET_APP_ROUTE -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim(),
                AutomationProtocol.KEY_TARGET to routeTarget
            )
            AutomationProtocol.CMD_SET_APP_BLOCK -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim(),
                AutomationProtocol.KEY_BLOCKED to internetBlocked.toString()
            )
            AutomationProtocol.CMD_SET_APP_IPV6 -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim(),
                AutomationProtocol.KEY_DISABLED to ipv6Disabled.toString()
            )
            AutomationProtocol.CMD_SET_WIRELESS_ADB -> buildMap {
                put(AutomationProtocol.KEY_ENABLED, toggleEnabled.toString())
                if (adbMode.isNotEmpty()) put(AutomationProtocol.KEY_MODE, adbMode)
                if (adbMode == "tcp" && adbPort.isNotBlank()) put(AutomationProtocol.KEY_PORT, adbPort.trim())
            }
            AutomationProtocol.CMD_SET_HOTSPOT -> mapOf(
                AutomationProtocol.KEY_ENABLED to toggleEnabled.toString(),
                AutomationProtocol.KEY_TYPE to tetherType
            )
            AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> buildMap {
                put(AutomationProtocol.KEY_TARGET, selectedHotspotTarget)
                if (isVpnUpstreamSelected && hotspotKillSwitch.isNotEmpty()) {
                    put(AutomationProtocol.KEY_VPN_KILL_SWITCH, hotspotKillSwitch)
                }
            }
            AutomationProtocol.CMD_LIST_RULES -> buildMap {
                if (listRulesFilterApp && targetPkg.isNotBlank()) {
                    put(AutomationProtocol.KEY_PACKAGE, targetPkg.trim())
                }
                if (!listRulesEffective) {
                    put(AutomationProtocol.KEY_EFFECTIVE, "false")
                }
            }
            AutomationProtocol.CMD_PROBE_CHANNEL -> buildMap {
                if (probeTarget.isNotBlank()) put(AutomationProtocol.KEY_TARGET, probeTarget)
            }
            AutomationProtocol.CMD_RESET_APP,
            AutomationProtocol.CMD_GET_APP_TRAFFIC -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim()
            )
            else -> emptyMap()
        }
    }

    LaunchedEffect(selectedCmd, params) {
        testResult = null
    }

    val displayToken = remember(showToken, token) {
        if (showToken) token else AutomationConfigStore.maskedToken(token)
    }
    val displaySnippet = remember(outputFormat, selectedCmd, params, allowRootNoToken, displayToken) {
        when (outputFormat) {
            AutomationOutputFormat.SHELL -> AutomationTemplateBuilder.buildContentCallCommand(
                command = selectedCmd,
                params = params,
                includeToken = !allowRootNoToken,
                token = displayToken
            )
            AutomationOutputFormat.ADB -> AutomationTemplateBuilder.buildAdbShellCommand(
                command = selectedCmd,
                params = params,
                includeToken = !allowRootNoToken,
                token = displayToken
            )
            AutomationOutputFormat.TASKER -> AutomationTemplateBuilder.buildTaskerIntentSpec(
                command = selectedCmd,
                params = params,
                token = displayToken
            )
        }
    }
    val copySnippet = remember(outputFormat, selectedCmd, params, allowRootNoToken, token) {
        when (outputFormat) {
            AutomationOutputFormat.SHELL -> AutomationTemplateBuilder.buildContentCallCommand(
                command = selectedCmd,
                params = params,
                includeToken = !allowRootNoToken,
                token = token
            )
            AutomationOutputFormat.ADB -> AutomationTemplateBuilder.buildAdbShellCommand(
                command = selectedCmd,
                params = params,
                includeToken = !allowRootNoToken,
                token = token
            )
            AutomationOutputFormat.TASKER -> AutomationTemplateBuilder.buildTaskerIntentSpec(
                command = selectedCmd,
                params = params,
                token = token
            )
        }
    }

    fun executeTestCommand(cmd: AutomationCommand) {
        isRunningTest = true
        testRanWhileDisabled = !enabled
        scope.launch {
            try {
                testResult = AutomationCommandExecutor.execute(context, cmd)
            } catch (e: Exception) {
                testResult = AutomationExecutionResult(false, "error", e.message ?: "Execution failed")
            } finally {
                isRunningTest = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Switches
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SegmentedSwitchItem(
                title = stringResource(R.string.automation_master_title),
                summary = stringResource(R.string.automation_master_desc),
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    AutomationConfigStore.setEnabled(context, it)
                    token = AutomationConfigStore.getOrCreateToken(context)
                },
                icon = R.drawable.ic_symbol_code,
                index = 0,
                count = 2,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
            SegmentedSwitchItem(
                title = stringResource(R.string.automation_root_exempt_title),
                summary = stringResource(R.string.automation_root_exempt_desc),
                checked = allowRootNoToken,
                enabled = enabled,
                onCheckedChange = {
                    allowRootNoToken = it
                    AutomationConfigStore.setAllowRootWithoutToken(context, it)
                },
                icon = R.drawable.ic_symbol_security,
                index = 1,
                count = 2,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        }

        // 2. API Token card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.automation_token_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    IconButton(onClick = { showToken = !showToken }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            painter = painterResource(
                                if (showToken) R.drawable.ic_symbol_visibility_off else R.drawable.ic_symbol_visibility
                            ),
                            contentDescription = stringResource(R.string.automation_token_reveal_cd),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                ) {
                    Text(
                        text = if (showToken) token else AutomationConfigStore.maskedToken(token),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = stringResource(R.string.automation_token_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { copyWithToast("MultiRoute API Key", token, R.string.automation_token_copied) }
                    ) {
                        Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.automation_token_copy))
                    }
                    OutlinedButton(onClick = { confirmResetToken = true }) {
                        Icon(painterResource(R.drawable.ic_symbol_refresh), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.automation_token_reset))
                    }
                }
            }
        }

        // 3. Interactive command template builder
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.automation_templates_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = stringResource(R.string.automation_templates_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Grouped command picker row
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth().clickable { showCommandPicker = true }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(commandLabelRes(selectedCmd)),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                CommandWireBadge(selectedCmd)
                            }
                            Text(
                                text = stringResource(commandDescRes(selectedCmd)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_expand_more),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Dynamic parameter controls
                when (selectedCmd) {
                    AutomationProtocol.CMD_SET_PAUSE -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            "toggle" to R.string.automation_opt_toggle,
                            "true" to R.string.automation_opt_pause,
                            "false" to R.string.automation_opt_resume
                        ).forEach { (value, labelRes) ->
                            FilterChip(
                                selected = pauseValue == value,
                                onClick = { pauseValue = value },
                                label = { Text(stringResource(labelRes)) }
                            )
                        }
                    }

                    AutomationProtocol.CMD_SET_SCENARIO -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "auto" to R.string.automation_opt_auto,
                                "manual" to R.string.automation_opt_manual,
                                "disabled" to R.string.automation_opt_disabled
                            ).forEach { (m, labelRes) ->
                                FilterChip(
                                    selected = scenarioMode == m,
                                    onClick = { scenarioMode = m },
                                    label = { Text(stringResource(labelRes)) }
                                )
                            }
                        }
                        if (scenarioMode == "manual") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "replace" to R.string.automation_opt_action_replace,
                                    "add" to R.string.automation_opt_action_add,
                                    "remove" to R.string.automation_opt_action_remove,
                                    "toggle" to R.string.automation_opt_action_toggle
                                ).forEach { (act, labelRes) ->
                                    FilterChip(
                                        selected = scenarioAction == act,
                                        onClick = { scenarioAction = act },
                                        label = { Text(stringResource(labelRes)) }
                                    )
                                }
                            }
                            if (uiState.scenario.scenarioProfiles.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    uiState.scenario.scenarioProfiles.forEach { profile ->
                                        FilterChip(
                                            selected = scenarioProfileId == profile.id,
                                            onClick = { scenarioProfileId = profile.id },
                                            label = {
                                                Text(automationScenarioOptionLabel(profile, uiState.scenario.scenarioProfiles))
                                            }
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.automation_opt_no_scenarios),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = scenarioName,
                                    onValueChange = { scenarioName = it },
                                    label = { Text(stringResource(R.string.automation_opt_scenario_name)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    AutomationProtocol.CMD_SET_APP_ROUTE -> {
                        PackageInputWithPicker(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            onOpenPicker = { showAppPicker = true }
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                "wifi_only" to R.string.automation_opt_policy_wifi_only,
                                "vpn_only" to R.string.automation_opt_policy_vpn_only,
                                "default" to R.string.automation_opt_policy_default
                            ).forEach { (t, labelRes) ->
                                FilterChip(
                                    selected = routeTarget == t,
                                    onClick = { routeTarget = t },
                                    label = { Text(stringResource(labelRes)) }
                                )
                            }
                            onlineChannels.forEach { ch ->
                                val label = if (ch.isVpn) "VPN · ${ch.vpnAppLabel ?: ch.interfaceName}" else ch.shortName
                                FilterChip(
                                    selected = routeTarget == ch.id,
                                    onClick = { routeTarget = ch.id },
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }

                    AutomationProtocol.CMD_SET_APP_BLOCK,
                    AutomationProtocol.CMD_SET_APP_IPV6 -> {
                        val block = selectedCmd == AutomationProtocol.CMD_SET_APP_BLOCK
                        val restricted = if (block) internetBlocked else ipv6Disabled
                        val setRestricted: (Boolean) -> Unit = {
                            if (block) internetBlocked = it else ipv6Disabled = it
                        }
                        PackageInputWithPicker(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            onOpenPicker = { showAppPicker = true }
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = restricted,
                                onClick = { setRestricted(true) },
                                label = {
                                    Text(stringResource(if (block) R.string.policy_block_internet else R.string.automation_opt_ipv6_disable))
                                }
                            )
                            FilterChip(
                                selected = !restricted,
                                onClick = { setRestricted(false) },
                                label = {
                                    Text(stringResource(if (block) R.string.unblock_internet else R.string.automation_opt_ipv6_enable))
                                }
                            )
                        }
                    }

                    AutomationProtocol.CMD_SET_WIRELESS_ADB -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = toggleEnabled,
                                onClick = { toggleEnabled = true },
                                label = { Text(stringResource(R.string.automation_opt_on)) }
                            )
                            FilterChip(
                                selected = !toggleEnabled,
                                onClick = { toggleEnabled = false },
                                label = { Text(stringResource(R.string.automation_opt_off)) }
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "" to stringResource(R.string.automation_opt_keep_current),
                                "tls" to "TLS",
                                "tcp" to "TCP"
                            ).forEach { (modeVal, label) ->
                                FilterChip(
                                    selected = adbMode == modeVal,
                                    onClick = { adbMode = modeVal },
                                    label = { Text(label) }
                                )
                            }
                        }
                        if (adbMode == "tcp") {
                            OutlinedTextField(
                                value = adbPort,
                                onValueChange = { input -> adbPort = input.filter { it.isDigit() }.take(5) },
                                label = { Text(stringResource(R.string.automation_opt_adb_port)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    AutomationProtocol.CMD_SET_HOTSPOT -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = toggleEnabled,
                                onClick = { toggleEnabled = true },
                                label = { Text(stringResource(R.string.automation_opt_on)) }
                            )
                            FilterChip(
                                selected = !toggleEnabled,
                                onClick = { toggleEnabled = false },
                                label = { Text(stringResource(R.string.automation_opt_off)) }
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = tetherType == "wifi",
                                onClick = { tetherType = "wifi" },
                                label = { Text(stringResource(R.string.automation_opt_tether_wifi)) }
                            )
                            FilterChip(
                                selected = tetherType == "usb",
                                onClick = { tetherType = "usb" },
                                label = { Text(stringResource(R.string.automation_opt_tether_usb)) }
                            )
                        }
                    }

                    AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            hotspotUpstreamOptions.forEach { option ->
                                val ch = option.channel
                                val label = when {
                                    option.target == "default" -> stringResource(R.string.automation_opt_policy_default)
                                    option.target == "cellular" && ch == null -> stringResource(R.string.automation_opt_upstream_cellular)
                                    ch?.isHotspotVpnUpstream() == true -> "VPN · ${ch.vpnAppLabel ?: ch.interfaceName}"
                                    ch != null -> ch.shortName
                                    else -> option.target
                                }
                                FilterChip(
                                    selected = selectedHotspotTarget.equals(option.target, ignoreCase = true),
                                    onClick = { hotspotUpstream = option.target },
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                        if (isVpnUpstreamSelected) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.automation_opt_kill_switch),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "" to R.string.automation_opt_default,
                                    "true" to R.string.automation_opt_on,
                                    "false" to R.string.automation_opt_off
                                ).forEach { (ksVal, labelRes) ->
                                    FilterChip(
                                        selected = hotspotKillSwitch == ksVal,
                                        onClick = { hotspotKillSwitch = ksVal },
                                        label = { Text(stringResource(labelRes)) }
                                    )
                                }
                            }
                        }
                    }

                    AutomationProtocol.CMD_LIST_RULES -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = !listRulesFilterApp,
                                onClick = { listRulesFilterApp = false },
                                label = { Text(stringResource(R.string.automation_opt_scope_all_rules)) }
                            )
                            FilterChip(
                                selected = listRulesFilterApp,
                                onClick = { listRulesFilterApp = true },
                                label = { Text(stringResource(R.string.automation_opt_scope_single_app)) }
                            )
                            FilterChip(
                                selected = listRulesEffective,
                                onClick = { listRulesEffective = !listRulesEffective },
                                label = { Text(stringResource(R.string.automation_opt_effective_overlay)) }
                            )
                        }
                        if (listRulesFilterApp) {
                            PackageInputWithPicker(
                                value = targetPkg,
                                onValueChange = { targetPkg = it },
                                onOpenPicker = { showAppPicker = true }
                            )
                        }
                    }

                    AutomationProtocol.CMD_PROBE_CHANNEL -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = probeTarget.isEmpty(),
                            onClick = { probeTarget = "" },
                            label = { Text(stringResource(R.string.automation_opt_all_channels)) }
                        )
                        onlineChannels.forEach { ch ->
                            val label = if (ch.isVpn) "VPN · ${ch.vpnAppLabel ?: ch.interfaceName}" else ch.shortName
                            FilterChip(
                                selected = probeTarget == ch.id,
                                onClick = { probeTarget = ch.id },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }

                    AutomationProtocol.CMD_RESET_APP -> {
                        PackageInputWithPicker(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            onOpenPicker = { showAppPicker = true }
                        )
                        Text(
                            text = stringResource(R.string.automation_opt_reset_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    AutomationProtocol.CMD_GET_APP_TRAFFIC -> {
                        PackageInputWithPicker(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            onOpenPicker = { showAppPicker = true }
                        )
                    }

                    else -> Unit
                }

                // 3-format expressive segmented switcher
                val formatOptions = listOf(
                    AutomationOutputFormat.SHELL to stringResource(R.string.automation_format_shell),
                    AutomationOutputFormat.ADB to stringResource(R.string.automation_format_adb),
                    AutomationOutputFormat.TASKER to stringResource(R.string.automation_format_tasker),
                )
                ExpressiveSegmentedRow(
                    options = formatOptions,
                    selected = outputFormat,
                    onSelect = { outputFormat = it },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                )

                // Single preview box
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                ) {
                    Text(
                        text = displaySnippet,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }

                // Action row: Copy + Test run
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { copyWithToast("MultiRoute Automation Command", copySnippet, R.string.automation_template_copied) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.automation_copy_command), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        enabled = !isRunningTest,
                        onClick = {
                            when (val parsed = parseAutomationCommand(selectedCmd, params)) {
                                is ParseCommandResult.Invalid -> {
                                    testRanWhileDisabled = false
                                    testResult = AutomationExecutionResult(false, parsed.code, parsed.message)
                                }
                                is ParseCommandResult.Valid -> {
                                    if (AutomationProtocol.isReadOnlyCommand(selectedCmd)) {
                                        executeTestCommand(parsed.command)
                                    } else {
                                        pendingMutatingCommand = parsed.command
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isRunningTest) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.automation_test_running), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Icon(painterResource(R.drawable.ic_symbol_play_arrow), contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.automation_test_run), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                testResult?.let { result ->
                    AutomationTestResultBox(
                        result = result,
                        apiDisabledNote = testRanWhileDisabled,
                        onCopy = { payload ->
                            copyWithToast("MultiRoute Automation Result", payload, R.string.automation_test_result_copied)
                        },
                        onClose = { testResult = null }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.automation_docs_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = {
                            val docsFile = if (Locale.getDefault().language.equals("zh", ignoreCase = true)) {
                                "AUTOMATION_CN.md"
                            } else {
                                "AUTOMATION.md"
                            }
                            val url = "https://github.com/Linoleic/MultiRoute/blob/master/$docsFile"
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(stringResource(R.string.automation_docs_button))
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // 4. Recent API calls audit card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.automation_audit_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Row {
                        IconButton(
                            onClick = { auditEntries = AutomationConfigStore.loadAuditEntries(context) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(painterResource(R.drawable.ic_symbol_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        if (auditEntries.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    AutomationConfigStore.clearAuditEntries(context)
                                    auditEntries = emptyList()
                                }
                            ) {
                                Text(stringResource(R.string.automation_audit_clear))
                            }
                        }
                    }
                }
                if (auditEntries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.automation_audit_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    auditEntries.take(10).forEach { entry ->
                        AuditEntryRow(entry)
                    }
                }
            }
        }
    }

    if (showCommandPicker) {
        AutomationCommandPickerDialog(
            selectedCmd = selectedCmd,
            onSelect = { selectedCmd = it },
            onDismiss = { showCommandPicker = false }
        )
    }

    if (showAppPicker) {
        AutomationAppPickerDialog(
            apps = uiState.routing.baseApps,
            onSelect = { targetPkg = it },
            onDismiss = { showAppPicker = false }
        )
    }

    pendingMutatingCommand?.let { cmd ->
        AlertDialog(
            onDismissRequest = { pendingMutatingCommand = null },
            title = {
                Text(
                    stringResource(
                        R.string.automation_test_confirm_title,
                        stringResource(commandLabelRes(cmd.name))
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.automation_test_confirm_message,
                        cmd.name
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingMutatingCommand = null
                        executeTestCommand(cmd)
                    }
                ) {
                    Text(stringResource(R.string.automation_test_confirm_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMutatingCommand = null }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        )
    }

    if (confirmResetToken) {
        AlertDialog(
            onDismissRequest = { confirmResetToken = false },
            title = { Text(stringResource(R.string.automation_token_reset_title)) },
            text = { Text(stringResource(R.string.automation_token_reset_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmResetToken = false
                        token = AutomationConfigStore.resetToken(context)
                        Toast.makeText(context, context.getString(R.string.automation_token_reset_done), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(stringResource(R.string.automation_token_reset_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetToken = false }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        )
    }
}

@Composable
private fun PackageInputWithPicker(
    value: String,
    onValueChange: (String) -> Unit,
    onOpenPicker: () -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.automation_param_package)) },
        singleLine = true,
        trailingIcon = {
            TextButton(
                onClick = onOpenPicker,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(stringResource(R.string.automation_pick_app), style = MaterialTheme.typography.labelMedium)
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AuditEntryRow(entry: AutomationAuditEntry) {
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "$timeText · ${entry.command}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (entry.source == "provider") stringResource(R.string.automation_audit_source_provider) else stringResource(R.string.automation_audit_source_broadcast)} · ${entry.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (entry.ok) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    text = if (entry.ok) stringResource(R.string.automation_audit_ok) else stringResource(R.string.automation_audit_denied),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.ok) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
