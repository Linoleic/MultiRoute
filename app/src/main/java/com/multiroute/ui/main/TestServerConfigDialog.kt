package com.multiroute.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.model.TestServerConfig
import com.multiroute.model.TestServerPreset
import com.multiroute.theme.AppMotion
import com.multiroute.util.CaptivePortalPolicy
import com.multiroute.util.NetworkUtils
import kotlinx.coroutines.launch

/**
 * 公网出口测试服务器选择与自定义配置面板（支持直连与 VPN 独立配置及在线试测）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TestServerConfigDialog(
    currentConfig: TestServerConfig,
    initialTab: TestServerDialogTab = TestServerDialogTab.DIRECT,
    currentProbeUrl: String = "",
    captivePortalState: CaptivePortalPolicy.SystemCaptivePortalState = CaptivePortalPolicy.SystemCaptivePortalState(),
    onSave: (presetId: String, customUrl: String?, vpnPresetId: String?, vpnCustomUrl: String?, probeUrl: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedTab by remember { mutableStateOf(initialTab) }
    val editingVpn = selectedTab == TestServerDialogTab.VPN
    var directPresetId by remember { mutableStateOf(currentConfig.selectedPresetId) }
    var directCustomUrl by remember { mutableStateOf(currentConfig.customUrl.ifEmpty { "https://" }) }
    var vpnPresetId by remember { mutableStateOf(currentConfig.vpnPresetId) }
    var vpnCustomUrl by remember { mutableStateOf(currentConfig.vpnCustomUrl.ifEmpty { "https://" }) }
    var directUrlError by remember { mutableStateOf(false) }
    var vpnUrlError by remember { mutableStateOf(false) }

    val savedProbeTrimmed = remember(currentProbeUrl) { currentProbeUrl.trim() }
    val matchedProbePreset = remember(savedProbeTrimmed) {
        CaptivePortalPolicy.Preset.entries.firstOrNull { preset ->
            preset != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT &&
                (preset.httpUrl.equals(savedProbeTrimmed, ignoreCase = true) ||
                    preset.httpsUrl.equals(savedProbeTrimmed, ignoreCase = true))
        }
    }
    val initialProbeIsCustom = savedProbeTrimmed.isNotEmpty() &&
        savedProbeTrimmed != CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP &&
        matchedProbePreset == null

    var probeMode by remember {
        mutableStateOf(
            when {
                savedProbeTrimmed.isEmpty() -> ""
                savedProbeTrimmed == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ->
                    CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP
                matchedProbePreset != null -> matchedProbePreset.httpUrl.orEmpty()
                else -> "__custom__"
            }
        )
    }
    var probeCustomUrl by remember {
        mutableStateOf(if (initialProbeIsCustom) savedProbeTrimmed else "http://")
    }
    var probeUrlError by remember { mutableStateOf(false) }

    var isProbing by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<NetworkUtils.TestServerProbeResult?>(null) }

    val domesticPresets = remember { TestServerConfig.PRESETS.filter { it.isDomestic } }
    val overseasPresets = remember { TestServerConfig.PRESETS.filter { !it.isDomestic } }

    fun copyEndpointUrl(url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("MultiRoute Endpoint", url))
        Toast.makeText(context, context.getString(R.string.test_server_url_copied), Toast.LENGTH_SHORT).show()
    }

    fun presetBadges(preset: TestServerPreset): List<String> = buildList {
        if (preset.supportsIpv4) add(context.getString(R.string.egress_cap_ipv4))
        if (preset.supportsIpv6) add(context.getString(R.string.egress_cap_ipv6))
        if (preset.supportsGeo) add(context.getString(R.string.egress_cap_geo))
    }

    fun presetUrls(preset: TestServerPreset): List<String> =
        if (preset.ipv6Url != null && preset.ipv6Url != preset.ipv4Url) {
            listOf(preset.ipv4Url, preset.ipv6Url)
        } else {
            listOf(preset.url)
        }

    fun activeDraftUrl(forVpn: Boolean): String {
        val draft = TestServerConfig(
            selectedPresetId = directPresetId,
            customUrl = directCustomUrl.trim(),
            activeUrl = if (directPresetId == TestServerConfig.PRESET_CUSTOM) {
                directCustomUrl.trim()
            } else {
                TestServerConfig.PRESETS.firstOrNull { it.id == directPresetId }?.url ?: TestServerConfig.DEFAULT_URL
            },
            vpnPresetId = vpnPresetId,
            vpnCustomUrl = vpnCustomUrl.trim()
        )
        return draft.effectiveForChannel(isVpn = forVpn).activeUrl
    }

    val currentPresetId = if (editingVpn) vpnPresetId else directPresetId
    val currentCustomUrl = if (editingVpn) vpnCustomUrl else directCustomUrl
    val currentUrlError = if (editingVpn) vpnUrlError else directUrlError

    fun selectPreset(id: String) {
        probeResult = null
        if (editingVpn) {
            vpnPresetId = id
            vpnUrlError = false
        } else {
            directPresetId = id
            directUrlError = false
        }
    }

    ChannelPickerSheet(singleChoice = false, onDismiss = onDismiss) {
        item(key = "header") {
            ChannelPickerHeader(
                title = stringResource(R.string.ui_test_server),
                subtitle = stringResource(R.string.ui_egress_diag_desc)
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                SegmentedButton(
                    selected = selectedTab == TestServerDialogTab.DIRECT,
                    onClick = {
                        selectedTab = TestServerDialogTab.DIRECT
                        probeResult = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                    label = {
                        Text(
                            text = stringResource(R.string.test_server_tab_direct_short),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
                SegmentedButton(
                    selected = selectedTab == TestServerDialogTab.VPN,
                    onClick = {
                        selectedTab = TestServerDialogTab.VPN
                        probeResult = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    label = {
                        Text(
                            text = stringResource(R.string.test_server_tab_vpn_short),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
                SegmentedButton(
                    selected = selectedTab == TestServerDialogTab.PROBE_204,
                    onClick = {
                        selectedTab = TestServerDialogTab.PROBE_204
                        probeResult = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    label = {
                        Text(
                            text = stringResource(R.string.test_server_tab_probe204),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        if (selectedTab == TestServerDialogTab.PROBE_204) {
            item(key = "probe204-hint") {
                Text(
                    text = stringResource(R.string.settings_failover_probe_url_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            val systemCpUrl = captivePortalState.effectiveUrl()
            val modeEntries = listOf(
                TestEndpointOption(
                    key = "probe204:builtin",
                    title = context.getString(R.string.settings_app_probe_mode_builtin),
                    description = context.getString(R.string.settings_failover_probe_url_default),
                    selected = probeMode == "",
                    onClick = {
                        probeMode = ""
                        probeUrlError = false
                    }
                ),
                TestEndpointOption(
                    key = "probe204:follow_cp",
                    title = context.getString(R.string.settings_app_probe_mode_follow_cp),
                    urls = if (systemCpUrl.isNotBlank()) listOf(systemCpUrl) else emptyList(),
                    description = if (systemCpUrl.isNotBlank()) null else context.getString(R.string.settings_captive_portal_preset_default),
                    selected = probeMode == CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP,
                    onClick = {
                        probeMode = CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP
                        probeUrlError = false
                    }
                )
            )
            itemsIndexed(modeEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = modeEntries.size, onCopyUrl = ::copyEndpointUrl)
            }

            item(key = "sec-probe204-presets") {
                TestServerSectionLabel(stringResource(R.string.settings_captive_portal_title), topPadding = true)
            }
            val presetEntries = CaptivePortalPolicy.Preset.entries
                .filter { it != CaptivePortalPolicy.Preset.SYSTEM_DEFAULT }
                .map { preset ->
                    val url = preset.httpUrl.orEmpty()
                    val titleRes = when (preset) {
                        CaptivePortalPolicy.Preset.MIUI -> R.string.settings_captive_portal_preset_miui
                        CaptivePortalPolicy.Preset.HUAWEI -> R.string.settings_captive_portal_preset_huawei
                        CaptivePortalPolicy.Preset.VIVO -> R.string.settings_captive_portal_preset_vivo
                        CaptivePortalPolicy.Preset.CLOUDFLARE -> R.string.settings_captive_portal_preset_cloudflare
                        CaptivePortalPolicy.Preset.GOOGLE -> R.string.settings_captive_portal_preset_google
                        CaptivePortalPolicy.Preset.SYSTEM_DEFAULT -> R.string.settings_captive_portal_preset_default
                    }
                    TestEndpointOption(
                        key = "probe204:${preset.id}",
                        title = context.getString(titleRes),
                        urls = listOf(url),
                        selected = probeMode.equals(url, ignoreCase = true),
                        onClick = {
                            probeMode = url
                            probeUrlError = false
                        }
                    )
                }
            itemsIndexed(presetEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = presetEntries.size, onCopyUrl = ::copyEndpointUrl)
            }

            item(key = "sec-probe204-custom") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_custom), topPadding = true)
                val customOption = TestEndpointOption(
                    key = "probe204:custom",
                    title = stringResource(R.string.settings_captive_portal_preset_custom),
                    description = stringResource(R.string.settings_captive_portal_custom_hint),
                    selected = probeMode == "__custom__",
                    onClick = {
                        probeMode = "__custom__"
                        probeUrlError = false
                    }
                )
                Column(modifier = Modifier.selectableGroup()) {
                    TestEndpointOptionItem(option = customOption, index = 0, count = 1, onCopyUrl = ::copyEndpointUrl)
                }
                AnimatedVisibility(
                    visible = probeMode == "__custom__",
                    enter = AppMotion.expand(),
                    exit = AppMotion.collapse()
                ) {
                    OutlinedTextField(
                        value = probeCustomUrl,
                        onValueChange = { updated ->
                            probeCustomUrl = updated.replace("\r", "").replace("\n", "")
                            probeUrlError = false
                        },
                        label = { Text(stringResource(R.string.settings_failover_probe_url_label)) },
                        placeholder = {
                            Text(
                                text = stringResource(
                                    R.string.settings_failover_probe_url_placeholder,
                                    NetworkUtils.PROBE_URL_CLOUDFLARE
                                )
                            )
                        },
                        isError = probeUrlError,
                        supportingText = if (probeUrlError) {
                            { Text(stringResource(R.string.settings_failover_probe_url_invalid)) }
                        } else null,
                        singleLine = false,
                        minLines = 1,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    )
                }
            }
        } else if (editingVpn) {
            item(key = "sec-vpn-mode") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_vpn_mode))
            }
            val vpnModes = listOf(
                TestEndpointOption(
                    key = "vpn:auto",
                    title = context.getString(R.string.test_server_vpn_auto),
                    description = context.getString(R.string.test_server_vpn_auto_desc),
                    selected = vpnPresetId == TestServerConfig.PRESET_VPN_AUTO,
                    onClick = { selectPreset(TestServerConfig.PRESET_VPN_AUTO) }
                ),
                TestEndpointOption(
                    key = "vpn:follow_direct",
                    title = context.getString(R.string.test_server_vpn_follow_direct),
                    description = context.getString(R.string.test_server_vpn_follow_direct_desc),
                    selected = vpnPresetId == TestServerConfig.PRESET_VPN_FOLLOW_DIRECT,
                    onClick = { selectPreset(TestServerConfig.PRESET_VPN_FOLLOW_DIRECT) }
                )
            )
            itemsIndexed(vpnModes, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = vpnModes.size, onCopyUrl = ::copyEndpointUrl)
            }

            item(key = "sec-vpn-overseas") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_overseas), topPadding = true)
            }
            val overseasEntries = overseasPresets.map { preset ->
                TestEndpointOption(
                    key = "vpn:${preset.id}",
                    title = context.getString(preset.nameRes),
                    badges = presetBadges(preset),
                    urls = presetUrls(preset),
                    description = context.getString(preset.descriptionRes),
                    selected = vpnPresetId == preset.id,
                    onClick = { selectPreset(preset.id) }
                )
            }
            itemsIndexed(overseasEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = overseasEntries.size, onCopyUrl = ::copyEndpointUrl)
            }

            item(key = "sec-vpn-domestic") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_domestic), topPadding = true)
            }
            val domesticEntries = domesticPresets.map { preset ->
                TestEndpointOption(
                    key = "vpn:${preset.id}",
                    title = context.getString(preset.nameRes),
                    badges = presetBadges(preset),
                    urls = presetUrls(preset),
                    description = context.getString(preset.descriptionRes),
                    selected = vpnPresetId == preset.id,
                    onClick = { selectPreset(preset.id) }
                )
            }
            itemsIndexed(domesticEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = domesticEntries.size, onCopyUrl = ::copyEndpointUrl)
            }
        } else {
            item(key = "sec-direct-domestic") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_domestic))
            }
            val domesticEntries = domesticPresets.map { preset ->
                TestEndpointOption(
                    key = "direct:${preset.id}",
                    title = context.getString(preset.nameRes),
                    badges = presetBadges(preset),
                    urls = presetUrls(preset),
                    description = context.getString(preset.descriptionRes),
                    selected = directPresetId == preset.id,
                    onClick = { selectPreset(preset.id) }
                )
            }
            itemsIndexed(domesticEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = domesticEntries.size, onCopyUrl = ::copyEndpointUrl)
            }

            item(key = "sec-direct-overseas") {
                TestServerSectionLabel(stringResource(R.string.test_server_section_overseas), topPadding = true)
            }
            val overseasEntries = overseasPresets.map { preset ->
                TestEndpointOption(
                    key = "direct:${preset.id}",
                    title = context.getString(preset.nameRes),
                    badges = presetBadges(preset),
                    urls = presetUrls(preset),
                    description = context.getString(preset.descriptionRes),
                    selected = directPresetId == preset.id,
                    onClick = { selectPreset(preset.id) }
                )
            }
            itemsIndexed(overseasEntries, key = { _, e -> e.key }) { idx, option ->
                TestEndpointOptionItem(option = option, index = idx, count = overseasEntries.size, onCopyUrl = ::copyEndpointUrl)
            }
        }

        if (selectedTab != TestServerDialogTab.PROBE_204) {
            item(key = "sec-custom") {
            TestServerSectionLabel(stringResource(R.string.test_server_section_custom), topPadding = true)
            val customOption = TestEndpointOption(
                key = "custom:${if (editingVpn) "vpn" else "direct"}",
                title = stringResource(R.string.ui_custom_test_node),
                description = stringResource(R.string.ui_custom_test_node_desc),
                selected = currentPresetId == TestServerConfig.PRESET_CUSTOM,
                onClick = { selectPreset(TestServerConfig.PRESET_CUSTOM) }
            )
            Column(modifier = Modifier.selectableGroup()) {
                TestEndpointOptionItem(option = customOption, index = 0, count = 1, onCopyUrl = ::copyEndpointUrl)
            }
            AnimatedVisibility(
                visible = currentPresetId == TestServerConfig.PRESET_CUSTOM,
                enter = AppMotion.expand(),
                exit = AppMotion.collapse()
            ) {
                OutlinedTextField(
                    value = currentCustomUrl,
                    onValueChange = { updated ->
                        probeResult = null
                        if (editingVpn) {
                            vpnCustomUrl = updated
                            vpnUrlError = false
                        } else {
                            directCustomUrl = updated
                            directUrlError = false
                        }
                    },
                    label = { Text(stringResource(R.string.ui_target_url)) },
                    placeholder = { Text(stringResource(R.string.ui_custom_url_hint)) },
                    isError = currentUrlError,
                    supportingText = {
                        Text(
                            text = stringResource(
                                if (currentUrlError) R.string.ui_url_error_strict
                                else R.string.ui_target_url_desc
                            )
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                )
            }
        }
        }

        item(key = "probe-and-actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedTab != TestServerDialogTab.PROBE_204) {
                    val targetUrl = activeDraftUrl(editingVpn)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { copyEndpointUrl(targetUrl) }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = targetUrl,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_content_copy),
                            contentDescription = stringResource(R.string.test_server_copy_url_cd),
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            if (currentPresetId == TestServerConfig.PRESET_CUSTOM &&
                                !TestServerConfig.isValidCustomUrl(currentCustomUrl)
                            ) {
                                if (editingVpn) vpnUrlError = true else directUrlError = true
                                return@OutlinedButton
                            }
                            isProbing = true
                            probeResult = null
                            coroutineScope.launch {
                                val res = NetworkUtils.probeTestServerEndpoint(
                                    context = context,
                                    targetUrl = targetUrl,
                                    preferVpn = editingVpn
                                )
                                probeResult = res
                                isProbing = false
                            }
                        },
                        enabled = !isProbing
                    ) {
                        if (isProbing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.test_server_probe_running))
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_symbol_travel_explore),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.test_server_probe_btn))
                        }
                    }
                }

                AnimatedVisibility(
                    visible = probeResult != null,
                    enter = AppMotion.expand(),
                    exit = AppMotion.collapse()
                ) {
                    probeResult?.let { res ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (res.ok) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (res.ok) {
                                    val ms = res.elapsedMs ?: 0L
                                    val value = res.parsed.orEmpty()
                                    if (editingVpn && !res.viaVpn) {
                                        stringResource(R.string.test_server_probe_ok_no_vpn, ms, value)
                                    } else {
                                        stringResource(R.string.test_server_probe_ok, ms, value)
                                    }
                                } else {
                                    stringResource(R.string.test_server_probe_failed, res.error ?: "Unknown")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (res.ok) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = {
                            directPresetId = TestServerConfig.DEFAULT_PRESET_ID
                            directCustomUrl = "https://"
                            vpnPresetId = TestServerConfig.PRESET_VPN_AUTO
                            vpnCustomUrl = "https://"
                            probeMode = ""
                            probeCustomUrl = "http://"
                            directUrlError = false
                            vpnUrlError = false
                            probeUrlError = false
                            probeResult = null
                        }
                    ) {
                        Text(stringResource(R.string.ui_reset_default))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss) {
                            Text(stringResource(R.string.ui_cancel))
                        }
                        Button(
                            onClick = {
                                val directNeedsCustom = directPresetId == TestServerConfig.PRESET_CUSTOM
                                val vpnNeedsCustom = vpnPresetId == TestServerConfig.PRESET_CUSTOM
                                val probeNeedsCustom = probeMode == "__custom__"
                                val directOk = !directNeedsCustom || TestServerConfig.isValidCustomUrl(directCustomUrl)
                                val vpnOk = !vpnNeedsCustom || TestServerConfig.isValidCustomUrl(vpnCustomUrl)
                                val probeOk = !probeNeedsCustom || NetworkUtils.isValidProbeUrl(probeCustomUrl)
                                if (!directOk) {
                                    directUrlError = true
                                    selectedTab = TestServerDialogTab.DIRECT
                                    return@Button
                                }
                                if (!vpnOk) {
                                    vpnUrlError = true
                                    selectedTab = TestServerDialogTab.VPN
                                    return@Button
                                }
                                if (!probeOk) {
                                    probeUrlError = true
                                    selectedTab = TestServerDialogTab.PROBE_204
                                    return@Button
                                }
                                val finalProbeUrl = if (probeNeedsCustom) probeCustomUrl.trim() else probeMode
                                onSave(
                                    directPresetId,
                                    if (directNeedsCustom) directCustomUrl.trim() else null,
                                    vpnPresetId,
                                    if (vpnNeedsCustom) vpnCustomUrl.trim() else null,
                                    finalProbeUrl
                                )
                            }
                        ) {
                            Text(stringResource(R.string.ui_save_apply))
                        }
                    }
                }
            }
        }
    }
}

private data class TestEndpointOption(
    val key: String,
    val title: String,
    val badges: List<String> = emptyList(),
    val urls: List<String> = emptyList(),
    val description: String? = null,
    val copyUrl: String? = urls.takeIf { it.isNotEmpty() }?.joinToString("\n"),
    val selected: Boolean,
    val onClick: () -> Unit
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TestEndpointOptionItem(
    option: TestEndpointOption,
    index: Int,
    count: Int,
    onCopyUrl: (String) -> Unit
) {
    val shapes = ListItemDefaults.segmentedShapes(index = index, count = count)
    val colors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedLeadingContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedTrailingContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        selectedSupportingContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )
    val copyCd = stringResource(R.string.test_server_copy_url_cd)
    val urlColor = if (option.selected) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val descColor = if (option.selected) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val copyIconTint = if (option.selected) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    }
    val badgeContainerColor = if (option.selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val badgeTextColor = if (option.selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    SegmentedListItem(
        selected = option.selected,
        onClick = option.onClick,
        onLongClick = option.copyUrl?.let { url -> { onCopyUrl(url) } },
        onLongClickLabel = option.copyUrl?.let { copyCd },
        shapes = shapes,
        colors = colors,
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (option.badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        option.badges.forEach { badge ->
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = badgeContainerColor
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        lineHeight = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    color = badgeTextColor,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
                if (option.urls.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        option.urls.forEach { url ->
                            Text(
                                text = url,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = urlColor
                            )
                        }
                    }
                }
                if (!option.description.isNullOrBlank()) {
                    Text(
                        text = option.description,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        ),
                        color = descColor
                    )
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (option.copyUrl != null) {
                    IconButton(
                        onClick = { onCopyUrl(option.copyUrl) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_content_copy),
                            contentDescription = copyCd,
                            modifier = Modifier.size(16.dp),
                            tint = copyIconTint
                        )
                    }
                }
                RadioButton(selected = option.selected, onClick = null)
            }
        },
        content = {
            Text(
                text = option.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    )
}

@Composable
private fun TestServerSectionLabel(text: String, topPadding: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = if (topPadding) 8.dp else 0.dp, bottom = 2.dp)
    )
}
