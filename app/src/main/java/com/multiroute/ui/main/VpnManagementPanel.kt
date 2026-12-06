package com.multiroute.ui.main

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.BuildConfig
import com.multiroute.R
import com.multiroute.model.AppItem
import com.multiroute.theme.AppMotion
import com.multiroute.util.VpnIntranetPassthroughPolicy

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VpnManagementPanel(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val ctx = LocalContext.current
    val multiVpnHookReady = uiState.diagnosticInfo?.multiVpnHookReady == true
    val vpnHideHookReady = uiState.diagnosticInfo?.vpnHideHookReady == true

    var showMultiVpnPicker by remember { mutableStateOf(false) }
    var showVpnHidePicker by remember { mutableStateOf(false) }

    val selectedPkgs = uiState.multiVpnSecondaryPackages
    val selectedSummary = remember(selectedPkgs, ctx) {
        if (selectedPkgs.isEmpty()) null
        else selectedPkgs.sorted().joinToString(", ") { pkg ->
            runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }
    }

    val hidePkgs = uiState.vpnHidePackages
    val hideSummary = remember(hidePkgs, ctx) {
        if (hidePkgs.isEmpty()) null
        else hidePkgs.sorted().joinToString(", ") { pkg ->
            runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Card 1: Multi-VPN Coexistence & Secondary CIDR Passthrough
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_vpn_key),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_multi_vpn_section),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    HookStatusBadge(ready = multiVpnHookReady)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_multi_vpn_title),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = stringResource(
                                if (multiVpnHookReady) R.string.settings_multi_vpn_desc_ready
                                else R.string.settings_multi_vpn_desc_needs_reboot
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Switch(
                        checked = uiState.isMultiVpnEnabled,
                        onCheckedChange = { viewModel.setMultiVpnEnabled(it) }
                    )
                }

                AnimatedVisibility(
                    visible = uiState.isMultiVpnEnabled,
                    enter = AppMotion.expand(),
                    exit = AppMotion.collapse()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showMultiVpnPicker = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_multi_vpn_apps_title),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                    Text(
                                        text = if (selectedSummary == null) {
                                            stringResource(R.string.settings_multi_vpn_apps_none)
                                        } else {
                                            stringResource(
                                                R.string.settings_multi_vpn_apps_selected,
                                                selectedPkgs.size,
                                                selectedSummary
                                            )
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.outline
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.settings_multi_vpn_picker_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )

                        if (selectedPkgs.isNotEmpty()) {
                            var cidrListExpanded by rememberSaveable { mutableStateOf(false) }
                            val cidrEnabledCount = selectedPkgs.count { it in uiState.multiVpnCidrPassthroughPackages }
                            val cidrChevronRotation by animateFloatAsState(
                                targetValue = if (cidrListExpanded) 180f else 0f,
                                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                                label = "cidrChevron"
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { cidrListExpanded = !cidrListExpanded }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                text = stringResource(R.string.settings_multi_vpn_cidr_title),
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                            )
                                            Text(
                                                text = if (cidrEnabledCount > 0) {
                                                    stringResource(
                                                        R.string.vpn_mgmt_cidr_collapsed_active,
                                                        cidrEnabledCount,
                                                        selectedPkgs.size
                                                    )
                                                } else {
                                                    stringResource(R.string.vpn_mgmt_cidr_collapsed_none)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (cidrEnabledCount > 0) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outline
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            painter = painterResource(R.drawable.ic_symbol_expand_more),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.rotate(cidrChevronRotation)
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = cidrListExpanded,
                                        enter = AppMotion.expand(),
                                        exit = AppMotion.collapse()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                            )
                                            Text(
                                                text = stringResource(R.string.settings_multi_vpn_cidr_desc),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.outline
                                            )
                                            selectedPkgs.sorted().forEach { pkg ->
                                                val label = remember(pkg, ctx) {
                                                    runCatching {
                                                        val pm = ctx.packageManager
                                                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                                                    }.getOrDefault(pkg)
                                                }
                                                val cidrOn = pkg in uiState.multiVpnCidrPassthroughPackages
                                                val hotspotOn = pkg in uiState.multiVpnCidrHotspotPackages
                                                val overrideCfg = uiState.multiVpnCidrOverrides[pkg]
                                                    ?: VpnIntranetPassthroughPolicy.CidrOverrideConfig()
                                                var showOverrideDialog by remember(pkg) { mutableStateOf(false) }

                                                Column(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                            Text(
                                                                text = label,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = pkg,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.outline,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        Switch(
                                                            checked = cidrOn,
                                                            onCheckedChange = { checked ->
                                                                viewModel.setMultiVpnCidrPassthrough(pkg, checked)
                                                            }
                                                        )
                                                    }
                                                    if (cidrOn) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Switch(
                                                                    checked = hotspotOn,
                                                                    onCheckedChange = { checked ->
                                                                        viewModel.setMultiVpnCidrHotspot(pkg, checked)
                                                                    }
                                                                )
                                                                Text(
                                                                    text = stringResource(R.string.vpn_cidr_hotspot_short),
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                            TextButton(
                                                                onClick = { showOverrideDialog = true },
                                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                            ) {
                                                                Text(
                                                                    text = if (overrideCfg.isEmpty) {
                                                                        stringResource(R.string.vpn_cidr_override_btn)
                                                                    } else {
                                                                        stringResource(
                                                                            R.string.vpn_cidr_override_summary,
                                                                            overrideCfg.extraCidrs.size,
                                                                            overrideCfg.excludeCidrs.size
                                                                        )
                                                                    },
                                                                    style = MaterialTheme.typography.labelSmall
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                if (showOverrideDialog) {
                                                    VpnCidrOverrideDialog(
                                                        appLabel = label,
                                                        initialConfig = overrideCfg,
                                                        showTailscaleQuickChip = pkg.contains("tailscale", ignoreCase = true),
                                                        onDismiss = { showOverrideDialog = false },
                                                        onSave = { extra, exclude ->
                                                            showOverrideDialog = false
                                                            viewModel.setMultiVpnCidrOverride(pkg, extra, exclude)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 2: Zero-Injection VPN Hide
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_security),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_vpn_hide_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    HookStatusBadge(ready = vpnHideHookReady)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_vpn_hide_title),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = stringResource(
                                if (vpnHideHookReady) R.string.settings_vpn_hide_desc_ready
                                else R.string.settings_vpn_hide_desc_needs_reboot
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    Switch(
                        checked = uiState.isVpnHideEnabled,
                        onCheckedChange = { viewModel.setVpnHideEnabled(it) }
                    )
                }

                AnimatedVisibility(
                    visible = uiState.isVpnHideEnabled,
                    enter = AppMotion.expand(),
                    exit = AppMotion.collapse()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showVpnHidePicker = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_vpn_hide_apps_title),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                    Text(
                                        text = if (hideSummary == null) {
                                            stringResource(R.string.settings_vpn_hide_apps_none)
                                        } else {
                                            stringResource(
                                                R.string.settings_vpn_hide_apps_selected,
                                                hidePkgs.size,
                                                hideSummary
                                            )
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    painter = painterResource(R.drawable.ic_symbol_chevron_right),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.settings_vpn_hide_picker_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
        }
    }

    if (showMultiVpnPicker) {
        SecondaryVpnAppsPickerDialog(
            selectedPackages = selectedPkgs,
            onDismiss = { showMultiVpnPicker = false },
            onConfirm = { chosen ->
                showMultiVpnPicker = false
                viewModel.setMultiVpnSecondaryPackages(chosen)
            }
        )
    }

    if (showVpnHidePicker) {
        VpnHideAppsPickerDialog(
            baseApps = uiState.routing.baseApps,
            selectedPackages = hidePkgs,
            onDismiss = { showVpnHidePicker = false },
            onConfirm = { chosen ->
                showVpnHidePicker = false
                viewModel.setVpnHidePackages(chosen)
            }
        )
    }
}

@Composable
private fun HookStatusBadge(ready: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer
    ) {
        Text(
            text = stringResource(
                if (ready) R.string.vpn_mgmt_hook_ready_badge else R.string.vpn_mgmt_hook_reboot_badge
            ),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (ready) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1
        )
    }
}

@Composable
private fun VpnHideAppsPickerDialog(
    baseApps: List<AppItem>,
    selectedPackages: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val uninstalledSuffix = stringResource(R.string.settings_multi_vpn_uninstalled_suffix)
    val candidates = remember(context, baseApps, selectedPackages, uninstalledSuffix) {
        val byPkg = linkedMapOf<String, String>()
        if (baseApps.isNotEmpty()) {
            for (app in baseApps) {
                if (app.packageName != BuildConfig.APPLICATION_ID && app.packageName !in byPkg) {
                    byPkg[app.packageName] = app.appName
                }
            }
        } else {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
            for (ai in installed) {
                if (ai.packageName == BuildConfig.APPLICATION_ID || ai.packageName in byPkg) continue
                val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
                byPkg[ai.packageName] = label
            }
        }
        for (savedPkg in selectedPackages) {
            if (savedPkg != BuildConfig.APPLICATION_ID && savedPkg !in byPkg) {
                byPkg[savedPkg] = "$savedPkg$uninstalledSuffix"
            }
        }
        byPkg.entries
            .map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, String>> { it.first in selectedPackages }.thenBy { it.second.lowercase() })
    }
    var query by remember { mutableStateOf("") }
    var draft by remember(selectedPackages) { mutableStateOf(selectedPackages) }
    val filtered = remember(candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates
        else candidates.filter { (pkg, label) ->
            label.lowercase().contains(q) || pkg.lowercase().contains(q)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_vpn_hide_picker_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.settings_vpn_hide_picker_search)) },
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it.first }) { (pkg, label) ->
                        val checked = pkg in draft
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draft = if (checked) draft - pkg else draft + pkg
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    draft = if (isChecked) draft + pkg else draft - pkg
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (label != pkg) {
                                    Text(
                                        text = pkg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
}

@Composable
private fun SecondaryVpnAppsPickerDialog(
    selectedPackages: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val uninstalledSuffix = stringResource(R.string.settings_multi_vpn_uninstalled_suffix)
    val candidates = remember(context, selectedPackages, uninstalledSuffix) {
        val pm = context.packageManager
        val intent = Intent("android.net.VpnService")
        val resolved = runCatching {
            pm.queryIntentServices(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        val byPkg = linkedMapOf<String, String>()
        for (ri in resolved) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            if (pkg in byPkg) continue
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            byPkg[pkg] = label
        }
        for (savedPkg in selectedPackages) {
            if (savedPkg !in byPkg) {
                byPkg[savedPkg] = "$savedPkg$uninstalledSuffix"
            }
        }
        byPkg.entries
            .map { it.key to it.value }
            .sortedBy { it.second.lowercase() }
    }
    var draft by remember(selectedPackages) { mutableStateOf(selectedPackages) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_multi_vpn_picker_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (candidates.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_multi_vpn_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    candidates.forEach { (pkg, label) ->
                        val checked = pkg in draft
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draft = if (checked) draft - pkg else draft + pkg
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    draft = if (isChecked) draft + pkg else draft - pkg
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = label, style = MaterialTheme.typography.bodyMedium)
                                if (label != pkg) {
                                    Text(
                                        text = pkg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) {
                Text(stringResource(R.string.ui_save_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ui_cancel))
            }
        }
    )
}
