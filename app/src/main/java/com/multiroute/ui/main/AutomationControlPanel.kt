package com.multiroute.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.automation.AutomationAuditEntry
import com.multiroute.automation.AutomationConfigStore
import com.multiroute.automation.AutomationEvents
import com.multiroute.automation.AutomationProtocol
import com.multiroute.automation.AutomationTemplateBuilder
import com.multiroute.ui.common.SegmentedSwitchItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutomationControlPanel(uiState: MainUiState) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(AutomationConfigStore.isEnabled(context)) }
    var allowRootNoToken by remember { mutableStateOf(AutomationConfigStore.isAllowRootWithoutToken(context)) }
    var token by remember { mutableStateOf(AutomationConfigStore.getOrCreateToken(context)) }
    var showToken by remember { mutableStateOf(false) }
    var confirmResetToken by remember { mutableStateOf(false) }
    var auditEntries by remember { mutableStateOf(AutomationConfigStore.loadAuditEntries(context)) }

    var selectedCmd by remember { mutableStateOf(AutomationProtocol.CMD_GET_STATUS) }
    var pauseValue by remember { mutableStateOf("toggle") }
    var scenarioMode by remember { mutableStateOf("manual") }
    var scenarioName by remember(uiState.scenario.scenarioProfiles) {
        mutableStateOf(uiState.scenario.scenarioProfiles.firstOrNull()?.name.orEmpty())
    }
    var targetPkg by remember { mutableStateOf("com.example.app") }
    var routeTarget by remember { mutableStateOf("block") }
    var ipv6Disabled by remember { mutableStateOf(true) }
    var toggleEnabled by remember { mutableStateOf(true) }
    var tetherType by remember { mutableStateOf("wifi") }
    var hotspotUpstream by remember { mutableStateOf("default") }

    LaunchedEffect(Unit) {
        AutomationEvents.mutations.collect {
            auditEntries = AutomationConfigStore.loadAuditEntries(context)
        }
    }

    fun copyWithToast(label: String, text: String, toastRes: Int) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(toastRes), Toast.LENGTH_SHORT).show()
    }

    val params = remember(
        selectedCmd,
        pauseValue,
        scenarioMode,
        scenarioName,
        targetPkg,
        routeTarget,
        ipv6Disabled,
        toggleEnabled,
        tetherType,
        hotspotUpstream
    ) {
        when (selectedCmd) {
            AutomationProtocol.CMD_SET_PAUSE -> {
                if (pauseValue == "toggle") mapOf(AutomationProtocol.KEY_TOGGLE to "true")
                else mapOf(AutomationProtocol.KEY_PAUSED to pauseValue)
            }
            AutomationProtocol.CMD_SET_SCENARIO -> buildMap {
                put(AutomationProtocol.KEY_MODE, scenarioMode)
                if (scenarioMode == "manual" && scenarioName.isNotBlank()) {
                    put(AutomationProtocol.KEY_NAME, scenarioName)
                }
            }
            AutomationProtocol.CMD_SET_APP_ROUTE -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim(),
                AutomationProtocol.KEY_TARGET to routeTarget
            )
            AutomationProtocol.CMD_SET_APP_IPV6 -> mapOf(
                AutomationProtocol.KEY_PACKAGE to targetPkg.trim(),
                AutomationProtocol.KEY_DISABLED to ipv6Disabled.toString()
            )
            AutomationProtocol.CMD_SET_WIRELESS_ADB -> mapOf(
                AutomationProtocol.KEY_ENABLED to toggleEnabled.toString()
            )
            AutomationProtocol.CMD_SET_HOTSPOT -> mapOf(
                AutomationProtocol.KEY_ENABLED to toggleEnabled.toString(),
                AutomationProtocol.KEY_TYPE to tetherType
            )
            AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> mapOf(
                AutomationProtocol.KEY_TARGET to hotspotUpstream
            )
            else -> emptyMap()
        }
    }

    val displayToken = remember(showToken, token) {
        if (showToken) token else AutomationConfigStore.maskedToken(token)
    }
    val shellDisplaySnippet = remember(selectedCmd, params, allowRootNoToken, displayToken) {
        AutomationTemplateBuilder.buildContentCallCommand(
            command = selectedCmd,
            params = params,
            includeToken = !allowRootNoToken,
            token = displayToken
        )
    }
    val shellCopySnippet = remember(selectedCmd, params, allowRootNoToken, token) {
        AutomationTemplateBuilder.buildContentCallCommand(
            command = selectedCmd,
            params = params,
            includeToken = !allowRootNoToken,
            token = token
        )
    }
    val intentDisplaySnippet = remember(selectedCmd, params, displayToken) {
        AutomationTemplateBuilder.buildTaskerIntentSpec(
            command = selectedCmd,
            params = params,
            token = displayToken
        )
    }
    val intentCopySnippet = remember(selectedCmd, params, token) {
        AutomationTemplateBuilder.buildTaskerIntentSpec(
            command = selectedCmd,
            params = params,
            token = token
        )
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
                        onClick = { copyWithToast("MultiRoute Token", token, R.string.automation_token_copied) }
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

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationProtocol.TEMPLATE_COMMANDS.forEach { cmd ->
                        FilterChip(
                            selected = selectedCmd == cmd,
                            onClick = { selectedCmd = cmd },
                            label = { Text(stringResource(commandLabelRes(cmd))) }
                        )
                    }
                }

                when (selectedCmd) {
                    AutomationProtocol.CMD_SET_PAUSE -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("toggle", "true", "false").forEach { value ->
                            FilterChip(
                                selected = pauseValue == value,
                                onClick = { pauseValue = value },
                                label = { Text(value) }
                            )
                        }
                    }
                    AutomationProtocol.CMD_SET_SCENARIO -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("auto", "manual", "disabled").forEach { m ->
                                FilterChip(
                                    selected = scenarioMode == m,
                                    onClick = { scenarioMode = m },
                                    label = { Text(m) }
                                )
                            }
                        }
                        if (scenarioMode == "manual" && uiState.scenario.scenarioProfiles.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                uiState.scenario.scenarioProfiles.forEach { profile ->
                                    FilterChip(
                                        selected = scenarioName == profile.name,
                                        onClick = { scenarioName = profile.name },
                                        label = { Text(profile.name) }
                                    )
                                }
                            }
                        }
                    }
                    AutomationProtocol.CMD_SET_APP_ROUTE -> {
                        OutlinedTextField(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            label = { Text(stringResource(R.string.automation_param_package)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("block", "wifi_only", "vpn_only", "default").forEach { t ->
                                FilterChip(
                                    selected = routeTarget == t,
                                    onClick = { routeTarget = t },
                                    label = { Text(t) }
                                )
                            }
                        }
                    }
                    AutomationProtocol.CMD_SET_APP_IPV6 -> {
                        OutlinedTextField(
                            value = targetPkg,
                            onValueChange = { targetPkg = it },
                            label = { Text(stringResource(R.string.automation_param_package)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = ipv6Disabled, onClick = { ipv6Disabled = true }, label = { Text("disabled=true") })
                            FilterChip(selected = !ipv6Disabled, onClick = { ipv6Disabled = false }, label = { Text("disabled=false") })
                        }
                    }
                    AutomationProtocol.CMD_SET_WIRELESS_ADB -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = toggleEnabled, onClick = { toggleEnabled = true }, label = { Text("enabled=true") })
                        FilterChip(selected = !toggleEnabled, onClick = { toggleEnabled = false }, label = { Text("enabled=false") })
                    }
                    AutomationProtocol.CMD_SET_HOTSPOT -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = toggleEnabled, onClick = { toggleEnabled = true }, label = { Text("enabled=true") })
                            FilterChip(selected = !toggleEnabled, onClick = { toggleEnabled = false }, label = { Text("enabled=false") })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = tetherType == "wifi", onClick = { tetherType = "wifi" }, label = { Text("type=wifi") })
                            FilterChip(selected = tetherType == "usb", onClick = { tetherType = "usb" }, label = { Text("type=usb") })
                        }
                    }
                    AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val candidates = buildList {
                            add("default")
                            add("cellular")
                            uiState.channels.filterNot { it.isHotspot }.forEach { add(it.id) }
                        }.distinct()
                        candidates.forEach { t ->
                            FilterChip(
                                selected = hotspotUpstream == t,
                                onClick = { hotspotUpstream = t },
                                label = { Text(t) }
                            )
                        }
                    }
                    else -> Unit
                }

                TemplateSnippetBox(
                    title = stringResource(R.string.automation_template_shell_title),
                    snippet = shellDisplaySnippet,
                    onCopy = { copyWithToast("MultiRoute Shell Command", shellCopySnippet, R.string.automation_template_copied) }
                )
                TemplateSnippetBox(
                    title = stringResource(R.string.automation_template_intent_title),
                    snippet = intentDisplaySnippet,
                    onCopy = { copyWithToast("MultiRoute Intent Spec", intentCopySnippet, R.string.automation_template_copied) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text(
                    text = stringResource(R.string.automation_docs_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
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
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.automation_docs_button))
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
private fun TemplateSnippetBox(title: String, snippet: String, onCopy: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Icon(painterResource(R.drawable.ic_symbol_content_copy), contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.automation_template_copy), style = MaterialTheme.typography.labelMedium)
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest
        ) {
            Text(
                text = snippet,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().padding(10.dp)
            )
        }
    }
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

private fun commandLabelRes(cmd: String): Int = when (cmd) {
    AutomationProtocol.CMD_SET_PAUSE -> R.string.automation_cmd_set_pause
    AutomationProtocol.CMD_SET_SCENARIO -> R.string.automation_cmd_set_scenario
    AutomationProtocol.CMD_SET_APP_ROUTE -> R.string.automation_cmd_set_app_route
    AutomationProtocol.CMD_SET_APP_IPV6 -> R.string.automation_cmd_set_app_ipv6
    AutomationProtocol.CMD_SYNC_RULES -> R.string.automation_cmd_sync_rules
    AutomationProtocol.CMD_SET_WIRELESS_ADB -> R.string.automation_cmd_set_wireless_adb
    AutomationProtocol.CMD_SET_HOTSPOT -> R.string.automation_cmd_set_hotspot
    AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> R.string.automation_cmd_set_hotspot_upstream
    else -> R.string.automation_cmd_get_status
}
