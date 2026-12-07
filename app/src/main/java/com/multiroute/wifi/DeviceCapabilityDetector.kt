package com.multiroute.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.annotation.StringRes
import com.multiroute.R
import com.multiroute.util.NetworkUtils
import com.multiroute.util.SuHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Probes device ROM, hardware chipset, kernel network interfaces, and STA+STA concurrency capabilities.
 */
object DeviceCapabilityDetector {

    /**
     * Detects current device ROM / system customization layer.
     * Supports parameter overrides for test simulations.
     */
    fun detectRomType(
        manufacturer: String? = null,
        brand: String? = null,
        model: String? = null,
        androidRelease: String? = null,
        apiLevel: Int? = null,
        socModelOverride: String? = null,
        miuiPropOverride: String? = null,
        oplusPropOverride: String? = null,
        vivoPropOverride: String? = null,
        oneUiPropOverride: String? = null,
        hasSlaveWifiServiceOverride: Boolean? = null,
        wifiResourcesPackageOverride: String? = null
    ): DeviceRomInfo {
        val manu = (manufacturer ?: runCatching { Build.MANUFACTURER }.getOrNull()).orEmpty()
        val b = (brand ?: runCatching { Build.BRAND }.getOrNull()).orEmpty()
        val mdl = (model ?: runCatching { Build.MODEL }.getOrNull()).orEmpty()
        val rel = (androidRelease ?: runCatching { Build.VERSION.RELEASE }.getOrNull()).orEmpty()
        val api = apiLevel ?: runCatching { Build.VERSION.SDK_INT }.getOrDefault(0)

        val needsShellProbe = socModelOverride == null ||
            miuiPropOverride == null ||
            oplusPropOverride == null ||
            vivoPropOverride == null ||
            oneUiPropOverride == null ||
            wifiResourcesPackageOverride == null

        val probed = if (needsShellProbe) probeRuntimeRomProperties() else emptyMap()

        val soc = socModelOverride ?: probed["SOC"].orEmpty().ifEmpty { probed["PLAT"].orEmpty() }
        val miuiProp = miuiPropOverride ?: probed["MIUI"].orEmpty().ifEmpty { probed["MIOS"].orEmpty() }
        val oplusProp = oplusPropOverride ?: probed["OPLUS"].orEmpty()
        val vivoProp = vivoPropOverride ?: probed["VIVO"].orEmpty()
        val oneUiProp = oneUiPropOverride ?: probed["ONEUI"].orEmpty()
        val hasSlaveWifi = hasSlaveWifiServiceOverride
            ?: if (miuiPropOverride != null) miuiProp.isNotEmpty()
            else parseSlaveWifiServiceCheck(listOf(probed["SLAVE"].orEmpty()))
        val wifiResPkg = wifiResourcesPackageOverride ?: probed["WIFIRES"]?.ifEmpty { null }

        val manuLower = manu.lowercase()
        val bLower = b.lowercase()

        val romType = when {
            hasSlaveWifi || miuiProp.isNotEmpty() -> RomType.XIAOMI_HYPEROS
            oplusProp.isNotEmpty() -> RomType.COLOROS_OPPO
            vivoProp.isNotEmpty() -> RomType.ORIGINOS_VIVO
            oneUiProp.isNotEmpty() -> RomType.SAMSUNG_ONEUI
            manuLower.contains("google") || bLower.contains("google") -> RomType.AOSP_PIXEL
            else -> RomType.GENERIC_OEM
        }

        val isOemHardware = manuLower.contains("xiaomi") || manuLower.contains("redmi") || bLower.contains("poco") ||
            manuLower.contains("oppo") || manuLower.contains("oneplus") || bLower.contains("realme") ||
            manuLower.contains("vivo") || manuLower.contains("iqoo") ||
            manuLower.contains("samsung")
        val isCustomRomOnOemHardware = isOemHardware && romType == RomType.GENERIC_OEM

        return DeviceRomInfo(
            romType = romType,
            model = mdl,
            manufacturer = manu,
            androidVersion = rel,
            apiLevel = api,
            socModel = soc,
            hasSlaveWifiService = hasSlaveWifi,
            wifiResourcesPackage = wifiResPkg,
            isCustomRomOnOemHardware = isCustomRomOnOemHardware
        )
    }

