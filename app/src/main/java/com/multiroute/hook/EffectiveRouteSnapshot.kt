package com.multiroute.hook

import com.multiroute.util.RouteRuleBuilder

/** A published empty snapshot means no effective routes; only absence permits legacy preferences. */
internal object EffectiveRouteSnapshot {
    const val VPN_PKG_HEADER_PREFIX = "#vpnpkg:"

    data class VpnRoutePartition(
        val routeUids: Set<Int>,
        val excludedUids: Set<Int>
    )

    fun parseBootCountHeader(published: String?): Int? {
        if (published == null || !published.startsWith("#boot:")) return null
        return published.lineSequence().firstOrNull()?.removePrefix("#boot:")?.trim()?.toIntOrNull()
    }

    fun suspendedSimUids(published: String?, bootCount: Int): Set<Int> {
        val snapshotBoot = parseBootCountHeader(published) ?: return emptySet()
        if (bootCount >= 0 && snapshotBoot == bootCount) return emptySet()
        return published!!.lineSequence().firstOrNull { it.startsWith("#dynamic:") }
            ?.removePrefix("#dynamic:")?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.filter(RouteRuleBuilder::isValidUid)?.toSet() ?: emptySet()
    }

    fun formatVpnPackageTargetsHeader(uidToVpnPkg: Map<Int, String>): String {
        val valid = uidToVpnPkg.entries
            .filter { RouteRuleBuilder.isValidUid(it.key) && MultiVpnPolicy.isValidPackageName(it.value) }
            .sortedBy { it.key }
        if (valid.isEmpty()) return ""
        return VPN_PKG_HEADER_PREFIX + valid.joinToString(",") { "${it.key}=${it.value}" }
    }

    fun parseVpnPackageTargets(published: String?, bootCount: Int = -1): Map<Int, String> {
        if (published == null) return emptyMap()
        if (published.startsWith("#boot:")) {
            val snapshotBoot = parseBootCountHeader(published)
            if (bootCount < 0 || snapshotBoot != bootCount) return emptyMap()
        }
        val line = published.lineSequence().firstOrNull { it.startsWith(VPN_PKG_HEADER_PREFIX) }
            ?: return emptyMap()
        val body = line.removePrefix(VPN_PKG_HEADER_PREFIX).trim()
        if (body.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, String>()
        for (entry in body.split(',')) {
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val uid = entry.substring(0, eq).trim().toIntOrNull() ?: continue
            val pkg = entry.substring(eq + 1).trim()
            if (RouteRuleBuilder.isValidUid(uid) && MultiVpnPolicy.isValidPackageName(pkg)) {
                result[uid] = pkg
            }
        }
        return result
    }

    fun partitionVpnRoutes(
        ifaceRoutes: Map<Int, String>,
        vpnPackageRoutes: Map<Int, String>,
        vpnIface: String?,
        vpnOwnerPackages: Collection<String>
    ): VpnRoutePartition {
        val ownerPkgSet = vpnOwnerPackages.filter(MultiVpnPolicy::isValidPackageName).toSet()
        val routeUids = linkedSetOf<Int>()
        val excludedUids = linkedSetOf<Int>()
        val allUids = ifaceRoutes.keys + vpnPackageRoutes.keys
        for (uid in allUids) {
            val pkgTarget = vpnPackageRoutes[uid]
            val ifaceTarget = ifaceRoutes[uid]
            if (pkgTarget != null) {
                if (pkgTarget in ownerPkgSet) {
                    routeUids.add(uid)
                } else if (ifaceTarget != null) {
                    excludedUids.add(uid)
                }
            } else {
                if (ifaceTarget == null) continue
                if (vpnIface != null) {
                    if (ifaceTarget == vpnIface) {
                        routeUids.add(uid)
                    } else {
                        excludedUids.add(uid)
                    }
                } else if (!RouteRuleBuilder.isTunnelInterface(ifaceTarget)) {
                    excludedUids.add(uid)
                }
            }
        }
        return VpnRoutePartition(routeUids = routeUids, excludedUids = excludedUids)
    }

    fun resolve(published: String?, preferences: Map<Int, String>, bootCount: Int = -1): Map<Int, String> =
        if (published != null && published.startsWith("#boot:") &&
            (bootCount < 0 || parseBootCountHeader(published) != bootCount)) {
            val dynamic = published.lineSequence().firstOrNull { it.startsWith("#dynamic:") }
            if (dynamic == null) emptyMap() else {
                val ids = dynamic.removePrefix("#dynamic:").split(',').mapNotNull { it.toIntOrNull() }.toSet()
                RouteRuleBuilder.parseRuleCache(published).filterKeys { it !in ids }
            }
        }
        else if (published != null) RouteRuleBuilder.parseRuleCache(published)
        else preferences.filter { (uid, iface) ->
            RouteRuleBuilder.isValidUid(uid) && RouteRuleBuilder.isValidInterfaceName(iface)
        }
}
