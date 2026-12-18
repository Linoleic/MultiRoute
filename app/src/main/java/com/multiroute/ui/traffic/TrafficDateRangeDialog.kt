package com.multiroute.ui.traffic

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.data.CustomDateRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrafficDateRangePickerDialog(
    initialRange: CustomDateRange?,
    billingStartDay: Int,
    onApply: (CustomDateRange) -> Unit,
    onDismiss: () -> Unit
) {
    val today = remember { LocalDate.now() }
    val todayEndUtcMs = remember(today) {
        today.plusDays(1L).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1L
    }
    val initialStartMs = remember(initialRange) {
        initialRange?.startDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    }
    val initialEndMs = remember(initialRange) {
        initialRange?.endDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    }

    val selectableDates = remember(todayEndUtcMs) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= todayEndUtcMs
            override fun isSelectableYear(year: Int): Boolean = year <= today.year
        }
    }

    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initialStartMs,
        initialSelectedEndDateMillis = initialEndMs,
        yearRange = (today.year - 2)..today.year,
        selectableDates = selectableDates
    )

    val canConfirm = pickerState.selectedStartDateMillis != null
    val headlineFmt = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US) }

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = {
                    val startMs = pickerState.selectedStartDateMillis ?: return@TextButton
                    val endMs = pickerState.selectedEndDateMillis ?: startMs
                    val startDate = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
                    val endDate = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate()
                    onApply(CustomDateRange.normalized(startDate, endDate, maxDate = today))
                }
            ) {
                Text(stringResource(R.string.traffic_custom_range_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.traffic_custom_range_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val yesterday = remember(today) { CustomDateRange.yesterday(today) }
                    val lastMonth = remember(today) { CustomDateRange.previousMonth(today) }
                    val lastCycle = remember(today, billingStartDay) {
                        CustomDateRange.previousBillingCycle(today, billingStartDay)
                    }
                    FilterChip(
                        selected = initialRange == yesterday,
                        onClick = { onApply(yesterday) },
                        label = { Text(stringResource(R.string.traffic_custom_preset_yesterday), maxLines = 1) }
                    )
                    FilterChip(
                        selected = initialRange == lastMonth,
                        onClick = { onApply(lastMonth) },
                        label = { Text(stringResource(R.string.traffic_custom_preset_last_month), maxLines = 1) }
                    )
                    if (billingStartDay != 1) {
                        FilterChip(
                            selected = initialRange == lastCycle,
                            onClick = { onApply(lastCycle) },
                            label = {
                                Text(
                                    stringResource(R.string.traffic_custom_preset_last_cycle, billingStartDay),
                                    maxLines = 1
                                )
                            }
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.traffic_custom_range_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            DateRangePicker(
                state = pickerState,
                showModeToggle = true,
                title = null,
                headline = {
                    val startText = pickerState.selectedStartDateMillis?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().format(headlineFmt)
                    } ?: stringResource(R.string.traffic_custom_start_placeholder)
                    val endText = pickerState.selectedEndDateMillis?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().format(headlineFmt)
                    } ?: stringResource(R.string.traffic_custom_end_placeholder)
                    Text(
                        text = "$startText – $endText",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 20.dp, end = 8.dp, bottom = 8.dp)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 340.dp, max = 440.dp)
            )
        }
    }
}
