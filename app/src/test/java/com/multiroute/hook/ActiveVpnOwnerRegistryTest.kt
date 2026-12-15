package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ActiveVpnOwnerRegistryTest {

    @Test
    fun singleSecondaryVpnObservesNoOtherPeers() {
        val registry = ActiveVpnOwnerRegistry()
        val secondaryVpn = Any()

        assertTrue(registry.record(secondaryVpn, userId = 0, ownerUid = 10568, hasActiveInterface = true))
        assertEquals(emptySet<Int>(), registry.otherActiveOwnerUids(secondaryVpn, userId = 0))
        assertFalse(registry.hasAnyOtherActive(secondaryVpn))
    }

    @Test
    fun tracksSameUserPeersAndExcludesInvalidOrOtherUserEntries() {
        val registry = ActiveVpnOwnerRegistry()
        val primaryVpn = Any()
        val secondaryVpn = Any()
        val workProfileVpn = Any()
        val systemVpn = Any()
        val pendingVpn = Any()

        registry.record(primaryVpn, userId = 0, ownerUid = 10200, hasActiveInterface = true)
        registry.record(secondaryVpn, userId = 0, ownerUid = 10568, hasActiveInterface = true)
        registry.record(workProfileVpn, userId = 10, ownerUid = 1010300, hasActiveInterface = true)
        registry.record(systemVpn, userId = 0, ownerUid = 1000, hasActiveInterface = true)
        registry.record(pendingVpn, userId = 0, ownerUid = 10400, hasActiveInterface = false)

        assertEquals(setOf(10568), registry.otherActiveOwnerUids(primaryVpn, userId = 0))
        assertEquals(setOf(10200), registry.otherActiveOwnerUids(secondaryVpn, userId = 0))
        assertEquals(emptySet<Int>(), registry.otherActiveOwnerUids(workProfileVpn, userId = 10))
        assertTrue(registry.hasAnyOtherActive(primaryVpn))
    }

    @Test
    fun changeDetectionAndMarkInactiveWorkIdempotently() {
        val registry = ActiveVpnOwnerRegistry()
        val vpn = Any()

        assertTrue(registry.record(vpn, userId = 0, ownerUid = 10568, hasActiveInterface = true))
        assertFalse(registry.record(vpn, userId = 0, ownerUid = 10568, hasActiveInterface = true))
        assertTrue(registry.record(vpn, userId = 0, ownerUid = 10569, hasActiveInterface = true))

        assertTrue(registry.markInactive(vpn))
        assertFalse(registry.markInactive(vpn))
        assertEquals(emptySet<Int>(), registry.otherActiveOwnerUids(Any(), userId = 0))
    }

    @Test(timeout = 5_000)
    fun concurrentVpnAndManagerLockPathsNeverDeadlock() {
        val registry = ActiveVpnOwnerRegistry()
        val mVpnsLock = Any()
        val vpnLockA = Any()
        val vpnLockB = Any()
        val vpnObjA = Any()
        val vpnObjB = Any()
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)

        // Thread A follows canonical AOSP lock order: mVpnsLock -> vpnLock -> registry
        val threadA = Thread {
            try {
                start.await()
                for (i in 0 until 2000) {
                    synchronized(mVpnsLock) {
                        synchronized(vpnLockA) {
                            registry.record(vpnObjA, userId = 0, ownerUid = 10200 + (i % 2), hasActiveInterface = true)
                            registry.otherActiveOwnerUids(vpnObjA, userId = 0)
                        }
                    }
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }

        // Thread B simulates VpnUidRoutingHook path: vpnLock -> registry (never touches mVpnsLock)
        val threadB = Thread {
            try {
                start.await()
                for (i in 0 until 2000) {
                    synchronized(vpnLockB) {
                        registry.record(vpnObjB, userId = 0, ownerUid = 10568, hasActiveInterface = (i % 5 != 0))
                        registry.otherActiveOwnerUids(vpnObjB, userId = 0)
                        registry.hasAnyOtherActive(vpnObjB)
                    }
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }

        threadA.start()
        threadB.start()
        start.countDown()
        threadA.join(4_000)
        threadB.join(4_000)

        assertFalse("threadA stalled", threadA.isAlive)
        assertFalse("threadB stalled", threadB.isAlive)
        failure.get()?.let { throw it }
    }
}
