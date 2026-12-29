package com.multiroute.ui.main

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.RuleTarget
import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnRouteLoopGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages installed app enumeration, search/filter state, multi-selection,
 * per-app/batch channel assignment, and kernel rule synchronization.
 */
internal class AppRoutingDelegate(
    private val application: Application,
    private val scope: CoroutineScope,
    private val uiStateFlow: MutableStateFlow<MainUiState>,
    private val onRefreshEnvironment: () -> Unit
) {
    private var allApps: List<AppItem> = emptyList()
    private var packageNamesByUid: Map<Int, List<String>> = emptyMap()
    private var proxyGatewayRuleKeys: Set<String> = emptySet()
    private var loadAppsJob: Job? = null
    private var vpnUpstreamJob: Job? = null

    private companion object {
        const val TAG = "MultiRoute-AppScan"
        const val PROBE_PACKAGE = "com.multiroute.probe"
    }

    fun getAllAppsSnapshot(): List<AppItem> = allApps

    fun reloadStoredTargets() {
        if (allApps.isEmpty()) return
        val currentRules = RouteConfigProvider.getAllRules(application)
        val ipv6DisabledKeys = RouteConfigProvider.getIpv6DisabledRuleKeys(application)
        val blockedKeys = RouteConfigProvider.getInternetBlockedRuleKeys(application)
        var changed = false
        val updated = allApps.map { app ->
            val target = currentRules[app.ruleKey] ?: CHANNEL_DEFAULT
            val ipv6Disabled = app.ruleKey in ipv6DisabledKeys
            val blocked = app.ruleKey in blockedKeys
            if (blocked != app.internetBlocked || target != app.targetChannelId || ipv6Disabled != app.ipv6Disabled) {
                changed = true
                app.copy(targetChannelId = target, ipv6Disabled = ipv6Disabled, internetBlocked = blocked)
            } else {
                app
            }
        }
        if (changed) {
            allApps = updated
            filterApps()
        }
    }

    fun isVpnSelfLoop(targetChannel: NetworkChannel?, app: AppItem): Boolean {
        if (targetChannel?.isVpn != true) return false
        val activeVpns = uiStateFlow.value.channels.filter { it.isVpn && it.vpnOwnerUid > 0 }
        val otherOwnerUids = activeVpns
            .map { it.vpnOwnerUid }
            .filter { it != targetChannel.vpnOwnerUid }
            .toSet()
        val otherOwnerPackages = activeVpns
            .filter { it.vpnOwnerUid in otherOwnerUids }
            .flatMapTo(mutableSetOf()) { ch ->
                packageNamesByUid[ch.vpnOwnerUid].orEmpty() + listOfNotNull(ch.vpnOwnerPackage)
            }
        return VpnRouteLoopGuard.shouldSkip(
            isVpn = true,
            ownerUid = targetChannel.vpnOwnerUid,
            candidateUid = app.uid,
            candidatePackageNames = packageNamesByUid[app.uid] ?: listOf(app.packageName),
            vpnOwnerPackageNames = packageNamesByUid[targetChannel.vpnOwnerUid].orEmpty() +
                listOfNotNull(targetChannel.vpnOwnerPackage),
            otherVpnOwnerUids = otherOwnerUids,
            otherVpnOwnerPackages = otherOwnerPackages
        )
    }

    fun blockedBatchVpnCounts(channels: List<NetworkChannel>, selectedRuleKeys: Set<String>): Map<String, Int> {
        val vpnChannels = channels.filter { it.isVpn }
        if (vpnChannels.isEmpty()) return emptyMap()
        val selectedApps = allApps.filter { it.ruleKey in selectedRuleKeys }
        return vpnChannels.associate { channel ->
            channel.id to selectedApps.count { isVpnSelfLoop(channel, it) }
        }
    }

    fun batchInternetBlockState(selectedRuleKeys: Set<String>): BatchInternetBlockState =
        resolveBatchInternetBlockState(
            selectedRuleKeys = selectedRuleKeys,
            blockedRuleKeys = allApps.asSequence().filter { it.internetBlocked }.map { it.ruleKey }.toSet()
        )

    fun enterSelectionMode(initialPackage: String? = null) {
        val selected = if (initialPackage != null) setOf(initialPackage) else emptySet()
        uiStateFlow.update {
            it.copy(routing = it.routing.copy(isSelectionMode = true, selectedRuleKeys = selected))
        }
    }

    fun exitSelectionMode() {
        uiStateFlow.update {
            it.copy(
                routing = it.routing.copy(
                    isSelectionMode = false,
                    selectedRuleKeys = emptySet(),
                    showBatchAssignSheet = false
                )
            )
        }
    }

    fun toggleSelectApp(ruleKey: String) {
        uiStateFlow.update { state ->
            val current = state.routing.selectedRuleKeys.toMutableSet()
            if (current.contains(ruleKey)) current.remove(ruleKey) else current.add(ruleKey)
            state.copy(routing = state.routing.copy(selectedRuleKeys = current))
        }
    }

    fun selectAllFilteredApps() {
        uiStateFlow.update { state ->
            val currentFiltered = state.routing.apps.map { it.ruleKey }.toSet()
            val currentSelected = state.routing.selectedRuleKeys
            val allSelected = currentFiltered.isNotEmpty() && currentFiltered.all { it in currentSelected }
            val newSelected = if (allSelected) {
                currentSelected - currentFiltered
            } else {
                currentSelected + currentFiltered
            }
            state.copy(routing = state.routing.copy(selectedRuleKeys = newSelected))
        }
    }

    fun openBatchAssignSheet() {
        if (uiStateFlow.value.routing.selectedRuleKeys.isEmpty()) return
        uiStateFlow.update { it.copy(routing = it.routing.copy(showBatchAssignSheet = true)) }
    }

    fun closeBatchAssignSheet() {
        uiStateFlow.update { it.copy(routing = it.routing.copy(showBatchAssignSheet = false)) }
    }

    fun batchAssignChannel(channelId: String) {
        if (channelId == CHANNEL_BLOCK) {
            batchSetInternetBlocked(blocked = true)
            return
        }
        val state = uiStateFlow.value
        val channels = state.channelProbe.channels
        if (channelId != CHANNEL_DEFAULT && channels.firstOrNull { it.id == channelId }?.isHotspot == true) {
            return
        }
        val targetChannel = channels.firstOrNull { it.id == channelId }
        val rawKeys = state.routing.selectedRuleKeys
        val keys = if (targetChannel?.isVpn == true) {
            rawKeys.filter { key ->
                val app = allApps.firstOrNull { it.ruleKey == key }
                app == null || !isVpnSelfLoop(targetChannel, app)
            }.toSet()
        } else {
            rawKeys
        }
        // Selection is keyed by rule key (`pkg` or `pkg@userId`), so a clone-space install and the
        // primary install of the same package can be assigned independently.
        if (keys.isEmpty()) {
            if (rawKeys.isNotEmpty()) {
                uiStateFlow.update {
                    it.copy(snackBarMessage = application.getString(R.string.routing_batch_vpn_unavailable))
                }
            }
            return
        }

        val targets = allApps.filter { it.ruleKey in keys }.map { RuleTarget(it.ruleKey, it.uid) }
        RouteConfigProvider.setTargetChannels(application, targets, channelId)
        allApps = allApps.map { if (it.ruleKey in keys) it.copy(targetChannelId = channelId) else it }

        val channelName = when {
            channelId == CHANNEL_DEFAULT -> application.getString(R.string.vm_system_default)
            else -> targetChannel?.let { NetworkUtils.channelLabel(application, it) } ?: channelId
        }

        val count = targets.size
        finishBatchAssignment(count, application.getString(R.string.vm_batch_assigned, count, channelName))
    }

    fun batchUnblockInternet() = batchSetInternetBlocked(blocked = false)

    private fun batchSetInternetBlocked(blocked: Boolean) {
        val keys = uiStateFlow.value.routing.selectedRuleKeys
        if (keys.isEmpty()) return
        val selectedKeys = allApps.asSequence()
            .filter { it.ruleKey in keys && it.internetBlocked != blocked }
            .mapTo(linkedSetOf()) { it.ruleKey }
        if (selectedKeys.isEmpty()) return

        RouteConfigProvider.setInternetBlocked(application, selectedKeys, blocked)
        allApps = allApps.map { app ->
            if (app.ruleKey in selectedKeys) app.copy(internetBlocked = blocked) else app
        }
        val count = selectedKeys.size
        finishBatchAssignment(
            count = count,
            initialMessage = application.getString(
                if (blocked) R.string.batch_block_pending else R.string.batch_unblock_pending,
                count
            ),
            enablingBlock = blocked
        )
    }

    private fun finishBatchAssignment(
        count: Int,
        initialMessage: String,
        enablingBlock: Boolean = false
    ) {
        uiStateFlow.update {
            it.copy(
                routing = it.routing.copy(
                    isSelectionMode = false,
                    selectedRuleKeys = emptySet(),
                    showBatchAssignSheet = false
                ),
                snackBarMessage = initialMessage
            )
        }
        filterApps()
        scope.launch {
            uiStateFlow.update { it.copy(routing = it.routing.copy(isSyncing = true)) }
            val ok = SuHelper.syncAllRouteRules(application)
            uiStateFlow.update {
                it.copy(
                    routing = it.routing.copy(isSyncing = false),
                    snackBarMessage = when {
                        !ok -> application.getString(R.string.vm_batch_pending, count)
                        enablingBlock -> blockWarning() ?: application.getString(R.string.vm_batch_ok, count)
                        else -> application.getString(R.string.vm_batch_ok, count)
                    }
                )
            }
            onRefreshEnvironment()
        }
    }

    fun setSearchQuery(query: String) {
        uiStateFlow.update { it.copy(routing = it.routing.copy(searchQuery = query)) }
        filterApps()
    }

    fun clearSearchAndChannelFilter() {
        uiStateFlow.update {
            it.copy(routing = it.routing.copy(searchQuery = "", filterChannelId = null, filterByEffectiveChannel = false))
        }
        filterApps()
    }

    fun toggleShowSystemApps() {
        uiStateFlow.update { it.copy(routing = it.routing.copy(showSystemApps = !it.routing.showSystemApps)) }
        filterApps()
    }

    fun setFilterChannelId(channelId: String?) {
        uiStateFlow.update {
            it.copy(routing = it.routing.copy(filterChannelId = channelId, filterByEffectiveChannel = false))
        }
        filterApps()
    }

    fun setTopologyAppFilter(channelId: String) {
        uiStateFlow.update { state ->
            val routing = state.routing
            val useEffectiveChannel = channelId != FILTER_PROXY_EGRESS
            val includeSystemApps = if (routing.showSystemApps || !useEffectiveChannel || channelId == CHANNEL_DEFAULT) {
                routing.showSystemApps
            } else {
                val effective = resolveEffectiveAppTargets(routing.baseApps, state.channels, state.scenario).targetsByRuleKey
                val alias = state.channels.firstOrNull { it.id == channelId }?.interfaceName
                val endpoints = PolicyEndpoints(state.channels, state.activeFailovers)
                val matched = routing.baseApps.filter { app ->
                    val target = effective[app.ruleKey] ?: app.targetChannelId
                    endpoints.matches(target, channelId, alias)
                }
                shouldShowSystemAppsForTopology(channelId, matched)
            }
            state.copy(routing = routing.copy(
                searchQuery = "", filterChannelId = channelId, filterByEffectiveChannel = useEffectiveChannel,
                showSystemApps = includeSystemApps
            ))
        }
        filterApps()
    }

    fun setProxyGatewayRuleKeys(ruleKeys: Set<String>) {
        if (proxyGatewayRuleKeys == ruleKeys) return
        proxyGatewayRuleKeys = ruleKeys
        filterApps()
    }

    fun updateRouteChannel(app: AppItem, channelId: String) {
        val state = uiStateFlow.value
        val channels = state.channelProbe.channels
        if (channelId != CHANNEL_DEFAULT && channels.firstOrNull { it.id == channelId }?.isHotspot == true) {
            return
        }
        val targetChannel = channels.firstOrNull { it.id == channelId }
        if (isVpnSelfLoop(targetChannel, app)) {
            uiStateFlow.update {
                val message = if (targetChannel?.vpnOwnerUid == app.uid) R.string.channel_vpn_self_forbidden
                else R.string.ui_vpn_loop_blocked
                it.copy(snackBarMessage = application.getString(message))
            }
            return
        }

        saveBaseRoute(RuleTarget(app.ruleKey, app.uid), channelId)
    }

    fun updateVpnUpstream(vpn: NetworkChannel, expectedOwner: RuleTarget, channelId: String) {
        vpnUpstreamJob?.cancel()
        vpnUpstreamJob = scope.launch {
            val target = withContext(Dispatchers.IO) {
                try {
                    val channels = NetworkUtils.getActiveChannels(application)
                    val stillActive = channels.any {
                        it.isVpn && it.id == vpn.id && it.interfaceName == vpn.interfaceName &&
                            it.vpnOwnerUid == vpn.vpnOwnerUid
                    }
                    val validUpstream = channelId == CHANNEL_DEFAULT ||
                        channels.any { it.id == channelId && it.isVpnUpstream() }
                    if (stillActive && validUpstream && RouteConfigProvider.isValidChannelId(channelId)) {
                        resolveVpnOwnerTarget(application, vpn.vpnOwnerUid)?.takeIf { it == expectedOwner }
                    } else null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not verify VPN upstream selection", e)
                    null
                }
            }
            if (target == null) {
                uiStateFlow.update {
                    it.copy(snackBarMessage = application.getString(R.string.ui_vpn_upstream_changed))
                }
                return@launch
            }
            saveBaseRoute(target, channelId)
        }
    }

    private fun saveBaseRoute(target: RuleTarget, channelId: String) {
        val toggle = channelId == CHANNEL_BLOCK
        val blocked = target.key !in RouteConfigProvider.getInternetBlockedRuleKeys(application)
        if (toggle) RouteConfigProvider.setInternetBlocked(application, listOf(target.key), blocked)
        else RouteConfigProvider.setTargetChannel(application, target, channelId)

        fun updated(app: AppItem) = if (toggle) app.copy(internetBlocked = blocked)
            else app.copy(targetChannelId = channelId)
        allApps = allApps.map { if (it.ruleKey == target.key) updated(it) else it }
        uiStateFlow.update { state ->
            val app = state.selectedAppForSheet
            if (app?.ruleKey == target.key) {
                state.copy(navigation = state.navigation.copy(selectedAppForSheet = updated(app)))
            } else state
        }
        filterApps()

        scope.launch {
            uiStateFlow.update { it.copy(routing = it.routing.copy(isSyncing = true)) }
            val ok = SuHelper.syncAllRouteRules(application)
            uiStateFlow.update {
                it.copy(
                    routing = it.routing.copy(isSyncing = false),
                    snackBarMessage = when {
                        !ok -> application.getString(R.string.vm_sync_pending)
                        toggle && blocked -> blockWarning() ?: application.getString(R.string.vm_sync_ok)
                        else -> application.getString(R.string.vm_sync_ok)
                    }
                )
            }
            onRefreshEnvironment()
        }
    }

    fun toggleAppIpv6Disabled(app: AppItem) {
        if (!RouteRuleBuilder.isValidUid(app.uid)) return
        val next = !app.ipv6Disabled
        RouteConfigProvider.setIpv6Disabled(application, app.ruleKey, next)
        allApps = allApps.map {
            if (it.ruleKey == app.ruleKey) it.copy(ipv6Disabled = next) else it
        }
        uiStateFlow.update { state ->
            val sheetApp = state.selectedAppForSheet
            if (sheetApp?.ruleKey == app.ruleKey) {
                state.copy(navigation = state.navigation.copy(selectedAppForSheet = sheetApp.copy(ipv6Disabled = next)))
            } else {
                state
            }
        }
        filterApps()

        scope.launch {
            uiStateFlow.update { it.copy(routing = it.routing.copy(isSyncing = true)) }
            val ok = SuHelper.syncAllRouteRules(application)
            val msgRes = when {
                !ok -> R.string.vm_sync_pending
                next -> R.string.ipv6_disable_enabled_toast
                else -> R.string.ipv6_disable_disabled_toast
            }
            uiStateFlow.update {
                it.copy(
                    routing = it.routing.copy(isSyncing = false),
                    snackBarMessage = application.getString(msgRes, app.appName)
                )
            }
            onRefreshEnvironment()
        }
    }

    fun forceSyncAllRules() {
        scope.launch {
            uiStateFlow.update { it.copy(routing = it.routing.copy(isSyncing = true)) }
            val ok = SuHelper.syncAllRouteRules(application)
            uiStateFlow.update {
                it.copy(
                    routing = it.routing.copy(isSyncing = false),
                    snackBarMessage = if (ok) application.getString(R.string.vm_kernel_ok) else application.getString(R.string.vm_sync_failed)
                )
            }
            onRefreshEnvironment()
        }
    }

    private fun blockWarning(): String? {
        val caps = uiStateFlow.value.diagnosticInfo?.ipv6Capabilities
        return if (caps?.probed == true && caps.ip6Rule) null
        else application.getString(R.string.block_ipv6_warning)
    }

    fun clearAllRules() {
        scope.launch {
            val previouslyRoutedUids = allApps
                .filter { it.targetChannelId != CHANNEL_DEFAULT }
                .map { it.uid }
                .filter(RouteRuleBuilder::isValidUid)
            if (previouslyRoutedUids.isNotEmpty()) {
                val merged = RouteConfigProvider.getMergedCellularUids(application) + previouslyRoutedUids
                RouteConfigProvider.setMergedCellularUids(application, merged)
            }
            RouteConfigProvider.clearAllRules(application)
            allApps = allApps.map { it.copy(targetChannelId = CHANNEL_DEFAULT) }
            filterApps()
            val synced = SuHelper.syncAllRouteRules(application)
            uiStateFlow.update {
                it.copy(snackBarMessage = application.getString(if (synced) R.string.vm_cleared else R.string.vm_sync_pending))
            }
            onRefreshEnvironment()
        }
    }

    fun loadInstalledApps(userInitiated: Boolean = false) {
        loadAppsJob?.cancel()
        lateinit var currentJob: Job
        currentJob = scope.launch(start = CoroutineStart.LAZY) {
            if (userInitiated) {
                uiStateFlow.update { it.copy(routing = it.routing.copy(isRefreshingApps = true)) }
            } else if (allApps.isEmpty() || uiStateFlow.value.routing.isInstalledAppsIncomplete) {
                uiStateFlow.update { it.copy(routing = it.routing.copy(isLoadingApps = true)) }
            }

            try {
                val pm = application.packageManager
                val previousSecondary = allApps.filter { it.userId > 0 }
                val (loaded, enumerationIncomplete, secondaryScanFailed) = withContext(Dispatchers.IO) {
                    val packageMap = mutableMapOf<String, AppItem>()
                    var launcherScanFailed = false
                    var installedAppsScanFailed = false

                    try {
                        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                            addCategory(Intent.CATEGORY_LAUNCHER)
                        }
                        val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
                        for (ri in resolveInfos) {
                            val pkg = ri.activityInfo.packageName
                            if (pkg == application.packageName) continue
                            val appName = ri.loadLabel(pm).toString()
                            val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                            val isSystem = (ri.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                            val uid = ri.activityInfo.applicationInfo.uid

                            packageMap[pkg] = AppItem(
                                packageName = pkg,
                                appName = appName,
                                icon = icon,
                                uid = uid,
                                targetChannelId = CHANNEL_DEFAULT,
                                isSystemApp = isSystem
                            )
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        launcherScanFailed = true
                        Log.w(TAG, "Launcher activity enumeration failed: ${t.message}")
                    }

                    try {
                        val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                        for (app in installed) {
                            if (app.packageName == application.packageName) continue
                            if (!packageMap.containsKey(app.packageName)) {
                                val appName = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(app.packageName)
                                val icon = runCatching { pm.getApplicationIcon(app) }.getOrNull()
                                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0

                                packageMap[app.packageName] = AppItem(
                                    packageName = app.packageName,
                                    appName = appName,
                                    icon = icon,
                                    uid = app.uid,
                                    targetChannelId = CHANNEL_DEFAULT,
                                    isSystemApp = isSystem
                                )
                            }
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        installedAppsScanFailed = true
                        Log.w(TAG, "Installed package enumeration failed: ${t.message}")
                    }

                    // OEM clone spaces (Xiaomi XSpace = user 999) and work profiles
                    var secondaryFailed = false
                    try {
                        val scan = SuHelper.querySecondaryUserInstalls()
                        if (scan.succeeded) {
                            for (installs in scan.installs) {
                                for ((pkg, uid) in installs.packageUids) {
                                    if (pkg == application.packageName) continue
                                    val key = RouteRuleBuilder.ruleKey(pkg, installs.userId)
                                    if (packageMap.containsKey(key)) continue
                                    val base = packageMap[pkg]
                                    packageMap[key] = AppItem(
                                        packageName = pkg,
                                        appName = "${base?.appName ?: pkg} (${installs.userId})",
                                        icon = base?.icon,
                                        uid = uid,
                                        targetChannelId = CHANNEL_DEFAULT,
                                        isSystemApp = base?.isSystemApp ?: false,
                                        userId = installs.userId
                                    )
                                }
                            }
                        } else {
                            secondaryFailed = true
                            for (cached in previousSecondary) {
                                packageMap.putIfAbsent(cached.ruleKey, cached)
                            }
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        secondaryFailed = true
                        Log.w(TAG, "Secondary-user enumeration failed: ${t.message}", t)
                        for (cached in previousSecondary) {
                            packageMap.putIfAbsent(cached.ruleKey, cached)
                        }
                    }

                    // Treat any failed source as a partial snapshot. The launcher query can
                    // still provide a fallback list when installed-app access is restricted,
                    // and retained clone entries are useful but cannot prove that scan complete.
                    val incomplete = launcherScanFailed || installedAppsScanFailed || secondaryFailed
                    Triple(packageMap.values.toList(), incomplete, secondaryFailed)
                }

                if (secondaryScanFailed) {
                    Log.w(TAG, "Retained ${previousSecondary.size} cached clone app(s) after secondary-user scan failure")
                }

                val currentRules = RouteConfigProvider.getAllRules(application)
                val ipv6DisabledKeys = RouteConfigProvider.getIpv6DisabledRuleKeys(application)
                val blockedKeys = RouteConfigProvider.getInternetBlockedRuleKeys(application)
                if (!enumerationIncomplete && !secondaryScanFailed) {
                    val uidByRuleKey = loaded.associate { it.ruleKey to it.uid }
                    val freshUids = RouteConfigProvider.reconcileUidRulesMap(
                        packageRules = currentRules,
                        existingUidRules = RouteConfigProvider.getUidRules(application),
                        resolveUid = { key ->
                            uidByRuleKey[key] ?: run {
                                val (pkg, userId) = RouteRuleBuilder.parseRuleKey(key)
                                if (userId <= 0 && pkg.isNotEmpty()) {
                                    runCatching { application.packageManager.getPackageUid(pkg, 0) }.getOrDefault(-1)
                                } else -1
                            }
                        },
                        secondaryLookupFailed = false
                    )
                    RouteConfigProvider.replaceUidRules(application, freshUids)
                }
                packageNamesByUid = loaded.groupBy({ it.uid }, { it.packageName })
                allApps = sortInstalledApps(
                    loaded.map {
                        it.copy(
                            targetChannelId = currentRules[it.ruleKey] ?: CHANNEL_DEFAULT,
                            ipv6Disabled = it.ruleKey in ipv6DisabledKeys,
                            internetBlocked = it.ruleKey in blockedKeys
                        )
                    }
                )
                filterApps()
                uiStateFlow.update {
                    it.copy(routing = it.routing.copy(isInstalledAppsIncomplete = enumerationIncomplete))
                }
                if (userInitiated) {
                    onRefreshEnvironment()
                }
            } finally {
                if (loadAppsJob === currentJob) {
                    uiStateFlow.update {
                        it.copy(routing = it.routing.copy(isLoadingApps = false, isRefreshingApps = false))
                    }
                }
            }
        }
        loadAppsJob = currentJob
        currentJob.start()
    }

    fun filterApps() {
        uiStateFlow.update { state ->
            val routing = state.routing
            val query = routing.searchQuery.trim().lowercase()
            val showSys = routing.showSystemApps
            val ipv6DisabledCount = allApps.count { it.ipv6Disabled }
            val wifiOnlyCount = allApps.count { PolicyTargets.isWifiOnly(it.targetChannelId) }
            val vpnOnlyCount = allApps.count { PolicyTargets.isVpnOnly(it.targetChannelId) }
            val blockedCount = allApps.count { it.internetBlocked }
            val filterChannel = resolvePolicyFilter(
                resolveIpv6DisabledFilter(
                    resolveProxyEgressFilter(routing.filterChannelId, proxyGatewayRuleKeys),
                    ipv6DisabledCount
                ),
                wifiOnlyCount = wifiOnlyCount,
                vpnOnlyCount = vpnOnlyCount,
                blockedCount = blockedCount,
                byEffectiveChannel = routing.filterByEffectiveChannel
            )
            val channels = state.channelProbe.channels
            val effectiveTargets = if (routing.filterByEffectiveChannel) {
                resolveEffectiveAppTargets(allApps, channels, state.scenario).targetsByRuleKey
            } else emptyMap()
            val endpoints = if (routing.filterByEffectiveChannel) PolicyEndpoints(channels, state.activeFailovers) else null
            val filterInterface = channels.firstOrNull { it.id == filterChannel }?.interfaceName

            val filtered = allApps.filter { app ->
                val matchesQuery = query.isEmpty() ||
                    app.appName.lowercase().contains(query) ||
                    app.packageName.lowercase().contains(query) ||
                    app.ruleKey.lowercase().contains(query)
                val matchesSys = showSys || !app.isSystemApp
                val matchesChannel = when (filterChannel) {
                    null -> true
                    CHANNEL_BLOCK -> endpoints?.matches(
                        effectiveTargets[app.ruleKey] ?: app.targetChannelId, CHANNEL_BLOCK, null
                    ) ?: app.internetBlocked
                    "configured" -> app.targetChannelId != CHANNEL_DEFAULT
                    FILTER_PROXY_EGRESS -> matchesProxyGatewayRule(app.ruleKey, proxyGatewayRuleKeys)
                    FILTER_IPV6_DISABLED -> app.ipv6Disabled
                    else -> {
                        val target = effectiveTargets[app.ruleKey] ?: app.targetChannelId
                        endpoints?.matches(target, filterChannel, filterInterface)
                            ?: (target == filterChannel || target == filterInterface)
                    }
                }
                matchesQuery && matchesSys && matchesChannel
            }

            val configuredCount = allApps.count { it.targetChannelId != CHANNEL_DEFAULT }

            state.copy(
                routing = routing.copy(
                    apps = filtered,
                    baseApps = allApps,
                    filterChannelId = filterChannel,
                    proxyGatewayRuleCount = proxyGatewayRuleKeys.size,
                    ipv6DisabledAppsCount = ipv6DisabledCount,
                    wifiOnlyAppsCount = wifiOnlyCount,
                    vpnOnlyAppsCount = vpnOnlyCount,
                    blockedAppsCount = blockedCount,
                    totalAppsCount = allApps.size,
                    configuredAppsCount = configuredCount
                )
            )
        }
    }
}

internal const val FILTER_TOPOLOGY_BLOCKED = "topology:blocked"
internal const val FILTER_PROXY_EGRESS = "gateway"
internal const val FILTER_IPV6_DISABLED = "ipv6_disabled"

internal fun resolveProxyEgressFilter(filter: String?, configuredRuleKeys: Set<String>): String? =
    filter.takeUnless { it == FILTER_PROXY_EGRESS && configuredRuleKeys.isEmpty() }

internal fun resolveIpv6DisabledFilter(filter: String?, ipv6DisabledCount: Int): String? =
    filter.takeUnless { it == FILTER_IPV6_DISABLED && ipv6DisabledCount <= 0 }

internal fun resolvePolicyFilter(
    filter: String?,
    wifiOnlyCount: Int,
    vpnOnlyCount: Int = 0,
    blockedCount: Int,
    byEffectiveChannel: Boolean = false
): String? {
    if (byEffectiveChannel) return filter
    return when {
        filter == CHANNEL_WIFI_ONLY && wifiOnlyCount <= 0 -> null
        filter == CHANNEL_VPN_ONLY && vpnOnlyCount <= 0 -> null
        filter == CHANNEL_BLOCK && blockedCount <= 0 -> null
        else -> filter
    }
}

internal fun matchesProxyGatewayRule(ruleKey: String, configuredRuleKeys: Set<String>): Boolean =
    ruleKey in configuredRuleKeys

internal fun shouldShowSystemAppsForTopology(target: String, apps: List<AppItem>): Boolean =
    target != CHANNEL_DEFAULT && target != FILTER_PROXY_EGRESS && apps.isNotEmpty() && apps.all { it.isSystemApp }

internal fun sortInstalledApps(apps: List<AppItem>): List<AppItem> = apps.sortedWith(
    compareByDescending<AppItem> { it.packageName == "com.multiroute.probe" }
        .thenBy { if (it.packageName == "com.multiroute.probe") it.userId else 0 }
        .thenByDescending { it.targetChannelId != CHANNEL_DEFAULT }
        .thenBy { it.isSystemApp }
        .thenBy { it.appName.lowercase() }
)
