package com.multiroute.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.multiroute.adb.AdbTriggerSource
import com.multiroute.adb.WirelessAdbController
import com.multiroute.cellular.DualSimController
import com.multiroute.tile.TileRefreshHelper
import com.multiroute.util.SuHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coalesces overlapping boot/unlock/link-change restore broadcasts so `goAsync()` never queues
 * behind an in-flight restore and duplicate full-boot broadcasts downgrade to a fast link resync.
 */
internal class BootRestoreCoordinator(
    private val nowMs: () -> Long,
    private val minFullRestoreIntervalMs: Long = 3_000L
) {
    enum class RestoreKind { FULL_BOOT, LINK_RESYNC }

    private val mutex = Mutex()

    @Volatile
    private var pendingLinkResync = false

    private var lastFullRestoreCompletedAtMs: Long? = null

    suspend fun runCoalesced(
        kind: RestoreKind,
        runFull: suspend () -> Unit,
        runLinkResync: suspend () -> Unit
    ): Boolean {
        if (!mutex.tryLock()) {
            pendingLinkResync = true
            return false
        }
        try {
            when (kind) {
                RestoreKind.FULL_BOOT -> {
                    val lastCompleted = lastFullRestoreCompletedAtMs
                    if (lastCompleted != null && nowMs() - lastCompleted < minFullRestoreIntervalMs) {
                        runLinkResync()
                    } else {
                        runFull()
                        lastFullRestoreCompletedAtMs = nowMs()
                    }
                }
                RestoreKind.LINK_RESYNC -> runLinkResync()
            }

            if (pendingLinkResync) {
                pendingLinkResync = false
                runLinkResync()
            }
            return true
        } finally {
            mutex.unlock()
        }
    }
}

internal object BootRestoreRunner {
    private const val TAG = "MultiRoute-BootReceiver"
    private val coordinator = BootRestoreCoordinator(nowMs = SystemClock::elapsedRealtime)

    suspend fun execute(context: Context, reason: String?, routesOnly: Boolean): Boolean {
        val appContext = context.applicationContext
        if (reason == BootCompletedReceiver.REASON_WIFI_CONNECTED) {
            if (!routesOnly) {
                val adbResult = WirelessAdbController.handleTrigger(appContext, AdbTriggerSource.WIFI)
                Log.i(TAG, "Wi-Fi wireless ADB trigger completed. Result: $adbResult")
                TileRefreshHelper.requestWirelessAdbTileUpdate(appContext)
            }
            return true
        }
        if (reason == BootCompletedReceiver.REASON_TETHERING_CHANGED) {
            delay(600L)
            runCatching { com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(appContext, force = true) }
            delay(2500L)
            runCatching { com.multiroute.hotspot.HotspotPolicyReconciler.reconcileFromBackground(appContext, force = true) }
            return true
        }

        val runLinkResync: suspend () -> Unit = {
            val success = SuHelper.syncAllRouteRules(appContext)
            Log.i(TAG, "Link-changed route resync completed. Result: $success")
            TileRefreshHelper.requestRoutingTileUpdate(appContext)
            if (com.multiroute.data.RouteConfigProvider.isSecondaryCellularAutoStartEnabled(appContext)) {
                runCatching {
                    DualSimController.autoStartIfEnabled(
                        appContext,
                        maxAttempts = 1,
                        retryDelayMs = 0L,
                        waitForNetworkPolls = 0,
                        waitPollDelayMs = 0L
                    )
                }.onFailure {
                    Log.w(TAG, "Link-changed secondary cellular recovery failed: ${it.message}")
                }
            }
        }

        if (reason == BootCompletedReceiver.REASON_LINK_CHANGED) {
            val ran = coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.LINK_RESYNC,
                runFull = {},
                runLinkResync = runLinkResync
            )
            if (!ran) {
                Log.i(TAG, "Link-changed resync coalesced into in-flight restore")
            }
            return true
        }

