package com.multiroute.util

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Only requests already waiting when a successful sync *started* can share its result. */
internal class RouteSyncGate {
    private val lock = Mutex()
    private val requested = AtomicLong()
    private var completedThrough = 0L

    // Observing counters must not invalidate coalesced sync requests.
    suspend fun <T> withSnapshot(block: () -> T): T = lock.withLock { block() }

    suspend fun <T> withConfigLock(block: suspend () -> T): T = lock.withLock {
        completedThrough = 0L
        block()
    }

    suspend fun sync(block: suspend () -> Boolean): Boolean {
        val ticket = requested.incrementAndGet()
        return lock.withLock {
            if (ticket <= completedThrough) return@withLock true
            // Requests arriving during the read/apply window need a fresh snapshot. Never
            // acknowledge queued callers on the strength of a failed or cancelled attempt.
            val through = requested.get()
            completedThrough = 0L
            block().also { if (it) completedThrough = through }
        }
    }
}
