package com.multiroute.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.multiroute.BuildConfig
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.ScenarioStore
import com.multiroute.hook.MultiVpnPolicy
import com.multiroute.hook.VpnHidePolicy
import com.multiroute.model.ScenarioResolution
import com.multiroute.model.ScenarioTrigger
import com.multiroute.wifi.DualWifiManager
import com.multiroute.wifi.DualWifiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagnosticInfo(
    val isRootGranted: Boolean = false,
    val suVersion: String = "",
    val isModuleActive: Boolean = false,
    /** Precise module state; [isModuleActive] is kept as the coarse "loaded in system_server" flag. */
    val moduleStatus: ModuleStatus = ModuleStatus.NOT_ACTIVE,
    val moduleStatusDetail: String = "",
    val kernelRulesCount: Int = 0,
    val kernelRules: List<String> = emptyList(),
    val mobileDataAlwaysOn: Boolean = false,
    val mobileDataPreferredUids: String = "",
    val isKeepSlaveWifiScreenOff: Boolean = false,
    val activeTables: List<String> = emptyList(),
    val wifiSsids: Map<String, String> = emptyMap(),
    /** uid→channel as configured in the UI. */
    val configuredUidRules: Map<Int, String> = emptyMap(),
    /** uid→table as it actually exists in the kernel, so the two can be compared in the UI. */
    val kernelUidRules: Map<Int, String> = emptyMap(),
    /** Tail of the boot-recovery log written by the generated `service.d` script. */
    val bootRestoreLog: List<String> = emptyList(),
    /** Whether Android's always-on VPN lockdown ("block connections without VPN") is enabled. */
    val isVpnLockdownEnabled: Boolean = false,
    /** Whether `VpnUidRoutingHook` reported active hooks in `system_server`, or null if unknown. */
    val vpnUidHookReady: Boolean? = null,
    /** Whether `MultiVpnHook` reported active hooks in `system_server`, or null if unknown. */
    val multiVpnHookReady: Boolean? = null,
    /** Whether `VpnHideHook` reported active hooks in `system_server`, or null if unknown. */
    val vpnHideHookReady: Boolean? = null,
    /** Whether Qualcomm/HyperOS `qcom_SLM_wapper` is present in `mangle OUTPUT`. */
    val qcomSlaPresent: Boolean = false,
    /** Whether `MULTIROUTE_SLA_GUARD` is positioned ahead of `qcom_SLM_wapper`. */
    val qcomSlaGuardActive: Boolean = false,
    /** Probed IPv6 netfilter and `ip -6 rule` capabilities of the running kernel. */
    val ipv6Capabilities: Ipv6KernelCapabilities = Ipv6KernelCapabilities(),
    /** UIDs currently enforced as IPv4-only (`ip -6 rule pref 12850 unreachable`). */
    val ipv6DisabledKernelUids: Set<Int> = emptySet()
)

data class DiagnosticReport(
    val raw: String,
    val redacted: String
)

/**
 * Evaluates Xposed/LSPosed module activation state and compiles live diagnostic snapshots
 * and exportable logs from kernel, framework settings, dual-Wi-Fi state, and `service.d` logs.
 */