        val runFull: suspend () -> Unit = {
            // Only non-Wi-Fi wakeups (boot/upgrade/unlock) need to push current trigger config
            // back to system_server; Wi-Fi wakeups originate from system_server itself and
            // echoing ACTION_ADB_TRIGGER_CHANGED there would risk churning trigger state.
            WirelessAdbController.publishTriggerSync(appContext)
            runCatching { SuHelper.syncMultiVpnConfig(appContext) }
            runCatching { SuHelper.syncVpnHideConfig(appContext) }

            if (!routesOnly) {
                coroutineScope {
                    val simDeferred = async {
                        runCatching {
                            DualSimController.syncBootAutoStartScript(appContext)
                            DualSimController.autoStartIfEnabled(
                                appContext,
                                maxAttempts = 1,
                                retryDelayMs = 0L,
                                waitForNetworkPolls = 0,
                                waitPollDelayMs = 0L
                            )
                        }.onFailure {
                            Log.w(TAG, "Secondary cellular boot auto-start failed: ${it.message}", it)
                        }.getOrDefault(false)
                    }
                    val adbDeferred = async {
                        val trigger = if (reason == BootCompletedReceiver.REASON_USER_UNLOCKED) {
                            AdbTriggerSource.UNLOCK
                        } else {
                            AdbTriggerSource.BOOT
                        }
                        val adbResult = WirelessAdbController.handleTrigger(appContext, trigger)
                        Log.i(TAG, "Wireless ADB trigger ($trigger) completed. Result: $adbResult")
                        adbResult
                    }
                    simDeferred.await()
                    adbDeferred.await()
                }
            }

            // RouteSyncCoordinator.syncAllRouteRules already reconciles hotspot policies with the
            // live runtimeChannels snapshot, so we don't duplicate a second forced reconcile here.
            val success = SuHelper.syncAllRouteRules(appContext)
            Log.i(TAG, "Boot route rules sync completed. Result: $success")

            if (!routesOnly &&
                !com.multiroute.data.RouteConfigProvider.isDualWifiDisabled(appContext) &&
                com.multiroute.data.RouteConfigProvider.isDualWifiAutoReconnectEnabled(appContext)
            ) {
                com.multiroute.wifi.DualWifiManager.autoReconnectSecondary(appContext)
            }
            TileRefreshHelper.requestAllTilesUpdate(appContext)
            com.multiroute.service.TrafficSnapshotScheduler.syncSchedule(appContext)
        }

        val ran = coordinator.runCoalesced(
            kind = BootRestoreCoordinator.RestoreKind.FULL_BOOT,
            runFull = runFull,
            runLinkResync = runLinkResync
        )
        if (!ran) {
            Log.i(TAG, "Restore broadcast coalesced into in-flight restore")
        }
        return true
    }
}

/**
 * BroadcastReceiver triggered upon device boot, app upgrade, unlock, Wi-Fi transition, link
 * settlement, or module recovery signal. Restores Linux kernel policy routing rules and coordinates
 * wireless ADB triggers without relying on OEM-throttled JobScheduler jobs.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_SHUTDOWN) {
            val pendingResult = goAsync()
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) {
                        com.multiroute.data.TrafficSnapshotCollector.captureAndPersist(appContext)
                    } ?: Log.w(TAG, "Shutdown snapshot timed out after ${SHUTDOWN_TIMEOUT_MS}ms")
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != ACTION_RESTORE_RULES
        ) {
            return
        }

        val reason = intent.getStringExtra(EXTRA_RESTORE_REASON)
        val routesOnly = intent.getBooleanExtra("routes_only", false)
        Log.i(TAG, "Received restore broadcast: $action (reason=${reason ?: "boot"}, routesOnly=$routesOnly)")

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(BROADCAST_TIMEOUT_MS) {
                    BootRestoreRunner.execute(appContext, reason, routesOnly)
                } ?: Log.w(TAG, "Restore broadcast timed out after ${BROADCAST_TIMEOUT_MS}ms (reason=${reason ?: "boot"})")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed during boot/trigger restoration: ${t.message}", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MultiRoute-BootReceiver"
        private const val SHUTDOWN_TIMEOUT_MS = 8_000L
        private const val BROADCAST_TIMEOUT_MS = 8_500L
        const val ACTION_RESTORE_RULES = "com.multiroute.ACTION_RESTORE_RULES"
        const val EXTRA_RESTORE_REASON = "restore_reason"
        const val REASON_BOOT = "boot"
        const val REASON_USER_UNLOCKED = "user_unlocked"
        const val REASON_WIFI_CONNECTED = "wifi_connected"
        const val REASON_TETHERING_CHANGED = "tethering_changed"
        const val REASON_LINK_CHANGED = "link_changed"
    }
}
