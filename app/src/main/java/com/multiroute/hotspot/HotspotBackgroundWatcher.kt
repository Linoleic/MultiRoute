package com.multiroute.hotspot

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches system tethering & SoftAP state broadcasts as well as VPN network transitions so
 * hotspot policies (VPN share, kill-switch, per-client block/split, AP isolation, stats, TTL)
 * reconcile automatically even when tethering or VPN is toggled outside MultiRoute.
 */
internal object HotspotBackgroundWatcher {

    private const val TAG = "HotspotBgWatcher"
    private const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
    private const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"

    private val registered = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vpnInterfaces = ConcurrentHashMap<Network, String>()
    private val vpnRouteSignatures = ConcurrentHashMap<Network, String>()

    private fun routeSignature(network: Network, properties: LinkProperties): String {
        val iface = properties.interfaceName
        val ifIndex = iface?.let {
            runCatching { java.net.NetworkInterface.getByName(it)?.index ?: -1 }.getOrDefault(-1)
        } ?: -1
        return com.multiroute.hook.HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = network.networkHandle,
            interfaceName = iface,
            ifIndex = ifIndex,
            linkAddresses = properties.linkAddresses.map { it.toString() },
            routes = properties.routes.map { it.toString() },
            dnsServers = properties.dnsServers.mapNotNull { it.hostAddress }
        )
    }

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
            return
        }

        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching
            val vpnRequest = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .build()
            cm.registerNetworkCallback(
                vpnRequest,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val lp = runCatching { cm.getLinkProperties(network) }.getOrNull()
                        val iface = lp?.interfaceName
                        if (lp != null) {
                            vpnRouteSignatures[network] = routeSignature(network, lp)
                        }
                        if (iface != null) {
                            vpnInterfaces[network] = iface
                        }
                        scheduleReconcile(appContext)
                    }

                    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                        val current = linkProperties.interfaceName
                        val previous = if (current == null) vpnInterfaces.remove(network) else vpnInterfaces.put(network, current)
                        val sig = routeSignature(network, linkProperties)
                        val prevSig = vpnRouteSignatures.put(network, sig)
                        if (previous != current || prevSig != sig) {
                            scheduleReconcile(appContext)
                        }
                    }

                    override fun onLost(network: Network) {
                        vpnInterfaces.remove(network)
                        vpnRouteSignatures.remove(network)
                        scheduleReconcile(appContext)
                    }
                }
            )
        }.onFailure { t ->
            Log.w(TAG, "Failed to register VPN watcher for hotspot: ${t.message}")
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
