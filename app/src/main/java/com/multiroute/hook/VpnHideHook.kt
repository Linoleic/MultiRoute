@file:Suppress("DEPRECATION")

package com.multiroute.hook

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.net.NetworkRequest
import android.os.Binder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.SparseArray
import com.multiroute.BuildConfig
import com.multiroute.util.RouteRuleBuilder
import io.github.libxposed.api.XposedModule
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-injection per-app Android VPN hiding in `system_server`'s `ConnectivityService`.
 *
 * Masks VPN traits in `NetworkCapabilities`, `LinkProperties`, `NetworkCallback`, `NetworkInfo`,
 * `getAllNetworks()`, and `getProxyForNetwork()` strictly for opt-in app UIDs while keeping all
 * `NetworkAgentInfo` objects and kernel routing intact.
 */
internal class VpnHideHook(
    private val xposed: XposedModule,
    private val onHooksInstalled: (source: String) -> Unit = {}
) {
    companion object {
        private const val CONFIG_CHECK_INTERVAL_MS = 1500L
        @Suppress("DEPRECATION")
        private const val LEGACY_TYPE_VPN = ConnectivityManager.TYPE_VPN
    }

    @Volatile
    var isInstalled: Boolean = false
        private set

    @Volatile
    var hookCount: Int = 0
        private set

    private val installLock = Any()
    private val configLock = Any()
    private var cachedConfig = VpnHidePolicy.VpnHideConfig()
    private var lastConfigCheckMs = -CONFIG_CHECK_INTERVAL_MS
    private var cachedLastModified = -1L
    private var cachedLength = -1L
    private val uidHideCache = ConcurrentHashMap<Int, Boolean>()

    private val inHook = ThreadLocal<Boolean>()
    private val networkAgentRegistry = NetworkAgentRegistry()

    private val allFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val fieldByNameCache = ConcurrentHashMap<String, Field?>()
    private val methodByKeyCache = ConcurrentHashMap<String, Method?>()

    @Volatile
    private var installedCsClass: Class<*>? = null

    fun reloadConfig() {
        synchronized(configLock) {
            lastConfigCheckMs = -CONFIG_CHECK_INTERVAL_MS
            cachedLastModified = -1L
            cachedLength = -1L
            uidHideCache.clear()
        }
    }

    fun install(loader: ClassLoader) {
        val csClass = HookPolicyHelpers.CS_CLASS_CANDIDATES.firstNotNullOfOrNull { name ->
            runCatching { Class.forName(name, false, loader) }.getOrNull()
        } ?: return
        installOnClass(csClass)
    }

    private fun installOnClass(csClass: Class<*>) {
        synchronized(installLock) {
            if (isInstalled || installedCsClass == csClass) return
            var installed = 0

            if (hookSanitizeNetworkCapabilities(csClass)) installed++
            if (hookRestrictLinkProperties(csClass)) installed++
            if (hookCallCallbackForRequest(csClass)) installed++
            if (hookGetNetworkInfo(csClass)) installed++
            if (hookGetAllNetworkInfo(csClass)) installed++
            if (hookGetFilteredNetworkInfo(csClass)) installed++
            if (hookGetAllNetworks(csClass)) installed++
            if (hookGetProxyForNetwork(csClass)) installed++

            if (installed > 0) {
                installedCsClass = csClass
                isInstalled = true
                hookCount = installed
                xposed.log(Log.INFO, HOOK_TAG, "[VpnHide] Installed $installed ConnectivityService hooks on ${csClass.name}")
                onHooksInstalled("VpnHideHook")
            } else {
                xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] No hooks could be installed on ${csClass.name}")
            }
        }
    }

    private fun hookSanitizeNetworkCapabilities(csClass: Class<*>): Boolean {
        val methods = csClass.declaredMethods.filter { method ->
            method.name == "createWithSensitiveInfoSanitizedIfNecessaryWhenParceled" &&
                method.parameterTypes.isNotEmpty() &&
                method.parameterTypes[0] == NetworkCapabilities::class.java
        }
        if (methods.isEmpty()) return false

        var hookedAny = false
        for (method in methods) {
            val intIndices = method.parameterTypes.withIndex()
                .filter { it.value == Int::class.javaPrimitiveType }
                .map { it.index }
            if (intIndices.size < 2) continue
            val uidIdx = intIndices[1]

            val ok = runCatching {
                deoptimizeCallers(
                    csClass,
                    "callCallbackForRequest",
                    "getDefaultNetworkCapabilitiesForUser",
                    "getNetworkCapabilities",
                    "getRedactedNetworkCapabilitiesForPackage"
                )
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    if (inHook.get() == true) return@intercept chain.proceed()
                    val cs = chain.thisObject ?: return@intercept chain.proceed()
                    val nc = chain.args.getOrNull(0) as? NetworkCapabilities
                        ?: return@intercept chain.proceed()
                    val uid = chain.args.getOrNull(uidIdx) as? Int
                        ?: return@intercept chain.proceed()

                    if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !shouldHideUid(cs, uid)) {
                        return@intercept chain.proceed()
                    }

                    val replaced = runCatching {
                        withInHook {
                            val underlying = findUnderlyingPhysicalAgent(cs, null, nc)
                            val underlyingNc = underlying?.let { agentNetworkCapabilities(it) }
                            if (underlyingNc != null) {
                                val argsCopy = Array<Any?>(chain.args.size) { i ->
                                    if (i == 0) underlyingNc else chain.args[i]
                                }
                                chain.proceed(argsCopy) as? NetworkCapabilities
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                    if (replaced != null) return@intercept replaced

                    val original = chain.proceed() as? NetworkCapabilities ?: return@intercept null
                    runCatching { scrubVpnCapabilitiesCopy(original) }.getOrDefault(original)
                }
                true
            }.getOrElse { t ->
                xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook ${method.name}: ${t.message}")
                false
            }
            if (ok) hookedAny = true
        }
        return hookedAny
    }

    private fun hookRestrictLinkProperties(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "linkPropertiesRestrictedForCallerPermissions" &&
                method.parameterTypes.size >= 3 &&
                method.parameterTypes[0] == LinkProperties::class.java &&
                method.parameterTypes[1] == Int::class.javaPrimitiveType &&
                method.parameterTypes[2] == Int::class.javaPrimitiveType
        } ?: return false

        return runCatching {
            deoptimizeCallers(
                csClass,
                "callCallbackForRequest",
                "getActiveLinkProperties",
                "getLinkProperties",
                "getLinkPropertiesForType",
                "getRedactedLinkPropertiesForPackage"
            )
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                if (inHook.get() == true) return@intercept chain.proceed()
                val cs = chain.thisObject ?: return@intercept chain.proceed()
                val lp = chain.args.getOrNull(0) as? LinkProperties
                    ?: return@intercept chain.proceed()
                val uid = chain.args.getOrNull(2) as? Int
                    ?: return@intercept chain.proceed()

                if (!shouldHideUid(cs, uid)) return@intercept chain.proceed()

                val vpnAgent = runCatching {
                    withInHook { findVpnAgentForLinkProperties(cs, lp) }
                }.getOrNull()
                if (vpnAgent == null && !RouteRuleBuilder.isTunnelInterface(lp.interfaceName ?: "")) {
                    return@intercept chain.proceed()
                }

                val physicalLp = runCatching {
                    withInHook {
                        val vpnNc = vpnAgent?.let { agentNetworkCapabilities(it) }
                        val physical = findUnderlyingPhysicalAgent(cs, vpnAgent, vpnNc)
                        physical?.let { agentLinkProperties(it) }
                    }
                }.getOrNull()

                if (physicalLp != null) {
                    val argsCopy = Array<Any?>(chain.args.size) { i ->
                        if (i == 0) physicalLp else chain.args[i]
                    }
                    chain.proceed(argsCopy)
                } else {
                    chain.proceed()
                }
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook linkPropertiesRestrictedForCallerPermissions: ${t.message}")
            false
        }
    }

    private fun hookCallCallbackForRequest(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "callCallbackForRequest" &&
                method.parameterTypes.size == 4 &&
                method.parameterTypes[0].name.endsWith("NetworkRequestInfo") &&
                method.parameterTypes[1].name.endsWith("NetworkAgentInfo") &&
                method.parameterTypes[2] == Int::class.javaPrimitiveType &&
                method.parameterTypes[3] == Int::class.javaPrimitiveType
        } ?: return false

        return runCatching {
            deoptimizeCallers(
                csClass,
                "applyNetworkReassignment",
                "notifyNetworkAvailable",
                "notifyNetworkCallbacks",
                "processNewlyLostListenRequests",
                "maybeNotifyNetworkBlocked",
                "handleRegisterNetworkOffer",
                "handleReleaseNetworkRequest",
                "handleTimedOutNetworkRequest",
                "handleUnregisterNetworkOffer"
            )
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                if (inHook.get() == true) return@intercept chain.proceed()
                val cs = chain.thisObject ?: return@intercept chain.proceed()
                val nri = chain.args.getOrNull(0) ?: return@intercept chain.proceed()
                val nai = chain.args.getOrNull(1) ?: return@intercept chain.proceed()

                val suppress = runCatching {
                    withInHook {
                        val nc = agentNetworkCapabilities(nai) ?: return@withInHook false
                        if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@withInHook false

                        val uid = (findField(nri.javaClass, "mUid")?.get(nri) as? Int)
                            ?: return@withInHook false
                        if (!shouldHideUid(cs, uid)) return@withInHook false

                        val defaultRequests = findField(cs.javaClass, "mDefaultNetworkRequests")?.get(cs) as? Set<*>
                        val request = findMethod(nri.javaClass, "getNetworkRequestForCallback")?.invoke(nri) as? NetworkRequest
                            ?: (findField(nri.javaClass, "mActiveRequest")?.get(nri) as? NetworkRequest)
                            ?: ((findField(nri.javaClass, "mRequests")?.get(nri) as? List<*>)?.firstOrNull() as? NetworkRequest)
                        val isDefault = (defaultRequests != null && nri in defaultRequests) ||
                            isDefaultRequest(request)
                        val reqCaps = request?.let { requestCapabilities(it) }
                        val reqHasVpn = reqCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        val reqHasNotVpn = reqCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) != false
                        VpnHidePolicy.shouldSuppressVpnCallback(
                            isDefaultRequest = isDefault,
                            requestHasVpnTransport = reqHasVpn,
                            requestHasNotVpnCapability = reqHasNotVpn
                        )
                    }
                }.getOrDefault(false)

                if (suppress) null else chain.proceed()
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook callCallbackForRequest: ${t.message}")
            false
        }
    }

    private fun hookGetNetworkInfo(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "getNetworkInfo" &&
                method.parameterTypes.size == 1 &&
                method.parameterTypes[0] == Int::class.javaPrimitiveType
        } ?: return false

        return runCatching {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                if (inHook.get() == true) return@intercept chain.proceed()
                val cs = chain.thisObject ?: return@intercept chain.proceed()
                val type = chain.args.getOrNull(0) as? Int ?: return@intercept chain.proceed()
                if (type == LEGACY_TYPE_VPN && shouldHideUid(cs, Binder.getCallingUid())) {
                    return@intercept null
                }
                chain.proceed()
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook getNetworkInfo: ${t.message}")
            false
        }
    }

    private fun hookGetAllNetworkInfo(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "getAllNetworkInfo" && method.parameterTypes.isEmpty()
        } ?: return false

        return runCatching {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                val result = chain.proceed()
                if (inHook.get() == true) return@intercept result
                val cs = chain.thisObject ?: return@intercept result
                @Suppress("UNCHECKED_CAST")
                val infos = result as? Array<NetworkInfo> ?: return@intercept result
                if (!shouldHideUid(cs, Binder.getCallingUid())) return@intercept result

                @Suppress("DEPRECATION")
                infos.filter { it.type != LEGACY_TYPE_VPN }.toTypedArray()
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook getAllNetworkInfo: ${t.message}")
            false
        }
    }

    private fun hookGetFilteredNetworkInfo(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "getFilteredNetworkInfo" &&
                method.parameterTypes.size == 3 &&
                method.parameterTypes[0].name.endsWith("NetworkAgentInfo") &&
                method.parameterTypes[1] == Int::class.javaPrimitiveType &&
                method.parameterTypes[2] == Boolean::class.javaPrimitiveType
        } ?: return false

        return runCatching {
            deoptimizeCallers(
                csClass,
                "getActiveNetworkInfo",
                "getActiveNetworkInfoForUid",
                "getFilteredNetworkInfoForType",
                "getNetworkInfo",
                "getNetworkInfoForUid"
            )
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                if (inHook.get() == true) return@intercept chain.proceed()
                val cs = chain.thisObject ?: return@intercept chain.proceed()
                val nai = chain.args.getOrNull(0) ?: return@intercept chain.proceed()
                val uid = chain.args.getOrNull(1) as? Int ?: return@intercept chain.proceed()
                if (!shouldHideUid(cs, uid)) return@intercept chain.proceed()

                val physicalAgent = runCatching {
                    withInHook {
                        val nc = agentNetworkCapabilities(nai)
                        if (nc?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                            findUnderlyingPhysicalAgent(cs, nai, nc)
                        } else {
                            null
                        }
                    }
                }.getOrNull()

                if (physicalAgent != null) {
                    val argsCopy = Array<Any?>(chain.args.size) { i ->
                        if (i == 0) physicalAgent else chain.args[i]
                    }
                    chain.proceed(argsCopy)
                } else {
                    chain.proceed()
                }
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook getFilteredNetworkInfo: ${t.message}")
            false
        }
    }

    private fun hookGetAllNetworks(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "getAllNetworks" && method.parameterTypes.isEmpty()
        } ?: return false

        return runCatching {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                val result = chain.proceed()
                if (inHook.get() == true) return@intercept result
                val cs = chain.thisObject ?: return@intercept result
                @Suppress("UNCHECKED_CAST")
                val networks = result as? Array<Network> ?: return@intercept result
                val callingUid = Binder.getCallingUid()
                if (!shouldHideUid(cs, callingUid)) return@intercept result

                runCatching {
                    withInHook {
                        val agents = allAgents(cs)
                        val vpnAgents = agents.filter {
                            agentNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        }
                        if (vpnAgents.isEmpty()) return@withInHook networks

                        val vpnNetIds = vpnAgents.mapNotNull { agentNetwork(it)?.let(::networkNetId) }.toSet()
                        val activeNet = resolveActiveNetworkForUid(cs, callingUid)
                        val activeNetId = activeNet?.let(::networkNetId)
                        val underlyingNetIds = if (activeNetId != null && activeNetId in vpnNetIds) {
                            val activeVpnAgent = vpnAgents.firstOrNull {
                                agentNetwork(it)?.let(::networkNetId) == activeNetId
                            }
                            val activeVpnNc = activeVpnAgent?.let { agentNetworkCapabilities(it) }
                            val collected = activeVpnAgent
                                ?.let { collectUnderlyingNetIds(it, activeVpnNc) }
                                .orEmpty()
                                .filterNot { it in vpnNetIds }
                                .toSet()
                            if (collected.isNotEmpty()) {
                                collected
                            } else {
                                val fallbackNetId = findUnderlyingPhysicalAgent(cs, activeVpnAgent, activeVpnNc)
                                    ?.let { agentNetwork(it) }
                                    ?.let(::networkNetId)
                                if (fallbackNetId != null) setOf(fallbackNetId) else emptySet()
                            }
                        } else {
                            emptySet()
                        }

                        val byNetId = networks.mapNotNull { net ->
                            networkNetId(net)?.let { it to net }
                        }.toMap()
                        val filteredIds = VpnHidePolicy.filterAllNetworkIds(
                            allNetIds = networks.mapNotNull(::networkNetId),
                            vpnNetIds = vpnNetIds,
                            activeNetId = activeNetId,
                            underlyingNetIds = underlyingNetIds
                        )
                        filteredIds.mapNotNull { byNetId[it] }.toTypedArray()
                    }
                }.getOrDefault(networks)
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook getAllNetworks: ${t.message}")
            false
        }
    }

    private fun hookGetProxyForNetwork(csClass: Class<*>): Boolean {
        val method = csClass.declaredMethods.firstOrNull { method ->
            method.name == "getProxyForNetwork" &&
                method.parameterTypes.size == 1 &&
                method.parameterTypes[0] == Network::class.java
        } ?: return false

        return runCatching {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method).intercept { chain ->
                if (inHook.get() == true) return@intercept chain.proceed()
                val cs = chain.thisObject ?: return@intercept chain.proceed()
                val callingUid = Binder.getCallingUid()
                if (!shouldHideUid(cs, callingUid)) return@intercept chain.proceed()

                val targetNet = chain.args.getOrNull(0) as? Network
                val overrideResult = runCatching {
                    withInHook {
                        val net = targetNet ?: resolveActiveNetworkForUid(cs, callingUid) ?: return@withInHook null
                        val netId = networkNetId(net) ?: return@withInHook null
                        val vpnAgent = allAgents(cs).firstOrNull { agent ->
                            agentNetwork(agent)?.let(::networkNetId) == netId &&
                                agentNetworkCapabilities(agent)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        } ?: return@withInHook null
                        val physical = findUnderlyingPhysicalAgent(cs, vpnAgent, agentNetworkCapabilities(vpnAgent))
                        true to physical?.let { agentNetwork(it) }
                    }
                }.getOrNull() ?: return@intercept chain.proceed()

                val physicalNet = overrideResult.second
                if (physicalNet == null) {
                    null
                } else {
                    chain.proceed(arrayOf<Any>(physicalNet))
                }
            }
            true
        }.getOrElse { t ->
            xposed.log(Log.WARN, HOOK_TAG, "[VpnHide] Failed to hook getProxyForNetwork: ${t.message}")
            false
        }
    }

    private fun deoptimizeCallers(csClass: Class<*>, vararg methodNames: String) {
        val targets = methodNames.toSet()
        for (candidate in csClass.declaredMethods) {
            if (candidate.name in targets) {
                runCatching { xposed.deoptimize(candidate) }
            }
        }
    }

    private inline fun <T> withInHook(block: () -> T): T {
        inHook.set(true)
        return try {
            block()
        } finally {
            inHook.set(false)
        }
    }

    private fun shouldHideUid(cs: Any, uid: Int): Boolean {
        if (!VpnHidePolicy.isAppUid(uid)) return false
        val config = loadConfigIfNeeded()
        if (!config.enabled || (config.packages.isEmpty() && config.uids.isEmpty())) {
            return false
        }
        val vpnOwners = activeVpnOwnerUids(cs)
        if (uid in vpnOwners) return false

        uidHideCache[uid]?.let { return it }

        val computed = VpnHidePolicy.shouldHideForUid(
            config = config,
            uid = uid,
            selfPackage = BuildConfig.APPLICATION_ID,
            vpnOwnerUids = vpnOwners
        ) {
            SystemServerEnv.systemContext()?.packageManager?.let { pm ->
                runCatching { pm.getPackagesForUid(uid) }.getOrNull()
            }
        }
        uidHideCache[uid] = computed
        return computed
    }

    private fun loadConfigIfNeeded(): VpnHidePolicy.VpnHideConfig {
        val now = SystemClock.elapsedRealtime()
        if (now - lastConfigCheckMs < CONFIG_CHECK_INTERVAL_MS) {
            return cachedConfig
        }
        synchronized(configLock) {
            val lockedNow = SystemClock.elapsedRealtime()
            if (lockedNow - lastConfigCheckMs < CONFIG_CHECK_INTERVAL_MS) {
                return cachedConfig
            }
            lastConfigCheckMs = lockedNow
            val file = File(VpnHidePolicy.CONFIG_PATH)
            val mtime = if (file.exists()) file.lastModified() else -1L
            val len = if (file.exists()) file.length() else -1L
            if (mtime != cachedLastModified || len != cachedLength) {
                cachedConfig = if (file.exists()) {
                    runCatching { VpnHidePolicy.parseConfig(file.readText()) }
                        .getOrDefault(VpnHidePolicy.VpnHideConfig())
                } else {
                    VpnHidePolicy.VpnHideConfig()
                }
                cachedLastModified = mtime
                cachedLength = len
                uidHideCache.clear()
            }
            return cachedConfig
        }
    }

    private fun allAgents(cs: Any): List<Any> =
        networkAgentRegistry.agents(cs) { registry ->
            if (registry is SparseArray<*>) {
                synchronized(registry) {
                    (0 until registry.size()).mapNotNull { registry.valueAt(it) }
                }
            } else {
                emptyList()
            }
        }

    private fun activeVpnOwnerUids(cs: Any): Set<Int> {
        val owners = HashSet<Int>()
        for (nai in allAgents(cs)) {
            val nc = agentNetworkCapabilities(nai) ?: continue
            if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (Build.VERSION.SDK_INT >= 30) {
                val ownerUid = runCatching { nc.ownerUid }.getOrDefault(-1)
                if (ownerUid > 0) owners.add(ownerUid)
            }
        }
        return owners
    }

    private fun findVpnAgentForLinkProperties(cs: Any, lp: LinkProperties): Any? {
        val targetIface = lp.interfaceName
        for (nai in allAgents(cs)) {
            val nc = agentNetworkCapabilities(nai) ?: continue
            if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val agentLp = agentLinkProperties(nai) ?: continue
            if (agentLp === lp || (!targetIface.isNullOrBlank() && targetIface == agentLp.interfaceName)) {
                return nai
            }
        }
        return null
    }

    private fun findUnderlyingPhysicalAgent(
        cs: Any,
        vpnNai: Any?,
        vpnNc: NetworkCapabilities?
    ): Any? {
        val agents = allAgents(cs)
        val byNetId = HashMap<Int, Any>()
        for (nai in agents) {
            val net = agentNetwork(nai) ?: continue
            val netId = networkNetId(net) ?: continue
            byNetId[netId] = nai
        }

        val underlyingIds = collectUnderlyingNetIds(vpnNai, vpnNc)
        for (netId in underlyingIds) {
            val candidate = byNetId[netId] ?: continue
            val nc = agentNetworkCapabilities(candidate) ?: continue
            if (!nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return candidate
            }
        }

        // Fallback: pick the best non-VPN Internet network available on the system.
        return agents.asSequence()
            .mapNotNull { nai ->
                val nc = agentNetworkCapabilities(nai) ?: return@mapNotNull null
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
                if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)) return@mapNotNull null
                val score =
                    (if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 100 else 0) +
                        when {
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 30
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 20
                            nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 10
                            else -> 0
                        }
                nai to score
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun collectUnderlyingNetIds(nai: Any?, nc: NetworkCapabilities?): Set<Int> {
        val ids = LinkedHashSet<Int>()
        fun addAll(raw: Any?) {
            when (raw) {
                is Collection<*> -> raw.forEach { elem ->
                    (elem as? Network)?.let(::networkNetId)?.let(ids::add)
                }
                is Array<*> -> raw.forEach { elem ->
                    (elem as? Network)?.let(::networkNetId)?.let(ids::add)
                }
            }
        }
        if (nc != null) {
            addAll(runCatching { findMethod(nc.javaClass, "getUnderlyingNetworks")?.invoke(nc) }.getOrNull())
        }
        if (ids.isEmpty() && nai != null) {
            addAll(runCatching { findField(nai.javaClass, "declaredUnderlyingNetworks")?.get(nai) }.getOrNull())
        }
        return ids
    }

    private fun scrubVpnCapabilitiesCopy(source: NetworkCapabilities): NetworkCapabilities {
        val copy = NetworkCapabilities(source)
        val intType = Int::class.javaPrimitiveType!!
        runCatching {
            findMethod(NetworkCapabilities::class.java, "removeTransportType", intType)
                ?.invoke(copy, NetworkCapabilities.TRANSPORT_VPN)
        }
        val hasAnyPhysical =
            copy.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                copy.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                copy.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!hasAnyPhysical) {
            runCatching {
                findMethod(NetworkCapabilities::class.java, "addTransportType", intType)
                    ?.invoke(copy, NetworkCapabilities.TRANSPORT_WIFI)
            }
        }
        runCatching {
            findMethod(NetworkCapabilities::class.java, "addCapability", intType)
                ?.invoke(copy, NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }
        runCatching {
            NetworkCapabilities::class.java.methods
                .firstOrNull { it.name == "setTransportInfo" && it.parameterTypes.size == 1 }
                ?.invoke(copy, null)
        }
        runCatching {
            NetworkCapabilities::class.java.methods
                .firstOrNull { it.name == "setUnderlyingNetworks" && it.parameterTypes.size == 1 }
                ?.invoke(copy, null)
        }
        return copy
    }

    private fun resolveActiveNetworkForUid(cs: Any, uid: Int): Network? =
        runCatching {
            val method = findMethod(
                cs.javaClass,
                "getActiveNetworkForUidInternal",
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!
            )
            method?.invoke(cs, uid, false) as? Network
        }.getOrNull()

    private fun isDefaultRequest(request: NetworkRequest?): Boolean {
        if (request == null) return false
        val typeObj = runCatching {
            findField(request.javaClass, "type")?.get(request)
                ?: findMethod(request.javaClass, "getType")?.invoke(request)
        }.getOrNull() ?: return false
        return typeObj.toString().contains("DEFAULT", ignoreCase = true)
    }

    private fun requestCapabilities(request: NetworkRequest): NetworkCapabilities? =
        runCatching {
            (findField(request.javaClass, "networkCapabilities")?.get(request) as? NetworkCapabilities)
                ?: (findMethod(request.javaClass, "getNetworkCapabilities")?.invoke(request) as? NetworkCapabilities)
        }.getOrNull()

    private fun agentNetwork(nai: Any): Network? =
        findField(nai.javaClass, "network")?.get(nai) as? Network
            ?: getAllFields(nai.javaClass).firstOrNull { it.type == Network::class.java }
                ?.apply { isAccessible = true }?.get(nai) as? Network

    private fun agentNetworkCapabilities(nai: Any): NetworkCapabilities? =
        findField(nai.javaClass, "networkCapabilities")?.get(nai) as? NetworkCapabilities
            ?: getAllFields(nai.javaClass).firstOrNull { it.type == NetworkCapabilities::class.java }
                ?.apply { isAccessible = true }?.get(nai) as? NetworkCapabilities

    private fun agentLinkProperties(nai: Any): LinkProperties? =
        findField(nai.javaClass, "linkProperties")?.get(nai) as? LinkProperties
            ?: getAllFields(nai.javaClass).firstOrNull { it.type == LinkProperties::class.java }
                ?.apply { isAccessible = true }?.get(nai) as? LinkProperties

    private fun networkNetId(network: Network): Int? =
        runCatching {
            (findField(Network::class.java, "netId")?.get(network) as? Int)
                ?: (findMethod(Network::class.java, "getNetId")?.invoke(network) as? Int)
        }.getOrNull()

    private fun getAllFields(clazz: Class<*>): List<Field> =
        allFieldsCache.getOrPut(clazz) {
            val fields = mutableListOf<Field>()
            var current: Class<*>? = clazz
            while (current != null && current != Any::class.java) {
                fields.addAll(current.declaredFields)
                current = current.superclass
            }
            fields
        }

    private fun findField(clazz: Class<*>, name: String): Field? =
        fieldByNameCache.getOrPut("${clazz.name}#$name") {
            getAllFields(clazz).firstOrNull { it.name == name }?.apply { isAccessible = true }
        }

    private fun findMethod(clazz: Class<*>, name: String, vararg params: Class<*>): Method? {
        val key = "${clazz.name}#$name(${params.joinToString(",") { it.name }})"
        return methodByKeyCache.getOrPut(key) {
            generateSequence<Class<*>>(clazz) { it.superclass }
                .mapNotNull { cur ->
                    runCatching { cur.getDeclaredMethod(name, *params) }.getOrNull()
                }
                .firstOrNull()
                ?.apply { isAccessible = true }
        }
    }
}
