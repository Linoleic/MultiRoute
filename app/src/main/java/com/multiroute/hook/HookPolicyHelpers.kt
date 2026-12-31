package com.multiroute.hook

/**
 * Pure policy and matching helpers shared across system_server and NetworkStack hooks.
 * Kept free of Android / LibXposed framework APIs so every branch is unit-testable on the JVM.
 */
internal object HookPolicyHelpers {

    val CS_CLASS_CANDIDATES = listOf(
        "android.net.connectivity.com.android.server.ConnectivityService",
        "com.android.server.ConnectivityService"
    )

    val VPN_CLASS_CANDIDATES = listOf(
        "android.net.connectivity.com.android.server.connectivity.Vpn",
        "com.android.server.connectivity.Vpn"
    )

    val VPN_MANAGER_SERVICE_CLASS_CANDIDATES = listOf(
        "com.android.server.VpnManagerService",
        "android.net.connectivity.com.android.server.VpnManagerService"
    )

    /** Mainline APEX package names that host the Tethering / NetworkStack service on Android 11+. */
    val TETHERING_PACKAGES = setOf(
        "com.android.networkstack.tethering",
        "com.google.android.networkstack.tethering",
        "com.android.networkstack",
        "com.google.android.networkstack"
    )

    val UPSTREAM_MONITOR_CLASS_CANDIDATES = listOf(
        "com.android.networkstack.tethering.UpstreamNetworkMonitor",
        "android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor",
        "android.net.tethering.com.android.networkstack.tethering.UpstreamNetworkMonitor"
    )

    fun resolveUpstreamMonitorClass(classLoader: ClassLoader): Class<*>? =
        resolveUpstreamMonitorClass { name ->
            runCatching { Class.forName(name, false, classLoader) }.getOrNull()
        }

    internal fun resolveUpstreamMonitorClass(loadClass: (String) -> Class<*>?): Class<*>? {
        UPSTREAM_MONITOR_CLASS_CANDIDATES.firstNotNullOfOrNull(loadClass)?.let { return it }

        // Fallback for future Mainline jarjar prefixes: follow TetheringService.makeTethering() -> Tethering.
        val serviceClass = loadClass("com.android.networkstack.tethering.TetheringService") ?: return null
        val tetheringType = serviceClass.declaredMethods
            .firstOrNull { it.name == "makeTethering" }
            ?.returnType
            ?: return null

        runCatching {
            tetheringType.declaredFields.firstOrNull { it.name == "mUpstreamNetworkMonitor" }?.type
        }.getOrNull()?.let { return it }

        val pkgPrefix = tetheringType.name.substringBeforeLast('.', "")
        val monitorName = if (pkgPrefix.isEmpty()) "UpstreamNetworkMonitor" else "$pkgPrefix.UpstreamNetworkMonitor"
        return loadClass(monitorName)
    }

    fun resolveVpnClass(classLoader: ClassLoader): Class<*>? =
        resolveVpnClass { name ->
            runCatching { Class.forName(name, false, classLoader) }.getOrNull()
        }

    internal fun resolveVpnClass(loadClass: (String) -> Class<*>?): Class<*>? {
        VPN_CLASS_CANDIDATES.firstNotNullOfOrNull(loadClass)?.let { return it }

        // Fallback for future Mainline jarjar prefixes: inspect VpnManagerService methods returning Vpn.
        val managerClass = VPN_MANAGER_SERVICE_CLASS_CANDIDATES.firstNotNullOfOrNull(loadClass) ?: return null
        val createVpnReturn = managerClass.declaredMethods
            .firstOrNull { it.name == "createVpn" }
            ?.returnType
        if (createVpnReturn != null && createVpnReturn.simpleName == "Vpn") {
            return createVpnReturn
        }
        return managerClass.declaredMethods
            .firstOrNull { it.returnType.simpleName == "Vpn" }
            ?.returnType
    }

