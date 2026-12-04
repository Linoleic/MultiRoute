package com.multiroute.hook

import android.content.Context
import android.net.Network
import android.os.Binder
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.SparseArray
import io.github.libxposed.api.XposedModule
import java.io.File
import java.io.FileDescriptor
import java.io.PrintWriter
import java.io.Writer
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/**
 * Experimental same-user multi-VPN coexistence hook in `system_server`.
 *
 * Keeps the native primary `VpnManagerService.mVpns.get(userId)` slot untouched for the primary VPN,
 * Always-On, Lockdown, SystemUI, and Settings. For opt-in allowlisted `VpnService` packages, routes
 * `IVpnManager` calls to dedicated per-`(userId, packageName)` `Vpn` instances so multiple VPN apps
 * can run concurrently within the same user without revoking each other.
 */
internal class MultiVpnHook(
    private val xposed: XposedModule,
    private val onHooksInstalled: (source: String) -> Unit = {},
    private val onSecondaryVpnChanged: () -> Unit = {}
) {
    data class SlotKey(val userId: Int, val packageName: String)

    @Volatile
    var isInstalled: Boolean = false
        private set

    @Volatile
    var hookCount: Int = 0
        private set

    private var platform: Platform? = null
    private val secondaryVpns = LinkedHashMap<SlotKey, Any>()
    private val secondaryInstances: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    private val suppressingAlwaysOnLoad = ThreadLocal<Boolean>()

    @Volatile
    private var vpnManagerServiceInstance: Any? = null

    private val configLock = Any()
    private var cachedConfig = MultiVpnPolicy.MultiVpnConfig()
    private var cachedLastModified = -1L
    private var cachedLength = -1L

    @Synchronized
    fun install(loader: ClassLoader) {
        if (platform != null) return
        val vmsClass = HookPolicyHelpers.VPN_MANAGER_SERVICE_CLASS_CANDIDATES.firstNotNullOfOrNull { name ->
            runCatching { Class.forName(name, false, loader) }.getOrNull()
        } ?: return
        val vpnClass = HookPolicyHelpers.resolveVpnClass(loader) ?: return

        try {
            val api = Platform(vmsClass, vpnClass, loader)
            var count = 0

            // 1. Suppress loadAlwaysOnPackage() when constructing secondary Vpn instances.
            api.vpnLoadAlwaysOnPackage.isAccessible = true
            xposed.deoptimize(api.vpnLoadAlwaysOnPackage)
            xposed.hook(api.vpnLoadAlwaysOnPackage).intercept { chain ->
                if (suppressingAlwaysOnLoad.get() == true) {
                    null
                } else {
                    chain.proceed()
                }
            }
            count++

            // 2. prepareVpn(oldPackage, newPackage, userId)
            api.prepareVpn.isAccessible = true
            xposed.deoptimize(api.prepareVpn)
            xposed.hook(api.prepareVpn).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                vpnManagerServiceInstance = vms
                val oldPkg = chain.getArg(0) as? String
                val newPkg = chain.getArg(1) as? String
                val userId = (chain.getArg(2) as? Int) ?: return@intercept chain.proceed()

                val routed = runCatching {
                    handlePrepareVpn(api, vms, oldPkg, newPkg, userId)
                }.getOrElse { t ->
                    if (t is SecurityException || t is IllegalStateException) throw t
                    logFailure("prepareVpn", t)
                    null
                }
                if (routed != null) {
                    if (newPkg == MultiVpnPolicy.LEGACY_VPN) {
                        onSecondaryVpnChanged()
                    }
                    routed
                } else {
                    chain.proceed()
                }
            }
            count++

            // 3. establishVpn(VpnConfig)
            api.establishVpn.isAccessible = true
            xposed.deoptimize(api.establishVpn)
            xposed.hook(api.establishVpn).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                vpnManagerServiceInstance = vms
                val configArg = chain.getArg(0) ?: return@intercept chain.proceed()
                val secondaryResult = runCatching {
                    dispatchToSecondaryByCaller(api, vms, checkLockdown = true) { pkg, userId, vpn ->
                        val pfd = api.vpnEstablish.invoke(vpn, configArg)
                        if (pfd != null) {
                            xposed.log(Log.INFO, HOOK_TAG, "[MultiVpn] Established secondary VPN for $pkg on user $userId")
                        }
                        pfd to (pfd != null)
                    }
                }.getOrElse { t ->
                    if (t is SecurityException || t is IllegalStateException) throw t
                    logFailure("establishVpn", t)
                    null
                }
                if (secondaryResult != null) {
                    if (secondaryResult.second) {
                        onSecondaryVpnChanged()
                    }
                    secondaryResult.first
                } else {
                    chain.proceed()
                }
            }
            count++

            // 4. setUnderlyingNetworksForVpn(Network[])
            api.setUnderlyingNetworksForVpn.isAccessible = true
            xposed.deoptimize(api.setUnderlyingNetworksForVpn)
            xposed.hook(api.setUnderlyingNetworksForVpn).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                vpnManagerServiceInstance = vms
                val networks = chain.getArg(0)
                val routed = runCatching {
                    dispatchToSecondaryByCaller(api, vms, checkLockdown = false) { _, _, vpn ->
                        api.vpnSetUnderlyingNetworks.invoke(vpn, networks) to false
                    }
                }.getOrElse { t ->
                    logFailure("setUnderlyingNetworksForVpn", t)
                    null
                }
                routed?.first ?: chain.proceed()
            }
            count++

            // 5. addVpnAddress(String, int)
            api.addVpnAddress.isAccessible = true
            xposed.deoptimize(api.addVpnAddress)
            xposed.hook(api.addVpnAddress).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                vpnManagerServiceInstance = vms
                val addr = chain.getArg(0)
                val prefixLen = chain.getArg(1)
                val routed = runCatching {
                    dispatchToSecondaryByCaller(api, vms, checkLockdown = true) { _, _, vpn ->
                        api.vpnAddAddress.invoke(vpn, addr, prefixLen) to false
                    }
                }.getOrElse { t ->
                    if (t is SecurityException || t is IllegalStateException) throw t
                    logFailure("addVpnAddress", t)
                    null
                }
                routed?.first ?: chain.proceed()
            }
            count++

            // 6. removeVpnAddress(String, int)
            api.removeVpnAddress.isAccessible = true
            xposed.deoptimize(api.removeVpnAddress)
            xposed.hook(api.removeVpnAddress).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                vpnManagerServiceInstance = vms
                val addr = chain.getArg(0)
                val prefixLen = chain.getArg(1)
                val routed = runCatching {
                    dispatchToSecondaryByCaller(api, vms, checkLockdown = true) { _, _, vpn ->
                        api.vpnRemoveAddress.invoke(vpn, addr, prefixLen) to false
                    }
                }.getOrElse { t ->
                    if (t is SecurityException || t is IllegalStateException) throw t
                    logFailure("removeVpnAddress", t)
                    null
                }
                routed?.first ?: chain.proceed()
            }
            count++

            // 7. getVpnIfOwner() and getVpnIfOwner(int uid)
            api.getVpnIfOwnerNoArg.isAccessible = true
            xposed.deoptimize(api.getVpnIfOwnerNoArg)
            xposed.hook(api.getVpnIfOwnerNoArg).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                val uid = runCatching { api.depsGetCallingUid.invoke(api.mDeps.get(vms)) as Int }.getOrNull()
                val secondary = uid?.let { findSecondaryVpnIfOwner(api, vms, it) }
                secondary ?: chain.proceed()
            }
            count++

            api.getVpnIfOwnerWithUid.isAccessible = true
            xposed.deoptimize(api.getVpnIfOwnerWithUid)
            xposed.hook(api.getVpnIfOwnerWithUid).intercept { chain ->
                val vms = chain.thisObject ?: return@intercept chain.proceed()
                val uid = (chain.getArg(0) as? Int) ?: return@intercept chain.proceed()
                findSecondaryVpnIfOwner(api, vms, uid) ?: chain.proceed()
            }
            count++

            // 8. Optional lifecycle & dump hooks
            api.onUserStopped?.let { method ->
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val vms = chain.thisObject
                    val userId = chain.getArg(0) as? Int
                    if (vms != null && userId != null) {
                        var changed = false
                        runCatching {
                            val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
                            synchronized(vpnsLock) {
                                val iter = secondaryVpns.entries.iterator()
                                while (iter.hasNext()) {
                                    val entry = iter.next()
                                    if (entry.key.userId == userId) {
                                        runCatching { api.vpnOnUserStopped?.invoke(entry.value) }
                                        iter.remove()
                                        changed = true
                                    }
                                }
                            }
                        }.onFailure { logFailure("onUserStopped", it) }
                        if (changed) onSecondaryVpnChanged()
                    }
                    result
                }
                count++
            }

            api.onUserAdded?.let { method ->
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val vms = chain.thisObject
                    val userId = chain.getArg(0) as? Int
                    if (vms != null && userId != null) {
                        runCatching {
                            val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
                            synchronized(vpnsLock) {
                                for (vpn in secondaryVpns.values) {
                                    runCatching { api.vpnOnUserAdded?.invoke(vpn, userId) }
                                }
                            }
                        }.onFailure { logFailure("onUserAdded", it) }
                    }
                    result
                }
                count++
            }

            api.onUserRemoved?.let { method ->
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val vms = chain.thisObject
                    val userId = chain.getArg(0) as? Int
                    if (vms != null && userId != null) {
                        runCatching {
                            val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
                            synchronized(vpnsLock) {
                                for (vpn in secondaryVpns.values) {
                                    runCatching { api.vpnOnUserRemoved?.invoke(vpn, userId) }
                                }
                            }
                        }.onFailure { logFailure("onUserRemoved", it) }
                    }
                    result
                }
                count++
            }

            api.onPackageRemoved?.let { method ->
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val vms = chain.thisObject
                    val pkg = chain.getArg(0) as? String
                    val uid = chain.getArg(1) as? Int
                    val isReplacing = (chain.getArg(2) as? Boolean) ?: false
                    if (vms != null && !pkg.isNullOrEmpty() && uid != null && uid >= 0 && !isReplacing) {
                        var changed = false
                        runCatching {
                            val userId = uid / 100000
                            val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
                            synchronized(vpnsLock) {
                                val key = SlotKey(userId, pkg)
                                val vpn = secondaryVpns.remove(key)
                                if (vpn != null) {
                                    revokeSecondaryLocked(api, vpn, pkg)
                                    changed = true
                                }
                            }
                        }.onFailure { logFailure("onPackageRemoved", it) }
                        if (changed) onSecondaryVpnChanged()
                    }
                    result
                }
                count++
            }

            api.dump?.let { method ->
                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val vms = chain.thisObject ?: return@intercept result
                    val pw = chain.getArg(1) as? PrintWriter ?: return@intercept result
                    runCatching {
                        val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
                        synchronized(vpnsLock) {
                            if (secondaryVpns.isEmpty()) return@runCatching
                            pw.println()
                            pw.println("MultiRoute Secondary VPNs:")
                            val ipw = api.indentingPrintWriterCtor?.let { ctor ->
                                runCatching { ctor.newInstance(pw, "  ") }.getOrNull()
                            }
                            for ((slot, vpn) in secondaryVpns) {
                                val iface = api.vpnInterface.get(vpn) as? String
                                val ownerUid = api.vpnOwnerUid.getInt(vpn)
                                pw.println("  ${slot.userId}: ${slot.packageName} (iface=${iface ?: "none"}, uid=$ownerUid)")
                                if (ipw != null && api.vpnDump != null) {
                                    runCatching { api.vpnDump.invoke(vpn, ipw) }
                                }
                            }
                        }
                    }
                    result
                }
                count++
            }

            platform = api
            hookCount = count
            isInstalled = true
            xposed.log(Log.INFO, HOOK_TAG, "[MultiVpn] Installed $count VpnManagerService/Vpn hooks")
            onHooksInstalled("MultiVpnHook")
        } catch (t: Throwable) {
            logFailure("install", t)
        }
    }

    fun isSecondaryVpn(vpn: Any): Boolean = vpn in secondaryInstances

    fun activeOtherOwnerUids(currentVpn: Any): Set<Int> {
        val api = platform ?: return emptySet()
        val vms = vpnManagerServiceInstance ?: return emptySet()
        return runCatching {
            val currentUserId = api.vpnUserId.getInt(currentVpn)
            val mVpnsObj = api.mVpns.get(vms) ?: return@runCatching emptySet()
            val result = linkedSetOf<Int>()
            synchronized(mVpnsObj) {
                val primaryVpn = (mVpnsObj as? SparseArray<*>)?.get(currentUserId)
                if (primaryVpn != null && primaryVpn !== currentVpn) {
                    val iface = api.vpnInterface.get(primaryVpn) as? String
                    val ownerUid = api.vpnOwnerUid.getInt(primaryVpn)
                    if (iface != null && ownerUid >= 10000) {
                        result.add(ownerUid)
                    }
                }
                for ((slot, vpn) in secondaryVpns) {
                    if (slot.userId != currentUserId || vpn === currentVpn) continue
                    val iface = api.vpnInterface.get(vpn) as? String
                    val ownerUid = api.vpnOwnerUid.getInt(vpn)
                    if (iface != null && ownerUid >= 10000) {
                        result.add(ownerUid)
                    }
                }
            }
            result
        }.getOrDefault(emptySet())
    }

    fun reloadConfig() {
        val config = loadConfig(force = true)
        val api = platform ?: return
        val vms = vpnManagerServiceInstance ?: return
        var revokedAny = false
        runCatching {
            val vpnsLock = api.mVpns.get(vms) ?: return@runCatching
            synchronized(vpnsLock) {
                val byUser = secondaryVpns.keys.groupBy { it.userId }
                for ((userId, slots) in byUser) {
                    val stale = MultiVpnPolicy.computeStaleSecondaryPackages(
                        config = config,
                        existingSecondaryPackages = slots.map { it.packageName }.toSet()
                    )
                    for (pkg in stale) {
                        val key = SlotKey(userId, pkg)
                        val vpn = secondaryVpns.remove(key) ?: continue
                        revokeSecondaryLocked(api, vpn, pkg)
                        revokedAny = true
                        xposed.log(Log.INFO, HOOK_TAG, "[MultiVpn] Revoked stale secondary VPN slot $pkg (user=$userId)")
                    }
                }
            }
        }.onFailure { logFailure("reloadConfig", it) }
        if (revokedAny) {
            onSecondaryVpnChanged()
        }
    }

    private fun handlePrepareVpn(
        api: Platform,
        vms: Any,
        oldPkg: String?,
        newPkg: String?,
        userId: Int
    ): Boolean? {
        val config = loadConfig(force = false)
        val mVpnsObj = api.mVpns.get(vms) ?: return null
        val decision = synchronized(mVpnsObj) {
            val primaryVpn = (mVpnsObj as? SparseArray<*>)?.get(userId)
            val lockdown = isLockdownEnabledLocked(api, vms, primaryVpn)
            val primaryAlwaysOn = primaryVpn?.let {
                runCatching { api.vpnGetAlwaysOnPackage.invoke(it) as? String }.getOrNull()
            }
            val existingPkgs = secondaryVpns.keys
                .filter { it.userId == userId }
                .map { it.packageName }
                .toSet()
            MultiVpnPolicy.resolvePrepareDecision(
                config = config,
                oldPackage = oldPkg,
                newPackage = newPkg,
                lockdownEnabled = lockdown,
                primaryAlwaysOnPackage = primaryAlwaysOn,
                existingSecondaryPackages = existingPkgs
            )
        }
        val targetPkg = decision.targetPackage ?: return null
        if (decision.route == MultiVpnPolicy.SlotRoute.PRIMARY) return null

        api.enforceCrossUserPermission.invoke(vms, userId)
        synchronized(mVpnsObj) {
            api.throwIfLockdownEnabled.invoke(vms)
            val secondaryVpn = when (decision.route) {
                MultiVpnPolicy.SlotRoute.SECONDARY_CREATE ->
                    getOrCreateSecondaryLocked(api, vms, userId, targetPkg)
                MultiVpnPolicy.SlotRoute.SECONDARY_EXISTING_ONLY ->
                    secondaryVpns[SlotKey(userId, targetPkg)] ?: return null
                MultiVpnPolicy.SlotRoute.PRIMARY -> return null
            }

            if (decision.route == MultiVpnPolicy.SlotRoute.SECONDARY_CREATE) {
                val primaryVpn = (mVpnsObj as? SparseArray<*>)?.get(userId)
                val primaryPkg = primaryVpn?.let {
                    runCatching { api.vpnGetPackage.invoke(it) as? String }.getOrNull()
                }
                if (primaryVpn != null && primaryPkg == targetPkg) {
                    val token = Binder.clearCallingIdentity()
                    try {
                        api.vpnPrepare.invoke(primaryVpn, targetPkg, MultiVpnPolicy.LEGACY_VPN, MultiVpnPolicy.TYPE_VPN_SERVICE)
                    } finally {
                        Binder.restoreCallingIdentity(token)
                    }
                }
            }

            return api.vpnPrepare.invoke(secondaryVpn, oldPkg, newPkg, MultiVpnPolicy.TYPE_VPN_SERVICE) as Boolean
        }
    }

    private fun <T> dispatchToSecondaryByCaller(
        api: Platform,
        vms: Any,
        checkLockdown: Boolean,
        action: (pkg: String, userId: Int, vpn: Any) -> Pair<T, Boolean>
    ): Pair<T, Boolean>? {
        val deps = api.mDeps.get(vms) ?: return null
        val callingUid = api.depsGetCallingUid.invoke(deps) as Int
        val userId = callingUid / 100000
        val context = api.mContext.get(vms) as? Context ?: return null
        val callerPkgs = context.packageManager.getPackagesForUid(callingUid)?.toList().orEmpty()
        if (callerPkgs.isEmpty()) return null

        val config = loadConfig(force = false)
        val mVpnsObj = api.mVpns.get(vms) ?: return null
        return synchronized(mVpnsObj) {
            val primaryVpn = (mVpnsObj as? SparseArray<*>)?.get(userId)
            val lockdown = isLockdownEnabledLocked(api, vms, primaryVpn)
            val primaryAlwaysOn = primaryVpn?.let {
                runCatching { api.vpnGetAlwaysOnPackage.invoke(it) as? String }.getOrNull()
            }
            val existingPkgs = secondaryVpns.keys
                .filter { it.userId == userId }
                .map { it.packageName }
                .toSet()
            val targetPkg = MultiVpnPolicy.resolveCallerSecondaryPackage(
                config = config,
                callerPackages = callerPkgs,
                existingSecondaryPackages = existingPkgs,
                lockdownEnabled = lockdown,
                primaryAlwaysOnPackage = primaryAlwaysOn
            ) ?: return@synchronized null

            val vpn = secondaryVpns[SlotKey(userId, targetPkg)] ?: return@synchronized null
            if (checkLockdown) {
                api.throwIfLockdownEnabled.invoke(vms)
            }
            action(targetPkg, userId, vpn)
        }
    }

    private fun findSecondaryVpnIfOwner(api: Platform, vms: Any, uid: Int): Any? {
        return runCatching {
            val userId = uid / 100000
            val mVpnsObj = api.mVpns.get(vms) ?: return@runCatching null
            synchronized(mVpnsObj) {
                for ((slot, vpn) in secondaryVpns) {
                    if (slot.userId != userId) continue
                    val info = api.vpnGetUnderlyingNetworkInfo.invoke(vpn) ?: continue
                    val ownerUid = api.infoGetOwnerUid.invoke(info) as Int
                    if (ownerUid == uid) {
                        return@synchronized vpn
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun getOrCreateSecondaryLocked(api: Platform, vms: Any, userId: Int, pkg: String): Any {
        val key = SlotKey(userId, pkg)
        secondaryVpns[key]?.let { return it }

        val deps = api.mDeps.get(vms)
        val handlerThread = api.mHandlerThread.get(vms) as HandlerThread
        val context = api.mContext.get(vms) as Context
        val nms = api.mNMS.get(vms)
        val netd = api.mNetd.get(vms)
        val token = Binder.clearCallingIdentity()
        val vpn = try {
            suppressingAlwaysOnLoad.set(true)
            api.depsCreateVpn.invoke(deps, handlerThread.looper, context, nms, netd, userId)
                ?: throw IllegalStateException("createVpn returned null for $pkg")
        } finally {
            suppressingAlwaysOnLoad.set(false)
            Binder.restoreCallingIdentity(token)
        }
        secondaryInstances.add(vpn)
        secondaryVpns[key] = vpn
        xposed.log(Log.INFO, HOOK_TAG, "[MultiVpn] Created secondary Vpn slot for $pkg (user=$userId)")
        return vpn
    }

    private fun revokeSecondaryLocked(api: Platform, vpn: Any, pkg: String) {
        val token = Binder.clearCallingIdentity()
        try {
            api.vpnPrepare.invoke(vpn, pkg, MultiVpnPolicy.LEGACY_VPN, MultiVpnPolicy.TYPE_VPN_SERVICE)
        } catch (t: Throwable) {
            logFailure("revokeSecondary($pkg)", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun isLockdownEnabledLocked(api: Platform, vms: Any, primaryVpn: Any?): Boolean {
        val globalLockdown = runCatching { api.mLockdownEnabled.getBoolean(vms) }.getOrDefault(false)
        if (globalLockdown) return true
        return primaryVpn?.let {
            runCatching { api.vpnLockdown.getBoolean(it) }.getOrDefault(false)
        } ?: false
    }

    private fun loadConfig(force: Boolean): MultiVpnPolicy.MultiVpnConfig {
        val file = File(MultiVpnPolicy.CONFIG_PATH)
        synchronized(configLock) {
            if (!file.isFile) {
                if (cachedLastModified != -2L) {
                    cachedConfig = MultiVpnPolicy.MultiVpnConfig()
                    cachedLastModified = -2L
                    cachedLength = -1L
                }
                return cachedConfig
            }
            val lastMod = file.lastModified()
            val len = file.length()
            if (!force && lastMod == cachedLastModified && len == cachedLength) {
                return cachedConfig
            }
            val parsed = runCatching { MultiVpnPolicy.parseConfig(file.readText()) }
                .getOrDefault(MultiVpnPolicy.MultiVpnConfig())
            cachedConfig = parsed
            cachedLastModified = lastMod
            cachedLength = len
            return parsed
        }
    }

    private fun logFailure(where: String, t: Throwable) {
        xposed.log(Log.WARN, HOOK_TAG, "[MultiVpn] $where failed: ${t.cause ?: t}")
    }

    private class Platform(vmsClass: Class<*>, vpnClass: Class<*>, loader: ClassLoader) {
        val mVpns: Field = vmsClass.field("mVpns")
        val mDeps: Field = vmsClass.field("mDeps")
        val mContext: Field = vmsClass.field("mContext")
        val mHandlerThread: Field = vmsClass.field("mHandlerThread")
        val mNMS: Field = vmsClass.field("mNMS")
        val mNetd: Field = vmsClass.field("mNetd")
        val mLockdownEnabled: Field = vmsClass.field("mLockdownEnabled")

        val enforceCrossUserPermission: Method = vmsClass.method("enforceCrossUserPermission", Int::class.javaPrimitiveType!!)
        val throwIfLockdownEnabled: Method = vmsClass.method("throwIfLockdownEnabled")
        val prepareVpn: Method = vmsClass.method("prepareVpn", String::class.java, String::class.java, Int::class.javaPrimitiveType!!)
        val establishVpn: Method = vmsClass.declaredMethods.first { it.name == "establishVpn" && it.parameterCount == 1 }
        val setUnderlyingNetworksForVpn: Method = vmsClass.method("setUnderlyingNetworksForVpn", Array<Network>::class.java)
        val addVpnAddress: Method = vmsClass.method("addVpnAddress", String::class.java, Int::class.javaPrimitiveType!!)
        val removeVpnAddress: Method = vmsClass.method("removeVpnAddress", String::class.java, Int::class.javaPrimitiveType!!)
        val getVpnIfOwnerNoArg: Method = vmsClass.method("getVpnIfOwner")
        val getVpnIfOwnerWithUid: Method = vmsClass.method("getVpnIfOwner", Int::class.javaPrimitiveType!!)

        val onUserStopped: Method? = vmsClass.optMethod("onUserStopped", Int::class.javaPrimitiveType!!)
        val onUserAdded: Method? = vmsClass.optMethod("onUserAdded", Int::class.javaPrimitiveType!!)
        val onUserRemoved: Method? = vmsClass.optMethod("onUserRemoved", Int::class.javaPrimitiveType!!)
        val onPackageRemoved: Method? = vmsClass.optMethod(
            "onPackageRemoved", String::class.java, Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!
        )
        val dump: Method? = vmsClass.optMethod("dump", FileDescriptor::class.java, PrintWriter::class.java, Array<String>::class.java)

        private val depsClass: Class<*> = mDeps.type
        val depsGetCallingUid: Method = depsClass.method("getCallingUid")
        val depsCreateVpn: Method = depsClass.declaredMethods.first {
            it.name == "createVpn" && it.parameterCount == 5 && it.parameterTypes[0] == Looper::class.java
        }.apply { isAccessible = true }

        val vpnOwnerUid: Field = vpnClass.field("mOwnerUID")
        val vpnInterface: Field = vpnClass.field("mInterface")
        val vpnUserId: Field = vpnClass.field("mUserId")
        val vpnLockdown: Field = vpnClass.field("mLockdown")

        val vpnLoadAlwaysOnPackage: Method = vpnClass.method("loadAlwaysOnPackage")
        val vpnPrepare: Method = vpnClass.method("prepare", String::class.java, String::class.java, Int::class.javaPrimitiveType!!)
        val vpnEstablish: Method = vpnClass.declaredMethods.first { it.name == "establish" && it.parameterCount == 1 }.apply { isAccessible = true }
        val vpnSetUnderlyingNetworks: Method = vpnClass.method("setUnderlyingNetworks", Array<Network>::class.java)
        val vpnAddAddress: Method = vpnClass.method("addAddress", String::class.java, Int::class.javaPrimitiveType!!)
        val vpnRemoveAddress: Method = vpnClass.method("removeAddress", String::class.java, Int::class.javaPrimitiveType!!)
        val vpnGetAlwaysOnPackage: Method = vpnClass.method("getAlwaysOnPackage")
        val vpnGetPackage: Method = vpnClass.method("getPackage")
        val vpnGetUnderlyingNetworkInfo: Method = vpnClass.method("getUnderlyingNetworkInfo")
        val vpnOnUserStopped: Method? = vpnClass.optMethod("onUserStopped")
        val vpnOnUserAdded: Method? = vpnClass.optMethod("onUserAdded", Int::class.javaPrimitiveType!!)
        val vpnOnUserRemoved: Method? = vpnClass.optMethod("onUserRemoved", Int::class.javaPrimitiveType!!)
        val vpnDump: Method? = vpnClass.declaredMethods.firstOrNull { it.name == "dump" && it.parameterCount == 1 }?.apply { isAccessible = true }

        val infoGetOwnerUid: Method = vpnGetUnderlyingNetworkInfo.returnType.method("getOwnerUid")
        val indentingPrintWriterCtor: Constructor<*>? = runCatching {
            Class.forName("com.android.internal.util.IndentingPrintWriter", false, loader)
                .getDeclaredConstructor(Writer::class.java, String::class.java)
                .apply { isAccessible = true }
        }.getOrNull()

        private fun Class<*>.field(name: String): Field = getDeclaredField(name).apply { isAccessible = true }
        private fun Class<*>.method(name: String, vararg params: Class<*>): Method =
            getDeclaredMethod(name, *params).apply { isAccessible = true }
        private fun Class<*>.optMethod(name: String, vararg params: Class<*>): Method? =
            runCatching { getDeclaredMethod(name, *params).apply { isAccessible = true } }.getOrNull()
    }
}
