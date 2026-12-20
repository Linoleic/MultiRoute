package com.multiroute.receiver

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootRestoreCoordinatorTest {

    @Test
    fun concurrentBroadcastCoalescesIntoSingleTrailingLinkResync() = runBlocking {
        var now = 1_000L
        val coordinator = BootRestoreCoordinator(nowMs = { now }, minFullRestoreIntervalMs = 3_000L)
        val fullStarted = CompletableDeferred<Unit>()
        val releaseFull = CompletableDeferred<Unit>()
        var fullCount = 0
        var linkResyncCount = 0

        val first = async {
            coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.FULL_BOOT,
                runFull = {
                    fullCount++
                    fullStarted.complete(Unit)
                    releaseFull.await()
                },
                runLinkResync = { linkResyncCount++ }
            )
        }

        fullStarted.await()

        val second = coordinator.runCoalesced(
            kind = BootRestoreCoordinator.RestoreKind.LINK_RESYNC,
            runFull = { fullCount++ },
            runLinkResync = { linkResyncCount++ }
        )
        assertFalse(second)

        releaseFull.complete(Unit)
        assertTrue(first.await())
        assertEquals(1, fullCount)
        assertEquals(1, linkResyncCount)
    }

    @Test
    fun fullBootWithinCooldownDowngradesToLinkResyncAndResumesAfterCooldown() = runBlocking {
        var now = 10_000L
        val coordinator = BootRestoreCoordinator(nowMs = { now }, minFullRestoreIntervalMs = 3_000L)
        var fullCount = 0
        var linkResyncCount = 0

        assertTrue(
            coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.FULL_BOOT,
                runFull = { fullCount++ },
                runLinkResync = { linkResyncCount++ }
            )
        )
        assertEquals(1, fullCount)
        assertEquals(0, linkResyncCount)

        now = 11_500L
        assertTrue(
            coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.FULL_BOOT,
                runFull = { fullCount++ },
                runLinkResync = { linkResyncCount++ }
            )
        )
        assertEquals(1, fullCount)
        assertEquals(1, linkResyncCount)

        now = 13_000L
        assertTrue(
            coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.FULL_BOOT,
                runFull = { fullCount++ },
                runLinkResync = { linkResyncCount++ }
            )
        )
        assertEquals(2, fullCount)
        assertEquals(1, linkResyncCount)
    }

    @Test
    fun linkResyncOnlyRunsLightweightPath() = runBlocking {
        val coordinator = BootRestoreCoordinator(nowMs = { 0L })
        var fullCount = 0
        var linkResyncCount = 0

        assertTrue(
            coordinator.runCoalesced(
                kind = BootRestoreCoordinator.RestoreKind.LINK_RESYNC,
                runFull = { fullCount++ },
                runLinkResync = { linkResyncCount++ }
            )
        )
        assertEquals(0, fullCount)
        assertEquals(1, linkResyncCount)
    }
}
