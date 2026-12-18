package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootCountCacheTest {

    @Test
    fun doesNotFinalizeBeforeBootCompletesAndPicksUpIncrement() {
        var bootCompleted = false
        var liveBootCount = 567
        var fetchCalls = 0
        val cache = BootCountCache(isBootCompleted = { bootCompleted })

        assertEquals(567, cache.resolve(published = null) { fetchCalls++; liveBootCount })
        assertFalse(cache.isFinalized)
        assertEquals(1, fetchCalls)

        liveBootCount = 568
        assertEquals(568, cache.resolve(published = null) { fetchCalls++; liveBootCount })
        assertFalse(cache.isFinalized)
        assertEquals(2, fetchCalls)

        bootCompleted = true
        assertEquals(568, cache.resolve(published = "#boot:568\n10251 rmnet_data3\n") { fetchCalls++; liveBootCount })
        assertTrue(cache.isFinalized)
        assertEquals(3, fetchCalls)

        // Matching snapshot after finalization hits cache with zero IPC.
        assertEquals(568, cache.resolve(published = "#boot:568\n10251 rmnet_data3\n") { fetchCalls++; liveBootCount })
        assertEquals(3, fetchCalls)
    }

    @Test
    fun softRebootRaceRevalidatesOnHeaderMismatchAndFinalizesNewBootCount() {
        var liveBootCount = 567
        var fetchCalls = 0
        val cache = BootCountCache(isBootCompleted = { true })

        assertEquals(567, cache.resolve(published = null) { fetchCalls++; liveBootCount })
        assertTrue(cache.isFinalized)
        assertEquals(1, fetchCalls)

        // Android finishes incrementing BOOT_COUNT and app publishes #boot:568.
        liveBootCount = 568
        val newSnapshot = "#boot:568\n#dynamic:10251\n10251 rmnet_data3\n"
        assertEquals(568, cache.resolve(published = newSnapshot) { fetchCalls++; liveBootCount })
        assertEquals(2, fetchCalls)

        // Subsequent matching reads hit cache without extra IPC.
        assertEquals(568, cache.resolve(published = newSnapshot) { fetchCalls++; liveBootCount })
        assertEquals(568, cache.resolve(published = null) { fetchCalls++; liveBootCount })
        assertEquals(2, fetchCalls)
    }

    @Test
    fun staleSnapshotStillResolvesAgainstLiveBootCount() {
        val cache = BootCountCache(isBootCompleted = { true })
        assertEquals(568, cache.resolve(published = "#boot:568\n") { 568 })

        val staleSnapshot = "#boot:567\n#dynamic:10251\n10251 rmnet_data3\n"
        val resolvedBoot = cache.resolve(published = staleSnapshot) { 568 }
        assertEquals(568, resolvedBoot)
        assertEquals(
            emptyMap<Int, String>(),
            EffectiveRouteSnapshot.resolve(staleSnapshot, emptyMap(), resolvedBoot)
        )
    }
}
