package com.multiroute.util

import org.junit.Assert.*
import org.junit.Test

class RouteSyncStatusTest {
    @Test fun interruptedKernelAttemptDoesNotClaimPlannedAssignments() {
        val live = ChannelFailoverResolver.FailoverResolution(
            mapOf("wlan0" to listOf(10001, 10002)), emptyMap(), setOf(10003)
        )
        val status = RouteSyncStatus(requested = 4)
            .applying(RoutePlan.resolve(emptyMap(), emptyMap(), live)).copy(finished = true)
        assertEquals(2, status.planned)
        assertEquals(1, status.blocked)
        assertFalse(status.successful)
        assertTrue(status.summary().contains("kernel=UNCONFIRMED"))
        assertFalse(status.summary().contains("10001"))
    }

    @Test fun failedPublicationAndOptionalAccountingHaveDifferentOutcomes() {
        val partial = RouteSyncStatus(kernel = RouteSyncStatus.Kernel.APPLIED,
            publication = RoutePublication(false, true, true), accounting = true, finished = true)
        assertFalse(partial.successful)
        val degraded = partial.copy(publication = RoutePublication(true, true, true), accounting = false)
        assertTrue(degraded.successful)
        assertFalse(degraded.copy(interrupted = true).successful)
        assertTrue(degraded.summary().contains("accounting=false"))
    }
}
