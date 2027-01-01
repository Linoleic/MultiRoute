package com.multiroute.util

import org.junit.Assert.*
import org.junit.Test

class RoutePublicationTest {
    @Test fun transientCacheFailureRetriesOnlyPublication() {
        val events = mutableListOf<String>()
        var attempts = 0
        val result = publishAppliedRoutes(
            publish = { events.add("cache"); ++attempts == 2 },
            cellular = { events.add("cellular"); CellularPreferenceUpdate(setOf(10022), true) },
            saveBoot = { events.add("boot"); it == setOf(10022) },
            notify = { events.add("notify") }
        )
        assertTrue(result.complete)
        assertEquals(listOf("cache", "cache", "cellular", "boot", "notify"), events)
    }

    @Test fun failedPublicationStillCleansUpBootStateWithoutNotifyingStaleReaders() {
        var saves = 0
        val result = publishAppliedRoutes(
            publish = { false },
            cellular = { CellularPreferenceUpdate(emptySet(), true) },
            saveBoot = { ++saves == 2 },
            notify = { error("Stale cache") }
        )
        assertFalse(result.complete)
        assertFalse(result.cachePublished)
        assertTrue(result.bootSaved)
        assertEquals(2, saves)
    }

    @Test fun failedPersistenceDoesNotHideLiveChanges() {
        var notified = false
        val result = publishAppliedRoutes(
            publish = { true },
            cellular = { CellularPreferenceUpdate(setOf(10011), false) },
            saveBoot = { assertEquals(setOf(10011), it); false },
            notify = { notified = true }
        )
        assertTrue(notified)
        assertFalse(result.complete)
        assertFalse(result.cellularUpdated)
        assertFalse(result.bootSaved)
    }
}
