package com.multiroute.hook

import android.content.AttributionSource
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import com.multiroute.BuildConfig
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.ModuleStateParser
import com.multiroute.util.RouteRuleBuilder
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates system_server boot-time routing rule restoration, ConnectivityManager link-change
 * wakeups for scenario re-evaluation, and authorized runtime control broadcasts from the app.
 */
internal class BootRestoreWatchdog(
    private val xposed: XposedInterface,
    private val onPublishReady: () -> Unit,
    private val onRefreshCellularDefaults: () -> Unit,
    private val onRefreshVpnUids: () -> Unit,
    private val onKeepAliveChanged: () -> Unit,
    private val onConnectSlaveWifi: (netId: Int, bssid: String?) -> Unit,
    private val onDisconnectSlaveWifi: () -> Unit,
    private val onMultiVpnConfigChanged: () -> Unit = {},
    private val onVpnHideConfigChanged: () -> Unit = {}
) {
    companion object {
        /** Action and explicit receiver component used to wake the app up for rule restoration. */
        private const val ACTION_RESTORE_RULES = "com.multiroute.ACTION_RESTORE_RULES"

        /**
         * Package the wake-up broadcast is addressed to, and the receiver's fully qualified class name.
         *
         * Both come from the build rather than from a literal: the application id can differ from the
         * code namespace (it is `io.github.linoleic.multiroute` while the classes stay under
         * `com.multiroute`), and a stale literal here would make boot restoration fail silently - the
         * broadcast would simply be addressed to a package that does not exist.
         */
        private val RESTORE_PACKAGE = BuildConfig.APPLICATION_ID
        private const val RESTORE_RECEIVER_CLASS = "com.multiroute.receiver.BootCompletedReceiver"
        private val RESTORE_RECEIVER = "$RESTORE_PACKAGE/$RESTORE_RECEIVER_CLASS"

        /** Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND (hidden constant, needed to wake a stopped app). */
        private const val FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000

        private const val EXTRA_RESTORE_REASON = "restore_reason"
        private const val REASON_BOOT = "boot"
        private const val REASON_USER_UNLOCKED = "user_unlocked"
        private const val REASON_WIFI_CONNECTED = "wifi_connected"
        private const val REASON_TETHERING_CHANGED = "tethering_changed"
        private const val REASON_LINK_CHANGED = "link_changed"
        private const val LINK_CHANGE_DEBOUNCE_MS = 1_800L
        private const val LINK_CHANGE_MAX_WAIT_MS = 4_500L
        private const val VPN_SYNC_DEBOUNCE_MS = 500L
        private const val VPN_SYNC_TIMEOUT_MS = 25_000L
        internal const val FULL_RESTORE_SYNC_TIMEOUT_MS = 45_000L
        internal const val ROUTES_ONLY_RESTORE_SYNC_TIMEOUT_MS = 25_000L

        internal fun restoreSyncTimeoutMs(routesOnly: Boolean): Long =
            if (routesOnly) ROUTES_ONLY_RESTORE_SYNC_TIMEOUT_MS else FULL_RESTORE_SYNC_TIMEOUT_MS

        internal val POST_UNLOCK_RETRY_DELAYS_MS = longArrayOf(15_000L, 45_000L, 120_000L)
        private const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        private const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"

        internal fun receiverFlags(exported: Boolean): Int =
            if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED

        internal fun runReceiverSafely(
            tag: String,
            onFailure: (String, Throwable) -> Unit,
            block: () -> Unit
        ) {
            try {
                block()
            } catch (t: Throwable) {
                onFailure(tag, t)
            }
        }
    }

    /** Set once the keep-alive broadcast receiver is registered; retried by the boot watchdog until then. */
    private val keepAliveReceiverRegistered = AtomicBoolean(false)
    private val userUnlockedReceiverRegistered = AtomicBoolean(false)
    private val tetheringReceiverRegistered = AtomicBoolean(false)
    private val postUnlockSequenceStarted = AtomicBoolean(false)

    @Volatile
    private var linkCallbackRegistered = false
    @Volatile
    private var vpnCallbackRegistered = false
    @Volatile
    private var wifiAdbCallbackRegistered = false

    @Volatile
    private var pendingLinkWakeTask: Runnable? = null
    @Volatile
    private var lastTetheringWakeAt = 0L
    @Volatile
    private var activeVpnCount = 0
    @Volatile
    private var slaTopologyResync: (() -> Unit)? = null

    private val wifiAdbTracker = HookPolicyHelpers.WifiAdbTransitionTracker<Network>()
    private val linkStateTracker = HookPolicyHelpers.LinkStateFingerprintTracker<Network>()
    private val adbTriggerConfig = HookPolicyHelpers.AdbTriggerConfigStore()
    private val restoreCoalescer = HookPolicyHelpers.RestoreDispatchCoalescer()
    private val restoreWorker = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "MultiRoute-RestoreSync").apply { isDaemon = true }
    }
    private val vpnSyncState = HookPolicyHelpers.VpnSyncTriggerState()
    private val vpnSyncExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "MultiRoute-VpnSync").apply { isDaemon = true }
    }
    private val vpnReconcile = Runnable { runVpnReconcile() }
    private val callbackHandler: Handler by lazy {
        val thread = HandlerThread("MultiRoute-Watchdog").apply {
            isDaemon = true
            start()
        }
        Handler(thread.looper)
    }

    private val linkWakeDebouncer = HookPolicyHelpers.TrailingDebounceScheduler(
        debounceMs = LINK_CHANGE_DEBOUNCE_MS,
        maxWaitMs = LINK_CHANGE_MAX_WAIT_MS,
        nowMs = SystemClock::elapsedRealtime,
        schedule = { delayMs, action ->
            val task = Runnable { action() }
            pendingLinkWakeTask = task
            callbackHandler.postDelayed(task, delayMs)
        },
        cancelPending = {
            pendingLinkWakeTask?.let { callbackHandler.removeCallbacks(it) }
            pendingLinkWakeTask = null
        },
        onFire = {
            if (hasScenarioPlans() && isUserUnlocked()) {
                xposed.log(Log.INFO, HOOK_TAG, "[Scenario] Link settled and reactive targets exist; waking app for route resync")
                dispatchRestoreBroadcast(routesOnly = true, reason = REASON_LINK_CHANGED)
            }
        }
    )

    private fun isUserUnlocked(): Boolean = runCatching {
        SystemServerEnv.systemContext()?.getSystemService(UserManager::class.java)?.isUserUnlocked == true
    }.getOrDefault(false)

    private fun ensureWatchdogRegistrations() {
        registerKeepAliveReceiver()
        registerUserUnlockedReceiver()
        registerTetheringReceiver()
        registerLinkChangeCallback()
        registerWifiAdbCallback()
        registerVpnChangeCallback()
    }

    private fun startPostUnlockRestoreSequence(initialReason: String) {
        if (!postUnlockSequenceStarted.compareAndSet(false, true)) return
        Thread {
            try {
                ensureWatchdogRegistrations()
                dispatchRestoreBroadcast(routesOnly = false, reason = initialReason)
                for (delayMs in POST_UNLOCK_RETRY_DELAYS_MS) {
                    Thread.sleep(delayMs)
                    xposed.log(Log.INFO, HOOK_TAG, "[BootRestore] Retrying post-unlock restore broadcast (+${delayMs / 1000}s).")
                    ensureWatchdogRegistrations()
                    dispatchRestoreBroadcast(routesOnly = false, reason = REASON_BOOT)
                }
            } catch (t: Throwable) {
                xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] Post-unlock restore sequence error: ${t.message}")
            }
        }.apply {
            isDaemon = true
            name = "MultiRoute-PostUnlockRestore"
            start()
        }
    }

    private fun registerBackgroundReceiver(
        context: Context,
        receiver: BroadcastReceiver,
        filter: IntentFilter,
        exported: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, null, callbackHandler, receiverFlags(exported))
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter, null, callbackHandler)
        }
    }

    private fun logReceiverFailure(tag: String, t: Throwable) {
        xposed.log(Log.WARN, HOOK_TAG, "$tag Receiver dispatch failed: ${t.message}", t)
    }

    fun schedule() {
        Thread {
            try {
                // Wait 12 seconds for system server and activity manager to stabilize
                Thread.sleep(12000)

                // Final state refresh: by now the Wi-Fi keep-alive hooks (which resolve via the
                // SystemServiceManager interception) have either installed or failed, so the beacon
                // published here is the authoritative one for this boot.
                onPublishReady()

                // Wake the app so it re-applies its own routing rules.
                //
                // There used to be a remote-preferences gate here ("skip when no rules"). On-device
                // evidence removed it: while the module app is not running, getRemotePreferences()
                // does not throw but silently returns an EMPTY map, so the gate skipped the restore on
                // every boot. The app owns the preferences and its sync is idempotent (it just cleans
                // up when nothing is configured), so waking it unconditionally is correct and cheap -
                // and once awake, its NetworkCallback covers interfaces that only come up later.
                val prefs = runCatching { xposed.getRemotePreferences(PREF_NAME) }.getOrNull()
                val visibleRuleKeys = prefs?.all?.count { (k, v) ->
                    v is String && v != CHANNEL_DEFAULT && (k.startsWith("uid_") || k.toIntOrNull() != null)
                }
                xposed.log(
                    Log.INFO,
                    HOOK_TAG,
                    "[BootRestore] Waking MultiRoute to restore routing rules " +
                        "(visible rule keys: ${visibleRuleKeys ?: "unknown"})."
                )

                // Do not broadcast before the framework considers the boot complete, otherwise the
                // broadcast is dropped outright (especially after a soft reboot).
                awaitBootCompleted(maxWaitMs = 240_000)

                // ActivityManager only exists after boot completes, and registering the keep-alive
                // receiver needs it - registering earlier fails with a null ActivityManager.
                ensureWatchdogRegistrations()

                if (isUserUnlocked()) {
                    startPostUnlockRestoreSequence(REASON_BOOT)
                } else {
                    xposed.log(
                        Log.INFO,
                        HOOK_TAG,
                        "[BootRestore] Device locked (Direct Boot); deferring restore sequence until ACTION_USER_UNLOCKED"
                    )
                    // Retry registrations while waiting for unlock in case ActivityManager or
                    // ConnectivityManager wasn't ready on the first attempt.
                    var attempts = 0
                    while (attempts < 6 &&
                        (!userUnlockedReceiverRegistered.get() || !linkCallbackRegistered) &&
                        !postUnlockSequenceStarted.get()
                    ) {
                        Thread.sleep(5_000L)
                        attempts++
                        ensureWatchdogRegistrations()
                        if (isUserUnlocked()) {
                            startPostUnlockRestoreSequence(REASON_BOOT)
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] Watchdog encountered error: ${t.message}")
            }
        }.apply {
            isDaemon = true
            name = "MultiRoute-BootRestoreWatchdog"
            start()
        }
    }

    /**
     * Installs the broadcast receiver in system_server that handles runtime signals from the app
     * (cellular route refresh, on-demand keep-alive hook installation, and SlaveWifi connect/disconnect).
     */
    private fun registerKeepAliveReceiver() {
        if (!keepAliveReceiverRegistered.compareAndSet(false, true)) return
        val context = SystemServerEnv.systemContext() ?: run {
            keepAliveReceiverRegistered.set(false)
            xposed.log(Log.WARN, HOOK_TAG, "[KeepAlive] No system context; hooks can only be installed at boot")
            return
        }
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    runReceiverSafely("[KeepAlive]", ::logReceiverFailure) {
                        // Security: Verify that the broadcast came from MultiRoute's own UID or root/system.
                        val senderUid = runCatching {
                            val m = BroadcastReceiver::class.java.getDeclaredMethod("getSendingUid")
                            m.isAccessible = true
                            (m.invoke(this) as? Number)?.toInt()
                        }.getOrNull()

                        val appUid = ctx?.packageManager?.let { pm ->
                            runCatching { pm.getPackageUid(BuildConfig.APPLICATION_ID, 0) }.getOrNull()
                        }
                        if (!HookPolicyHelpers.isAuthorizedSenderUid(senderUid, Process.myUid(), appUid)) {
                            xposed.log(Log.WARN, HOOK_TAG, "[KeepAlive] Ignored unauthorized keep-alive signal from UID $senderUid")
                            return@runReceiverSafely
                        }

                        when (intent?.action) {
                            ModuleStateParser.ACTION_ROUTES_CHANGED -> {
                                onRefreshCellularDefaults()
                                onRefreshVpnUids()
                            }
                            ModuleStateParser.ACTION_KEEPALIVE_CHANGED -> onKeepAliveChanged()
                            ModuleStateParser.ACTION_CONNECT_SLAVE_WIFI -> {
                                val netId = intent.getIntExtra(ModuleStateParser.EXTRA_NET_ID, -1)
                                if (netId >= 0) {
                                    onConnectSlaveWifi(netId, intent.getStringExtra(ModuleStateParser.EXTRA_BSSID))
                                }
                            }
                            ModuleStateParser.ACTION_DISCONNECT_SLAVE_WIFI -> onDisconnectSlaveWifi()
                            ModuleStateParser.ACTION_MULTI_VPN_CHANGED -> onMultiVpnConfigChanged()
                            ModuleStateParser.ACTION_VPN_HIDE_CHANGED -> onVpnHideConfigChanged()
                            ModuleStateParser.ACTION_ADB_TRIGGER_CHANGED -> {
                                val syncedConfig = HookPolicyHelpers.AdbTriggerConfig(
                                    restoreOnBoot = intent.getBooleanExtra(ModuleStateParser.EXTRA_ADB_RESTORE_ON_BOOT, false),
                                    autoOnWifi = intent.getBooleanExtra(ModuleStateParser.EXTRA_ADB_AUTO_ON_WIFI, false),
                                    takeOverSystem = intent.getBooleanExtra(ModuleStateParser.EXTRA_ADB_TAKE_OVER_SYSTEM, false),
                                    trustedSsids = intent.getStringArrayListExtra(ModuleStateParser.EXTRA_ADB_TRUSTED_SSIDS)
                                        ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
                                )
                                val resetTracker = adbTriggerConfig.update(syncedConfig)
                                if (resetTracker) {
                                    wifiAdbTracker.reset()
                                }
                                xposed.log(
                                    Log.INFO,
                                    HOOK_TAG,
                                    "[AdbTrigger] Synced config: boot=${syncedConfig.restoreOnBoot}, " +
                                        "wifi=${syncedConfig.autoOnWifi}, takeover=${syncedConfig.takeOverSystem}, " +
                                        "ssids=${syncedConfig.trustedSsids.size}, trackerReset=$resetTracker"
                                )
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(ModuleStateParser.ACTION_KEEPALIVE_CHANGED)
                addAction(ModuleStateParser.ACTION_ROUTES_CHANGED)
                addAction(ModuleStateParser.ACTION_CONNECT_SLAVE_WIFI)
                addAction(ModuleStateParser.ACTION_DISCONNECT_SLAVE_WIFI)
                addAction(ModuleStateParser.ACTION_MULTI_VPN_CHANGED)
                addAction(ModuleStateParser.ACTION_VPN_HIDE_CHANGED)
                addAction(ModuleStateParser.ACTION_ADB_TRIGGER_CHANGED)
            }
            registerBackgroundReceiver(context, receiver, filter, exported = true)
            xposed.log(Log.INFO, HOOK_TAG, "[KeepAlive] Listening for keep-alive changes")
        } catch (t: Throwable) {
            // ActivityManager does not exist this early in system_server startup, so the caller retries.
            keepAliveReceiverRegistered.set(false)
            xposed.log(Log.WARN, HOOK_TAG, "[KeepAlive] Could not register receiver yet: ${t.message}")
        }
    }

    private fun refreshAdbConfigFromRemotePrefs() {
        if (adbTriggerConfig.isInitialized()) return
        val prefs = runCatching { xposed.getRemotePreferences(PREF_NAME) }.getOrNull() ?: return
        val hasAnyKey = prefs.contains(RouteConfigProvider.KEY_ADB_RESTORE_ON_BOOT) ||
            prefs.contains(RouteConfigProvider.KEY_ADB_AUTO_ON_WIFI) ||
            prefs.contains(RouteConfigProvider.KEY_ADB_TAKE_OVER_SYSTEM)
        if (!hasAnyKey) return
        val syncedConfig = HookPolicyHelpers.AdbTriggerConfig(
            restoreOnBoot = prefs.getBoolean(RouteConfigProvider.KEY_ADB_RESTORE_ON_BOOT, false),
            autoOnWifi = prefs.getBoolean(RouteConfigProvider.KEY_ADB_AUTO_ON_WIFI, false),
            takeOverSystem = prefs.getBoolean(RouteConfigProvider.KEY_ADB_TAKE_OVER_SYSTEM, false),
            trustedSsids = runCatching {
                prefs.getStringSet(RouteConfigProvider.KEY_ADB_TRUSTED_SSIDS, emptySet())
                    ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            }.getOrNull() ?: emptySet()
        )
        if (adbTriggerConfig.update(syncedConfig)) {
            wifiAdbTracker.reset()
        }
    }

    private fun registerUserUnlockedReceiver() {
        if (!userUnlockedReceiverRegistered.compareAndSet(false, true)) return
        val context = SystemServerEnv.systemContext() ?: run {
            userUnlockedReceiverRegistered.set(false)
            return
        }
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    runReceiverSafely("[AdbTrigger]", ::logReceiverFailure) {
                        if (intent?.action != Intent.ACTION_USER_UNLOCKED) return@runReceiverSafely
                        refreshAdbConfigFromRemotePrefs()
                        xposed.log(Log.INFO, HOOK_TAG, "[BootRestore] Device unlocked; triggering post-unlock restore")
                        if (!postUnlockSequenceStarted.get()) {
                            startPostUnlockRestoreSequence(REASON_USER_UNLOCKED)
                        } else {
                            dispatchRestoreBroadcast(routesOnly = false, reason = REASON_USER_UNLOCKED)
                        }
                    }
                }
            }
            val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            registerBackgroundReceiver(context, receiver, filter, exported = false)
        } catch (t: Throwable) {
            userUnlockedReceiverRegistered.set(false)
            xposed.log(Log.WARN, HOOK_TAG, "[AdbTrigger] Could not register unlock receiver yet: ${t.message}")
        }
    }

    private fun registerTetheringReceiver() {
        if (!tetheringReceiverRegistered.compareAndSet(false, true)) return
        val context = SystemServerEnv.systemContext() ?: run {
            tetheringReceiverRegistered.set(false)
            return
        }
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    runReceiverSafely("[Hotspot]", ::logReceiverFailure) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastTetheringWakeAt < 2000L) return@runReceiverSafely
                        lastTetheringWakeAt = now
                        xposed.log(Log.INFO, HOOK_TAG, "[Hotspot] Tethering state changed (${intent?.action}); waking app")
                        dispatchRestoreBroadcast(routesOnly = true, reason = REASON_TETHERING_CHANGED)
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(ACTION_TETHER_STATE_CHANGED)
                addAction(ACTION_WIFI_AP_STATE_CHANGED)
            }
            registerBackgroundReceiver(context, receiver, filter, exported = true)
        } catch (t: Throwable) {
            tetheringReceiverRegistered.set(false)
            xposed.log(Log.WARN, HOOK_TAG, "[Hotspot] Could not register tethering receiver yet: ${t.message}")
        }
    }

    private fun registerWifiAdbCallback() {
        if (wifiAdbCallbackRegistered) return
        try {
            val context = SystemServerEnv.systemContext() ?: return
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return

            fun onWifiCapabilities(network: Network, capabilities: NetworkCapabilities) {
                val unlocked = runCatching { context.getSystemService(UserManager::class.java)?.isUserUnlocked == true }
                    .getOrDefault(false)
                refreshAdbConfigFromRemotePrefs()
                val config = adbTriggerConfig.snapshot()
                val matchedSsid = wifiAdbTracker.onCapabilities(
                    network = network,
                    rawSsid = extractRawSsid(context, capabilities),
                    unlocked = unlocked,
                    nowMs = System.currentTimeMillis()
                ) { ssid ->
                    config.shouldWakeForSsid(ssid)
                } ?: return

                xposed.log(Log.INFO, HOOK_TAG, "[AdbTrigger] Wi-Fi connected ($matchedSsid); waking app")
                dispatchRestoreBroadcast(reason = REASON_WIFI_CONNECTED)
            }

            fun onWifiLost(network: Network) {
                wifiAdbTracker.onLost(network)
            }

            val callback = if (Build.VERSION.SDK_INT >= 31) {
                object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                        onWifiCapabilities(network, capabilities)
                    override fun onLost(network: Network) = onWifiLost(network)
                }
            } else {
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                        onWifiCapabilities(network, capabilities)
                    override fun onLost(network: Network) = onWifiLost(network)
                }
            }

            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                callback,
                callbackHandler
            )
            wifiAdbCallbackRegistered = true
            xposed.log(Log.INFO, HOOK_TAG, "[AdbTrigger] Watching Wi-Fi SSID transitions in system_server")
        } catch (t: Throwable) {
            xposed.log(Log.WARN, HOOK_TAG, "[AdbTrigger] Could not register Wi-Fi callback: ${t.message}")
        }
    }

    /**
     * Registers a ConnectivityManager callback inside system_server.
     *
     * Scenario plans (Wi-Fi name, link count, cellular only) depend on the links that are up right now, and
     * the app only learns about a change through its own ViewModel callback - which does not run while its
     * process has been killed. The module is always awake, so it watches instead and wakes the app with the
     * very same restore broadcast the boot path uses; the app then re-evaluates the plan and re-applies the
     * rules. Registration is idempotent and is retried from the boot watchdog, because an early
     * system_server Context is not always usable yet.
     */
    private fun registerLinkChangeCallback() {
        if (linkCallbackRegistered) return
        try {
            val context = SystemServerEnv.systemContext() ?: return
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val onCaps: (Network, NetworkCapabilities) -> Unit = { network, capabilities ->
                if (linkStateTracker.onCapabilities(network, buildCapabilityKey(context, capabilities))) {
                    onLinkChanged()
                }
            }
            val onProps: (Network, LinkProperties) -> Unit = { network, linkProperties ->
                if (linkStateTracker.onLinkProperties(network, linkProperties.interfaceName)) {
                    onLinkChanged()
                }
            }
            val onLoss: (Network) -> Unit = { network ->
                linkStateTracker.onLost(network)
                onLinkTopologyChanged()
            }
            val callback = if (Build.VERSION.SDK_INT >= 31) {
                object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onAvailable(network: Network) = onLinkTopologyChanged()
                    override fun onLost(network: Network) = onLoss(network)
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                        onCaps(network, capabilities)
                    override fun onLinkPropertiesChanged(
                        network: Network,
                        linkProperties: LinkProperties
                    ) = onProps(network, linkProperties)
                }
            } else {
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = onLinkTopologyChanged()
                    override fun onLost(network: Network) = onLoss(network)
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                        onCaps(network, capabilities)
                    override fun onLinkPropertiesChanged(
                        network: Network,
                        linkProperties: LinkProperties
                    ) = onProps(network, linkProperties)
                }
            }
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                    .build(),
                callback,
                callbackHandler
            )
            linkCallbackRegistered = true
            xposed.log(Log.INFO, HOOK_TAG, "[Scenario] Watching link changes in system_server to wake the app")
        } catch (t: Throwable) {
            xposed.log(Log.WARN, HOOK_TAG, "[Scenario] Could not register the link-change callback: ${t.message}", t)
        }
    }

    /** True while at least one scenario plan exists, as published by the app on every sync. */
    private fun hasScenarioPlans(): Boolean = try {
        val file = File(RouteRuleBuilder.SCENARIO_PLAN_MARKER)
        file.canRead() && (file.readText().trim().toIntOrNull() ?: 0) > 0
    } catch (_: Throwable) {
        false
    }

    private fun scheduleVpnReconcile(delayMs: Long = VPN_SYNC_DEBOUNCE_MS) {
        callbackHandler.removeCallbacks(vpnReconcile)
        callbackHandler.postDelayed(vpnReconcile, delayMs)
    }

    fun notifyVpnLifecycleChanged(iface: String?) {
        val token = iface?.trim()?.takeIf { it.isNotEmpty() } ?: "vpn:lifecycle"
        callbackHandler.post {
            vpnSyncState.enqueue(token)
            scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
        }
    }

    private fun runVpnReconcile() {
        val dispatch = vpnSyncState.tryBegin() ?: return
        val configured = runCatching {
            File(RouteRuleBuilder.CONFIGURED_ROUTE_INTERFACES).readText().trim().split(' ')
                .filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())
        if (dispatch.changed.isNotEmpty()) {
            onRefreshVpnUids()
        }
        val shouldSync = HookPolicyHelpers.shouldTriggerVpnSync(
            changed = dispatch.changed,
            configured = configured,
            hasScenarioPlans = hasScenarioPlans(),
            hasQcomSla = hasQcomSlaActive()
        )
        if (!shouldSync) {
            if (vpnSyncState.complete(dispatch.runId)) {
                scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
            }
            return
        }
        val context = SystemServerEnv.systemContext() ?: run {
            if (vpnSyncState.complete(dispatch.runId)) {
                scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
            }
            return
        }
        val timeoutGuard = Runnable {
            if (vpnSyncState.timeoutIfActive(dispatch.runId)) {
                xposed.log(
                    Log.WARN,
                    HOOK_TAG,
                    "[VpnRoutes] Provider sync timed out after ${VPN_SYNC_TIMEOUT_MS}ms; falling back to broadcast"
                )
                dispatchRestoreBroadcast(routesOnly = true, reason = REASON_LINK_CHANGED)
                if (vpnSyncState.hasPending()) {
                    scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
                }
            }
        }
        callbackHandler.postDelayed(timeoutGuard, VPN_SYNC_TIMEOUT_MS)
        vpnSyncExecutor.execute {
            try {
                val outcome = callRouteConfigProvider(
                    context = context,
                    method = RouteConfigProvider.METHOD_RESYNC_VPN_ROUTES,
                    arg = null,
                    extras = null
                )
                if (outcome.result != null) {
                    val success = outcome.result.getBoolean("success") == true
                    xposed.log(
                        Log.INFO,
                        HOOK_TAG,
                        "[VpnRoutes] Background rule sync completed: $success (via ${outcome.strategy})"
                    )
                    if (!success) dispatchRestoreBroadcast(routesOnly = true, reason = REASON_LINK_CHANGED)
                } else {
                    xposed.log(
                        Log.WARN,
                        HOOK_TAG,
                        "[VpnRoutes] Provider sync failed (${outcome.errors.joinToString("; ")}; " +
                            "${describeProviderResolution(context)})"
                    )
                    dispatchRestoreBroadcast(routesOnly = true, reason = REASON_LINK_CHANGED)
                }
            } catch (t: Throwable) {
                xposed.log(Log.WARN, HOOK_TAG, "[VpnRoutes] Provider sync failed: ${t.message}")
                dispatchRestoreBroadcast(routesOnly = true, reason = REASON_LINK_CHANGED)
            } finally {
                callbackHandler.post {
                    callbackHandler.removeCallbacks(timeoutGuard)
                    if (vpnSyncState.complete(dispatch.runId)) {
                        scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
                    }
                }
            }
        }
    }

    private fun buildVpnNetworkRequest(includeOtherUidNetworks: Boolean): NetworkRequest {
        val builder = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
        if (includeOtherUidNetworks) {
            runCatching {
                NetworkRequest.Builder::class.java
                    .getMethod("setIncludeOtherUidNetworks", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
            }.onFailure { t ->
                xposed.log(Log.WARN, HOOK_TAG, "[VpnRoutes] setIncludeOtherUidNetworks unavailable: ${t.message}")
            }
        }
        return builder.build()
    }

    private fun vpnLinkSignature(network: Network, properties: LinkProperties): String {
        val iface = properties.interfaceName
        val ifIndex = iface?.let {
            runCatching { java.net.NetworkInterface.getByName(it)?.index ?: -1 }.getOrDefault(-1)
        } ?: -1
        return HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = network.networkHandle,
            interfaceName = iface,
            ifIndex = ifIndex,
            linkAddresses = properties.linkAddresses.map { it.toString() },
            routes = properties.routes.map { it.toString() },
            dnsServers = properties.dnsServers.mapNotNull { it.hostAddress }
        )
    }

    private fun registerVpnChangeCallback() {
        if (vpnCallbackRegistered) return
        try {
            val context = SystemServerEnv.systemContext() ?: return
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            val handler = callbackHandler
            val interfaces = mutableMapOf<Network, String>()
            val routeSignatures = mutableMapOf<Network, String>()
            fun queue(iface: String?) {
                if (iface == null) return
                vpnSyncState.enqueue(iface)
                scheduleVpnReconcile(VPN_SYNC_DEBOUNCE_MS)
            }
            slaTopologyResync = {
                callbackHandler.post {
                    vpnSyncState.enqueue("sla:topology")
                    scheduleVpnReconcile(1500L)
                }
            }
            val vpnCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val lp = runCatching { cm.getLinkProperties(network) }.getOrNull()
                    val current = lp?.interfaceName
                    if (lp != null) {
                        routeSignatures[network] = vpnLinkSignature(network, lp)
                    }
                    if (current != null) {
                        val previous = interfaces.put(network, current)
                        activeVpnCount = interfaces.size
                        if (previous != null && previous != current) {
                            queue(previous)
                        }
                        queue(current)
                    } else {
                        queue("vpn:available")
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    val current = properties.interfaceName
                    val previous = if (current == null) interfaces.remove(network) else interfaces.put(network, current)
                    val sig = vpnLinkSignature(network, properties)
                    val prevSig = routeSignatures.put(network, sig)
                    activeVpnCount = interfaces.size
                    if (previous == current && prevSig == sig) return
                    queue(previous)
                    queue(current ?: "vpn:link")
                }

                override fun onLost(network: Network) {
                    val lost = interfaces.remove(network)
                    routeSignatures.remove(network)
                    activeVpnCount = interfaces.size
                    queue(lost ?: "vpn:lost")
                }
            }
            for (includeOtherUids in booleanArrayOf(true, false)) {
                try {
                    cm.registerNetworkCallback(
                        buildVpnNetworkRequest(includeOtherUidNetworks = includeOtherUids),
                        vpnCallback,
                        handler
                    )
                    vpnCallbackRegistered = true
                    break
                } catch (t: Throwable) {
                    if (!includeOtherUids) throw t
                    xposed.log(
                        Log.WARN,
                        HOOK_TAG,
                        "[VpnRoutes] Falling back to standard VPN NetworkRequest: ${t.message}"
                    )
                }
            }
        } catch (t: Throwable) {
            xposed.log(Log.WARN, HOOK_TAG, "[VpnRoutes] Could not watch VPN links: ${t.message}", t)
        }
    }

    /**
     * Wakes the app when a link changes, but only while a plan exists: with no plans the rule set does not
     * depend on the current links, so there is nothing to re-evaluate and the app may stay asleep. The
     * debounce is needed because one transition produces several callbacks.
     */
    private fun extractRawSsid(context: Context, capabilities: NetworkCapabilities): String? {
        val info = if (Build.VERSION.SDK_INT >= 29) capabilities.transportInfo as? WifiInfo else null
        @Suppress("DEPRECATION")
        return info?.ssid ?: (context.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo?.ssid
    }

    private fun buildCapabilityKey(context: Context, capabilities: NetworkCapabilities): String {
        val wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val cell = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val inet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val ssid = if (wifi) extractRawSsid(context, capabilities).orEmpty() else ""
        return "$wifi|$cell|$vpn|$inet|$validated|$ssid"
    }

    private fun hasQcomSlaActive(): Boolean =
        SystemServerEnv.readSystemProperty("vendor.sla.enabled") == "1" ||
            SystemServerEnv.readSystemProperty("init.svc.slad") == "running"

    private fun onLinkTopologyChanged() {
        onLinkChanged()
        if (activeVpnCount > 0 && hasQcomSlaActive()) {
            slaTopologyResync?.invoke()
        }
    }

    private fun onLinkChanged() {
        // Network identities can change without a UID or subscription change, including without plans.
        onRefreshCellularDefaults()
        onRefreshVpnUids()
        if (!hasScenarioPlans() || !isUserUnlocked()) return
        linkWakeDebouncer.request()
    }

    /**
     * Blocks (bounded) until the framework reports the boot as completed.
     *
     * This matters for a **soft** reboot (`setprop ctl.restart zygote`), which is the standard way to
     * apply a module update: `service.d` does not run again and `BOOT_COMPLETED` is not re-broadcast, so
     * this wake-up is the only restore path - and a broadcast sent before boot completion is dropped
     * ("Cannot broadcast before boot completed", observed on device), which left the rules missing for
     * minutes. Hardware reboots are unaffected: the property is already set by the time we look.
     */
    private fun awaitBootCompleted(maxWaitMs: Long) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            if (SystemServerEnv.readSystemProperty("sys.boot_completed") == "1") return
            Thread.sleep(2_000)
        }
        xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] sys.boot_completed still unset after ${maxWaitMs / 1000}s; waking anyway")
    }

    /**
     * Wakes the MultiRoute app with an explicit-component broadcast so it re-applies its rules.
     *
     * The preferred route is an **in-process** broadcast from the system context. Spawning `am` from
     * system_server fails on this platform with `EACCES` ("Cannot run program \"am\": error=13,
     * Permission denied"), which silently disabled the whole boot restore until it was observed on
     * device. The shell route is retained only as a fallback for platforms that permit it.
     */
    private fun dispatchRestoreBroadcast(routesOnly: Boolean = false, reason: String = REASON_BOOT) {
        val first = restoreCoalescer.submit(reason, routesOnly) ?: return
        runRestoreRequest(first, restoreCoalescer.currentToken())
    }

    private fun runRestoreRequest(
        req: HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest,
        token: Long
    ) {
        val timeoutMs = restoreSyncTimeoutMs(req.routesOnly)
        val timeoutGuard = Runnable {
            val (timedOut, next) = restoreCoalescer.timeoutAndNext(token)
            if (timedOut) {
                xposed.log(
                    Log.WARN,
                    HOOK_TAG,
                    "[BootRestore] Restore sync timed out after ${timeoutMs}ms (reason=${req.reason}); falling back to broadcast"
                )
                restoreWorker.execute {
                    if (!sendRestoreBroadcastInProcess(req.routesOnly, req.reason)) {
                        sendRestoreBroadcastViaShell(req.routesOnly, req.reason)
                    }
                }
                if (next != null) {
                    runRestoreRequest(next, restoreCoalescer.currentToken())
                }
            }
        }
        callbackHandler.postDelayed(timeoutGuard, timeoutMs)
        restoreWorker.execute {
            try {
                if (!dispatchRestoreViaProvider(req.routesOnly, req.reason)) {
                    if (!sendRestoreBroadcastInProcess(req.routesOnly, req.reason)) {
                        sendRestoreBroadcastViaShell(req.routesOnly, req.reason)
                    }
                }
            } finally {
                callbackHandler.removeCallbacks(timeoutGuard)
                val next = restoreCoalescer.completeAndNext(token)
                if (next != null) {
                    runRestoreRequest(next, restoreCoalescer.currentToken())
                }
            }
        }
    }

    /**
     * Primary wakeup path: Binder `ContentResolver.call()` directly into [RouteConfigProvider].
     *
     * Unlike background broadcasts, a synchronous Binder call from `system_server`:
     * 1. wakes stopped packages without broadcast queue restrictions,
     * 2. immediately thaws processes frozen by AOSP Cached App Freezer or OEM Greezer, and
     * 3. holds an active provider reference until sync completes so the process is not re-frozen mid-sync.
     */
    private fun dispatchRestoreViaProvider(routesOnly: Boolean, reason: String): Boolean {
        val context = SystemServerEnv.systemContext() ?: return false
        val extras = Bundle().apply {
            putBoolean(RouteConfigProvider.EXTRA_ROUTES_ONLY, routesOnly)
        }
        val outcome = callRouteConfigProvider(
            context = context,
            method = RouteConfigProvider.METHOD_RESTORE_RULES,
            arg = reason,
            extras = extras
        )
        val result = outcome.result
        if (result == null) {
            xposed.log(
                Log.WARN,
                HOOK_TAG,
                "[BootRestore] Provider restore failed (${outcome.errors.joinToString("; ")}; " +
                    "${describeProviderResolution(context)})"
            )
            return false
        }
        val success = result.getBoolean("success") == true
        if (success) {
            xposed.log(
                Log.INFO,
                HOOK_TAG,
                "[BootRestore] Restore completed via provider (reason=$reason, routesOnly=$routesOnly, via ${outcome.strategy})."
            )
        } else {
            xposed.log(
                Log.WARN,
                HOOK_TAG,
                "[BootRestore] Provider restore returned false (reason=$reason, via ${outcome.strategy}); falling back to broadcast."
            )
        }
        return success
    }

    private fun callRouteConfigProvider(
        context: Context,
        method: String,
        arg: String?,
        extras: Bundle?
    ): HookPolicyHelpers.ProviderCallOutcome<Bundle> {
        val providerUri = Uri.parse("content://" + RouteConfigProvider.AUTHORITY)
        val identity = Binder.clearCallingIdentity()
        return try {
            val attempts = listOf(
                HookPolicyHelpers.ProviderCallAttempt(strategy = "default") {
                    context.contentResolver.call(providerUri, method, arg, extras)
                },
                HookPolicyHelpers.ProviderCallAttempt(strategy = "user0") {
                    val user0Context = createUser0Context(context)
                        ?: throw IllegalStateException("createContextAsUser unavailable")
                    user0Context.contentResolver.call(providerUri, method, arg, extras)
                },
                HookPolicyHelpers.ProviderCallAttempt(strategy = "external") {
                    callProviderExternal(context, RouteConfigProvider.AUTHORITY, method, arg, extras)
                }
            )
            HookPolicyHelpers.invokeProviderWithFallback(attempts)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun callProviderExternal(
        context: Context,
        authority: String,
        method: String,
        arg: String?,
        extras: Bundle?
    ): Bundle? {
        val amClass = Class.forName("android.app.ActivityManager")
        val am = amClass.getMethod("getService").invoke(null)
            ?: throw IllegalStateException("IActivityManager unavailable")
        val token: IBinder = Binder()
        val getExternal = am.javaClass.getMethod(
            "getContentProviderExternal",
            String::class.java,
            Int::class.javaPrimitiveType,
            IBinder::class.java,
            String::class.java
        )
        val holder = getExternal.invoke(am, authority, 0, token, "*multiroute*")
            ?: throw IllegalStateException("getContentProviderExternal returned null")
        try {
            val providerField = holder.javaClass.getField("provider").apply { isAccessible = true }
            val provider = providerField.get(holder)
                ?: throw IllegalStateException("ContentProviderHolder.provider is null")
            val iProviderClass = Class.forName("android.content.IContentProvider")
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val attribution = runCatching { context.attributionSource }.getOrNull()
                    ?: AttributionSource.Builder(Process.myUid()).setPackageName("android").build()
                val callMethod = iProviderClass.getMethod(
                    "call",
                    AttributionSource::class.java,
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    Bundle::class.java
                ).apply { isAccessible = true }
                callMethod.invoke(provider, attribution, authority, method, arg, extras) as? Bundle
            } else {
                val callMethod = iProviderClass.getMethod(
                    "call",
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    Bundle::class.java
                ).apply { isAccessible = true }
                callMethod.invoke(provider, "android", null, authority, method, arg, extras) as? Bundle
            }
        } finally {
            runCatching {
                val removeAsUser = am.javaClass.getMethod(
                    "removeContentProviderExternalAsUser",
                    String::class.java,
                    IBinder::class.java,
                    Int::class.javaPrimitiveType
                )
                removeAsUser.invoke(am, authority, token, 0)
            }.onFailure {
                runCatching {
                    val remove = am.javaClass.getMethod(
                        "removeContentProviderExternal",
                        String::class.java,
                        IBinder::class.java
                    )
                    remove.invoke(am, authority, token)
                }
            }
        }
    }

    private fun createUser0Context(context: Context): Context? = runCatching {
        val method = Context::class.java.getMethod(
            "createContextAsUser",
            UserHandle::class.java,
            Int::class.javaPrimitiveType
        )
        method.invoke(context, UserHandle.getUserHandleForUid(0), 0) as? Context
    }.getOrNull()

    private fun describeProviderResolution(context: Context): String {
        val info = runCatching {
            context.packageManager.resolveContentProvider(RouteConfigProvider.AUTHORITY, 0)
        }.getOrNull() ?: runCatching {
            createUser0Context(context)
                ?.packageManager
                ?.resolveContentProvider(RouteConfigProvider.AUTHORITY, 0)
        }.getOrNull()
        return if (info == null) {
            "resolved=null"
        } else {
            "resolved=${info.packageName}/exported=${info.exported}/enabled=${info.enabled}"
        }
    }

    private fun buildWakeBroadcastOptionsBundle(): Bundle? = runCatching {
        val optionsClass = Class.forName("android.app.BroadcastOptions")
        val options = optionsClass.getMethod("makeBasic").invoke(null) ?: return null
        runCatching {
            val allowlist = optionsClass.getMethod(
                "setTemporaryAppAllowlist",
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java
            )
            // TEMPORARY_ALLOW_LIST_TYPE_FOREGROUND_SERVICE_ALLOWED = 0, REASON_BOOT_COMPLETED = 300
            allowlist.invoke(options, 15_000L, 0, 300, "MultiRoute restore")
        }
        runCatching {
            // DEFERRAL_POLICY_NONE = 1
            optionsClass.getMethod("setDeferralPolicy", Int::class.javaPrimitiveType).invoke(options, 1)
        }
        optionsClass.getMethod("toBundle").invoke(options) as? Bundle
    }.getOrNull()

    /** Returns true when the broadcast was handed to ActivityManager in-process. */
    private fun sendRestoreBroadcastInProcess(routesOnly: Boolean, reason: String): Boolean {
        return try {
            val context = SystemServerEnv.systemContext() ?: return false
            val intent = Intent(ACTION_RESTORE_RULES).apply {
                // Explicit component: an implicit broadcast is dropped when the app is not running,
                // which is exactly the boot-time case this exists for.
                component = ComponentName(RESTORE_PACKAGE, RESTORE_RECEIVER_CLASS)
                addFlags(
                    Intent.FLAG_RECEIVER_FOREGROUND or
                        FLAG_RECEIVER_INCLUDE_BACKGROUND or
                        Intent.FLAG_INCLUDE_STOPPED_PACKAGES
                )
                putExtra("routes_only", routesOnly)
                putExtra(EXTRA_RESTORE_REASON, reason)
            }
            val options = buildWakeBroadcastOptionsBundle()
            val sentWithOptions = if (options != null) {
                runCatching {
                    val sendMethod = Context::class.java.getMethod(
                        "sendBroadcast",
                        Intent::class.java,
                        String::class.java,
                        Bundle::class.java
                    )
                    sendMethod.invoke(context, intent, null, options)
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            if (!sentWithOptions) {
                context.sendBroadcast(intent)
            }
            xposed.log(Log.INFO, HOOK_TAG, "[BootRestore] Restore broadcast sent in-process (reason=$reason).")
            true
        } catch (t: Throwable) {
            xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] In-process broadcast failed: ${t.message}")
            false
        }
    }

    /** Fallback: shell out to `am` (only works where system_server may exec system binaries). */
    private fun sendRestoreBroadcastViaShell(routesOnly: Boolean, reason: String) {
        try {
            // An EXPLICIT component (-n) is mandatory here: a package-only (-p) implicit broadcast
            // is dropped when the target process is not running, which is exactly the boot-time case.
            val cmd = arrayOf(
                "am", "broadcast",
                "-a", ACTION_RESTORE_RULES,
                "-n", RESTORE_RECEIVER,
                "-f", "0x11000020", // FLAG_RECEIVER_FOREGROUND | FLAG_RECEIVER_INCLUDE_BACKGROUND | FLAG_INCLUDE_STOPPED_PACKAGES
                "--ez", "routes_only", routesOnly.toString(),
                "--es", EXTRA_RESTORE_REASON, reason
            )
            val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val output = StringBuilder()
            val drain = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> synchronized(output) { output.appendLine(line) } }
                    }
                }
            }
            drain.isDaemon = true
            drain.start()
            val finished = proc.waitFor(10, TimeUnit.SECONDS)
            if (finished) {
                drain.join(500)
                val tail = synchronized(output) { output.toString().trim().takeLast(200) }
                xposed.log(Log.INFO, HOOK_TAG, "[BootRestore] Broadcast dispatched (rc=${proc.exitValue()}): $tail")
            } else {
                proc.destroyForcibly()
                xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] am broadcast timed out after 10s; aborting.")
            }
        } catch (t: Throwable) {
            xposed.log(Log.WARN, HOOK_TAG, "[BootRestore] Failed to dispatch restore broadcast: ${t.message}")
        }
    }
}
