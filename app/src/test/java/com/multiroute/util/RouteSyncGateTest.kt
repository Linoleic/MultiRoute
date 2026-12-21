package com.multiroute.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSyncGateTest {
    @Test fun burstDuringApplyRunsExactlyOneFreshPassAfterIt() = runBlocking {
        val gate = RouteSyncGate()
        val release = CompletableDeferred<Unit>()
        var version = 0
        val reads = mutableListOf<Int>()
        val initial = async(start = CoroutineStart.UNDISPATCHED) {
            gate.sync { reads += version; release.await(); true }
        }
        val pending = List(8) {
            version++
            async(start = CoroutineStart.UNDISPATCHED) {
                gate.sync { reads += version; true }
            }
        }
        assertEquals(listOf(0), reads)
        release.complete(Unit)
        assertTrue(initial.await())
        assertTrue(pending.awaitAll().all { it })
        assertEquals(listOf(0, 8), reads)
        assertTrue(gate.sync { reads += version; true })
        assertEquals(listOf(0, 8, 8), reads)
    }

    @Test fun failureCannotAcknowledgeWaitingRequests() = runBlocking {
        val gate = RouteSyncGate()
        val release = CompletableDeferred<Unit>()
        val holder = async(start = CoroutineStart.UNDISPATCHED) { gate.withConfigLock { release.await() } }
        val failed = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { false } }
        var retried = false
        val next = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { retried = true; true } }
        release.complete(Unit)
        holder.await()
        assertFalse(failed.await())
        assertTrue(next.await() && retried)
    }

    @Test fun configChangeBetweenWaitersRequiresAnotherSnapshot() = runBlocking {
        val gate = RouteSyncGate()
        val release = CompletableDeferred<Unit>()
        val holder = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { release.await(); true } }
        val events = mutableListOf<String>()
        val before = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { events += "before"; true } }
        val change = async(start = CoroutineStart.UNDISPATCHED) { gate.withConfigLock { events += "config" } }
        val after = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { events += "after"; true } }
        release.complete(Unit)
        holder.await()
        before.await()
        change.await()
        after.await()
        assertEquals(listOf("before", "config", "after"), events)
    }

    @Test fun cancellationReleasesGateAndDoesNotSuppressNextSync() = runBlocking {
        val gate = RouteSyncGate()
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) {
            gate.sync { CompletableDeferred<Boolean>().await() }
        }
        var applied = false
        val next = async(start = CoroutineStart.UNDISPATCHED) { gate.sync { applied = true; true } }
        cancelled.cancelAndJoin()
        assertTrue(next.await() && applied)
    }

    @Test fun totalIncludesQueueAndPostApplyWork() {
        var ms = 10L
        val timer = RouteSyncTimings { ms * 1_000_000 }
        ms += 2
        timer.mark("queue")
        ms += 13
        timer.mark("apply")
        ms += 7
        assertEquals("Route sync finished ok=true totalMs=22 queue=2 apply=13 finish=7", timer.summary(true))
        val shared = RouteSyncTimings { ms * 1_000_000 }
        ms += 4
        assertEquals("Route sync finished ok=true totalMs=4 sharedWait=4", shared.summary(true))
    }
}
