package com.multiroute.ui.traffic

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.ui.common.AutoSizeDialogTitle
import java.util.Locale

@Composable
internal fun SimQuotaConfigDialog(
    simOptions: List<Pair<String, String>>,
    quotas: Map<String, SimTrafficQuota>,
    onSave: (String, SimTrafficQuota) -> Unit,
    onClear: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val allTargets = remember(simOptions) {
        listOf(SimTrafficQuotaPolicy.DEFAULT_KEY to "") + simOptions
    }
    var selectedKey by remember { mutableStateOf(simOptions.firstOrNull()?.first ?: SimTrafficQuotaPolicy.DEFAULT_KEY) }
    val existing = quotas[selectedKey] ?: SimTrafficQuota(
        billingStartDay = quotas[SimTrafficQuotaPolicy.DEFAULT_KEY]?.billingStartDay ?: 1
    )
    var startDayInput by remember(selectedKey, quotas) { mutableStateOf(existing.billingStartDay.toString()) }
    var quotaGbInput by remember(selectedKey, quotas) {
        mutableStateOf(
            if (existing.monthlyQuotaMb <= 0L) "0"
            else String.format(Locale.US, "%.2f", existing.monthlyQuotaMb / 1024.0).trimEnd('0').trimEnd('.')
        )
    }
    var warnPercent by remember(selectedKey, quotas) { mutableStateOf(existing.warnPercent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { AutoSizeDialogTitle(stringResource(R.string.traffic_quota_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.traffic_quota_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allTargets.forEach { (key, label) ->
                        val chipLabel = if (key == SimTrafficQuotaPolicy.DEFAULT_KEY) {
                            stringResource(R.string.traffic_quota_default_profile)
                        } else label
                        FilterChip(
                            selected = selectedKey == key,
                            onClick = { selectedKey = key },
                            label = { Text(chipLabel, maxLines = 1) }
                        )
                    }
                }
                OutlinedTextField(
                    value = startDayInput,
                    onValueChange = { v -> startDayInput = v.filter { it.isDigit() }.take(2) },
                    label = { Text(stringResource(R.string.traffic_quota_start_day_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (selectedKey != SimTrafficQuotaPolicy.DEFAULT_KEY) {
                    OutlinedTextField(
                        value = quotaGbInput,
                        onValueChange = { v -> quotaGbInput = v.filter { it.isDigit() || it == '.' }.take(8) },
                        label = { Text(stringResource(R.string.traffic_quota_limit_gb_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.traffic_quota_warn_threshold),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(70, 80, 90).forEach { pct ->
                            FilterChip(
                                selected = warnPercent == pct,
                                onClick = { warnPercent = pct },
                                label = { Text("${pct}%") }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val day = (startDayInput.toIntOrNull() ?: 1).coerceIn(1, 31)
                    val mb = if (selectedKey == SimTrafficQuotaPolicy.DEFAULT_KEY) {
                        0L
                    } else {
                        ((quotaGbInput.toDoubleOrNull() ?: 0.0) * 1024.0).toLong().coerceAtLeast(0L)
                    }
                    onSave(selectedKey, SimTrafficQuota(day, mb, warnPercent))
                }
            ) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (quotas.containsKey(selectedKey)) {
                    TextButton(onClick = { onClear(selectedKey) }) {
                        Text(stringResource(R.string.traffic_quota_clear), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        }
    )
}

