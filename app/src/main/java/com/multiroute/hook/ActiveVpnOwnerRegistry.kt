package com.multiroute.hook

import java.util.WeakHashMap

/**
 * Leaf-lock registry tracking active `Vpn` instances (`userId`, `ownerUid`, active interface).
 *
 * Invariant: never invokes external callbacks or framework reflection while holding [lock], and
 * never acquires `VpnManagerService.mVpns` or `Vpn` locks. This breaks the `Vpn` -> `mVpns`
 * lock-order inversion deadlock against `VpnManagerService` binder calls (`mVpns` -> `Vpn`).
 */
internal class ActiveVpnOwnerRegistry {

    private data class Snapshot(
        val userId: Int,
        val ownerUid: Int,
        val active: Boolean
    )

    private val lock = Any()
    private val entries = WeakHashMap<Any, Snapshot>()

    fun record(
        vpn: Any,
        userId: Int,
        ownerUid: Int,
        hasActiveInterface: Boolean
    ): Boolean {
        val isActive = hasActiveInterface && ownerUid >= 10_000
        synchronized(lock) {
            if (!isActive) {
                val previous = entries.remove(vpn)
                return previous?.active == true
            }
            val next = Snapshot(userId = userId, ownerUid = ownerUid, active = true)
            val previous = entries.put(vpn, next)
            return previous != next
        }
    }

    fun markInactive(vpn: Any): Boolean {
        synchronized(lock) {
            val previous = entries.remove(vpn)
            return previous?.active == true
        }
    }

    fun otherActiveOwnerUids(currentVpn: Any, userId: Int): Set<Int> {
        synchronized(lock) {
            if (entries.isEmpty()) return emptySet()
            val result = linkedSetOf<Int>()
            for ((vpn, snap) in entries) {
                if (vpn !== currentVpn && snap.active && snap.userId == userId) {
                    result.add(snap.ownerUid)
                }
            }
            return result
        }
    }

    fun hasAnyOtherActive(currentVpn: Any): Boolean {
        synchronized(lock) {
            for ((vpn, snap) in entries) {
                if (vpn !== currentVpn && snap.active) return true
            }
            return false
        }
    }
}
