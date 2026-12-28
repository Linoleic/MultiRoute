package com.multiroute.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.automation.AutomationExecutionResult
import com.multiroute.automation.AutomationProtocol
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_DEFAULT
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AutomationCommandPickerDialog(
    selectedCmd: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_picker_cmd_title)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item {
                    CommandGroupHeader(
                        stringResource(
                            R.string.automation_group_control,
                            AutomationProtocol.TEMPLATE_COMMANDS.size
                        )
                    )
                }
                items(AutomationProtocol.TEMPLATE_COMMANDS, key = { it }) { cmd ->
                    CommandPickerRow(
                        cmd = cmd,
                        selected = cmd == selectedCmd,
                        onClick = {
                            onSelect(cmd)
                            onDismiss()
                        }
                    )
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    CommandGroupHeader(
                        stringResource(
                            R.string.automation_group_dev,
                            AutomationProtocol.DEV_COMMANDS.size
                        )
                    )
                }
                items(AutomationProtocol.DEV_COMMANDS, key = { it }) { cmd ->
                    CommandPickerRow(
                        cmd = cmd,
                        selected = cmd == selectedCmd,
                        onClick = {
                            onSelect(cmd)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
}

@Composable
private fun CommandGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp, start = 4.dp)
    )
}

@Composable
private fun CommandPickerRow(
    cmd: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(commandLabelRes(cmd)),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    CommandWireBadge(cmd)
                }
                Text(
                    text = stringResource(commandDescRes(cmd)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
internal fun CommandWireBadge(cmd: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = cmd,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun AutomationAppPickerDialog(
    apps: List<AppItem>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    val filtered = remember(apps, query, showSystem) {
        val q = query.trim()
        apps.filter { app ->
            val includeByType = showSystem || q.isNotEmpty() || !app.isSystemApp || app.targetChannelId != CHANNEL_DEFAULT
            if (!includeByType) return@filter false
            q.isEmpty() ||
                app.appName.contains(q, ignoreCase = true) ||
                app.packageName.contains(q, ignoreCase = true) ||
                app.ruleKey.contains(q, ignoreCase = true)
        }.sortedWith(
            compareByDescending<AppItem> { it.targetChannelId != CHANNEL_DEFAULT }
                .thenBy { it.appName.lowercase() }
                .thenBy { it.userId }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_picker_app_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.automation_picker_app_search)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_search),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FilterChip(
                    selected = showSystem,
                    onClick = { showSystem = !showSystem },
                    label = { Text(stringResource(R.string.automation_picker_show_system)) }
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = stringResource(R.string.automation_picker_app_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it.ruleKey }) { app ->
                            val displayName = if (app.userId > 0) "${app.appName} (${app.userId})" else app.appName
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    onSelect(app.ruleKey)
                                    onDismiss()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = displayName,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = app.ruleKey,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (app.targetChannelId != CHANNEL_DEFAULT) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = app.targetChannelId,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
}

@Composable
internal fun AutomationTestResultBox(
    result: AutomationExecutionResult,
    apiDisabledNote: Boolean,
    onCopy: (String) -> Unit,
    onClose: () -> Unit
) {
    val formattedJson = remember(result.dataJson) {
        prettyPrintJson(result.dataJson)
    }
    val copyPayload = remember(result, formattedJson) {
        if (!formattedJson.isNullOrBlank()) formattedJson else result.toJsonString()
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (result.ok) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = result.code,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (result.ok) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = result.message,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    onClick = { onCopy(copyPayload) },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_content_copy),
                        contentDescription = stringResource(R.string.automation_test_copy_result),
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_close),
                        contentDescription = stringResource(R.string.ui_cancel),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (apiDisabledNote) {
                Text(
                    text = stringResource(R.string.automation_test_disabled_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!formattedJson.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text = formattedJson,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }
        }
    }
}

private fun prettyPrintJson(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching {
        when {
            text.startsWith("{") -> JSONObject(text).toString(2)
            text.startsWith("[") -> JSONArray(text).toString(2)
            else -> text
        }
    }.getOrDefault(text)
}

internal fun commandLabelRes(cmd: String): Int = when (cmd) {
    AutomationProtocol.CMD_SET_PAUSE -> R.string.automation_cmd_set_pause
    AutomationProtocol.CMD_SET_SCENARIO -> R.string.automation_cmd_set_scenario
    AutomationProtocol.CMD_SET_APP_ROUTE -> R.string.automation_cmd_set_app_route
    AutomationProtocol.CMD_SET_APP_BLOCK -> R.string.automation_cmd_set_app_block
    AutomationProtocol.CMD_SET_APP_IPV6 -> R.string.automation_cmd_set_app_ipv6
    AutomationProtocol.CMD_SYNC_RULES -> R.string.automation_cmd_sync_rules
    AutomationProtocol.CMD_SET_WIRELESS_ADB -> R.string.automation_cmd_set_wireless_adb
    AutomationProtocol.CMD_SET_HOTSPOT -> R.string.automation_cmd_set_hotspot
    AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> R.string.automation_cmd_set_hotspot_upstream
    AutomationProtocol.CMD_GET_STATUS -> R.string.automation_cmd_get_status
    AutomationProtocol.CMD_LIST_CHANNELS -> R.string.automation_cmd_list_channels
    AutomationProtocol.CMD_LIST_RULES -> R.string.automation_cmd_list_rules
    AutomationProtocol.CMD_LIST_SCENARIOS -> R.string.automation_cmd_list_scenarios
    AutomationProtocol.CMD_GET_DIAGNOSTICS -> R.string.automation_cmd_get_diagnostics
    AutomationProtocol.CMD_PROBE_CHANNEL -> R.string.automation_cmd_probe_channel
    AutomationProtocol.CMD_RESET_APP -> R.string.automation_cmd_reset_app
    AutomationProtocol.CMD_GET_APP_TRAFFIC -> R.string.automation_cmd_get_app_traffic
    else -> R.string.automation_cmd_get_status
}

internal fun commandDescRes(cmd: String): Int = when (cmd) {
    AutomationProtocol.CMD_SET_PAUSE -> R.string.automation_cmd_desc_set_pause
    AutomationProtocol.CMD_SET_SCENARIO -> R.string.automation_cmd_desc_set_scenario
    AutomationProtocol.CMD_SET_APP_ROUTE -> R.string.automation_cmd_desc_set_app_route
    AutomationProtocol.CMD_SET_APP_BLOCK -> R.string.automation_cmd_desc_set_app_block
    AutomationProtocol.CMD_SET_APP_IPV6 -> R.string.automation_cmd_desc_set_app_ipv6
    AutomationProtocol.CMD_SYNC_RULES -> R.string.automation_cmd_desc_sync_rules
    AutomationProtocol.CMD_SET_WIRELESS_ADB -> R.string.automation_cmd_desc_set_wireless_adb
    AutomationProtocol.CMD_SET_HOTSPOT -> R.string.automation_cmd_desc_set_hotspot
    AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM -> R.string.automation_cmd_desc_set_hotspot_upstream
    AutomationProtocol.CMD_GET_STATUS -> R.string.automation_cmd_desc_get_status
    AutomationProtocol.CMD_LIST_CHANNELS -> R.string.automation_cmd_desc_list_channels
    AutomationProtocol.CMD_LIST_RULES -> R.string.automation_cmd_desc_list_rules
    AutomationProtocol.CMD_LIST_SCENARIOS -> R.string.automation_cmd_desc_list_scenarios
    AutomationProtocol.CMD_GET_DIAGNOSTICS -> R.string.automation_cmd_desc_get_diagnostics
    AutomationProtocol.CMD_PROBE_CHANNEL -> R.string.automation_cmd_desc_probe_channel
    AutomationProtocol.CMD_RESET_APP -> R.string.automation_cmd_desc_reset_app
    AutomationProtocol.CMD_GET_APP_TRAFFIC -> R.string.automation_cmd_desc_get_app_traffic
    else -> R.string.automation_cmd_desc_get_status
}
