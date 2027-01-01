package com.multiroute.util

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import android.util.Log
import com.multiroute.cellular.CellularSubscriptions
import com.multiroute.cellular.CellularTargets
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.ScenarioStore
import com.multiroute.data.TrafficHistoryStore
import com.multiroute.data.TrafficSnapshotCollector
import com.multiroute.model.NetworkChannel
import com.multiroute.hook.CellularDefaultNetworkPolicy
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.ScenarioObservation
import com.multiroute.model.ScenarioResolution
import com.multiroute.model.ScenarioTrigger
import com.multiroute.tile.TileRefreshHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Coordinates kernel policy routing synchronization, scenario evaluation, LAN/DNS rules,
 * boot-restore `service.d` script generation, and cellular preference bookkeeping.
 */
internal class RouteSyncCoordinator(
    private val shell: RootShellExecutor
) {
    companion object {
        private const val TAG = "MultiRoute-SU"

        /** Full scripts can still contain hundreds of netfilter or legacy ip invocations. */
        private const val RULE_SCRIPT_TIMEOUT_SECONDS = 30L
        private const val RULE_SCRIPT_ATTEMPT_TIMEOUT_SECONDS = 15L
    }

    /**
     * Serializes [syncAllRouteRules]: applying rules is "delete all, then add the current set", so two
     * overlapping runs would interleave and can leave a partial rule set (seen on device right after a
     * soft reboot: one rule present, the second one only a minute later).
     */
    private val syncGate = RouteSyncGate()
    private val supportsIpBatch by lazy { shell.executeCommand(IpRuleBatch.probe) }
    private val supportsRestore4 by lazy { shell.executeCommand(DnsFirewall.probe(ipv6 = false)) }
    private val supportsRestore6 by lazy { shell.executeCommand(DnsFirewall.probe(ipv6 = true)) }
    private val _activeFailoverMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val activeFailoverMap: StateFlow<Map<String, String>> = _activeFailoverMap.asStateFlow()
    private val _routeSyncCompleted = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val routeSyncCompleted: kotlinx.coroutines.flow.SharedFlow<Unit> = _routeSyncCompleted.asSharedFlow()
    private val statsSlotAllocator = StatsSlotAllocator()
    @Volatile private var verification: EgressVerificationWindow? = null

    // A cold process may still have accounting rules. Read them without guessing the route.
    fun hasAppTrafficTargets(): Boolean = verification?.expected?.isNotEmpty() ?: true

    suspend fun readAppTrafficStats(): Map<Int, AppTrafficSnapshot> = syncGate.withSnapshot {
        val lines = shell.executeShellWithOutput(RouteRuleBuilder.buildStatsReadCommand(), timeoutSeconds = 4)
        val counters = AppTrafficStatsParser.parseBidirectionalChainOutput(lines)
        val window = verification ?: EgressVerificationWindow()
        window.summarize(counters)
    }

    // Caller holds the route gate, including when resetting all history.
    fun resetAppTrafficStatsLocked(): Boolean {
        val ok = shell.executeCommand(RouteRuleBuilder.buildStatsResetCommands(), timeoutSeconds = 3)
        verification = if (ok) verification?.let { EgressVerificationWindow(it.expected) } else null
        return ok
    }

    @Volatile
    private var cachedIpv6Capabilities: Ipv6KernelCapabilities? = null
    @Volatile
    private var cachedConnmarkSupport: Boolean? = null

    fun probeConnmarkSupport(force: Boolean = false): Boolean {
        val existing = cachedConnmarkSupport
        if (!force && existing != null) return existing
        val supported = shell.executeCommand(RouteRuleBuilder.buildConnmarkProbeCommand(), timeoutSeconds = 2)
        cachedConnmarkSupport = supported
        return supported
    }

    fun probeIpv6Capabilities(force: Boolean = false): Ipv6KernelCapabilities {
        val existing = cachedIpv6Capabilities
        if (!force && existing != null) return existing
        val lines = shell.executeShellWithOutput(
            Ipv6Governance.buildCapabilityProbeCommand(),
            timeoutSeconds = 3
        )
        val parsed = Ipv6Governance.parseCapabilityProbeOutput(lines)
        val effective = if (parsed.probed) parsed else Ipv6KernelCapabilities.DEFAULT_ASSUMED
        if (parsed.probed) {
            cachedIpv6Capabilities = parsed
        }
        return effective
    }

    internal fun updateCachedIpv6Capabilities(caps: Ipv6KernelCapabilities) {
        if (caps.probed) {
            cachedIpv6Capabilities = caps
        }
    }

    suspend fun <T> withRouteConfigLock(block: suspend () -> T): T = syncGate.withConfigLock(block)

    /**
     * Checks default routes for physical channels and unicast routes for identified VPNs.
     * Prevents traffic blackholes when an interface is assigned but temporarily disconnected or has no route.
     */
    fun getInterfacesWithDefaultRoute(
        candidateIfaces: Collection<String>,
        vpnInterfaces: Set<String> = emptySet()
    ): Set<String> {
        val safeIfaces = candidateIfaces.filter { RouteRuleBuilder.isValidInterfaceName(it) }
        if (safeIfaces.isEmpty()) return emptySet()
        val cmd = safeIfaces.joinToString(" ") { iface ->
            "if ${RouteRuleBuilder.buildRouteReadinessProbe(iface, iface in vpnInterfaces)}; " +
                "then echo 'ONLINE:$iface'; fi;"
        }
        val lines = shell.executeShellWithOutput(cmd, timeoutSeconds = 3)
        return lines.filter { it.startsWith("ONLINE:") }
            .map { it.substringAfter(":").trim() }.filter { it in safeIfaces }.toSet()
    }

    /**
     * Filters interfaces that currently have verified public Internet access.
     * Uses Android platform validation as a fast path only when no custom probe is configured.
     * A custom endpoint must return HTTP 204 even on a platform-validated interface.
     */
    suspend fun filterInterfacesWithInternet(
        context: Context,
        candidateIfaces: Collection<String>
    ): Set<String> = withContext(Dispatchers.IO) {
        val safeIfaces = candidateIfaces.filter { RouteRuleBuilder.isValidInterfaceName(it) }.toSet()
        if (safeIfaces.isEmpty()) return@withContext emptySet()

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext safeIfaces

        val customProbeUrl = NetworkUtils.resolveActiveAppProbeUrl(context)
        val ifaceToNetworkMap = mutableMapOf<String, Network>()
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val lp = cm.getLinkProperties(network) ?: continue
            val iface = lp.interfaceName ?: continue
            if (!safeIfaces.contains(iface)) continue
            val existing = ifaceToNetworkMap[iface]
            val existingValidated = existing?.let {
                cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            } == true
            val candidateValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (existing == null || (!existingValidated && candidateValidated)) {
                ifaceToNetworkMap[iface] = network
            }
        }

        val results = safeIfaces.map { iface ->
            async {
                val net = ifaceToNetworkMap[iface]
                if (net == null) {
                    iface to false
                } else {
                    val platformValidated = cm.getNetworkCapabilities(net)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                    if (InternetProbePolicy.canUsePlatformValidation(platformValidated, customProbeUrl)) {
                        iface to true
                    } else {
                        iface to NetworkUtils.checkNetworkInternet(net, customProbeUrl)
                    }
                }
            }
        }.awaitAll().toMap()

        val onlineResult = results.filterValues { it }.keys
        DiagnosticEventLog.record(
            "FailoverProbe",
            "probe(${if (customProbeUrl != null) "custom" else "default"}): " +
                results.entries.sortedBy { it.key }.joinToString { "${it.key}=${if (it.value) "ok" else "fail"}" }
        )
        onlineResult
    }

    /**
     * Extracts connected local subnet prefixes for given active interfaces.
     * Uses ConnectivityManager LinkProperties routes, with shell fallback.
     */
    fun getConnectedSubnetPrefixes(context: Context, ifaces: Collection<String>): Map<String, List<String>> {
        val result = mutableMapOf<String, MutableList<String>>()
        val safeIfaces = ifaces.filter {
            RouteRuleBuilder.isValidInterfaceName(it) && !RouteRuleBuilder.isTunnelInterface(it)
        }.toSet()
        if (safeIfaces.isEmpty()) return emptyMap()

        // 1. Android ConnectivityManager LinkProperties
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                @Suppress("DEPRECATION")
                val networks = cm.allNetworks
                for (network in networks) {
                    val lp = cm.getLinkProperties(network) ?: continue
                    val iface = lp.interfaceName ?: continue
                    if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                        continue
                    }
                    if (safeIfaces.contains(iface)) {
                        for (route in lp.routes) {
                            if (!route.isDefaultRoute && !route.hasGateway()) {
                                val dest = route.destination.toString()
                                if (RouteRuleBuilder.isValidPrefix(dest) && !RouteRuleBuilder.isLinkLocalIpv6Prefix(dest)) {
                                    result.getOrPut(iface) { mutableListOf() }.add(dest)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        // 2. Shell fallback for any interfaces missing from ConnectivityManager
        for (iface in safeIfaces) {
            if (result[iface].isNullOrEmpty()) {
                val lines = shell.executeShellWithOutput(
                    "${RouteRuleBuilder.IP_BIN} route show dev $iface proto kernel 2>/dev/null; ${RouteRuleBuilder.IP_BIN} -6 route show dev $iface proto kernel 2>/dev/null",
                    timeoutSeconds = 2
                )
                for (line in lines) {
                    val prefix = line.substringBefore(" ").trim()
                    if (RouteRuleBuilder.isValidPrefix(prefix) &&
                        !RouteRuleBuilder.isLinkLocalIpv6Prefix(prefix) &&
                        !prefix.startsWith("default")
                    ) {
                        result.getOrPut(iface) { mutableListOf() }.add(prefix)
                    }
                }
            }
        }

        return result
    }

    /**
     * DNS resolvers of the given interfaces, as the platform itself sees them (both IPv4 and
     * global/ULA IPv6). IPv4-only callers filter `!it.contains(':')`, while IPv6 DNS governance
     * consumes the normalized IPv6 entries.
     */
    fun getChannelResolvers(context: Context, ifaces: Collection<String>): Map<String, List<String>> {
        val safeIfaces = ifaces.filter { RouteRuleBuilder.isValidInterfaceName(it) }.toSet()
        if (safeIfaces.isEmpty()) return emptyMap()

        fun normalizeResolver(raw: String): String? {
            val trimmed = raw.trim().removePrefix("/")
            if (trimmed.isEmpty()) return null
            if (!trimmed.contains(':')) {
                return trimmed.takeIf { RouteRuleBuilder.isValidPrefix("$it/32") }
            }
            return Ipv6Governance.normalizeGlobalIpv6Address(trimmed)
        }

        // 1. ConnectivityManager, i.e. exactly what the platform resolves with.
        val result = mutableMapOf<String, List<String>>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                @Suppress("DEPRECATION")
                for (network in cm.allNetworks) {
                    val lp = cm.getLinkProperties(network) ?: continue
                    val iface = lp.interfaceName ?: continue
                    if (!safeIfaces.contains(iface)) continue
                    val resolvers = lp.dnsServers.mapNotNull { it.hostAddress }
                        .mapNotNull(::normalizeResolver)
                        .distinct()
                    if (resolvers.isNotEmpty()) result[iface] = resolvers
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "ConnectivityManager resolver lookup failed: ${t.message}")
        }
        if (result.keys.containsAll(safeIfaces)) return result

        // 2. Shell fallback: `dumpsys connectivity` exposes the same LinkProperties, and unlike the Java
        // API it needs no app-visible network. Used only for the channels still missing, because the Java
        // path returned nothing for them on a real device even though the data was present.
        try {
            val raw = shell.executeShellWithOutput("/system/bin/dumpsys connectivity 2>/dev/null", timeoutSeconds = 6)
                .joinToString(" ")
            for (chunk in raw.split("InterfaceName: ").drop(1)) {
                val iface = chunk.substringBefore(' ').trim()
                if (!safeIfaces.contains(iface) || result.containsKey(iface)) continue
                val dns = Regex("""DnsAddresses: \[([^\]]*)\]""").find(chunk)?.groupValues?.get(1).orEmpty()
                val resolvers = dns.split(',')
                    .mapNotNull(::normalizeResolver)
                    .distinct()
                if (resolvers.isNotEmpty()) result[iface] = resolvers
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Shell resolver fallback failed: ${t.message}")
        }
        return result
    }

    private fun resolveIpv6DisabledUids(context: Context): Set<Int> {
        if (ScenarioStore.isRoutingPaused(context)) return emptySet()
        return resolveAppUids(context, RouteConfigProvider.getIpv6DisabledRuleKeys(context))
    }

    private fun resolveAppUids(
        context: Context,
        keys: Set<String>,
        installs: List<RouteRuleBuilder.SecondaryUserInstalls>? = null
    ): Set<Int> {
        if (keys.isEmpty()) return emptySet()
        val secondaryInstalls = installs ?: if (keys.any { '@' in it }) {
            runCatching { listSecondaryUserInstalls() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return keys.map { resolveUidForRuleKey(context, it, secondaryInstalls) }
            .filter(RouteRuleBuilder::isValidUid)
            .toSortedSet()
    }

    /**
     * Deploys a dynamic boot restore script to the KernelSU/Magisk `service.d` directory.
     */
    fun updateBootRestoreScript(
        applyScript: String,
        interfaces: Collection<String>,
        vpnInterfaces: Set<String> = emptySet(),
        managedCellularUids: Collection<Int> = emptySet(),
        clearCellularOnBootUids: Collection<Int> = emptySet()
    ): Boolean {
        return try {
            val scriptContent = RouteRuleBuilder.buildBootRestoreScript(
                applyScript,
                interfaces,
                vpnInterfaces = vpnInterfaces,
                managedCellularUids = managedCellularUids,
                clearCellularOnBootUids = clearCellularOnBootUids
            )

            val path = "/data/adb/service.d/00-multiroute-restore.sh"
            val staged = "/data/adb/multiroute/restore.tmp"
            val cmd = "mkdir -p /data/adb/service.d /data/adb/multiroute && " +
                "chmod 700 /data/adb/multiroute && " +
                "(cat << 'MCROUTE_EOF' > $staged\n" +
                "$scriptContent\n" +
                "MCROUTE_EOF\n" +
                ") && chmod 755 $staged && mv -f $staged $path"

            val success = shell.executeCommand(cmd)
            if (!success) {
                Log.w(TAG, "Boot restore script deployment returned a non-zero exit code")
            }
            success
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to update boot restore script: ${t.message}")
            false
        }
    }

    /**
     * Enumerates OEM clone-space / work-profile installs so the UI can list and configure them
     * separately from the primary-user installs of the same packages.
     */
    fun querySecondaryUserInstalls(): RouteRuleBuilder.SecondaryUserScanResult {
        val query = "${RouteRuleBuilder.buildSecondaryUserListingQuery()} && echo ${RouteRuleBuilder.SECONDARY_QUERY_SENTINEL}"
        val first = RouteRuleBuilder.parseSecondaryUserListingWithSentinel(
            shell.executeShellWithOutput(query, timeoutSeconds = 6)
        )
        if (first.succeeded) return first

        Log.w(TAG, "Secondary-user listing incomplete or timed out; retrying once")
        val retry = RouteRuleBuilder.parseSecondaryUserListingWithSentinel(
            shell.executeShellWithOutput(query, timeoutSeconds = 8)
        )
        if (!retry.succeeded) {
            Log.w(TAG, "Secondary-user listing failed after retry; clone apps may be unavailable")
        }
        return retry
    }

    fun listSecondaryUserInstalls(): List<RouteRuleBuilder.SecondaryUserInstalls> =
        querySecondaryUserInstalls().installs

    fun resolveUidForRuleKey(
        context: Context,
        ruleKey: String,
        secondaryInstalls: List<RouteRuleBuilder.SecondaryUserInstalls>? = null
    ): Int {
        val (pkg, userId) = RouteRuleBuilder.parseRuleKey(ruleKey)
        if (pkg.isEmpty()) return -1
        return if (userId <= 0) {
            runCatching { context.packageManager.getPackageUid(pkg, 0) }.getOrDefault(-1)
        } else {
            val installs = secondaryInstalls
                ?: runCatching { listSecondaryUserInstalls() }.getOrDefault(emptyList())
            installs.firstOrNull { it.userId == userId }?.packageUids?.get(pkg) ?: -1
        }
    }

    /**
     * Evaluates the scenario profiles against the current links and folds the winner into [base].
     */
    suspend fun resolveScenarioProfile(
        context: Context,
        base: Map<Int, String>,
        profiles: List<com.multiroute.model.ScenarioProfile> = ScenarioStore.load(context),
        snapshot: List<com.multiroute.model.NetworkChannel>? = null,
        installs: List<RouteRuleBuilder.SecondaryUserInstalls>? = null
    ): ScenarioResolution {
        val blocked = resolveAppUids(context, RouteConfigProvider.getInternetBlockedRuleKeys(context), installs)
        val result = resolveRoutingOnly(context, base, profiles, snapshot, installs)
        return ScenarioEngine.withInternetBlocks(result, blocked)
    }

    private suspend fun resolveRoutingOnly(
        context: Context,
        base: Map<Int, String>,
        profiles: List<com.multiroute.model.ScenarioProfile>,
        snapshot: List<com.multiroute.model.NetworkChannel>?,
        installs: List<RouteRuleBuilder.SecondaryUserInstalls>?
    ): ScenarioResolution {
        val routingPaused = ScenarioStore.isRoutingPaused(context)
        if (routingPaused) {
            Log.i(TAG, "Global routing paused: clearing all ${base.size} active route rule(s)")
            return ScenarioResolution(effectiveRules = emptyMap(), forcedDefault = base.size)
        }
        if (profiles.isEmpty()) {
            return ScenarioResolution(effectiveRules = base)
        }

        val channels = snapshot ?: runCatching { NetworkUtils.getActiveChannels(context) }.getOrDefault(emptyList())
        var observation = ScenarioObservation.fromChannels(channels)

        if (shouldQueryRootWifiSsids(profiles, observation)) {
            val fromRoot = runCatching { NetworkUtils.getConnectedWifiSsids().values.toList() }
                .getOrDefault(emptyList())
            observation = observation.copy(wifiSsids = fromRoot.filter { it.isNotBlank() }.distinct())
        }

        val knownChannels = channels.flatMap { listOf(it.id, it.interfaceName) }.toSet()
        var secondaryInstalls = installs
        val resolution = ScenarioEngine.resolve(
            base = base,
            profiles = profiles,
            observation = observation,
            mode = ScenarioStore.getMode(context),
            manualIds = ScenarioStore.getManualIds(context),
            overridesByUid = { profile ->
                profile.overrides.mapNotNull { (ruleKey, channelId) ->
                    val (pkg, userId) = RouteRuleBuilder.parseRuleKey(ruleKey)
                    val uid = if (userId <= 0) {
                        runCatching { context.packageManager.getPackageUid(pkg, 0) }.getOrDefault(-1)
                    } else {
                        val installs = secondaryInstalls
                            ?: runCatching { listSecondaryUserInstalls() }.getOrDefault(emptyList()).also {
                                secondaryInstalls = it
                            }
                        installs.firstOrNull { it.userId == userId }?.packageUids?.get(pkg) ?: -1
                    }
                    if (uid > 0) uid to channelId else null
                }.toMap()
            },
            hasChannel = { acceptsScenarioTarget(it, knownChannels) }
        )

        if (resolution.activeId != null) {
            Log.i(
                TAG,
                "Scenario '${resolution.activeName}' active " +
                    "(${if (resolution.appliedManually) "pinned by hand" else "matched automatically"}): " +
                    "overrides=${resolution.overridden}, forcedDefault=${resolution.forcedDefault}, " +
                    "ssid=${resolution.matchedSsid ?: "-"}"
            )
        }
        return resolution
    }

    fun reconcileAndGetBaseUidRules(
        context: Context,
        scan: RouteRuleBuilder.SecondaryUserScanResult? = null
    ): Map<Int, String> {
        val packageRules = RouteConfigProvider.getAllRules(context)
        val existingUidRules = RouteConfigProvider.getUidRules(context)
        val hasSecondaryRules = packageRules.keys.any { RouteRuleBuilder.parseRuleKey(it).second > 0 }
        val secondaryResult = if (hasSecondaryRules) scan ?: querySecondaryUserInstalls() else null
        val secondaryInstalls = secondaryResult?.installs.orEmpty()
        val secondaryLookupFailed = secondaryResult != null && !secondaryResult.succeeded
        val fresh = RouteConfigProvider.reconcileUidRulesMap(
            packageRules = packageRules,
            existingUidRules = existingUidRules,
            resolveUid = { ruleKey ->
                val (pkg, userId) = RouteRuleBuilder.parseRuleKey(ruleKey)
                if (pkg.isEmpty()) -1
                else if (userId <= 0) {
                    runCatching { context.packageManager.getPackageUid(pkg, 0) }.getOrDefault(-1)
                } else {
                    secondaryInstalls.firstOrNull { it.userId == userId }?.packageUids?.get(pkg) ?: -1
                }
            },
            secondaryLookupFailed = secondaryLookupFailed
        )
        if (RouteConfigProvider.replaceUidRules(context, fresh)) {
            Log.i(TAG, "Reconciled base UID rules: ${existingUidRules.size} -> ${fresh.size}")
        }
        return fresh
    }

    private fun collectConfiguredRouteInterfaces(
        context: Context,
        baseUidRules: Map<Int, String>,
        profiles: List<com.multiroute.model.ScenarioProfile>,
        backupMap: Map<String, String>
    ): java.util.SortedSet<String> {
        val scenarioTargets = profiles.filter { it.enabled }.flatMap { it.overrides.values }
        val hotspotSettings = com.multiroute.hotspot.HotspotPolicyStore.loadSettings(context)
        val hotspotClientTargets = com.multiroute.hotspot.HotspotPolicyStore.loadPolicies(context)
            .values
            .filter { !it.blocked }
            .map { it.routeTarget }
        val allTargets = baseUidRules.filterKeys(RouteRuleBuilder::isValidUid).values +
            scenarioTargets +
            backupMap.values +
            listOf(hotspotSettings.vpnShareTarget) +
            hotspotClientTargets
        val needsVpnWatch = (RouteConfigProvider.isMultiVpnEnabled(context) &&
            RouteConfigProvider.getMultiVpnCidrPassthroughPackages(context).isNotEmpty()) ||
            allTargets.any(VpnTargets::isVpn) ||
            allTargets.any(com.multiroute.model.PolicyTargets::isVpnOnly)
        val vpnCidrWatch = if (needsVpnWatch) {
            listOf(RouteRuleBuilder.VPN_CIDR_WATCH_SENTINEL)
        } else {
            emptyList()
        }
        return (allTargets + vpnCidrWatch)
            .filter(RouteRuleBuilder::isValidInterfaceName)
            .toSortedSet()
    }

    private suspend fun ensureVpnCidrTargetsReady(
        context: Context,
        runtimeChannels: List<com.multiroute.model.NetworkChannel>,
        vpnChannels: Map<String, com.multiroute.model.NetworkChannel>,
        initialTargets: List<VpnIntranetPassthroughPolicy.VpnPassthroughTarget>
    ): Triple<
        List<com.multiroute.model.NetworkChannel>,
        Map<String, com.multiroute.model.NetworkChannel>,
        List<VpnIntranetPassthroughPolicy.VpnPassthroughTarget>
        > {
        if (initialTargets.isEmpty()) {
            return Triple(runtimeChannels, vpnChannels, initialTargets)
        }
        val cidrIfaces = initialTargets.map { it.interfaceName }.toSet()
        val ready = getInterfacesWithDefaultRoute(cidrIfaces, cidrIfaces)
        if (ready.containsAll(cidrIfaces)) {
            return Triple(runtimeChannels, vpnChannels, initialTargets)
        }
        val pending = cidrIfaces - ready
        Log.i(TAG, "[RouteSync] Waiting for secondary VPN CIDR table readiness: $pending")
        delay(650L)
        val refreshedChannels = NetworkUtils.channelSnapshot(context, forRouting = true).channels
        val refreshedVpnChannels = refreshedChannels.filter { it.isVpn }.associateBy { it.interfaceName }
        val refreshedTargets = resolveVpnCidrPassthroughTargets(context, refreshedChannels, refreshedVpnChannels)
        return Triple(refreshedChannels, refreshedVpnChannels, refreshedTargets)
    }

    private fun resolveVpnCidrPassthroughTargets(
        context: Context,
        runtimeChannels: List<com.multiroute.model.NetworkChannel>,
        vpnChannels: Map<String, com.multiroute.model.NetworkChannel>
    ): List<VpnIntranetPassthroughPolicy.VpnPassthroughTarget> {
        if (!RouteConfigProvider.isMultiVpnEnabled(context) || ScenarioStore.isRoutingPaused(context)) {
            return emptyList()
        }
        val eligiblePackages = RouteConfigProvider.getMultiVpnSecondaryPackages(context) intersect
            RouteConfigProvider.getMultiVpnCidrPassthroughPackages(context)
        if (eligiblePackages.isEmpty() || vpnChannels.isEmpty()) return emptyList()

        val localLanPrefixes = VpnIntranetPassthroughPolicy.extractLocalLanPrefixes(runtimeChannels)
        val overrides = RouteConfigProvider.getMultiVpnCidrOverrides(context)
        val targets = mutableListOf<VpnIntranetPassthroughPolicy.VpnPassthroughTarget>()
        for ((iface, ch) in vpnChannels.toSortedMap()) {
            val ownerPkg = ch.vpnOwnerPackage ?: continue
            if (ownerPkg !in eligiblePackages) continue
            if (!RouteRuleBuilder.isValidUid(ch.vpnOwnerUid)) continue

            val routes = if (ch.vpnRoutePrefixes.isNotEmpty()) {
                ch.vpnRoutePrefixes
            } else {
                val v4 = VpnIntranetPassthroughPolicy.parseShellRouteTable(
                    shell.executeShellWithOutput("/system/bin/ip -4 route show table $iface 2>/dev/null", timeoutSeconds = 2),
                    ipv6 = false
                )
                val v6 = VpnIntranetPassthroughPolicy.parseShellRouteTable(
                    shell.executeShellWithOutput("/system/bin/ip -6 route show table $iface 2>/dev/null", timeoutSeconds = 2),
                    ipv6 = true
                )
                v4 + v6
            }
            val override = overrides[ownerPkg]
            val assessment = VpnIntranetPassthroughPolicy.assessRoutes(
                routes = routes,
                dnsServers = ch.dnsServers,
                linkAddresses = ch.allIpAddresses,
                localLanPrefixes = localLanPrefixes,
                extraCidrs = override?.extraCidrs.orEmpty(),
                excludeCidrs = override?.excludeCidrs.orEmpty()
            )
            if (assessment.isGlobalVpn) {
                Log.w(TAG, "Skipping CIDR passthrough for $iface ($ownerPkg): global route detected")
                continue
            }
            if (assessment.conflictedPrefixes.isNotEmpty()) {
                Log.i(TAG, "Avoided local LAN conflict for $iface ($ownerPkg): ${assessment.conflictedPrefixes}")
            }
            if (assessment.isEligibleForPassthrough) {
                targets.add(
                    VpnIntranetPassthroughPolicy.VpnPassthroughTarget(
                        interfaceName = iface,
                        ownerPackage = ownerPkg,
                        ownerUid = ch.vpnOwnerUid,
                        prefixes = assessment.prefixes
                    )
                )
            }
        }
        return targets
    }

    private fun writeConfiguredRouteInterfaces(configuredInterfaces: java.util.SortedSet<String>) {
        val targetsPath = RouteRuleBuilder.CONFIGURED_ROUTE_INTERFACES
        if (!shell.executeCommand(
                "printf '%s\\n' '${configuredInterfaces.joinToString(" ")}' > $targetsPath.tmp && " +
                    "chmod 644 $targetsPath.tmp && mv -f $targetsPath.tmp $targetsPath"
            )
        ) Log.w(TAG, "Could not publish configured route interfaces")
    }

    suspend fun publishConfiguredRouteInterfaces(context: Context) = withContext(Dispatchers.IO) {
        val baseUidRules = reconcileAndGetBaseUidRules(context)
        val profiles = ScenarioStore.load(context)
        val backupMap = RouteConfigProvider.getChannelBackupMap(context)
        val configuredInterfaces = collectConfiguredRouteInterfaces(context, baseUidRules, profiles, backupMap)
        writeConfiguredRouteInterfaces(configuredInterfaces)
    }

    fun migrateLegacyVpnTargets(
        context: Context,
        runtimeChannels: List<com.multiroute.model.NetworkChannel>
    ): Boolean {
        val migrations = runtimeChannels
            .asSequence()
            .filter { it.isVpn && VpnTargets.isVpn(it.id) && it.interfaceName != it.id }
            .associate { it.interfaceName to it.id }
        if (migrations.isEmpty()) return false
        val appChanged = RouteConfigProvider.migrateLegacyVpnTargets(context, migrations)
        val hotspotChanged = com.multiroute.hotspot.HotspotPolicyStore.migrateLegacyVpnTargets(context, migrations)
        val scenarioChanged = ScenarioStore.migrateLegacyVpnTargets(context, migrations)
        if (appChanged || hotspotChanged || scenarioChanged) {
            Log.i(
                TAG,
                "Migrated legacy VPN targets $migrations " +
                    "(apps=$appChanged, hotspot=$hotspotChanged, scenarios=$scenarioChanged)"
            )
            return true
        }
        return false
    }

    suspend fun syncAllRouteRules(context: Context): Boolean {
        val timings = RouteSyncTimings()
        val result = withContext(Dispatchers.IO) {
            syncGate.sync {
                timings.mark("queue")
                var applied = false
                try {
                    syncAllRouteRulesInternal(context, timings).also { applied = it }
                } finally {
                    // A failed or cancelled script may have applied only part of the plan.
                    if (!applied) verification = null
                }
            }
        }
        Log.i(TAG, timings.summary(result))
        return result
    }

    private suspend fun syncAllRouteRulesInternal(context: Context, timings: RouteSyncTimings): Boolean {
        val syncStartNs = System.nanoTime()
        // A reconnect may arrive within the display cache TTL. Resolve SIM targets from fresh topology.
        CellularSubscriptions.invalidate()
        val keepAliveValue = if (RouteConfigProvider.isKeepSlaveWifiScreenOff(context)) "1" else "0"
        shell.executeCommand("setprop persist.multiroute.keep_slave_wifi $keepAliveValue")

        val snapshot = NetworkUtils.channelSnapshot(context, forRouting = true)
        val runtimeChannels = snapshot.channels
        timings.mark("channels")
        // A partial rebuild would delete both live rules and the boot restore script.
        var blockScan: RouteRuleBuilder.SecondaryUserScanResult? = null
        val blocked = RouteRuleBuilder.resolveInternetBlockUids(
            RouteConfigProvider.getInternetBlockedRuleKeys(context),
            scan = {
                runCatching { querySecondaryUserInstalls() }
                    .getOrElse { RouteRuleBuilder.SecondaryUserScanResult(emptyList(), false) }
                    .also { blockScan = it }
            },
            primaryUid = { resolveUidForRuleKey(context, it) }
        ) ?: run {
            DiagnosticEventLog.record("RouteSync", "Profile scan failed, keeping previous rules until next sync")
            return false
        }
        migrateLegacyVpnTargets(context, runtimeChannels)
        val baseUidRules = reconcileAndGetBaseUidRules(context, blockScan)
        val profiles = ScenarioStore.load(context)
        val backupMap = RouteConfigProvider.getChannelBackupMap(context)
        val configuredInterfaces = collectConfiguredRouteInterfaces(context, baseUidRules, profiles, backupMap)
        writeConfiguredRouteInterfaces(configuredInterfaces)
        val scenario = ScenarioEngine.withInternetBlocks(
            resolveRoutingOnly(context, baseUidRules, profiles, runtimeChannels, blockScan?.installs), blocked
        )
        if (ScenarioStore.isRoutingPaused(context)) {
            DiagnosticEventLog.record("RouteSync", "Routing paused, persistent blocks still apply")
        }
        timings.mark("config")
        val initialVpnChannels = runtimeChannels.filter { it.isVpn }.associateBy { it.interfaceName }
        val initialVpnCidrTargets = resolveVpnCidrPassthroughTargets(context, runtimeChannels, initialVpnChannels)
        val (readyRuntimeChannels, vpnChannels, vpnCidrTargets) = ensureVpnCidrTargetsReady(
            context = context,
            runtimeChannels = runtimeChannels,
            vpnChannels = initialVpnChannels,
            initialTargets = initialVpnCidrTargets
        )
        if (vpnCidrTargets.isNotEmpty()) {
            Log.i(
                TAG,
                "Secondary VPN CIDR passthrough: " +
                    vpnCidrTargets.joinToString { "${it.interfaceName}(${it.ownerPackage})=${it.prefixes.size} prefixes" }
            )
        }
        val simInterfaces = readyRuntimeChannels.filter { CellularTargets.isSim(it.id) }
            .groupBy({ it.id }, { it.interfaceName })
        val vpnInterfaces = readyRuntimeChannels.filter { VpnTargets.isVpn(it.id) }
            .groupBy({ it.id }, { it.interfaceName })
        val rawEffectiveRules = scenario.effectiveRules
        val uidRules = rawEffectiveRules.mapNotNull { (uid, target) ->
            VpnTargets.resolveDynamicTarget(target, simInterfaces, vpnInterfaces)?.let { uid to it }
        }.toMap()

        Log.i(
            TAG,
            "Effective rules: ${uidRules.size} entry/entries [" +
                uidRules.entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" } +
                "] scenario=${scenario.activeNames.ifEmpty { listOf("-") }.joinToString("+")}"
        )

        val scenarioPlanCount = ScenarioEngine.countBackgroundReactivePlans(
            profiles = profiles,
            baseTargets = baseUidRules.values,
            mode = ScenarioStore.getMode(context),
            manualIds = ScenarioStore.getManualIds(context),
            routingPaused = ScenarioStore.isRoutingPaused(context),
            isDynamicTarget = {
                com.multiroute.model.PolicyTargets.isWifiOnly(it) ||
                    com.multiroute.model.PolicyTargets.isVpnOnly(it) ||
                    CellularTargets.isSim(it) ||
                    VpnTargets.isVpn(it) ||
                    ScenarioEngine.isSymbolicChannel(it)
            }
        )
        shell.executeCommand(
            if (scenarioPlanCount > 0) {
                "printf '%s\\n' '$scenarioPlanCount' > ${RouteRuleBuilder.SCENARIO_PLAN_MARKER}.tmp && " +
                    "chmod 644 ${RouteRuleBuilder.SCENARIO_PLAN_MARKER}.tmp && " +
                    "mv -f ${RouteRuleBuilder.SCENARIO_PLAN_MARKER}.tmp ${RouteRuleBuilder.SCENARIO_PLAN_MARKER}"
            } else {
                "rm -f ${RouteRuleBuilder.SCENARIO_PLAN_MARKER}"
            }
        )

        val channelToUidsMap = mutableMapOf<String, MutableList<Int>>()
        val hotspotInfo = snapshot.hotspot
        timings.mark("targets")
        val vpnOwnerPackages = mutableMapOf<Int, List<String>>()

        val allVpnOwnerUids = vpnChannels.values
            .map { it.vpnOwnerUid }
            .filter { it > 0 }
            .toSet()

        fun packagesForOwnerUid(uid: Int): List<String> =
            if (uid <= 0) emptyList()
            else vpnOwnerPackages.getOrPut(uid) {
                runCatching { context.packageManager.getPackagesForUid(uid)?.asList().orEmpty() }
                    .getOrDefault(emptyList())
            }

        fun isVpnLoopForTarget(uid: Int, iface: String): Boolean {
            if (iface !in vpnChannels && !RouteRuleBuilder.isTunnelInterface(iface)) return false
            val vpnChannel = vpnChannels[iface]
            val ownerUid = vpnChannel?.vpnOwnerUid ?: -1
            val candidatePackages = runCatching {
                context.packageManager.getPackagesForUid(uid)?.asList().orEmpty()
            }.getOrDefault(emptyList())
            val ownerPackages = packagesForOwnerUid(ownerUid)
            val otherOwnerUids = if (ownerUid > 0) allVpnOwnerUids - ownerUid else allVpnOwnerUids
            val otherOwnerPackages = otherOwnerUids.flatMapTo(mutableSetOf()) { packagesForOwnerUid(it) }
            return VpnRouteLoopGuard.shouldSkip(
                isVpn = true,
                ownerUid = ownerUid,
                candidateUid = uid,
                candidatePackageNames = candidatePackages,
                vpnOwnerPackageNames = ownerPackages,
                otherVpnOwnerUids = otherOwnerUids,
                otherVpnOwnerPackages = otherOwnerPackages
            )
        }

        for ((uid, channelId) in uidRules) {
            if (channelId == CHANNEL_DEFAULT) continue
            if (!RouteRuleBuilder.isValidUid(uid)) continue
            if (!RouteRuleBuilder.isValidInterfaceName(channelId)) continue
            if (NetworkUtils.isHotspotInterface(channelId, hotspotInfo)) continue

            if (isVpnLoopForTarget(uid, channelId)) {
                Log.w(TAG, "Skipping UID $uid on VPN channel $channelId to prevent routing loopback")
                continue
            }

            channelToUidsMap.getOrPut(channelId) { mutableListOf() }.add(uid)
        }

        val hasAnyConfiguredTargets = rawEffectiveRules.any { (uid, target) ->
            target != CHANNEL_DEFAULT && RouteRuleBuilder.isValidUid(uid)
        }
        val autoFailover = RouteConfigProvider.isAutoFailoverEnabled(context)
        val probeInternet = RouteConfigProvider.isFailoverProbeInternet(context)
        val backupCandidateChannels = if (autoFailover) {
            ChannelFailoverResolver.collectBackupCandidateInterfaces(backupMap, simInterfaces, vpnInterfaces)
        } else emptySet()

        val ipv6Caps = probeIpv6Capabilities()
        val restore4 = supportsRestore4
        if (blocked.isNotEmpty() && (!ipv6Caps.probed || !ipv6Caps.ip6Rule)) {
            DiagnosticEventLog.record("RouteSync", "IPv6 blocking unavailable or unverified for ${blocked.size} UID(s)")
        }
        val restore6 = ipv6Caps.probed && ipv6Caps.ip6tablesFilter && supportsRestore6
        val ipv6DisabledUids = resolveIpv6DisabledUids(context)

        // 2. Validate interface route tables
        val wifiInterfaces = readyRuntimeChannels
            .filter { it.transportType == "WLAN" && !it.isHotspot }
            .sortedWith(policyChannelOrder)
            .map { it.interfaceName }
        val orderedVpnInterfaces = vpnChannels.values
            .sortedWith(policyChannelOrder)
            .map { it.interfaceName }
        val hasWifiOnlyTargets = rawEffectiveRules.values.any(com.multiroute.model.PolicyTargets::isWifiOnly)
        val hasVpnOnlyTargets = rawEffectiveRules.values.any(com.multiroute.model.PolicyTargets::isVpnOnly)
        val hasPolicyBlockOrWifiOnly = rawEffectiveRules.values.any(com.multiroute.model.PolicyTargets::isPolicyTarget)
        val candidateChannels = (
            channelToUidsMap.keys +
                backupCandidateChannels +
                (if (hasWifiOnlyTargets) wifiInterfaces else emptyList()) +
                (if (hasVpnOnlyTargets) orderedVpnInterfaces else emptyList())
            )
            .filterNot { NetworkUtils.isHotspotInterface(it, hotspotInfo) }
            .toSet()
        val hasOfflineBlockConfigured = backupMap.values.any(ChannelFailoverResolver::isBlockOfflineTarget)
        if (!hasAnyConfiguredTargets || (candidateChannels.isEmpty() && !hasOfflineBlockConfigured && !hasPolicyBlockOrWifiOnly)) {
            val slaGuardVpns = if (ScenarioStore.isRoutingPaused(context)) emptySet() else vpnChannels.keys
            fun cleanupScript(live: Boolean) = RouteRuleBuilder.buildFullSyncScript(
                emptyMap(),
                vpnInterfaces = slaGuardVpns,
                vpnCidrTargets = vpnCidrTargets,
                ipv6DisabledUids = ipv6DisabledUids,
                ipv6Capabilities = ipv6Caps,
                useIpBatch = live && supportsIpBatch,
                restoreDns4 = live && restore4,
                restoreDns6 = live && restore6
            )
            val cleanup = cleanupScript(true)
            timings.mark("ready")
            val success = shell.executeCommand(
                cleanup,
                timeoutSeconds = RULE_SCRIPT_TIMEOUT_SECONDS
            )
            timings.mark("apply")
            if (!success) return false
            val vpnPkgRoutes = if (hasAnyConfiguredTargets) {
                collectVpnPackageRoutes(rawEffectiveRules, emptyMap(), vpnChannels)
            } else {
                emptyMap()
            }
            fun saveBoot(remainingManagedCellular: Set<Int>): Boolean = if (vpnCidrTargets.isNotEmpty() || ipv6DisabledUids.isNotEmpty()) {
                val cidrIfaces = vpnCidrTargets.map { it.interfaceName }.toSet()
                updateBootRestoreScript(
                    cleanupScript(false),
                    cidrIfaces,
                    cidrIfaces,
                    managedCellularUids = remainingManagedCellular,
                    clearCellularOnBootUids = remainingManagedCellular
                )
            } else if (remainingManagedCellular.isNotEmpty()) {
                updateBootRestoreScript(
                    "",
                    emptyList(),
                    managedCellularUids = remainingManagedCellular,
                    clearCellularOnBootUids = remainingManagedCellular
                )
            } else {
                shell.executeCommand("rm -f /data/adb/service.d/00-multiroute-restore.sh")
            }
            _activeFailoverMap.value = emptyMap()
            val publication = publishAppliedRoutes(
                publish = { updateRuleCache(context, emptyMap(), vpnPackageRoutes = vpnPkgRoutes) },
                cellular = { syncCellularPreferredUids(context, emptySet()) },
                saveBoot = ::saveBoot,
                notify = { notifyRouteRulesChanged(context) }
            )
            timings.mark("publish")
            val cleared = syncStatsAccounting(context, readyRuntimeChannels, ipv6Caps, emptyList(), emptyList())
            timings.mark("stats")
            runCatching {
                com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(context, routeChannels = readyRuntimeChannels)
            }.onFailure {
                Log.w(TAG, "Background hotspot policy reconcile failed: ${it.message}")
            }
            verification = cleared?.let { EgressVerificationWindow() }
            return publication.report(cleared != null)
        }

        val splitVpnInterfaces = vpnChannels.filterValues { it.vpnOwnerUid > 0 }.keys
        var routeReadyChannels = if (candidateChannels.isEmpty()) {
            emptySet()
        } else {
            getInterfacesWithDefaultRoute(candidateChannels, splitVpnInterfaces)
        }
        if (candidateChannels.isNotEmpty() && (candidateChannels intersect splitVpnInterfaces).any { it !in routeReadyChannels }) {
            // Network callbacks may precede installation of the VPN routing table by netd.
            delay(650L)
            routeReadyChannels = getInterfacesWithDefaultRoute(candidateChannels, splitVpnInterfaces)
        }

        val onlineChannels = if (autoFailover) {
            if (probeInternet && routeReadyChannels.isNotEmpty()) {
                val validated = filterInterfacesWithInternet(context, routeReadyChannels)
                Log.i(TAG, "Failover check: usableRoutes=$routeReadyChannels, internetValidated=$validated")
                validated
            } else {
                routeReadyChannels
            }
        } else {
            routeReadyChannels
        }

        val hotspotInterfaces = if (hotspotInfo?.isEnabled == true) hotspotInfo.activeIfaces else emptySet()
        val failoverResolution = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = rawEffectiveRules,
            simInterfaces = simInterfaces,
            onlineInterfaces = onlineChannels,
            backupMap = backupMap,
            autoFailoverEnabled = autoFailover,
            hotspotInterfaces = hotspotInterfaces,
            isVpnLoop = ::isVpnLoopForTarget,
            vpnInterfaces = vpnInterfaces,
            wifiInterfaces = wifiInterfaces,
            vpnChannelInterfaces = orderedVpnInterfaces
        )
        if (failoverResolution.fallbackRoutes.isNotEmpty()) {
            val failoverSummary = failoverResolution.fallbackRoutes.entries.joinToString { "${it.key}->${it.value}" }
            Log.i(TAG, "Backup failover active: $failoverSummary")
            DiagnosticEventLog.record("Failover", "Backup failover active: $failoverSummary")
        }
        if (failoverResolution.blockedUids.isNotEmpty()) {
            Log.i(TAG, "Offline fallback block active for ${failoverResolution.blockedUids.size} UID(s)")
            DiagnosticEventLog.record(
                "Failover",
                "Offline fallback block active for ${failoverResolution.blockedUids.size} UID(s)"
            )
        }

        if (failoverResolution.activeChannelMap.isEmpty() && candidateChannels.isNotEmpty() && failoverResolution.blockedUids.isEmpty()) {
            Log.w(
                TAG,
                "None of $candidateChannels is currently usable (offline or unvalidated); clearing their kernel rules " +
                    "(traffic falls back to the default network in that state anyway)"
            )
            DiagnosticEventLog.record(
                "RouteSync",
                "No usable candidate channels: $candidateChannels",
                level = "W"
            )
        }

        val activeChannelMap = failoverResolution.activeChannelMap

        timings.mark("ready")
        // 3. Collect connected local subnet prefixes & resolvers for active channels
        val connectedPrefixes = getConnectedSubnetPrefixes(context, activeChannelMap.keys - vpnChannels.keys)
        val channelResolvers = if (RouteConfigProvider.isDnsFollowsChannel(context)) {
            getChannelResolvers(context, activeChannelMap.keys)
        } else {
            emptyMap()
        }
        val vpnOwnerUids = vpnChannels.values
            .map { it.vpnOwnerUid }
            .filter { RouteRuleBuilder.isValidUid(it) }
            .toSet()
        Log.i(
            TAG,
            "DNS redirect: channelResolvers=$channelResolvers for ${activeChannelMap.keys} " +
                "excludedVpnOwners=$vpnOwnerUids ipv6Mode=${ipv6Caps.primaryDnsMode} ipv6Disabled=$ipv6DisabledUids"
        )

        // 4. Sync Linux kernel policy routing dynamically for active interfaces
        val batch = supportsIpBatch
        val script = RouteRuleBuilder.buildFullSyncScript(
            activeChannelMap,
            connectedPrefixes,
            channelResolvers = channelResolvers,
            vpnInterfaces = vpnChannels.keys,
            dnsExcludedUids = vpnOwnerUids,
            vpnCidrTargets = vpnCidrTargets,
            ipv6DisabledUids = ipv6DisabledUids,
            ipv6Capabilities = ipv6Caps,
            offlineBlockedUids = failoverResolution.blockedUids,
            strictFailClosedUids = failoverResolution.strictFailClosedUids,
            useIpBatch = batch,
            restoreDns4 = restore4,
            restoreDns6 = restore6
        )
        timings.mark("dns")
        val scriptStartNs = System.nanoTime()
        // A failed batch may have installed only part of the primary rules. Replaying from
        // the start would remove the guards protecting those UIDs.
        val success = if (batch || restore4 || restore6) {
            shell.executeCommand(script, timeoutSeconds = RULE_SCRIPT_TIMEOUT_SECONDS)
        } else {
            executeRuleScriptWithRetry(script)
        }
        timings.mark("apply")
        val endNs = System.nanoTime()
        val elapsedMs = (endNs - syncStartNs) / 1_000_000
        val scriptMs = (endNs - scriptStartNs) / 1_000_000
        val scenarioSuffix = if (scenario.activeNames.isNotEmpty()) {
            " scenario=${scenario.activeNames.joinToString("+")}"
        } else ""
        DiagnosticEventLog.record(
            "RouteSync",
            "Sync ${if (success) "ok" else "failed"} (${elapsedMs}ms): " +
                "script=${scriptMs}ms batch=$batch restore4=$restore4 restore6=$restore6 " +
                "active=${activeChannelMap.mapValues { it.value.size }} " +
                "blocked=${failoverResolution.blockedUids.size} " +
                "ipv6Off=${ipv6DisabledUids.size} " +
                "dnsFollow=${RouteConfigProvider.isDnsFollowsChannel(context)}$scenarioSuffix",
            level = if (success) "I" else "E"
        )

        // 5. Deploy / update Magisk/KernelSU boot-time service.d restore script
        if (success) {
            val dynamicUids = scenario.effectiveRules.filterValues {
                com.multiroute.model.PolicyTargets.isWifiOnly(it) ||
                    com.multiroute.model.PolicyTargets.isVpnOnly(it) ||
                    CellularTargets.isSim(it) ||
                    VpnTargets.isVpn(it)
            }.keys
            val bootBlockedUids = scenario.effectiveRules
                .filterValues {
                    com.multiroute.model.PolicyTargets.isBlock(it) ||
                        com.multiroute.model.PolicyTargets.isVpnOnly(it)
                }
                .keys
            val bootChannels = activeChannelMap.ifEmpty { channelToUidsMap }.mapValues { (_, uids) ->
                uids.filterNot { it in dynamicUids }
            }.filterValues { it.isNotEmpty() }
            val bootScript = RouteRuleBuilder.buildFullSyncScript(
                bootChannels,
                connectedPrefixes,
                vpnInterfaces = vpnChannels.keys,
                vpnCidrTargets = vpnCidrTargets,
                ipv6DisabledUids = ipv6DisabledUids,
                ipv6Capabilities = ipv6Caps,
                offlineBlockedUids = bootBlockedUids,
                strictFailClosedUids = failoverResolution.strictFailClosedUids
            )
            val cellularUids = activeChannelMap.filterKeys {
                CellularDefaultNetworkPolicy.isCellular(it)
            }.values.flatten().toSet()
            val bootStaticCellularUids = bootChannels.filterKeys {
                CellularDefaultNetworkPolicy.isCellular(it)
            }.values.flatten().toSet()
            val cidrIfaces = vpnCidrTargets.map { it.interfaceName }.toSet()
            fun saveBoot(managedCellular: Set<Int>): Boolean {
                val dynamicManagedCellular = managedCellular - bootStaticCellularUids
                return if (bootChannels.isEmpty() && cidrIfaces.isEmpty() && ipv6DisabledUids.isEmpty() && bootBlockedUids.isEmpty()) {
                    if (managedCellular.isEmpty()) {
                        shell.executeCommand("rm -f /data/adb/service.d/00-multiroute-restore.sh")
                    } else {
                        // Only dynamic sim_*/vpn_* rules exist: emit a safe uninstall-cleanup stub
                        // instead of a full `ip rule del` script that could race with live recovery.
                        updateBootRestoreScript(
                            "",
                            emptyList(),
                            managedCellularUids = managedCellular,
                            clearCellularOnBootUids = dynamicManagedCellular
                        )
                    }
                } else {
                    updateBootRestoreScript(
                        bootScript,
                        bootChannels.keys + cidrIfaces,
                        splitVpnInterfaces + cidrIfaces,
                        managedCellularUids = managedCellular,
                        clearCellularOnBootUids = dynamicManagedCellular
                    )
                }
            }
            val vpnPkgRoutes = collectVpnPackageRoutes(rawEffectiveRules, activeChannelMap, vpnChannels)
            val offline = activeChannelMap.isEmpty() && failoverResolution.blockedUids.isEmpty()
            _activeFailoverMap.value = failoverResolution.fallbackRoutes
            val publication = publishAppliedRoutes(
                publish = {
                    updateRuleCache(
                        context, activeChannelMap, if (offline) emptySet() else dynamicUids,
                        vpnPkgRoutes, blockedUids = failoverResolution.blockedUids
                    )
                },
                cellular = { syncCellularPreferredUids(context, cellularUids) },
                saveBoot = ::saveBoot,
                notify = { notifyRouteRulesChanged(context) }
            )
            timings.mark("publish")
            val routedUids = activeChannelMap.values.flatten()
            val physicalRoutedUids = activeChannelMap
                .filterKeys { RouteRuleBuilder.isValidInterfaceName(it) && it !in vpnChannels.keys && !RouteRuleBuilder.isTunnelInterface(it) }
                .values
                .flatten()
            val physicalExtraV6Prefixes = connectedPrefixes
                .filterKeys { it !in vpnChannels.keys && !RouteRuleBuilder.isTunnelInterface(it) }
                .values
                .flatten()
                .filter { it.contains(':') && RouteRuleBuilder.isValidPrefix(it) && !RouteRuleBuilder.isLinkLocalIpv6Prefix(it) }
                .distinct()
                .sorted()
            val vpnPassthroughList = vpnCidrTargets
                .map { it.ownerUid to it.prefixes.filter(RouteRuleBuilder::isValidPrefix).distinct().sorted() }
                .filter { it.second.isNotEmpty() }
                .sortedBy { it.first }
            val accountingIfaces = readyRuntimeChannels.filterNot { it.isHotspot }.map { it.interfaceName } + activeChannelMap.keys
            val accounting = syncStatsAccounting(
                context = context,
                channels = readyRuntimeChannels,
                ipv6 = ipv6Caps,
                routedUids = routedUids,
                accountingInterfaces = accountingIfaces,
                lanBypassUids = physicalRoutedUids,
                lanBypassExtraPrefixes = physicalExtraV6Prefixes,
                vpnPassthroughCidrs = vpnPassthroughList
            )

            timings.mark("stats")
            runCatching {
                com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(context, routeChannels = readyRuntimeChannels)
            }.onFailure {
                Log.w(TAG, "Background hotspot policy reconcile failed: ${it.message}")
            }
            verification = accounting?.let {
                (verification ?: EgressVerificationWindow()).applied(activeChannelMap, it)
            }
            return publication.report(accounting != null)
        }

        runCatching {
            com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(context, force = false)
        }.onFailure {
            Log.w(TAG, "Background hotspot policy reconcile failed: ${it.message}")
        }
        return success
    }

    private fun RoutePublication.report(accountingUpdated: Boolean): Boolean {
        if (!complete || !accountingUpdated) {
            DiagnosticEventLog.record("RouteSync",
                "Kernel applied: $this accountingUpdated=$accountingUpdated", level = "W")
        }
        // Accounting is optional on kernels without the necessary mangle support.
        return complete
    }

    internal fun executeRuleScriptWithRetry(
        script: String,
        timeoutSeconds: Long = RULE_SCRIPT_ATTEMPT_TIMEOUT_SECONDS
    ): Boolean {
        if (shell.executeCommand(script, timeoutSeconds = timeoutSeconds)) {
            return true
        }
        runCatching { Log.w(TAG, "Rule sync script failed or timed out; retrying once on fresh su session") }
        return shell.executeCommand(script, timeoutSeconds = timeoutSeconds)
    }

    private suspend fun syncStatsAccounting(
        context: Context,
        channels: List<NetworkChannel>,
        ipv6: Ipv6KernelCapabilities,
        routedUids: Collection<Int>,
        accountingInterfaces: Collection<String>,
        lanBypassUids: Collection<Int> = emptyList(),
        lanBypassExtraPrefixes: Collection<String> = emptyList(),
        vpnPassthroughCidrs: List<Pair<Int, List<String>>> = emptyList()
    ): List<StatsUpdate>? {
        return try {
            val bidirectional = routedUids.isNotEmpty() && probeConnmarkSupport()
            val slots = if (bidirectional) statsSlotAllocator.assign(routedUids) else emptyMap()
            fun commands(rx: Boolean) = RouteRuleBuilder.buildStatsAccountingCommands(
                routedUids, accountingInterfaces, rx, lanBypassUids.toSet(),
                lanBypassExtraPrefixes, vpnPassthroughCidrs, slots
            )
            val families = buildMap {
                put(RouteRuleBuilder.IPTABLES_BIN, supportsRestore4)
                if (ipv6.ip6tablesMangle) put(RouteRuleBuilder.IP6TABLES_BIN, supportsRestore6)
            }
            TrafficSnapshotCollector.withAccountingLock {
                val snapshots = families.mapValues { (binary, restore) ->
                    val result = shell.runCommand(StatsFirewall.read(binary, restore), sensitive = true)
                    check(result.completedCleanly && result.exitCode == 0) { "Stats inventory failed" }
                    result.output
                }
                fun plans(rx: Boolean): List<StatsUpdate> {
                    val desired = commands(rx)
                    return snapshots.map { (binary, lines) -> StatsFirewall.plan(binary, lines, desired) }
                }
                var updates = plans(bidirectional)
                if (updates.all { it.edits.isEmpty() }) {
                    if (routedUids.isEmpty()) statsSlotAllocator.clear()
                    Log.d(TAG, "Stats rules unchanged; reused live counters")
                    return@withAccountingLock updates
                }
                // Check CONNMARK support before either address family changes. Never replay
                // positional edits after an ambiguous write or downgrade on a lock timeout.
                if (bidirectional && updates.any { update ->
                        update.edits.any { " -j CONNMARK " in it } && families.getValue(update.binary) &&
                            !shell.executeCommand(update.script(restore = true, test = true))
                    }) {
                    if (updates.any { it.counters.isNotEmpty() }) {
                        Log.w(TAG, "Stats dry run failed; retaining existing accounting")
                        return@withAccountingLock null
                    }
                    updates = plans(false)
                }
                if (updates.any { it.removed.isNotEmpty() }) {
                    TrafficSnapshotCollector.checkpointAppStats(
                        context, StatsFirewall.sum(updates.map { it.counters }), channels
                    )
                }
                for (update in updates) {
                    if (update.edits.isEmpty()) continue
                    val result = shell.runCommand(
                        update.script(families.getValue(update.binary)),
                        timeoutSeconds = RULE_SCRIPT_TIMEOUT_SECONDS,
                        retryStaleSession = false
                    )
                    check(result.completedCleanly && result.exitCode == 0) { "Stats update failed" }
                    if (update.removed.isNotEmpty()) TrafficHistoryStore.retireCounters(context, update.removed)
                }
                if (routedUids.isEmpty()) statsSlotAllocator.clear()
                updates
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Stats reconciliation incomplete; will recheck next sync (${error.javaClass.simpleName})")
            null
        }
    }

    private fun readMobileDataPreferredUids(context: Context): String? {
        val direct = runCatching {
            Settings.Secure.getString(context.contentResolver, RouteRuleBuilder.MOBILE_DATA_PREFERRED_UIDS_KEY)
        }
        direct.getOrNull()?.let { return it }
        // Settings.Secure may also return null on provider failure. Confirm absence.
        return shell.runCommand(
            "${RouteRuleBuilder.SETTINGS_BIN} get secure ${RouteRuleBuilder.MOBILE_DATA_PREFERRED_UIDS_KEY}",
            timeoutSeconds = 3
        ).checkedSetting()
    }

    private fun syncMobileDataPreferredUids(context: Context, desired: Set<Int>): Boolean {
        if (desired.isEmpty()) {
            val deleted = shell.executeCommand(RouteRuleBuilder.buildMobileDataPreferredUidsCommand(emptySet()))
            if (deleted) return true
            return runCatching {
                Settings.Secure.putString(context.contentResolver, RouteRuleBuilder.MOBILE_DATA_PREFERRED_UIDS_KEY, "")
            }.getOrDefault(false)
        }
        val text = RouteRuleBuilder.buildUidList(desired)
        val direct = runCatching {
            Settings.Secure.putString(context.contentResolver, RouteRuleBuilder.MOBILE_DATA_PREFERRED_UIDS_KEY, text)
        }.getOrDefault(false)
        if (direct) return true
        return shell.executeCommand(RouteRuleBuilder.buildMobileDataPreferredUidsCommand(desired))
    }

    private fun notifyRouteRulesChanged(context: Context) {
        _routeSyncCompleted.tryEmit(Unit)
        runCatching {
            context.sendBroadcast(Intent(ModuleStateParser.ACTION_ROUTES_CHANGED).setPackage("android"))
        }.onFailure { Log.w(TAG, "Could not notify system_server of route changes", it) }
        TileRefreshHelper.requestRoutingTileUpdate(context)
    }

    private fun collectVpnPackageRoutes(
        rawEffectiveRules: Map<Int, String>,
        activeChannelMap: Map<String, List<Int>>,
        vpnChannels: Map<String, com.multiroute.model.NetworkChannel>
    ): Map<Int, String> {
        val result = LinkedHashMap<Int, String>()
        for ((uid, target) in rawEffectiveRules) {
            if (!RouteRuleBuilder.isValidUid(uid)) continue
            val pkg = VpnTargets.packageOf(target) ?: continue
            if (com.multiroute.hook.MultiVpnPolicy.isValidPackageName(pkg)) {
                result[uid] = pkg
            }
        }
        for ((iface, uids) in activeChannelMap) {
            val pkg = vpnChannels[iface]?.vpnOwnerPackage ?: continue
            if (!com.multiroute.hook.MultiVpnPolicy.isValidPackageName(pkg)) continue
            for (uid in uids) {
                if (RouteRuleBuilder.isValidUid(uid)) {
                    result[uid] = pkg
                }
            }
        }
        return result
    }

    /** Publish only successfully applied, online assignments; an empty file is authoritative. */
    private fun updateRuleCache(
        context: Context,
        channelToUidsMap: Map<String, List<Int>>,
        dynamicUids: Set<Int> = emptySet(),
        vpnPackageRoutes: Map<Int, String> = emptyMap(),
        blockedUids: Set<Int> = emptySet()
    ): Boolean {
        val routes = buildMap {
            channelToUidsMap.forEach { (iface, uids) ->
                uids.forEach { put(it, iface) }
            }
            blockedUids.forEach { uid ->
                if (!containsKey(uid) && RouteRuleBuilder.isValidUid(uid)) {
                    put(uid, com.multiroute.model.PolicyTargets.RULE_CACHE_BLOCKED_TARGET)
                }
            }
        }
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val vpnPkgHeader = com.multiroute.hook.EffectiveRouteSnapshot.formatVpnPackageTargetsHeader(vpnPackageRoutes)
        val headers = buildString {
            append("#boot:").append(boot).append('\n')
            append("#dynamic:").append(dynamicUids.sorted().joinToString(",")).append('\n')
            if (vpnPkgHeader.isNotEmpty()) {
                append(vpnPkgHeader).append('\n')
            }
        }
        val text = headers + RouteRuleBuilder.buildRuleCacheText(routes)
        val path = RouteRuleBuilder.RULE_CACHE_PATH
        // Root writes a sibling and renames it, so system_server cannot observe a partial snapshot.
        val command = "(cat > $path.tmp << 'MCROUTE_CACHE_EOF'\n" + text +
            "\nMCROUTE_CACHE_EOF\n) && chmod 644 $path.tmp && mv -f $path.tmp $path"
        return shell.executeCommand(command)
    }

    private fun syncCellularPreferredUids(context: Context, cellularUids: Set<Int>): CellularPreferenceUpdate {
        val result = reconcileCellularPreferences(
            cellularUids, RouteConfigProvider.getMergedCellularUids(context),
            read = { readMobileDataPreferredUids(context) },
            write = { syncMobileDataPreferredUids(context, it) }
        )
        if (result.success) {
            RouteConfigProvider.setMergedCellularUids(context, result.owned)
        } else {
            Log.w(TAG, "Cellular preference sync failed; retaining ownership for retry")
        }
        return result
    }
}

internal fun shouldQueryRootWifiSsids(
    profiles: List<com.multiroute.model.ScenarioProfile>,
    observation: ScenarioObservation
): Boolean = observation.wifiLinkCount > 0 &&
    observation.wifiSsids.isEmpty() &&
    profiles.any { it.enabled && it.trigger is ScenarioTrigger.SsidMatch }
