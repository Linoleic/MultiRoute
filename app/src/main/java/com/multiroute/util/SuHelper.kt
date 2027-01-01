package com.multiroute.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.annotation.Keep
import com.multiroute.data.RouteConfigProvider
import com.multiroute.model.ScenarioResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Unified root-shell and system-integration facade for MultiRoute.
 *
 * Delegates shell execution to [RootShellExecutor] (pooled persistent `su` sessions), routing policy
 * orchestration to [RouteSyncCoordinator], Xposed/kernel diagnostics to [ModuleDiagnosticsCollector],
 * and tethering controls to [HotspotShellHelper].
 */
object SuHelper {
    private val shell: RootShellExecutor get() = RootShellExecutor.default
    private val routeSync by lazy { RouteSyncCoordinator(shell) }
    private val diagnostics by lazy { ModuleDiagnosticsCollector(shell, routeSync) }
    private val transparentProxyDiagnostics by lazy { TransparentProxyDiagnosticsCollector(shell) }
    private val hotspot by lazy { HotspotShellHelper(shell) }

    /** Prevent a receiver sync from observing a partially applied configuration. */
    internal suspend fun <T> withRouteConfigLock(block: suspend () -> T): T =
        routeSync.withRouteConfigLock(block)

    internal suspend fun resolveScenarioProfile(
        context: Context,
        base: Map<Int, String>,
        installs: List<RouteRuleBuilder.SecondaryUserInstalls>? = null
    ): ScenarioResolution = routeSync.resolveScenarioProfile(context, base, installs = installs)

    fun isKeepSlaveWifiScreenOff(context: Context): Boolean =
        RouteConfigProvider.isKeepSlaveWifiScreenOff(context)

    suspend fun setKeepSlaveWifiScreenOff(context: Context, enabled: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            RouteConfigProvider.setKeepSlaveWifiScreenOff(context, enabled)

            // 1. Transient system property for instantaneous system_server hook access
            val propVal = if (enabled) "1" else "0"
            executeCommand("setprop sys.multiroute.keep_slave_wifi $propVal")

            // 1b. Persistent twin of the same flag. `sys.*` is wiped on reboot and RemotePreferences are
            // unreadable until this app has been started, so without this the keep-alive silently judged
            // itself "off" for the first ~90s of every boot (verified on device).
            executeCommand("setprop persist.multiroute.keep_slave_wifi $propVal")

            // 2. Xiaomi system setting: 0 = disable auto teardown, 1 = enable auto teardown
            val autoDisableVal = if (enabled) 0 else 1
            val direct = runCatching {
                Settings.System.putInt(context.contentResolver, "test_wifi_slave_auto_disable", autoDisableVal)
            }.getOrDefault(false)
            if (!direct) {
                executeCommand("settings put system test_wifi_slave_auto_disable $autoDisableVal")
            }

            // 3. Ask the running module to install (or stop installing) the Xiaomi dual-Wi-Fi hooks right away.
            runCatching {
                context.sendBroadcast(Intent(ModuleStateParser.ACTION_KEEPALIVE_CHANGED))
            }
            true
        }

    suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        executeShellWithOutput("id", timeoutSeconds = 3).firstOrNull()?.contains("uid=0") == true
    }

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun isMobileDataAlwaysOn(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, "mobile_data_always_on", 0) == 1
    } catch (_: Exception) {
        false
    }

    suspend fun enableMobileDataAlwaysOn(context: Context): Boolean = withContext(Dispatchers.IO) {
        val direct = runCatching {
            Settings.Global.putInt(context.contentResolver, "mobile_data_always_on", 1)
        }.getOrDefault(false)
        if (direct) return@withContext true
        executeCommand("settings put global mobile_data_always_on 1")
    }

    suspend fun disableMobileDataAlwaysOn(context: Context): Boolean = withContext(Dispatchers.IO) {
        val direct = runCatching {
            Settings.Global.putInt(context.contentResolver, "mobile_data_always_on", 0)
        }.getOrDefault(false)
        if (direct) return@withContext true
        executeCommand("settings put global mobile_data_always_on 0")
    }

    suspend fun addSelfToBatteryWhitelist(context: Context): Boolean = withContext(Dispatchers.IO) {
        val cmd = BackgroundKeepAlivePolicy.buildWhitelistCommands(context.packageName) ?: return@withContext false
        executeCommand(cmd)
        val status = BackgroundKeepAlivePolicy.inspect(context)
        status.ignoringBatteryOptimizations && !status.backgroundRestricted
    }

    fun getInterfacesWithDefaultRoute(candidateIfaces: Collection<String>): Set<String> =
        routeSync.getInterfacesWithDefaultRoute(candidateIfaces)

    suspend fun filterInterfacesWithInternet(
        context: Context,
        candidateIfaces: Collection<String>
    ): Set<String> = routeSync.filterInterfacesWithInternet(context, candidateIfaces)

    fun getConnectedSubnetPrefixes(context: Context, ifaces: Collection<String>): Map<String, List<String>> =
        routeSync.getConnectedSubnetPrefixes(context, ifaces)

    fun getChannelResolvers(context: Context, ifaces: Collection<String>): Map<String, List<String>> =
        routeSync.getChannelResolvers(context, ifaces)

    fun probeIpv6Capabilities(force: Boolean = false): Ipv6KernelCapabilities =
        routeSync.probeIpv6Capabilities(force)

    fun updateBootRestoreScript(applyScript: String, interfaces: Collection<String>): Boolean =
        routeSync.updateBootRestoreScript(applyScript, interfaces)

    fun querySecondaryUserInstalls(): RouteRuleBuilder.SecondaryUserScanResult =
        routeSync.querySecondaryUserInstalls()

    fun listSecondaryUserInstalls(): List<RouteRuleBuilder.SecondaryUserInstalls> =
        routeSync.listSecondaryUserInstalls()

    fun resolveUidForRuleKey(
        context: Context,
        ruleKey: String,
        secondaryInstalls: List<RouteRuleBuilder.SecondaryUserInstalls>? = null
    ): Int = routeSync.resolveUidForRuleKey(context, ruleKey, secondaryInstalls)

    fun writeTextAsRoot(context: Context, path: String, content: String): Boolean =
        shell.writeTextAsRoot(context, path, content)

    fun readTextAsRoot(path: String): String? =
        shell.readTextAsRoot(path)

    val activeFailoverMap: kotlinx.coroutines.flow.StateFlow<Map<String, String>>
        get() = routeSync.activeFailoverMap

    val routeSyncCompleted: kotlinx.coroutines.flow.SharedFlow<Unit>
        get() = routeSync.routeSyncCompleted

    suspend fun syncAllRouteRules(context: Context): Boolean =
        routeSync.syncAllRouteRules(context)

    suspend fun migrateLegacyVpnTargets(
        context: Context,
        runtimeChannels: List<com.multiroute.model.NetworkChannel>
    ): Boolean {
        val changed = routeSync.migrateLegacyVpnTargets(context, runtimeChannels)
        if (changed) {
            routeSync.publishConfiguredRouteInterfaces(context)
        }
        return changed
    }

    suspend fun publishConfiguredRouteInterfaces(context: Context) =
        routeSync.publishConfiguredRouteInterfaces(context)

    suspend fun syncMultiVpnConfig(context: Context): Boolean = withContext(Dispatchers.IO) {
        val config = com.multiroute.hook.MultiVpnPolicy.MultiVpnConfig(
            enabled = RouteConfigProvider.isMultiVpnEnabled(context),
            secondaryPackages = RouteConfigProvider.getMultiVpnSecondaryPackages(context)
        )
        val encoded = com.multiroute.hook.MultiVpnPolicy.encodeConfig(config)
        val path = com.multiroute.hook.MultiVpnPolicy.CONFIG_PATH
        val cmd = "(cat > $path.tmp << 'MCROUTE_MVPN_EOF'\n" + encoded +
            "MCROUTE_MVPN_EOF\n) && chmod 644 $path.tmp && mv -f $path.tmp $path"
        val written = shell.executeCommand(cmd, timeoutSeconds = 5)
        if (written) {
            runCatching {
                context.sendBroadcast(Intent(ModuleStateParser.ACTION_MULTI_VPN_CHANGED).setPackage("android"))
            }
        }
        written
    }

    suspend fun syncVpnHideConfig(context: Context): Boolean = withContext(Dispatchers.IO) {
        val packages = RouteConfigProvider.getVpnHidePackages(context)
        val uids = sortedSetOf<Int>()
        val pm = context.packageManager
        for (pkg in packages) {
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                if (com.multiroute.hook.VpnHidePolicy.isAppUid(info.uid)) {
                    uids.add(info.uid)
                }
            }
        }
        runCatching {
            val secondary = listSecondaryUserInstalls()
            for (user in secondary) {
                for (pkg in packages) {
                    val secUid = user.packageUids[pkg] ?: continue
                    if (com.multiroute.hook.VpnHidePolicy.isAppUid(secUid)) {
                        uids.add(secUid)
                    }
                }
            }
        }
        val config = com.multiroute.hook.VpnHidePolicy.VpnHideConfig(
            enabled = RouteConfigProvider.isVpnHideEnabled(context),
            packages = packages,
            uids = uids
        )
        val encoded = com.multiroute.hook.VpnHidePolicy.encodeConfig(config)
        val path = com.multiroute.hook.VpnHidePolicy.CONFIG_PATH
        val cmd = "(cat > $path.tmp << 'MCROUTE_VPNHIDE_EOF'\n" + encoded +
            "MCROUTE_VPNHIDE_EOF\n) && chmod 644 $path.tmp && mv -f $path.tmp $path"
        val written = shell.executeCommand(cmd, timeoutSeconds = 5)
        if (written) {
            runCatching {
                context.sendBroadcast(Intent(ModuleStateParser.ACTION_VPN_HIDE_CHANGED).setPackage("android"))
            }
        }
        written
    }

    fun hasAppTrafficTargets(): Boolean = routeSync.hasAppTrafficTargets()

    internal fun sampleHistoryCounters(): StatsCounters? {
        val caps = probeIpv6Capabilities()
        if (!caps.probed) return null
        return StatsFirewall.sample(caps.ip6tablesMangle) { binary ->
            shell.runCommand(StatsFirewall.read(binary, wait = false), timeoutSeconds = 3, sensitive = true)
        }
    }

    suspend fun readAppTrafficStats(): Map<Int, AppTrafficSnapshot> =
        withContext(Dispatchers.IO) { routeSync.readAppTrafficStats() }

    internal fun resetAppTrafficStatsLocked(): Boolean = routeSync.resetAppTrafficStatsLocked()

    suspend fun resetAppTrafficStats(): Boolean = withContext(Dispatchers.IO) {
        withRouteConfigLock {
            com.multiroute.data.TrafficSnapshotCollector.withAccountingLock { resetAppTrafficStatsLocked() }
        }
    }

    suspend fun readSystemNetStats(): NetStatsParseResult = withContext(Dispatchers.IO) {
        val lines = executeShellWithOutput("dumpsys netstats --uid 2>/dev/null", timeoutSeconds = 5)
        NetStatsParser.parse(lines)
    }

    @Keep
    @JvmStatic
    fun isModuleActiveInLSPosed(): Boolean = false

    fun moduleStatusLabel(context: Context, status: ModuleStatus): String =
        diagnostics.moduleStatusLabel(context, status)

    fun getModuleState(context: Context): ModuleState =
        diagnostics.getModuleState(context)

    suspend fun getDiagnosticInfo(context: Context): DiagnosticInfo =
        diagnostics.getDiagnosticInfo(context)

    internal suspend fun getTransparentProxyDiagnostics(activeInterfaces: List<String>): TransparentProxyDiagnostics =
        withContext(Dispatchers.IO) { transparentProxyDiagnostics.collect(activeInterfaces) }

    fun scenarioReasonText(
        context: Context,
        resolution: ScenarioResolution
    ): String = diagnostics.scenarioReasonText(context, resolution)

    suspend fun getDiagnosticLogs(context: Context): String =
        diagnostics.getDiagnosticLogs(context)

    suspend fun getDiagnosticReport(context: Context): DiagnosticReport =
        diagnostics.getDiagnosticReport(context)

    /** Executes a root command using the pooled persistent shell. */
    fun executeCommand(cmd: String, timeoutSeconds: Long = 5, sensitive: Boolean = false): Boolean =
        shell.executeCommand(cmd, timeoutSeconds, sensitive)

    /** Executes a shell command as root and returns its combined stdout/stderr lines. */
    fun executeShellWithOutput(
        cmd: String,
        timeoutSeconds: Long = 5,
        globalMountNamespace: Boolean = false
    ): List<String> = shell.executeShellWithOutput(cmd, timeoutSeconds, globalMountNamespace)

    fun setHotspotUpstream(target: String): Boolean =
        hotspot.setHotspotUpstream(target)

    internal fun readHotspotUpstream(): String? = hotspot.readHotspotUpstream()

    fun getHotspotUpstream(): String =
        hotspot.getHotspotUpstream()

    fun getHotspotActiveUpstream(): String =
        hotspot.getHotspotActiveUpstream()

    fun getHotspotHookStatus(): HotspotHookState =
        hotspot.getHotspotHookStatus()
}