    fun shouldTriggerVpnSync(
        changed: Set<String>,
        configured: Set<String>,
        hasScenarioPlans: Boolean,
        hasQcomSla: Boolean = false
    ): Boolean = changed.isNotEmpty() && (configured.isNotEmpty() || hasScenarioPlans || hasQcomSla)

    fun buildVpnLinkSignature(
        networkHandle: Long,
        interfaceName: String?,
        ifIndex: Int,
        linkAddresses: Collection<String>,
        routes: Collection<String>,
        dnsServers: Collection<String>
    ): String = buildString {
        append(networkHandle).append('|')
        append(interfaceName.orEmpty()).append('|')
        append(ifIndex).append('|')
        append(linkAddresses.sorted().joinToString(",")).append('|')
        append(routes.sorted().joinToString("|")).append('#')
        append(dnsServers.sorted().joinToString(","))
    }

    /**
     * Tracks pending VPN change tokens and guards in-flight background syncs with run IDs so a
     * timed-out Binder call cannot wedge future VPN resyncs and late completion from a stale run
     * cannot clear a newer active run.
     */
    internal class VpnSyncTriggerState {
        data class Dispatch(val runId: Long, val changed: Set<String>)

        private val pending = linkedSetOf<String>()
        private var inFlight = false
        private var nextRunId = 0L
        private var activeRunId = 0L

        @Synchronized
        fun enqueue(token: String?): Boolean {
            val clean = token?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            pending.add(clean)
            return !inFlight
        }

        @Synchronized
        fun tryBegin(): Dispatch? {
            if (inFlight || pending.isEmpty()) return null
            val snapshot = pending.toSet()
            pending.clear()
            nextRunId++
            activeRunId = nextRunId
            inFlight = true
            return Dispatch(activeRunId, snapshot)
        }

        @Synchronized
        fun complete(runId: Long): Boolean {
            if (!inFlight || activeRunId != runId) return false
            inFlight = false
            activeRunId = 0L
            return pending.isNotEmpty()
        }

        @Synchronized
        fun timeoutIfActive(runId: Long): Boolean {
            if (!inFlight || activeRunId != runId) return false
            inFlight = false
            activeRunId = 0L
            return true
        }

        @Synchronized
        fun hasPending(): Boolean = pending.isNotEmpty()
    }

    fun isConnectivityServiceName(serviceName: String): Boolean =
        serviceName.contains("ConnectivityService")

    fun isWifiServiceName(serviceName: String): Boolean =
        serviceName.contains("Wifi", ignoreCase = true) ||
            serviceName.contains("Slave", ignoreCase = true) ||
            serviceName.contains("DualSta", ignoreCase = true)

    fun isSlaveWifiBinderName(serviceName: String?): Boolean =
        serviceName != null && (
            serviceName == "SlaveWifiService" ||
                serviceName.contains("SlaveWifi") ||
                serviceName.contains("DualSta")
            )

    /**
     * Evaluates whether dual-Wi-Fi screen-off keep-alive is enabled using the priority chain:
     * transient `sys.` property -> persistent `persist.` property -> RemotePreferences fallback -> false.
     */
    fun resolveKeepAlivePreference(
        transientProp: String?,
        persistentProp: String?,
        hasRemotePref: Boolean,
        remotePrefValue: Boolean
    ): Boolean {
        when (transientProp) {
            "1" -> return true
            "0" -> return false
        }
        when (persistentProp) {
            "1" -> return true
            "0" -> return false
        }
        return if (hasRemotePref) remotePrefValue else false
    }

    /**
     * Returns true when a broadcast sender UID is permitted to send privileged MultiRoute control
     * intents into system_server (`system_server` self, root UID 0, system UID 1000, or the MultiRoute app).
     */
    fun isAuthorizedSenderUid(senderUid: Int?, myUid: Int, appUid: Int?): Boolean {
        if (senderUid == null) return true
        if (senderUid == myUid || senderUid == 0 || senderUid == 1000) return true
        return appUid != null && appUid > 0 && senderUid == appUid
    }

