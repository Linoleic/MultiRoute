package com.multiroute.hotspot

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches system tethering & SoftAP state broadcasts so hotspot policies (VPN share,
 * per-client block/split, AP isolation, stats, TTL) reconcile automatically even when
 * tethering is toggled outside MultiRoute.
 */
internal object HotspotBackgroundWatcher {

    private const val TAG = "HotspotBgWatcher"
    private const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
    private const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"

    private val registered = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var pendingJob: Job? = null

    fun register(application: Application) {
        if (!registered.compareAndSet(false, true)) return
        val appContext = application.applicationContext
        val filter = IntentFilter().apply {
            addAction(ACTION_TETHER_STATE_CHANGED)
            addAction(ACTION_WIFI_AP_STATE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                scheduleReconcile(appContext)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { t ->
            registered.set(false)
            Log.w(TAG, "Failed to register hotspot background watcher: ${t.message}")
        }
    }

    private fun scheduleReconcile(appContext: Context) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(600L)
            runCatching { HotspotPolicyReconciler.reconcileFromBackground(appContext, force = true) }
            delay(2500L)
            runCatching { HotspotPolicyReconciler.reconcileFromBackground(appContext, force = true) }
        }
    }
}