internal class ModuleDiagnosticsCollector(
    private val shell: RootShellExecutor,
    private val routeSync: RouteSyncCoordinator
) {
    companion object {
        /** Pseudo PID used when a legacy flag proves the module ran but recorded no process. */
        private const val UNKNOWN_PID = -1
    }

    fun moduleStatusLabel(context: Context, status: ModuleStatus): String = when (status) {
        ModuleStatus.ACTIVE -> context.getString(R.string.module_status_active)
        ModuleStatus.PARTIAL -> context.getString(R.string.module_status_partial)
        ModuleStatus.OUTDATED -> context.getString(R.string.module_status_outdated)
        ModuleStatus.LEGACY_UNVERIFIED -> context.getString(R.string.module_status_legacy)
        ModuleStatus.STALE -> context.getString(R.string.module_status_stale)
        ModuleStatus.NOT_ACTIVE -> context.getString(R.string.module_status_not_active)
    }

    fun getModuleState(context: Context): ModuleState {
        val installedVersionCode = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrDefault(0L)

        // 1) Primary: structured beacon, no root required.
        val globalRaw = runCatching {
            Settings.Global.getString(context.contentResolver, ModuleStateParser.STATE_KEY)
        }.getOrNull()
        var beacon = ModuleStateParser.parseBeacon(globalRaw)
        var legacyPid = ModuleStateParser.parseLegacyMarkerPid(globalRaw)

        // 2) System property channel: no root, no ContentResolver round trip.
        if (beacon == null && legacyPid == null) {
            val propRaw = readStateProperty()
            beacon = ModuleStateParser.parseBeacon(propRaw)
            legacyPid = ModuleStateParser.parseLegacyMarkerPid(propRaw)
        }

        // 3) Fallback: marker file. Only read when the cheap channels are empty.
        if (beacon == null && legacyPid == null) {
            val markerRaw = readMarkerRaw()
            beacon = ModuleStateParser.parseBeacon(markerRaw)
            legacyPid = ModuleStateParser.parseLegacyMarkerPid(markerRaw)
        }

        // 4) Last resort: the legacy flag proves something ran, but says nothing about the hooks.
        val legacyFlag = if (beacon == null && legacyPid == null) readLegacyActiveFlag() else false
        val legacyMarkerPid = legacyPid ?: if (legacyFlag) UNKNOWN_PID else null

        val pidToVerify = beacon?.systemServerPid ?: legacyPid
        val ownerVerified = pidToVerify?.let { verifyIsSystemServer(it) }

        return ModuleStateEvaluator.evaluate(
            ModuleStateEvaluator.Inputs(
                beacon = beacon,
                legacyMarkerPid = legacyMarkerPid,
                installedVersionCode = installedVersionCode,
                installedBuildId = BuildConfig.HOOK_BUILD_ID,
                nowElapsedMs = SystemClock.elapsedRealtime(),
                ownerIsSystemServer = ownerVerified
            )
        )
    }

    /** Reads the compact property beacon without root (a plain `getprop`, ~10 ms). */
    private fun readStateProperty(): String? = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", ModuleStateParser.STATE_PROPERTY))
        val line = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.errorStream.bufferedReader().use { it.readText() }
        p.waitFor()
        line.ifEmpty { null }
    }.getOrNull()

    /** Reads the marker file unprivileged first, then through root; null when unreadable. */
    private fun readMarkerRaw(): String? {
        runCatching {
            val f = File(ModuleStateParser.MARKER_PATH)
            if (f.canRead()) return f.readText().trim()
        }
        return shell.executeShellWithOutput("cat ${ModuleStateParser.MARKER_PATH}", timeoutSeconds = 2)
            .firstOrNull()?.trim()
    }

    /**
     * Verifies that [pid] really is system_server.
     * Returns null when it cannot be determined (for example without root).
     */
    private fun verifyIsSystemServer(pid: Int): Boolean? {
        if (pid <= 0) return null

        runCatching {
            val cmdline = File("/proc/$pid/cmdline").readText().replace('\u0000', ' ')
            return cmdline.contains("system_server")
        }

        val sentinel = ModuleStateParser.noProcessSentinel()
        val lines = shell.executeShellWithOutput(
            "if [ -d /proc/$pid ]; then cat /proc/$pid/cmdline; else echo $sentinel; fi",
            timeoutSeconds = 2
        )
        if (lines.isEmpty()) return null
        if (lines.any { it.contains(sentinel) }) return false
        return lines.any { it.contains("system_server") }
    }

    private fun readLegacyActiveFlag(): Boolean {
        val direct = runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("getprop", "sys.multiroute.active"))
            val line = p.inputStream.bufferedReader().use { it.readLine() }?.trim()
            p.errorStream.bufferedReader().use { it.readText() }
            p.waitFor()
            line == "1"
        }.getOrDefault(false)
        if (direct) return true
        return shell.executeShellWithOutput("getprop sys.multiroute.active", timeoutSeconds = 2)
            .firstOrNull()?.trim() == "1"
    }

    suspend fun getDiagnosticInfo(context: Context): DiagnosticInfo = withContext(Dispatchers.IO) {
        var isRoot = false
        var suVer = ""
        val kernelRules = mutableListOf<String>()
        val activeTables = mutableListOf<String>()
        var slaGuardStatus = RouteRuleBuilder.SlaGuardStatus(qcomSlaPresent = false, guardProtected = false)
        var ipv6Capabilities = Ipv6KernelCapabilities()
        var ipv6DisabledKernelUids = emptySet<Int>()

        try {
            val lines = shell.executeShellWithOutput(
                "id; su -v; ${RouteRuleBuilder.IP_BIN} rule show pref ${RouteRuleBuilder.DEFAULT_RULE_PREF}; " +
                    "${RouteRuleBuilder.IP_BIN} -6 rule show pref ${RouteRuleBuilder.DEFAULT_RULE_PREF}; " +
                    "echo __MR_IPV6_DISABLE__; ${RouteRuleBuilder.IP_BIN} -6 rule show pref ${RouteRuleBuilder.IPV6_DISABLE_PREF} 2>/dev/null; " +
                    "echo __MR_MANGLE__; /system/bin/iptables -t mangle -S OUTPUT 2>/dev/null; " +
                    Ipv6Governance.buildCapabilityProbeCommand(),
                timeoutSeconds = 4
            )
            if (lines.isNotEmpty() && lines[0].contains("uid=0")) {
                isRoot = true
            }
            if (lines.size > 1) {
                suVer = lines[1].trim()
            }
            val ipv6DisableIdx = lines.indexOfFirst { it.trim() == "__MR_IPV6_DISABLE__" }
            val mangleIdx = lines.indexOfFirst { it.trim() == "__MR_MANGLE__" }
            val capsBeginIdx = lines.indexOfFirst { it.trim() == Ipv6Governance.PROBE_BEGIN }
            val ruleEnd = when {
                ipv6DisableIdx >= 0 -> ipv6DisableIdx
                mangleIdx >= 0 -> mangleIdx
                capsBeginIdx >= 0 -> capsBeginIdx
                else -> lines.size
            }
            for (i in 2 until ruleEnd) {
                val line = lines[i].trim()
                if (line.isNotEmpty() && line.contains("14500")) {
                    kernelRules.add(line)
                    val table = line.substringAfter("lookup ", "").substringBefore(";").trim()
                    if (table.isNotEmpty() && !activeTables.contains(table)) {
                        activeTables.add(table)
                    }
                }
            }
            if (ipv6DisableIdx >= 0) {
                val disableEnd = listOf(mangleIdx, capsBeginIdx, lines.size)
                    .filter { it > ipv6DisableIdx }
                    .minOrNull() ?: lines.size
                ipv6DisabledKernelUids = RouteRuleBuilder.parseKernelIpv6DisabledUids(
                    lines.subList(ipv6DisableIdx + 1, disableEnd)
                )
            }
            if (mangleIdx >= 0) {
                val mangleEnd = if (capsBeginIdx > mangleIdx) capsBeginIdx else lines.size
                if (mangleIdx + 1 < mangleEnd) {
                    slaGuardStatus = RouteRuleBuilder.parseSlaGuardStatus(lines.subList(mangleIdx + 1, mangleEnd))
                }
            }
            ipv6Capabilities = Ipv6Governance.parseCapabilityProbeOutput(lines)
            routeSync.updateCachedIpv6Capabilities(ipv6Capabilities)
        } catch (_: Exception) {}

        val moduleState = getModuleState(context)
        val mobileDataAlwaysOn = runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data_always_on", 0) == 1
        }.getOrDefault(false)
        val mobileDataPreferredUids = runCatching {
            Settings.Secure.getString(context.contentResolver, "mobile_data_preferred_uids") ?: ""
        }.getOrDefault("")

        val wifiSsids = NetworkUtils.getConnectedWifiSsids()
        val keepSlaveWifi = RouteConfigProvider.isKeepSlaveWifiScreenOff(context)
        val vpnLockdown = runCatching {
            Settings.Secure.getInt(context.contentResolver, "always_on_vpn_lockdown", 0) != 0
        }.getOrDefault(false)

        val vpnUidHookReady = moduleState.beacon?.let { beacon ->
            if (beacon.vpnUidHooks >= 0) beacon.vpnUidHooks > 0 else null
        }
        val multiVpnHookReady = moduleState.beacon?.let { beacon ->
            if (beacon.multiVpnHooks >= 0) beacon.multiVpnHooks > 0 else null
        }
        val vpnHideHookReady = moduleState.beacon?.let { beacon ->
            if (beacon.vpnHideHooks >= 0) beacon.vpnHideHooks > 0 else null
        }

        DiagnosticInfo(
            isRootGranted = isRoot,
            suVersion = suVer,
            isModuleActive = moduleState.isLoadedInSystemServer,
            moduleStatus = moduleState.status,
            moduleStatusDetail = moduleState.detailLabel(context),
            kernelRulesCount = kernelRules.size,
            kernelRules = kernelRules,
            mobileDataAlwaysOn = mobileDataAlwaysOn,
            mobileDataPreferredUids = mobileDataPreferredUids,
            isKeepSlaveWifiScreenOff = keepSlaveWifi,
            activeTables = activeTables,
            wifiSsids = wifiSsids,
            configuredUidRules = RouteConfigProvider.getUidRules(context),
            kernelUidRules = RouteRuleBuilder.parseKernelUidRules(kernelRules, includeUnreachable = true),
            bootRestoreLog = readBootRestoreLog(),
            isVpnLockdownEnabled = vpnLockdown,
            vpnUidHookReady = vpnUidHookReady,
            multiVpnHookReady = multiVpnHookReady,
            vpnHideHookReady = vpnHideHookReady,
            qcomSlaPresent = slaGuardStatus.qcomSlaPresent,
            qcomSlaGuardActive = slaGuardStatus.guardProtected,
            ipv6Capabilities = ipv6Capabilities,
            ipv6DisabledKernelUids = ipv6DisabledKernelUids
        )
    }

    private fun readBootRestoreLog(maxLines: Int = 12): List<String> =
        try {
            // Absolute path on purpose: the su environment may resolve `tail` to busybox.
            shell.executeShellWithOutput("/system/bin/tail -n $maxLines ${RouteRuleBuilder.BOOT_LOG_PATH} 2>/dev/null", 4)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        } catch (_: Throwable) {
            emptyList()
        }

    fun scenarioReasonText(
        context: Context,
        resolution: ScenarioResolution
    ): String {
        if (resolution.activeId == null) return ""
        if (resolution.appliedManually) {
            return context.getString(R.string.scenario_reason_manual)
        }
        return when (val trigger = resolution.matchedTrigger) {
            is ScenarioTrigger.SsidMatch -> context.getString(
                R.string.scenario_reason_ssid,
                resolution.matchedSsid ?: trigger.ssids.joinToString(" / ")
            )
            is ScenarioTrigger.WifiLinkCount ->
                context.getString(R.string.scenario_reason_links2)
            is ScenarioTrigger.CellularOnly ->
                context.getString(R.string.scenario_reason_cellular)
            is ScenarioTrigger.Always ->
                context.getString(R.string.scenario_reason_always)
            else -> context.getString(R.string.scenario_reason_manual)
        }
    }

    suspend fun getDiagnosticLogs(context: Context): String = getDiagnosticReport(context).raw

    suspend fun getDiagnosticReport(context: Context): DiagnosticReport = withContext(Dispatchers.IO) {
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val now = timeFormat.format(Date())
        val collectedSsids = linkedSetOf<String>()
        var privateDnsSpec = ""
        val customProbeUrl = RouteConfigProvider.getFailoverProbeUrl(context).trim()

        val sb = StringBuilder()
        sb.appendLine(context.getString(R.string.diag_title))
        sb.appendLine(context.getString(R.string.diag_time, now))
        sb.appendLine()

        // 1. 核心权限与系统环境
        val diag = getDiagnosticInfo(context)
        collectedSsids.addAll(diag.wifiSsids.values)
        sb.appendLine(context.getString(R.string.diag_sec1))
        sb.appendLine(
            context.getString(
                R.string.diag_device_info,
                Build.MANUFACTURER,
                Build.MODEL,
                Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT,
                Build.DISPLAY
            )
        )
        sb.appendLine(
            context.getString(
                R.string.diag_app_version,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                BuildConfig.HOOK_BUILD_ID
            )
        )
        sb.appendLine(
            context.getString(
                R.string.diag_root_state,
                if (diag.isRootGranted) context.getString(R.string.diag_root_granted, diag.suVersion)
                else context.getString(R.string.diag_root_missing)
            )
        )
        sb.appendLine(context.getString(R.string.diag_module, moduleStatusLabel(context, diag.moduleStatus)))
        if (diag.moduleStatusDetail.isNotEmpty()) {
            sb.appendLine("  └ ${diag.moduleStatusDetail}")
        }
        if (diag.vpnUidHookReady != null) {
            sb.appendLine("  └ VpnUid hook: ${if (diag.vpnUidHookReady) "ready" else "unavailable"}, lockdown=${diag.isVpnLockdownEnabled}")
        }
        if (diag.multiVpnHookReady != null) {
            sb.appendLine("  └ Multi-VPN hook: ${if (diag.multiVpnHookReady) "ready" else "unavailable"}")
        }
        if (diag.vpnHideHookReady != null) {
            sb.appendLine("  └ VPN-Hide hook: ${if (diag.vpnHideHookReady) "ready" else "unavailable"}")
        }
        if (diag.qcomSlaPresent) {
            sb.appendLine("  └ Qualcomm SLA guard: ${if (diag.qcomSlaGuardActive) "active" else "unprotected"}")
        }
        sb.appendLine(
            context.getString(
                R.string.diag_cellular_always_on,
                if (diag.mobileDataAlwaysOn) context.getString(R.string.diag_on) else context.getString(R.string.diag_off)
            )
        )
        sb.appendLine(
            context.getString(
                R.string.diag_keepalive,
                if (diag.isKeepSlaveWifiScreenOff) context.getString(R.string.diag_keepalive_on)
                else context.getString(R.string.diag_keepalive_off)
            )
        )
        if (ScenarioStore.load(context).isNotEmpty()) {
            val resolution = routeSync.resolveScenarioProfile(context, RouteConfigProvider.getUidRules(context))
            sb.appendLine(
                context.getString(
                    R.string.diag_scenario,
                    resolution.activeName ?: context.getString(R.string.diag_scenario_none),
                    scenarioReasonText(context, resolution)
                )
            )
        }
        sb.appendLine(
            context.getString(
                R.string.diag_cellular_uids,
                diag.mobileDataPreferredUids.ifEmpty { context.getString(R.string.diag_empty) }
            )
        )
        runCatching {
            val bgStatus = BackgroundKeepAlivePolicy.inspect(context)
            val pid = android.os.Process.myPid()
            val bgLines = shell.executeShellWithOutput(
                "echo __MR_BG_WL__; /system/bin/dumpsys deviceidle whitelist 2>/dev/null; " +
                    "echo __MR_BG_CG__; /system/bin/cat /proc/$pid/cgroup 2>/dev/null",
                timeoutSeconds = 2
            )
            val wlIdx = bgLines.indexOfFirst { it.trim() == "__MR_BG_WL__" }
            val cgIdx = bgLines.indexOfFirst { it.trim() == "__MR_BG_CG__" }
            val wlLines = if (wlIdx >= 0) {
                val wlEnd = if (cgIdx > wlIdx) cgIdx else bgLines.size
                bgLines.subList(wlIdx + 1, wlEnd)
            } else {
                emptyList()
            }
            val cgLines = if (cgIdx >= 0) bgLines.subList(cgIdx + 1, bgLines.size) else emptyList()
            val inDozeWhitelist = BackgroundKeepAlivePolicy.parseDeviceIdleWhitelistContains(wlLines, context.packageName)
            val cgroupSummary = BackgroundKeepAlivePolicy.parseProcessCgroupSummary(cgLines)
            val yes = context.getString(R.string.diag_yes)
            val no = context.getString(R.string.diag_no)
            sb.appendLine(
                context.getString(
                    R.string.diag_bg_policy,
                    if (bgStatus.ignoringBatteryOptimizations) yes else no,
                    if (bgStatus.backgroundRestricted) yes else no,
                    if (inDozeWhitelist) yes else no,
                    bgStatus.oemGuide.name
                )
            )
            if (cgroupSummary.isNotEmpty()) {
                sb.appendLine(context.getString(R.string.diag_process_cgroup, cgroupSummary))
            }
        }
        sb.appendLine()

        // 2. 双 Wi-Fi 硬件与并发状态 (STA + STA)
        sb.appendLine(context.getString(R.string.diag_sec_dual_wifi))
        try {
            val wifiStatus = DualWifiManager.status.value
            val cap = if (wifiStatus.capability.detail.isNotEmpty()) {
                wifiStatus.capability
            } else {
                DualWifiManager.checkCapability(context)
            }
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_hw,
                    context.getString(
                        if (cap.hardwareSupported) R.string.diag_dual_wifi_hw_supported
                        else R.string.diag_dual_wifi_hw_unsupported
                    )
                )
            )
            val chipset = if (cap.wifiChipsetRes != 0) context.getString(cap.wifiChipsetRes) else cap.wifiChipset.ifEmpty { DualWifiManager.detectWifiChipset(context) }
            sb.appendLine(context.getString(R.string.diag_dual_wifi_chip, chipset))
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_overlay,
                    context.getString(
                        if (cap.configEnabled) R.string.diag_dual_wifi_overlay_on
                        else R.string.diag_dual_wifi_overlay_off
                    )
                )
            )
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_mode,
                    context.getString(
                        if (cap.modeActive) R.string.diag_dual_wifi_mode_active
                        else R.string.diag_dual_wifi_mode_inactive
                    )
                )
            )
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_scheme,
                    cap.configuredScheme.label(context),
                    cap.effectiveScheme.label(context)
                )
            )
            val slaveServiceText = context.getString(
                if (cap.romInfo.hasSlaveWifiService) R.string.diag_dual_wifi_slave_service_found
                else R.string.diag_dual_wifi_slave_service_missing
            )
            val wifiResText = cap.romInfo.wifiResourcesPackage ?: context.getString(R.string.diag_dual_wifi_res_none)
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_runtime_env,
                    cap.romInfo.romType.name,
                    slaveServiceText,
                    wifiResText
                )
            )

            val notConnectedText = context.getString(R.string.diag_wifi_not_connected)
            val connectedFallbackText = context.getString(R.string.diag_wifi_connected)

            val pIface = wifiStatus.primaryIface ?: diag.wifiSsids.keys.firstOrNull() ?: "wlan0"
            val pSsid = wifiStatus.primarySsid ?: diag.wifiSsids[pIface] ?: notConnectedText
            wifiStatus.primarySsid?.let { collectedSsids.add(it) }
            val pFreqStr = if (wifiStatus.primaryFreq > 0) " · ${wifiStatus.primaryFreq} MHz" else ""
            val pIpStr = if (!wifiStatus.primaryIp.isNullOrEmpty()) " · ${wifiStatus.primaryIp}" else ""
            sb.appendLine(context.getString(R.string.diag_dual_wifi_primary, "$pIface -> $pSsid$pFreqStr$pIpStr"))

            val sIface = wifiStatus.secondaryIface ?: "wlan1"
            val sConnected = wifiStatus.secondaryConnected
            val sSsid = wifiStatus.secondarySsid ?: if (sConnected) connectedFallbackText else notConnectedText
            wifiStatus.secondarySsid?.let { collectedSsids.add(it) }
            val sFreqStr = if (wifiStatus.secondaryFreq > 0) " · ${wifiStatus.secondaryFreq} MHz" else ""
            val sIpStr = if (!wifiStatus.secondaryIp.isNullOrEmpty()) " · ${wifiStatus.secondaryIp}" else ""
            sb.appendLine(context.getString(R.string.diag_dual_wifi_secondary, "$sIface -> $sSsid$sFreqStr$sIpStr"))

            val serviceRunning = DualWifiService.isRunning
            sb.appendLine(
                context.getString(
                    R.string.diag_dual_wifi_service,
                    context.getString(
                        if (serviceRunning) R.string.diag_dual_wifi_service_running
                        else R.string.diag_dual_wifi_service_stopped
                    )
                )
            )
        } catch (e: Exception) {
            sb.appendLine(context.getString(R.string.diag_dual_wifi_failed, e.message ?: ""))
        }
        sb.appendLine()

        // 2.5 活动通道、系统默认网络与联网验证
        val activeChannels = runCatching { NetworkUtils.getActiveChannels(context) }.getOrDefault(emptyList())
        activeChannels.mapNotNull { it.ssid }.forEach { collectedSsids.add(it) }
        sb.appendLine(context.getString(R.string.diag_sec_channels))
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNet = cm?.activeNetwork
            val activeCaps = activeNet?.let { cm.getNetworkCapabilities(it) }
            val activeLp = activeNet?.let { cm.getLinkProperties(it) }
            if (activeNet != null) {
                val activeValidated = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                val activeNotMetered = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
                val transports = buildList {
                    if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
                    if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("WIFI")
                    if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("CELL")
                    if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ETH")
                }.joinToString("+").ifEmpty { "?" }
                sb.appendLine(
                    "• Active default network: netId=$activeNet iface=${activeLp?.interfaceName ?: "-"} " +
                        "transports=$transports validated=$activeValidated notMetered=$activeNotMetered"
                )
            } else {
                sb.appendLine("• Active default network: none")
            }
            val cpMode = runCatching { Settings.Global.getInt(context.contentResolver, "captive_portal_mode", 1) }.getOrDefault(1)
            val cpHttps = runCatching { Settings.Global.getString(context.contentResolver, "captive_portal_https_url") }.getOrNull().orEmpty()
            val cpHttp = runCatching { Settings.Global.getString(context.contentResolver, "captive_portal_http_url") }.getOrNull().orEmpty()
            val cpFallback = runCatching { Settings.Global.getString(context.contentResolver, "captive_portal_fallback_url") }.getOrNull().orEmpty()
            val cpParts = buildList {
                add("mode=$cpMode")
                if (cpHttps.isNotBlank()) add("https=$cpHttps")
                if (cpHttp.isNotBlank()) add("http=$cpHttp")
                if (cpFallback.isNotBlank()) add("fallback=$cpFallback")
            }
            sb.appendLine("• Captive portal: ${cpParts.joinToString(", ")}")

            if (activeChannels.isEmpty()) {
                sb.appendLine("• Active channels: (none)")
            } else {
                activeChannels.forEach { ch ->
                    val extras = buildList {
                        ch.ssid?.takeIf { it.isNotBlank() }?.let { add("ssid=$it") }
                        if (ch.cellularSlot >= 0 || ch.subscriptionId >= 0) {
                            val slotLabel = if (ch.cellularSlot >= 0) "slot${ch.cellularSlot + 1}" else "slot?"
                            add("sim=$slotLabel(defaultData=${ch.isDefaultDataSim},subId=${ch.subscriptionId})")
                        }
                        if (ch.isVpn) {
                            add("owner=${ch.vpnOwnerPackage ?: "?"}(${ch.vpnOwnerUid})")
                            add("defaultRoute=${ch.vpnHasDefaultRoute}")
                            add("routes=${ch.vpnRoutePrefixes.size}")
                            add("underlying=${ch.underlyingIface ?: "-"}")
                        }
                        add("ip=${ch.ipAddress ?: "-"}")
                        ch.gateway?.takeIf { it.isNotBlank() }?.let { add("gw=$it") }
                    }
                    sb.appendLine(
                        "• ${ch.interfaceName} [${ch.transportType}] default=${ch.isDefault} validated=${ch.isValidated} " +
                            extras.joinToString(" ")
                    )
                }
            }
        } catch (e: Exception) {
            sb.appendLine("• Channel validation read failed: ${e.message ?: ""}")
        }
        sb.appendLine()

        // 3. 各通道 DNS 与私有 DNS 状态
        sb.appendLine(context.getString(R.string.diag_sec_dns))
        try {
            val pDnsMode = runCatching { Settings.Global.getString(context.contentResolver, "private_dns_mode") }.getOrNull().orEmpty()
            val pDnsSpec = runCatching { Settings.Global.getString(context.contentResolver, "private_dns_specifier") }.getOrNull().orEmpty()
            privateDnsSpec = pDnsSpec
            val pDnsDesc = when (pDnsMode.lowercase()) {
                "off" -> context.getString(R.string.diag_private_dns_off)
                "hostname" -> context.getString(R.string.diag_private_dns_hostname, pDnsSpec)
                "opportunistic" -> context.getString(R.string.diag_private_dns_opportunistic)
                else -> if (pDnsMode.isEmpty()) context.getString(R.string.diag_private_dns_auto) else pDnsMode
            }
            sb.appendLine(context.getString(R.string.diag_private_dns, pDnsDesc))
            sb.appendLine(
                context.getString(
                    R.string.diag_dns_follow_channel,
                    context.getString(
                        if (RouteConfigProvider.isDnsFollowsChannel(context)) R.string.diag_dns_follow_on
                        else R.string.diag_dns_follow_off
                    )
                )
            )

            val knownIfaces = (diag.activeTables + listOf("wlan0", "wlan1", "rmnet_data0", "ccmni0")).distinct()
            val resolvers = routeSync.getChannelResolvers(context, knownIfaces)
            if (resolvers.isEmpty()) {
                sb.appendLine(context.getString(R.string.diag_no_channel_dns))
            } else {
                resolvers.forEach { (iface, dnsList) ->
                    sb.appendLine(context.getString(R.string.diag_channel_dns, iface, dnsList.joinToString(", ")))
                }
            }
            val caps = diag.ipv6Capabilities
            sb.appendLine(
                "• IPv6 kernel capabilities: probed=${caps.probed}, ip6Rule=${caps.ip6Rule}, " +
                    "ip6RuleDport=${caps.ip6RuleDport}, filter=${caps.ip6tablesFilter}, " +
                    "mangle=${caps.ip6tablesMangle}, nat=${caps.ip6tablesNat}, " +
                    "dnsMode=${caps.primaryDnsMode}, ipv6DisabledUids=${diag.ipv6DisabledKernelUids.sorted()}"
            )
        } catch (e: Exception) {
            sb.appendLine(context.getString(R.string.diag_dns_failed, e.message ?: ""))
        }
        sb.appendLine()

        // 4. 规则生效对照：配置的 uid→通道 与内核里的 pref 14500 规则逐条比对
        sb.appendLine(context.getString(R.string.diag_sec2))
        if (diag.configuredUidRules.isEmpty()) {
            sb.appendLine(context.getString(R.string.diag_no_rules))
        } else {
            diag.configuredUidRules.entries.sortedBy { it.key }.forEach { (uid, channel) ->
                val actual = diag.kernelUidRules[uid]
                val verdict = when {
                    actual == null -> context.getString(R.string.diag_rule_not_effective)
                    actual == "unreachable" -> context.getString(R.string.diag_rule_offline_blocked)
                    actual == channel -> context.getString(R.string.diag_rule_effective)
                    else -> context.getString(R.string.diag_rule_effective_table, actual)
                }
                sb.appendLine("• uid $uid -> $channel: $verdict")
            }
        }
        sb.appendLine()

        // 4.5 容灾配置与 Hook 运行时缓存
        sb.appendLine(context.getString(R.string.diag_sec_failover_cache))
        try {
            val autoFailover = RouteConfigProvider.isAutoFailoverEnabled(context)
            val holdOff = RouteConfigProvider.getFailoverHoldOffSeconds(context)
            val probeInternet = RouteConfigProvider.isFailoverProbeInternet(context)
            val probeLabel = customProbeUrl.ifBlank { "(default)" }
            val backupMap = RouteConfigProvider.getChannelBackupMap(context)
            routeSync.lastSync?.let { sb.appendLine("• Latest route sync (this process): ${it.summary()}") }
            val activeFailover = routeSync.activeFailoverMap.value
            sb.appendLine(
                "• Failover: enabled=$autoFailover holdOff=${holdOff}s probeInternet=$probeInternet probeUrl=$probeLabel"
            )
            sb.appendLine(
                "• Backup map: ${if (backupMap.isEmpty()) "(empty)" else backupMap.entries.joinToString { "${it.key}->${it.value}" }}"
            )
            sb.appendLine(
                "• Last applied failover: ${if (activeFailover.isEmpty()) "(none)" else activeFailover.entries.joinToString { "${it.key}->${it.value}" }}"
            )
            val cacheLines = shell.executeShellWithOutput(
                "echo __MR_CACHE__; /system/bin/head -n 60 ${RouteRuleBuilder.RULE_CACHE_PATH} 2>/dev/null; " +
                    "echo __MR_MVPN__; /system/bin/cat ${MultiVpnPolicy.CONFIG_PATH} 2>/dev/null; " +
                    "echo __MR_VHIDE__; /system/bin/cat ${VpnHidePolicy.CONFIG_PATH} 2>/dev/null",
                timeoutSeconds = 3
            )
            val cacheIdx = cacheLines.indexOfFirst { it.trim() == "__MR_CACHE__" }
            val mvpnIdx = cacheLines.indexOfFirst { it.trim() == "__MR_MVPN__" }
            val vhideIdx = cacheLines.indexOfFirst { it.trim() == "__MR_VHIDE__" }
            if (cacheIdx >= 0) {
                val end = listOf(mvpnIdx, vhideIdx, cacheLines.size).filter { it > cacheIdx }.minOrNull() ?: cacheLines.size
                val slice = cacheLines.subList(cacheIdx + 1, end).filter { it.isNotBlank() }
                sb.appendLine("• rules_cache (${slice.size} lines):")
                slice.forEach { sb.appendLine("  $it") }
            }
            if (mvpnIdx >= 0) {
                val end = listOf(vhideIdx, cacheLines.size).filter { it > mvpnIdx }.minOrNull() ?: cacheLines.size
                val slice = cacheLines.subList(mvpnIdx + 1, end).filter { it.isNotBlank() }.take(20)
                sb.appendLine("• multi_vpn (${slice.size} lines): ${if (slice.isEmpty()) "(absent)" else slice.joinToString(" | ")}")
            }
            if (vhideIdx >= 0) {
                val slice = cacheLines.subList(vhideIdx + 1, cacheLines.size).filter { it.isNotBlank() }.take(20)
                sb.appendLine("• vpn_hide (${slice.size} lines): ${if (slice.isEmpty()) "(absent)" else slice.joinToString(" | ")}")
            }
        } catch (e: Exception) {
            sb.appendLine("• Failover/cache read failed: ${e.message ?: ""}")
        }
        sb.appendLine()

        // 5. 各网卡默认网关与策略路由表
        sb.appendLine(context.getString(R.string.diag_sec_routes))
        try {
            val splitVpnIfaces = activeChannels
                .filter { it.isVpn && !it.vpnHasDefaultRoute && RouteRuleBuilder.isValidInterfaceName(it.interfaceName) }
                .map { it.interfaceName }
                .distinct()
            val splitVpnCmd = splitVpnIfaces.joinToString("; ") { iface ->
                "echo '[split-vpn $iface]'; ${RouteRuleBuilder.IP_BIN} route show table $iface 2>/dev/null | /system/bin/head -n 10"
            }
            val routeCmd = buildString {
                append("${RouteRuleBuilder.IP_BIN} -4 route show table all 2>/dev/null | grep -E 'default via|default dev'; ")
                append("${RouteRuleBuilder.IP_BIN} -6 route show table all 2>/dev/null | grep -E 'default via|default dev'")
                if (splitVpnCmd.isNotEmpty()) {
                    append("; ")
                    append(splitVpnCmd)
                }
            }
            val routeLines = shell.executeShellWithOutput(routeCmd, timeoutSeconds = 3)
            if (routeLines.isEmpty()) {
                sb.appendLine(context.getString(R.string.diag_no_routes))
            } else {
                routeLines.forEach { sb.appendLine("• $it") }
            }
        } catch (e: Exception) {
            sb.appendLine(context.getString(R.string.diag_routes_failed, e.message ?: ""))
        }
        sb.appendLine()

        // 6. 内核策略路由规则 (pref 14500 & pref 14400)
        sb.appendLine(context.getString(R.string.diag_sec_kernel))
        if (diag.kernelRules.isEmpty() && diag.ipv6DisabledKernelUids.isEmpty()) {
            sb.appendLine(context.getString(R.string.diag_no_kernel_rules))
        } else {
            diag.kernelRules.forEach { rule -> sb.appendLine("• $rule") }
            diag.ipv6DisabledKernelUids.sorted().forEach { uid ->
                sb.appendLine("• ${RouteRuleBuilder.IPV6_DISABLE_PREF}: from all uidrange $uid-$uid unreachable (IPv6 disabled)")
            }
        }
        sb.appendLine()

        // 7. 当前活动的网络接口与 IP
        sb.appendLine(context.getString(R.string.diag_sec_ifaces))
        try {
            val lines = shell.executeShellWithOutput(
                "${RouteRuleBuilder.IP_BIN} -br addr; " +
                    "echo '--- ip -4 rule ---'; ${RouteRuleBuilder.IP_BIN} -4 rule show | /system/bin/head -n 120; " +
                    "echo '--- ip -6 rule ---'; ${RouteRuleBuilder.IP_BIN} -6 rule show | /system/bin/head -n 80",
                timeoutSeconds = 3
            )
            lines.forEach { sb.appendLine(it) }
        } catch (e: Exception) {
            sb.appendLine(context.getString(R.string.diag_ifaces_failed, e.message ?: ""))
        }
        sb.appendLine()

        // 8. 开机恢复日志（service.d 生成，锁屏状态下它是唯一的恢复路径）
        sb.appendLine(context.getString(R.string.diag_sec3, RouteRuleBuilder.BOOT_LOG_PATH))
        if (diag.bootRestoreLog.isEmpty()) {
            sb.appendLine(context.getString(R.string.diag_no_boot_log))
        } else {
            diag.bootRestoreLog.forEach { sb.appendLine("  $it") }
        }
        sb.appendLine()

        // 8.5 副卡守护进程与开机自启日志
        try {
            val autoStart = RouteConfigProvider.isSecondaryCellularAutoStartEnabled(context)
            val preferredMode = RouteConfigProvider.getSecondaryCellularPreferredMode(context)
            val dsBootScript = com.multiroute.cellular.DualSimController.BOOT_SCRIPT_PATH
            val dsBootLog = com.multiroute.cellular.DualSimController.BOOT_LOG_PATH
            val dsEffPath = com.multiroute.cellular.DualSimController.EFFECTIVE_MODE_PATH
            val dsLines = shell.executeShellWithOutput(
                "echo __MR_DS_SCRIPT__; if [ -f $dsBootScript ]; then echo present; else echo absent; fi; " +
                    "echo __MR_DS_PROP__; getprop ril.multisim.dualdata_status 2>/dev/null; " +
                    "echo __MR_DS_PS__; /system/bin/ps -A -o PID,ARGS 2>/dev/null | grep DualSimDaemon | grep -v grep; " +
                    "echo __MR_DS_EFF__; /system/bin/cat $dsEffPath 2>/dev/null; " +
                    "echo __MR_DS_LOG__; /system/bin/tail -n 12 $dsBootLog 2>/dev/null",
                timeoutSeconds = 3
            )
            fun section(marker: String, nextMarkers: List<String>): List<String> {
                val idx = dsLines.indexOfFirst { it.trim() == marker }
                if (idx < 0) return emptyList()
                val end = nextMarkers.mapNotNull { m ->
                    val i = dsLines.indexOfFirst { it.trim() == m }
                    if (i > idx) i else null
                }.minOrNull() ?: dsLines.size
                return dsLines.subList(idx + 1, end).map { it.trim() }.filter { it.isNotEmpty() }
            }
            val scriptState = section("__MR_DS_SCRIPT__", listOf("__MR_DS_PROP__", "__MR_DS_PS__", "__MR_DS_EFF__", "__MR_DS_LOG__"))
                .firstOrNull() ?: "unknown"
            val dualDataProp = section("__MR_DS_PROP__", listOf("__MR_DS_PS__", "__MR_DS_EFF__", "__MR_DS_LOG__"))
                .firstOrNull().orEmpty()
            val psLines = section("__MR_DS_PS__", listOf("__MR_DS_EFF__", "__MR_DS_LOG__"))
            val effRaw = section("__MR_DS_EFF__", listOf("__MR_DS_LOG__")).firstOrNull()
            val logLines = section("__MR_DS_LOG__", emptyList())

            val procRegex = Regex("^(\\d+)\\s+\\S*app_process(?:32|64)?\\s+/system/bin\\s+com\\.multiroute\\.cellular\\.DualSimDaemon\\s+([123])$")
            val matchedProc = psLines.firstNotNullOfOrNull { procRegex.matchEntire(it) }
            val daemonSummary = if (matchedProc != null) {
                val pid = matchedProc.groupValues[1].toInt()
                val cfgMode = matchedProc.groupValues[2].toInt()
                val effMode = com.multiroute.cellular.DualSimController.parseEffectiveMode(effRaw, pid, cfgMode)
                "running(pid=$pid, configuredMode=$cfgMode, effectiveMode=$effMode)"
            } else {
                "stopped"
            }

            sb.appendLine("=== Secondary SIM Daemon & Boot Log ===")
            sb.appendLine(
                "• autoStartOnBoot=$autoStart preferredMode=$preferredMode " +
                    "bootScript=$scriptState dualdata_status=${dualDataProp.ifEmpty { "(empty)" }}"
            )
            sb.appendLine("• daemon=$daemonSummary effectiveFile=${effRaw ?: "(absent)"}")
            if (logLines.isEmpty()) {
                sb.appendLine("• bootLog: (empty)")
            } else {
                logLines.forEach { sb.appendLine("  $it") }
            }
            sb.appendLine()
        } catch (_: Exception) {
        }

        val adbLogs = com.multiroute.adb.WirelessAdbController.readLogTail(context, maxLines = 25)
        if (adbLogs.isNotEmpty()) {
            sb.appendLine("=== Wireless ADB Automation Log ===")
            adbLogs.forEach { sb.appendLine("  $it") }
            sb.appendLine()
        }

        // 9. 应用内运行事件缓冲 + Logcat 相关日志
        sb.appendLine(context.getString(R.string.diag_sec_events))
        val eventLines = DiagnosticEventLog.formatRecent(60)
        if (eventLines.isEmpty()) {
            sb.appendLine(context.getString(R.string.diag_no_events))
        } else {
            eventLines.forEach { sb.appendLine("  $it") }
        }
        sb.appendLine()

        sb.appendLine(context.getString(R.string.diag_sec_logcat))
        try {
            val lines = shell.executeShellWithOutput(
                "logcat -d -v time 2>/dev/null | grep -E 'MultiRoute|MultiRouteHook|DualWifi|SlaveWifi|VpnUidRouting|MultiVpn|VpnHide|PhysicalDefault' | /system/bin/tail -n 80; " +
                    "echo '--- system network context ---'; " +
                    "logcat -d -t 500 -v time 2>/dev/null | grep -E 'ConnectivityService|netd|wpa_supplicant' | /system/bin/tail -n 25",
                timeoutSeconds = 5
            )
            if (lines.isEmpty()) {
                sb.appendLine(context.getString(R.string.diag_no_logcat))
            } else {
                lines.forEach { sb.appendLine(it) }
            }
        } catch (_: Exception) {
            sb.appendLine(context.getString(R.string.diag_logcat_timeout))
        }

        val raw = sb.toString()
        val redacted = DiagnosticLogRedactor.redact(
            raw,
            DiagnosticLogRedactor.RedactionContext(
                ssids = collectedSsids,
                privateDnsHostname = privateDnsSpec.ifBlank { null },
                customProbeUrl = customProbeUrl.ifBlank { null }
            )
        )
        DiagnosticReport(raw = raw, redacted = redacted)
    }
}