    /**
     * Tracks per-network Wi-Fi SSID transitions for wireless ADB wakeups so dual-Wi-Fi RSSI updates
     * on two different SSIDs do not ping-pong and transitions during locked or debounce windows are
     * not swallowed.
     */
    internal class WifiAdbTransitionTracker<K>(
        private val debounceMs: Long = 2000L
    ) {
        private val acknowledgedSsids = mutableMapOf<K, String>()
        private var lastWakeAtMs: Long = 0L

        @Synchronized
        fun onCapabilities(
            network: K,
            rawSsid: String?,
            unlocked: Boolean,
            nowMs: Long,
            shouldWakeForSsid: (String) -> Boolean
        ): String? {
            val ssid = rawSsid?.trim()?.removeSurrounding("\"")
                ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
                ?: return null
            if (!unlocked) return null
            if (acknowledgedSsids[network] == ssid) return null
            if (!shouldWakeForSsid(ssid)) {
                acknowledgedSsids[network] = ssid
                return null
            }
            if (lastWakeAtMs != 0L && nowMs - lastWakeAtMs < debounceMs) {
                return null
            }
            acknowledgedSsids[network] = ssid
            lastWakeAtMs = nowMs
            return ssid
        }

        @Synchronized
        fun onLost(network: K) {
            acknowledgedSsids.remove(network)
        }

        @Synchronized
        fun reset() {
            acknowledgedSsids.clear()
        }
    }

    /**
     * Snapshot of the wireless ADB trigger policy synchronized into system_server.
     */
    internal data class AdbTriggerConfig(
        val restoreOnBoot: Boolean = false,
        val autoOnWifi: Boolean = false,
        val takeOverSystem: Boolean = false,
        val trustedSsids: Set<String> = emptySet()
    ) {
        fun shouldWakeForSsid(ssid: String): Boolean =
            autoOnWifi || takeOverSystem || (restoreOnBoot && ssid in trustedSsids)

        fun shouldWakeOnUnlock(): Boolean =
            restoreOnBoot || takeOverSystem || autoOnWifi
    }

    /**
     * Holds the latest synchronized [AdbTriggerConfig] and reports whether a config update changed
     * initialization or effective policy so callers only reset [WifiAdbTransitionTracker] when needed.
     */
    internal class AdbTriggerConfigStore {
        private var initialized = false
        private var config = AdbTriggerConfig()

        @Synchronized
        fun update(newConfig: AdbTriggerConfig): Boolean {
            val shouldReset = !initialized || config != newConfig
            config = newConfig
            initialized = true
            return shouldReset
        }

        @Synchronized
        fun isInitialized(): Boolean = initialized

        @Synchronized
        fun snapshot(): AdbTriggerConfig = config
    }

    /**
     * Tracks per-network coarse topology/capability fingerprints so RSSI, bandwidth-estimate, and
     * IPv6 RA lifetime refreshes do not trigger spurious scenario wakeups.
     */
    class LinkStateFingerprintTracker<K> {
        private val capKeys = HashMap<K, String>()
        private val ifaces = HashMap<K, String?>()

        @Synchronized
        fun onCapabilities(network: K, capabilityKey: String): Boolean {
            val previous = capKeys.put(network, capabilityKey)
            return previous != capabilityKey
        }

        @Synchronized
        fun onLinkProperties(network: K, interfaceName: String?): Boolean {
            if (ifaces.containsKey(network) && ifaces[network] == interfaceName) return false
            ifaces[network] = interfaceName
            return true
        }

        @Synchronized
        fun onLost(network: K): Boolean {
            val hadCap = capKeys.remove(network) != null
            val hadIface = ifaces.remove(network) != null
            return hadCap || hadIface
        }
    }

