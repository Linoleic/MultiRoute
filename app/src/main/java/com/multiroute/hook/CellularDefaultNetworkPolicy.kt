package com.multiroute.hook

import android.net.NetworkCapabilities
import com.multiroute.util.RouteRuleBuilder

/** Only explicitly assigned physical UIDs participate; unrelated system preferences stay intact. */
internal object CellularDefaultNetworkPolicy {
    fun isCellular(iface: String): Boolean =
        iface.startsWith("rmnet") || iface.startsWith("ccmni") || iface == "cellular"

    fun isWifi(iface: String): Boolean = iface.startsWith("wlan")

    fun isEthernet(iface: String): Boolean = iface.startsWith("eth")

    fun isPhysicalPinEligible(iface: String): Boolean =
        isCellular(iface) || isWifi(iface) || isEthernet(iface)

    fun transportForInterface(iface: String): Int? = when {
        isCellular(iface) -> NetworkCapabilities.TRANSPORT_CELLULAR
        isWifi(iface) -> NetworkCapabilities.TRANSPORT_WIFI
        isEthernet(iface) -> NetworkCapabilities.TRANSPORT_ETHERNET
        else -> null
    }

    fun groups(platformUids: Set<Int>, routes: Map<Int, String>): Map<String, Set<Int>> =
        routes.entries.filter { (uid, iface) ->
            uid in platformUids && RouteRuleBuilder.isValidUid(uid) &&
                RouteRuleBuilder.isValidInterfaceName(iface) && isCellular(iface)
        }.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() }

    fun physicalGroups(platformUids: Set<Int>, routes: Map<Int, String>): Map<String, Set<Int>> =
        routes.entries.filter { (uid, iface) ->
            uid in platformUids && RouteRuleBuilder.isValidUid(uid) &&
                RouteRuleBuilder.isValidInterfaceName(iface) && isPhysicalPinEligible(iface)
        }.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() }

    fun nonCellularPinnedUids(routes: Map<Int, String>): Set<Int> =
        routes.entries.filter { (uid, iface) ->
            RouteRuleBuilder.isValidUid(uid) && RouteRuleBuilder.isValidInterfaceName(iface) &&
                (isWifi(iface) || isEthernet(iface))
        }.map { it.key }.toSet()

    fun remainingForPlatformMobileFallback(
        allUids: Set<Int>,
        pinnedUids: Set<Int>,
        nonCellularPinnedUids: Set<Int>
    ): Set<Int> = (allUids - pinnedUids) - nonCellularPinnedUids

    fun mergePreferredUids(
        platformUids: Set<Int>,
        physicalPinnedUids: Set<Int>,
        suspendedSimUids: Set<Int>
    ): Set<Int> = (platformUids + physicalPinnedUids) - suspendedSimUids
}