    private fun probeRuntimeRomProperties(): Map<String, String> {
        val cmd = """
            echo "SOC=$(getprop ro.soc.model 2>/dev/null)"
            echo "PLAT=$(getprop ro.board.platform 2>/dev/null)"
            echo "MIUI=$(getprop ro.miui.ui.version.name 2>/dev/null)"
            echo "MIOS=$(getprop ro.mi.os.version.name 2>/dev/null)"
            echo "OPLUS=$(getprop ro.build.version.oplusrom 2>/dev/null)"
            echo "VIVO=$(getprop ro.vivo.os.version 2>/dev/null)"
            echo "ONEUI=$(getprop ro.build.version.oneui 2>/dev/null)"
            echo "SLAVE=$(service check SlaveWifiService 2>/dev/null)"
            if pm path com.google.android.wifi.resources >/dev/null 2>&1; then echo "WIFIRES=com.google.android.wifi.resources"; elif pm path com.android.wifi.resources >/dev/null 2>&1; then echo "WIFIRES=com.android.wifi.resources"; fi
        """.trimIndent()
        val lines = runCatching {
            SuHelper.executeShellWithOutput(cmd, timeoutSeconds = 3)
        }.getOrDefault(emptyList())
        return lines.mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx) to line.substring(idx + 1).trim() else null
        }.toMap()
    }

    internal fun parseSlaveWifiServiceCheck(output: List<String>): Boolean =
        output.any { line ->
            val lower = line.lowercase()
            lower.contains("found") && !lower.contains("not found")
        }

    fun isSlaveWifiServiceAvailable(): Boolean {
        val output = runCatching {
            SuHelper.executeShellWithOutput("service check SlaveWifiService 2>/dev/null", timeoutSeconds = 2)
        }.getOrDefault(emptyList())
        return parseSlaveWifiServiceCheck(output)
    }

    internal fun parseWifiResourcesPackage(output: List<String>): String? =
        output.asSequence()
            .map { it.trim() }
            .firstOrNull { it == "com.google.android.wifi.resources" || it == "com.android.wifi.resources" }

    fun detectWifiResourcesPackage(): String? {
        val cmd = "if pm path com.google.android.wifi.resources >/dev/null 2>&1; then echo com.google.android.wifi.resources; elif pm path com.android.wifi.resources >/dev/null 2>&1; then echo com.android.wifi.resources; fi"
        val output = runCatching {
            SuHelper.executeShellWithOutput(cmd, timeoutSeconds = 2)
        }.getOrDefault(emptyList())
        return parseWifiResourcesPackage(output)
    }

    /**
     * Determines effective connection scheme given user preference and detected ROM.
     */
    fun getEffectiveScheme(configured: DualWifiScheme, rom: DeviceRomInfo): DualWifiScheme {
        return if (configured != DualWifiScheme.AUTO) {
            configured
        } else {
            when {
                rom.hasSlaveWifiService -> DualWifiScheme.XIAOMI_SLAVE
                rom.romType == RomType.SAMSUNG_ONEUI -> DualWifiScheme.ROOT_DIRECT
                else -> DualWifiScheme.AOSP_OVERLAY
            }
        }
    }

    /**
     * Resolves Wi-Fi chipset architecture to a localized string resource id.
     * Supports parameter overrides for test simulations.
     */
    @StringRes
    fun detectWifiChipsetRes(lsmodOutput: String? = null): Int {
        val lsmodStr = lsmodOutput ?: runCatching {
            SuHelper.executeShellWithOutput("lsmod 2>/dev/null", timeoutSeconds = 3).joinToString(" ")
        }.getOrDefault("")
        return when {
            lsmodStr.contains("bcmdhd4389", ignoreCase = true) -> R.string.wifi_i18n_chip_broadcom_4389
            lsmodStr.contains("bcmdhd", ignoreCase = true) -> R.string.wifi_i18n_chip_broadcom
            lsmodStr.contains("qca", ignoreCase = true) || lsmodStr.contains("wlan", ignoreCase = true) -> R.string.wifi_i18n_chip_qualcomm
            lsmodStr.contains("wmt_drv", ignoreCase = true) || lsmodStr.contains("wlan_mt", ignoreCase = true) -> R.string.wifi_i18n_chip_mediatek
            else -> R.string.wifi_i18n_chip_generic
        }
    }

    /**
     * Probes Wi-Fi chipset architecture.
     * Supports parameter overrides for test simulations.
     */
    fun detectWifiChipset(context: Context, lsmodOutput: String? = null): String =
        context.getString(detectWifiChipsetRes(lsmodOutput))

    fun parseWifiStatus(context: Context, lines: List<String>): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val fullText = lines.joinToString("\n")
        val blocks = fullText.split("==== ClientModeManager instance:")
        for (block in blocks) {
            val ifaceMatch = Regex("""iface=(\w+)""").find(block) ?: continue
            val iface = ifaceMatch.groupValues[1]
            val ssidMatch = Regex("""SSID: "([^"]+)"""").find(block)
            val notConnected = context.getString(R.string.wifi_i18n_ssid_not_connected)
            val ssid = ssidMatch?.groupValues?.get(1) ?: notConnected
            if (block.contains("Wifi is not connected") || ssid == notConnected || ssid == "<unknown ssid>") {
                result[iface] = context.getString(R.string.wifi_i18n_not_connected_status)
                continue
            }
            val standardMatch = Regex("""Wi-Fi standard: (\w+)""").find(block)
            val standard = standardMatch?.groupValues?.get(1)?.let { std ->
                when (std.lowercase()) {
                    "11ax" -> "Wi-Fi 6 (802.11ax)"
                    "11be" -> "Wi-Fi 7 (802.11be)"
                    "11ac" -> "Wi-Fi 5 (802.11ac)"
                    "11n" -> "Wi-Fi 4 (802.11n)"
                    else -> std
                }
            } ?: "802.11"
            val freqMatch = Regex("""Frequency: (\d+)MHz""").find(block)
            val freq = freqMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val channel = if (freq > 0) NetworkUtils.wifiChannelNumber(freq) else 0
            val rssiMatch = Regex("""RSSI: (-?\d+)""").find(block)
            val rssi = rssiMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val txMatch = Regex("""Tx Link speed: (\d+)Mbps""").find(block)
            val rxMatch = Regex("""Rx Link speed: (\d+)Mbps""").find(block)
            val txSpeed = txMatch?.groupValues?.get(1) ?: "0"
            val rxSpeed = rxMatch?.groupValues?.get(1) ?: "0"
            val isValidated = block.contains("VALIDATED")

            val freqText = if (freq > 0) context.getString(R.string.wifi_i18n_detail_frequency_channel, freq, channel) else ""
            val valText = context.getString(if (isValidated) R.string.wifi_i18n_detail_validated else R.string.wifi_i18n_detail_unvalidated)
            result[iface] = "$standard • $freqText • Tx $txSpeed / Rx $rxSpeed Mbps • $rssi dBm • $valText"
        }
        return result
    }

    private val qcomIniSubdirPattern = Regex("[A-Za-z0-9_.-]+")
    private val enableSbsPattern = Regex("""^enable_sbs\s*=\s*([01])\b""", RegexOption.IGNORE_CASE)

    internal fun resolveQcomWifiIniSubdir(wlanChipProp: String): String? {
        val candidate = wlanChipProp.trim().removePrefix("qca_cld3_")
        return candidate.takeIf { it.isNotEmpty() && qcomIniSubdirPattern.matches(it) }
    }

    internal fun parseDual5gHbsSupport(
        qcomIniLines: List<String>,
        dumpsysWifiLines: List<String> = emptyList()
    ): Boolean? {
        var sbs: Boolean? = null
        for (raw in qcomIniLines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val match = enableSbsPattern.find(line) ?: continue
            sbs = match.groupValues[1] == "1"
        }
        if (sbs != null) return sbs
        if (dumpsysWifiLines.any {
                it.contains("config_wifiAllowMultiInternetConnectDual5GFrequency, value: true", ignoreCase = true)
            }
        ) {
            return true
        }
        return null
    }

    /**
     * Checks whether the device hardware and framework support Dual Wi-Fi (STA + STA Concurrency).
     */
    suspend fun checkCapability(context: Context): DualWifiCapability = withContext(Dispatchers.IO) {
        DualWifiManager.ensureHotspotReceiverRegistered(context)
        val lines = SuHelper.executeShellWithOutput(
            "dumpsys wifi 2>/dev/null | grep -E 'STA \\+ STA Concurrency Supported|config_wifiMultiStaMultiInternetConcurrencyEnabled|config_wifiAllowMultiInternetConnectDual5GFrequency|mStaConcurrencyMultiInternetMode' ; " +
            "ls -d /sys/class/net/wlan* 2>/dev/null",
            timeoutSeconds = 5
        )
        val wlanChip = runCatching {
            SuHelper.executeShellWithOutput("getprop ro.hardware.wlan.chip 2>/dev/null", timeoutSeconds = 2)
                .firstOrNull().orEmpty()
        }.getOrDefault("")
        val iniSubdir = resolveQcomWifiIniSubdir(wlanChip)
        val qcomIniLines = runCatching {
            val iniCommand = if (iniSubdir != null) {
                "if [ -f '/vendor/etc/wifi/$iniSubdir/WCNSS_qcom_cfg.ini' ]; then " +
                    "grep -E '^[[:space:]]*enable_sbs[[:space:]]*=' '/vendor/etc/wifi/$iniSubdir/WCNSS_qcom_cfg.ini' 2>/dev/null; " +
                    "elif [ -f /vendor/etc/wifi/WCNSS_qcom_cfg.ini ]; then " +
                    "grep -E '^[[:space:]]*enable_sbs[[:space:]]*=' /vendor/etc/wifi/WCNSS_qcom_cfg.ini 2>/dev/null; fi"
            } else {
                "grep -E '^[[:space:]]*enable_sbs[[:space:]]*=' /vendor/etc/wifi/WCNSS_qcom_cfg.ini 2>/dev/null"
            }
            SuHelper.executeShellWithOutput(iniCommand, timeoutSeconds = 2)
        }.getOrDefault(emptyList())
        val dual5gHbsSupported = parseDual5gHbsSupport(qcomIniLines, lines)

        var hwSupported = false
        var configEnabled = false
        var modeActive = false
        val hotspotInfo = HotspotDetector.checkHotspotState(context)
        val ifaces = mutableListOf<String>()

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.contains("STA + STA Concurrency Supported: true", ignoreCase = true)) {
                hwSupported = true
            }
            if (trimmed.contains("config_wifiMultiStaMultiInternetConcurrencyEnabled, value: true", ignoreCase = true)) {
                configEnabled = true
            }
            if (trimmed.contains("mStaConcurrencyMultiInternetMode 2")) {
                modeActive = true
            }
            if (trimmed.startsWith("/sys/class/net/wlan")) {
                val iface = trimmed.substringAfterLast("/")
                if (!com.multiroute.util.NetworkUtils.isHotspotInterface(iface, hotspotInfo)) {
                    ifaces.add(iface)
                }
            }
        }

        // Secondary check: if both wlan0 and wlan1 exist in kernel, hardware has dual STA interfaces
        if (!hwSupported && ifaces.size >= 2 && ifaces.contains("wlan0") && ifaces.contains("wlan1")) {
            hwSupported = true
        }

        val romInfo = detectRomType()
        val configuredScheme = DualWifiScheme.fromId(com.multiroute.data.RouteConfigProvider.getDualWifiScheme(context))
        val effectiveScheme = getEffectiveScheme(configuredScheme, romInfo)
        val wifiChipsetRes = detectWifiChipsetRes()
        val wifiChipset = context.getString(wifiChipsetRes)

        // Determine primary and secondary interfaces
        val activeDefaultIface = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            cm?.getLinkProperties(net)?.interfaceName
        }.getOrNull()

        // Extract physical link details first so authoritative platform roles win over interface-name heuristics.
        val statusOutput = SuHelper.executeShellWithOutput("cmd wifi status 2>/dev/null", timeoutSeconds = 3)
        val wifiDetails = com.multiroute.util.NetworkUtils.parseWifiStatusDetails(statusOutput)
            .filterKeys { !com.multiroute.util.NetworkUtils.isHotspotInterface(it, hotspotInfo) }
        val authoritativePrimary = wifiDetails.values.firstOrNull { it.isPrimary }?.iface
        val authoritativeSecondary = wifiDetails.values.firstOrNull {
            !it.isPrimary && it.iface != authoritativePrimary
        }?.iface

        val (primary, secondary) = DualWifiBandHelper.resolvePrimarySecondaryIfaces(
            ifaces = ifaces,
            activeDefaultIface = activeDefaultIface,
            authoritativePrimaryIface = authoritativePrimary,
            authoritativeSecondaryIface = authoritativeSecondary
        )

        val ifaceDetails = parseWifiStatus(context, statusOutput)
        val primDet = ifaceDetails[primary] ?: ""
        val secDet = ifaceDetails[secondary] ?: ""

        val cap = DualWifiCapability(
            hardwareSupported = hwSupported,
            configEnabled = configEnabled,
            modeActive = modeActive,
            primaryIface = primary,
            secondaryIface = secondary,
            romInfo = romInfo,
            configuredScheme = configuredScheme,
            effectiveScheme = effectiveScheme,
            wifiChipsetRes = wifiChipsetRes,
            wifiChipset = wifiChipset,
            overlayStatus = if (configEnabled) context.getString(R.string.wifi_i18n_overlay_enabled_detail) else context.getString(R.string.wifi_i18n_disabled),
            primaryDetails = primDet,
            secondaryDetails = secDet,
            dual5gHbsSupported = dual5gHbsSupported,
            detail = when {
                !hwSupported -> context.getString(R.string.wifi_i18n_capability_unsupported)
                effectiveScheme == DualWifiScheme.XIAOMI_SLAVE -> context.getString(R.string.wifi_i18n_capability_xiaomi)
                effectiveScheme == DualWifiScheme.ROOT_DIRECT -> context.getString(R.string.wifi_i18n_capability_root)
                !configEnabled -> context.getString(R.string.wifi_i18n_capability_overlay_off)
                !modeActive -> context.getString(R.string.wifi_i18n_capability_mode_off)
                else -> context.getString(R.string.wifi_i18n_capability_ready)
            }
        )

        // Keep Xiaomi's slave radio awake only while multi-internet mode is active. Remember
        // the previous user value so the explicit stop action can restore it.
        if (modeActive && romInfo.hasSlaveWifiService &&
            (effectiveScheme == DualWifiScheme.XIAOMI_SLAVE || romInfo.romType == RomType.XIAOMI_HYPEROS)) {
            if (!com.multiroute.data.RouteConfigProvider.isKeepSlaveWifiScreenOff(context)) {
                com.multiroute.data.RouteConfigProvider.recordKeepSlaveWifiScreenOffBeforeDualWifi(context)
                SuHelper.setKeepSlaveWifiScreenOff(context, true)
            }
        }
        return@withContext cap
    }
}