    /**
     * Trailing-edge debounce scheduler with a maximum-wait ceiling so bursty link transitions
     * (`onAvailable` -> `onLinkPropertiesChanged` -> `onCapabilitiesChanged(VALIDATED=true)`)
     * coalesce into a single wakeup after the link settles without starving under continuous churn.
     */
    class TrailingDebounceScheduler(
        private val debounceMs: Long = 1_800L,
        private val maxWaitMs: Long = 4_500L,
        private val nowMs: () -> Long,
        private val schedule: (delayMs: Long, action: () -> Unit) -> Unit,
        private val cancelPending: () -> Unit,
        private val onFire: () -> Unit
    ) {
        private var firstPendingAtMs: Long? = null

        @Synchronized
        fun request() {
            val now = nowMs()
            val firstAt = firstPendingAtMs ?: now.also { firstPendingAtMs = it }
            val elapsed = (now - firstAt).coerceAtLeast(0L)
            val remainingMax = (maxWaitMs - elapsed).coerceAtLeast(0L)
            val delay = minOf(debounceMs, remainingMax)
            cancelPending()
            if (delay == 0L) {
                firstPendingAtMs = null
                onFire()
            } else {
                schedule(delay) { fireIfPending() }
            }
        }

        private fun fireIfPending() {
            val shouldFire = synchronized(this) {
                if (firstPendingAtMs == null) {
                    false
                } else {
                    firstPendingAtMs = null
                    true
                }
            }
            if (shouldFire) {
                onFire()
            }
        }

        @Synchronized
        fun cancel() {
            firstPendingAtMs = null
            cancelPending()
        }
    }

    /**
     * Serializes and coalesces `system_server` restore requests so overlapping link/boot signals
     * collapse cleanly without piling up parallel Binder calls or downgrading full restores.
     */
    class RestoreDispatchCoalescer {
        data class RestoreRequest(val reason: String, val routesOnly: Boolean)

        private var inFlight = false
        private var nextToken = 0L
        private var activeToken = 0L
        private val pending = LinkedHashMap<String, Boolean>()

        @Synchronized
        fun currentToken(): Long = activeToken

        @Synchronized
        fun submit(reason: String, routesOnly: Boolean): RestoreRequest? {
            if (!inFlight) {
                inFlight = true
                nextToken++
                activeToken = nextToken
                return RestoreRequest(reason, routesOnly)
            }
            val existing = pending[reason]
            pending[reason] = if (existing == null) routesOnly else (existing && routesOnly)
            return null
        }

        private fun popNextLocked(): RestoreRequest? {
            if (pending.isEmpty()) {
                inFlight = false
                activeToken = 0L
                return null
            }
            val nextEntry = pending.entries.firstOrNull { !it.value } ?: pending.entries.first()
            pending.remove(nextEntry.key)
            inFlight = true
            nextToken++
            activeToken = nextToken
            return RestoreRequest(nextEntry.key, nextEntry.value)
        }

        @Synchronized
        fun completeAndNext(): RestoreRequest? = completeAndNext(activeToken)

        @Synchronized
        fun completeAndNext(expectedToken: Long): RestoreRequest? {
            if (!inFlight || activeToken != expectedToken) return null
            return popNextLocked()
        }

        @Synchronized
        fun timeoutAndNext(expectedToken: Long): Pair<Boolean, RestoreRequest?> {
            if (!inFlight || activeToken != expectedToken) return false to null
            return true to popNextLocked()
        }
    }

    data class ProviderCallAttempt<T>(val strategy: String, val invoke: () -> T?)

    data class ProviderCallOutcome<T>(
        val result: T?,
        val strategy: String?,
        val errors: List<String>
    )

    fun <T> invokeProviderWithFallback(attempts: List<ProviderCallAttempt<T>>): ProviderCallOutcome<T> {
        val errors = mutableListOf<String>()
        for (attempt in attempts) {
            try {
                val value = attempt.invoke()
                if (value != null) {
                    return ProviderCallOutcome(result = value, strategy = attempt.strategy, errors = errors)
                }
                errors += "${attempt.strategy}: null"
            } catch (t: Throwable) {
                val detail = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                errors += "${attempt.strategy}: $detail"
            }
        }
        return ProviderCallOutcome(result = null, strategy = null, errors = errors)
    }
}
