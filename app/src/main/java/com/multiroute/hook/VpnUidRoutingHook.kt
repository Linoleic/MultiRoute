package com.multiroute.hook

import android.content.Context
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.util.Range
import com.multiroute.util.RouteRuleBuilder
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/**
 * Adjusts active VpnService UID ranges: injects explicitly VPN-routed clone-profile UIDs and
 * subtracts UIDs explicitly assigned to other (non-VPN) channels.
 */
internal class VpnUidRoutingHook(
    private val xposed: XposedModule,
    private val onHooksInstalled: (source: String) -> Unit = {},
    private val isSecondaryVpn: (Any) -> Boolean = { false },
    private val activeVpnOwners: ActiveVpnOwnerRegistry = ActiveVpnOwnerRegistry(),
    private val onVpnLifecycleChanged: (String?) -> Unit = {}
) {
    private class TrackedVpn(val handler: Handler) {
        var overridden = false
    }

    @Volatile
    var isInstalled: Boolean = false
        private set

    @Volatile
    var hookCount: Int = 0
        private set

    private val active = WeakHashMap<Any, TrackedVpn>()
    private val bypassingRangesHook = ThreadLocal<Boolean>()
    private val ruleCacheSnapshot = CachedFileSnapshot(
        path = RouteRuleBuilder.RULE_CACHE_PATH,
        defaultValue = "",
        onError = { logFailure(it) },
        parse = { it }
    )
    private val bootCountCache = BootCountCache()
    @Volatile
    private var platform: Platform? = null

    @Synchronized
    fun install(loader: ClassLoader) {
        if (platform != null) return
        val type = HookPolicyHelpers.resolveVpnClass(loader) ?: return
        try {
            val api = Platform(type)
            val connectMethods = type.declaredMethods.filter {
                it.name == "agentConnect" || it.name == "agentConnectWithToken"
            }
            if (connectMethods.isEmpty()) {
                throw NoSuchMethodException("No agentConnect/agentConnectWithToken on ${type.name}")
            }
            var installedHooks = 0
            for (connect in connectMethods) {
                connect.isAccessible = true
                xposed.deoptimize(connect)
                xposed.hook(connect).intercept { chain ->
                    runCatching {
                        val vpn = chain.thisObject ?: return@runCatching
                        synchronized(active) {
                            active.computeIfAbsent(vpn) { TrackedVpn(Handler(api.looper.get(vpn) as Looper)) }
                        }
                        observeVpnState(vpn, api)
                    }.onFailure { logFailure(it) }
                    val result = chain.proceed()
                    runCatching {
                        val vpn = chain.thisObject ?: return@runCatching
                        val tracked = synchronized(active) {
                            active.computeIfAbsent(vpn) { TrackedVpn(Handler(api.looper.get(vpn) as Looper)) }
                        }
                        val changed = observeVpnState(vpn, api)
                        schedule(vpn, tracked, api)
                        if (changed) {
                            refreshOthers(vpn)
                        }
                        val iface = runCatching { api.iface.get(vpn) as? String }.getOrNull()
                        onVpnLifecycleChanged(iface ?: "vpn:connect")
                    }.onFailure { logFailure(it) }
                    result
                }
                installedHooks++
            }

            api.nativeRanges.isAccessible = true
            xposed.deoptimize(api.nativeRanges)
            xposed.hook(api.nativeRanges).intercept { chain ->
                if (bypassingRangesHook.get() == true) {
                    return@intercept chain.proceed()
                }
                val nativeResult = chain.proceed()
                val vpn = chain.thisObject ?: return@intercept nativeResult
                @Suppress("UNCHECKED_CAST")
                val nativeRanges = nativeResult as? Set<Range<Int>> ?: return@intercept nativeResult
                val tracked = synchronized(active) {
                    active.computeIfAbsent(vpn) { TrackedVpn(Handler(api.looper.get(vpn) as Looper)) }
                }
                val userId = (chain.getArg(0) as? Int) ?: return@intercept nativeResult
                @Suppress("UNCHECKED_CAST")
                val allowed = chain.getArg(1) as? List<*>
                @Suppress("UNCHECKED_CAST")
                val denied = chain.getArg(2) as? List<*>
                runCatching {
                    applyOverridesToRanges(vpn, tracked, api, nativeRanges, userId, allowed, denied)
                }.getOrElse {
                    logFailure(it)
                    nativeResult
                }
            }
            installedHooks++

            for (disconnect in type.declaredMethods.filter { it.name == "agentDisconnect" }) {
                disconnect.isAccessible = true
                xposed.deoptimize(disconnect)
                xposed.hook(disconnect).intercept { chain ->
                    val iface = runCatching {
                        chain.thisObject?.let { api.iface.get(it) as? String }
                    }.getOrNull()
                    val result = chain.proceed()
                    runCatching {
                        chain.thisObject?.let { activeVpnOwners.markInactive(it) }
                        refresh()
                        onVpnLifecycleChanged(iface ?: "vpn:disconnect")
                    }.onFailure { logFailure(it) }
                    result
                }
                installedHooks++
            }

            platform = api
            hookCount = installedHooks
            isInstalled = true
            xposed.log(Log.INFO, HOOK_TAG, "[VpnUid] VPN UID routing hook installed ($installedHooks hooked on ${type.name})")
            onHooksInstalled("VpnUidRoutingHook")
        } catch (t: Throwable) {
            logFailure(t)
        }
    }

    fun refresh() {
        ruleCacheSnapshot.invalidate()
        val api = platform ?: return
        val tracked = synchronized(active) { active.toList() }
        for ((vpn, state) in tracked) schedule(vpn, state, api)
    }

    private fun resolveBootCount(context: Context, published: String?): Int = bootCountCache.resolve(published) {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }

    private fun refreshOthers(exceptVpn: Any) {
        val api = platform ?: return
        val tracked = synchronized(active) { active.toList() }
        for ((vpn, state) in tracked) {
            if (vpn !== exceptVpn) schedule(vpn, state, api)
        }
    }

    private fun observeVpnState(vpn: Any, api: Platform): Boolean {
        val userId = api.userId.getInt(vpn)
        val ownerUid = api.ownerUid.getInt(vpn)
        val iface = api.iface.get(vpn) as? String
        return activeVpnOwners.record(vpn, userId, ownerUid, hasActiveInterface = iface != null)
    }

    private fun schedule(vpn: Any, state: TrackedVpn, api: Platform) {
        state.handler.post {
            runCatching {
                val secondary = isSecondaryVpn(vpn)
                val hasOtherOwners = activeVpnOwners.hasAnyOtherActive(vpn)
                val snap = ruleCacheSnapshot.read()
                if (!snap.exists && !secondary && !hasOtherOwners && !state.overridden) return@runCatching
                synchronized(vpn) { update(vpn, state, api, snap.value, secondary) }
            }.onFailure { logFailure(it) }
        }
    }

    private fun applyOverridesToRanges(
        vpn: Any,
        state: TrackedVpn,
        api: Platform,
        nativeRanges: Set<Range<Int>>,
        userId: Int,
        allowed: List<*>?,
        denied: List<*>?
    ): Set<Range<Int>> {
        if (api.lockdown.getBoolean(vpn) || api.runner.get(vpn) != null) return nativeRanges
        val ownerUid = api.ownerUid.getInt(vpn)
        if (ownerUid < 0) return nativeRanges
        val iface = api.iface.get(vpn) as? String
        activeVpnOwners.record(vpn, userId, ownerUid, hasActiveInterface = iface != null)
        val secondary = isSecondaryVpn(vpn)
        val otherOwners = activeVpnOwners.otherActiveOwnerUids(vpn, userId)
        val snap = ruleCacheSnapshot.read()
        if (!snap.exists && !secondary && otherOwners.isEmpty()) return nativeRanges
        val published = snap.value
        val context = api.context.get(vpn) as Context
        val boot = resolveBootCount(context, published)
        val allRoutes = EffectiveRouteSnapshot.resolve(published, emptyMap(), boot)
        val vpnPackageRoutes = EffectiveRouteSnapshot.parseVpnPackageTargets(published, boot)
        val ownerPackages = context.packageManager.getPackagesForUid(ownerUid)?.toList().orEmpty()
        val partition = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = allRoutes,
            vpnPackageRoutes = vpnPackageRoutes,
            vpnIface = iface,
            vpnOwnerPackages = ownerPackages
        )
        val vpnRouteUids = partition.routeUids
        val excludedUids = partition.excludedUids
        if (vpnRouteUids.isEmpty() && excludedUids.isEmpty() && !state.overridden && !secondary && otherOwners.isEmpty()) {
            return nativeRanges
        }

        val users = context.getSystemService(UserManager::class.java) ?: return nativeRanges
        val nativeIntRanges = nativeRanges.map { it.lower..it.upper }
        val allowedSet = allowed?.mapNotNull { it as? String }?.toSet()
        val deniedSet = denied?.mapNotNull { it as? String }?.toSet().orEmpty()
        val decision = VpnUidRangePolicy.evaluate(
            routeUids = vpnRouteUids,
            excludedUids = excludedUids,
            hostUserId = userId,
            ownerUid = ownerUid,
            allowedPackages = allowedSet,
            deniedPackages = deniedSet,
            nativeRanges = nativeIntRanges,
            oldRanges = nativeIntRanges,
            wasOverridden = state.overridden,
            isCloneUser = { targetUser ->
                val info = api.getUserInfo.invoke(users, targetUser) ?: return@evaluate false
                val parent = api.getProfileParent.invoke(users, targetUser) ?: return@evaluate false
                VpnUidRangePolicy.isEligibleCloneUser(
                    targetUserId = targetUser,
                    hostUserId = userId,
                    userType = api.userType.get(info) as? String,
                    profileParentId = api.profileId.getInt(parent)
                )
            },
            packagesForUid = { uid ->
                context.packageManager.getPackagesForUid(uid)?.toList().orEmpty()
            },
            isSecondaryVpn = secondary,
            otherActiveVpnOwnerUids = otherOwners
        )
        state.overridden = decision.hasOverride
        if (!decision.hasOverride) return nativeRanges
        xposed.log(
            Log.INFO,
            HOOK_TAG,
            "[VpnUid] Adjusted UID ranges inline for ${iface ?: "pending"} (injected=${decision.injectedUids.size}, excluded=${decision.excludedUids.size})"
        )
        return decision.desiredRanges.mapTo(LinkedHashSet(decision.desiredRanges.size)) {
            Range(it.first, it.last)
        }
    }

    private fun update(vpn: Any, state: TrackedVpn, api: Platform, published: String, secondary: Boolean) {
        val agent = api.agent.get(vpn) ?: return
        val iface = api.iface.get(vpn) as? String ?: return
        val config = api.config.get(vpn) ?: return
        val oldCaps = api.caps.get(vpn) as? NetworkCapabilities ?: return
        // Platform-managed VPNs and lockdown retain their native policy.
        if (api.lockdown.getBoolean(vpn) || api.runner.get(vpn) != null) return
        val context = api.context.get(vpn) as Context
        val userId = api.userId.getInt(vpn)
        val ownerUid = api.ownerUid.getInt(vpn)
        if (ownerUid < 0) return
        activeVpnOwners.record(vpn, userId, ownerUid, hasActiveInterface = true)
        val allowed = api.allowed.get(config) as? List<*>
        val denied = api.denied.get(config) as? List<*>
        val boot = resolveBootCount(context, published)
        val allRoutes = EffectiveRouteSnapshot.resolve(published, emptyMap(), boot)
        val vpnPackageRoutes = EffectiveRouteSnapshot.parseVpnPackageTargets(published, boot)
        val ownerPackages = context.packageManager.getPackagesForUid(ownerUid)?.toList().orEmpty()
        val partition = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = allRoutes,
            vpnPackageRoutes = vpnPackageRoutes,
            vpnIface = iface,
            vpnOwnerPackages = ownerPackages
        )
        val vpnRouteUids = partition.routeUids
        val excludedUids = partition.excludedUids
        val otherOwners = activeVpnOwners.otherActiveOwnerUids(vpn, userId)
        if (vpnRouteUids.isEmpty() && excludedUids.isEmpty() && !state.overridden && !secondary && otherOwners.isEmpty()) return

        @Suppress("UNCHECKED_CAST")
        val oldRanges = api.getUids.invoke(oldCaps) as? Set<Range<Int>> ?: return
        bypassingRangesHook.set(true)
        @Suppress("UNCHECKED_CAST")
        val native = try {
            api.nativeRanges.invoke(vpn, userId, allowed, denied) as Set<Range<Int>>
        } finally {
            bypassingRangesHook.set(false)
        }
        val users = context.getSystemService(UserManager::class.java) ?: return
        val allowedSet = allowed?.mapNotNull { it as? String }?.toSet()
        val deniedSet = denied?.mapNotNull { it as? String }?.toSet().orEmpty()
        val decision = VpnUidRangePolicy.evaluate(
            routeUids = vpnRouteUids,
            excludedUids = excludedUids,
            hostUserId = userId,
            ownerUid = ownerUid,
            allowedPackages = allowedSet,
            deniedPackages = deniedSet,
            nativeRanges = native.map { it.lower..it.upper },
            oldRanges = oldRanges.map { it.lower..it.upper },
            wasOverridden = state.overridden,
            isCloneUser = { targetUser ->
                val info = api.getUserInfo.invoke(users, targetUser) ?: return@evaluate false
                val parent = api.getProfileParent.invoke(users, targetUser) ?: return@evaluate false
                VpnUidRangePolicy.isEligibleCloneUser(
                    targetUserId = targetUser,
                    hostUserId = userId,
                    userType = api.userType.get(info) as? String,
                    profileParentId = api.profileId.getInt(parent)
                )
            },
            packagesForUid = { uid ->
                context.packageManager.getPackagesForUid(uid)?.toList().orEmpty()
            },
            isSecondaryVpn = secondary,
            otherActiveVpnOwnerUids = otherOwners
        )
        if (!decision.shouldPublish) {
            state.overridden = decision.hasOverride
            return
        }
        val desired = decision.desiredRanges.mapTo(LinkedHashSet(decision.desiredRanges.size)) {
            Range(it.first, it.last)
        }

        val builder = api.capBuilder.newInstance(oldCaps)
        api.setUids.invoke(builder, desired)
        val newCaps = api.build.invoke(builder) as NetworkCapabilities
        try {
            api.caps.set(vpn, newCaps)
            api.sendCapabilities(vpn, agent, newCaps)
            state.overridden = decision.hasOverride
            xposed.log(
                Log.INFO,
                HOOK_TAG,
                "[VpnUid] Updated UID ranges for $iface (injected=${decision.injectedUids.size}, excluded=${decision.excludedUids.size})"
            )
        } catch (t: Throwable) {
            runCatching {
                api.caps.set(vpn, oldCaps)
                api.sendCapabilities(vpn, agent, oldCaps)
            }.onFailure { logFailure(it) }
            throw t
        }
    }

    private fun logFailure(t: Throwable) {
        xposed.log(Log.WARN, HOOK_TAG, "[VpnUid] VPN range update unavailable: ${t.cause ?: t}")
    }

    private class Platform(type: Class<*>) {
        val agent = type.field("mNetworkAgent")
        val iface = type.field("mInterface")
        val config = type.field("mConfig")
        val caps = type.field("mNetworkCapabilities")
        val lockdown = type.field("mLockdown")
        val runner = type.field("mVpnRunner")
        val context = type.field("mContext")
        val userId = type.field("mUserId")
        val ownerUid = type.field("mOwnerUID")
        val looper = type.field("mLooper")
        val allowed = config.type.field("allowedApplications")
        val denied = config.type.field("disallowedApplications")
        val getUserInfo = UserManager::class.java.method("getUserInfo", Int::class.javaPrimitiveType!!)
        val getProfileParent = UserManager::class.java.method("getProfileParent", Int::class.javaPrimitiveType!!)
        val userType = getUserInfo.returnType.field("userType")
        val profileId = getUserInfo.returnType.field("id")
        val getUids = caps.type.method("getUids")
        val nativeRanges = type.method(
            "createUserAndRestrictedProfilesRanges", Int::class.javaPrimitiveType!!, List::class.java, List::class.java
        )
        val capBuilder = Class.forName("android.net.NetworkCapabilities\$Builder")
            .getDeclaredConstructor(NetworkCapabilities::class.java).apply { isAccessible = true }
        val setUids = capBuilder.declaringClass.method("setUids", Set::class.java)
        val build = capBuilder.declaringClass.method("build")
        private val doSend = type.declaredMethods.firstOrNull {
            it.name == "doSendNetworkCapabilities" && it.parameterCount == 2
        }?.apply { isAccessible = true }
        private val agentSendCapabilities = Class.forName("android.net.NetworkAgent")
            .getMethod("sendNetworkCapabilities", NetworkCapabilities::class.java)

        fun sendCapabilities(vpn: Any, agent: Any, newCaps: NetworkCapabilities) {
            if (doSend != null) {
                val receiver = if (Modifier.isStatic(doSend.modifiers)) null else vpn
                doSend.invoke(receiver, agent, newCaps)
            } else {
                agentSendCapabilities.invoke(agent, newCaps)
            }
        }

        private fun Class<*>.field(name: String) = getDeclaredField(name).apply { isAccessible = true }
        private fun Class<*>.method(name: String, vararg params: Class<*>) =
            getDeclaredMethod(name, *params).apply { isAccessible = true }
    }
}
