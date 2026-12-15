package com.multiroute.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class DiagnosticEventLogTest {

    @Before
    fun setUp() {
        DiagnosticEventLog.clear()
    }

    @After
    fun tearDown() {
        DiagnosticEventLog.clear()
    }

    @Test
    fun `ring buffer keeps latest DEFAULT_CAPACITY entries in chronological order`() {
        for (i in 1..100) {
            DiagnosticEventLog.record("TestTag", "event-$i", level = "I", timestampMs = 1_700_000_000_000L + i)
        }
        val snap = DiagnosticEventLog.snapshot()
        assertEquals(DiagnosticEventLog.DEFAULT_CAPACITY, snap.size)
        assertEquals("event-21", snap.first().message)
        assertEquals("event-100", snap.last().message)
    }

    @Test
    fun `record collapses newlines, rejects blank messages, and truncates long messages`() {
        DiagnosticEventLog.record("TestTag", "   \n\t  ")
        assertTrue(DiagnosticEventLog.snapshot().isEmpty())

        DiagnosticEventLog.record("TestTag", "line1\r\nline2\n  line3")
        assertEquals("line1 line2 line3", DiagnosticEventLog.snapshot().single().message)

        DiagnosticEventLog.clear()
        val longMsg = "a".repeat(400)
        DiagnosticEventLog.record("TestTag", longMsg)
        val recorded = DiagnosticEventLog.snapshot().single().message
        assertEquals(320, recorded.length)
        assertTrue(recorded.endsWith("..."))
    }

    @Test
    fun `formatRecent outputs expected timestamp level tag and message`() {
        DiagnosticEventLog.record(
            tag = "RouteSync",
            message = "Sync ok (12ms)",
            level = "i",
            timestampMs = 1_700_000_000_123L
        )
        val formatted = DiagnosticEventLog.formatRecent(
            maxEntries = 10,
            timeZone = TimeZone.getTimeZone("UTC")
        )
        assertEquals(1, formatted.size)
        assertEquals("11-14 22:13:20.123 I/RouteSync: Sync ok (12ms)", formatted.single())
    }

    @Test
    fun `entriesFlow updates and category filtering works`() {
        assertTrue(DiagnosticEventLog.entriesFlow.value.isEmpty())

        DiagnosticEventLog.record("RouteSync", "Sync ok", timestampMs = 1_000L)
        DiagnosticEventLog.record("FailoverProbe", "probe ok", timestampMs = 2_000L)
        DiagnosticEventLog.record("Failover", "Backup active", timestampMs = 3_000L)
        DiagnosticEventLog.record("DualSim", "Rearmed", timestampMs = 4_000L)
        DiagnosticEventLog.record("CaptivePortal", "Preset=miui", timestampMs = 5_000L)

        val all = DiagnosticEventLog.entriesFlow.value
        assertEquals(5, all.size)
        assertEquals(5, DiagnosticEventLog.filterEntries(all, DiagnosticEventLog.EventCategory.ALL).size)
        assertEquals(1, DiagnosticEventLog.filterEntries(all, DiagnosticEventLog.EventCategory.ROUTE_SYNC).size)
        assertEquals(2, DiagnosticEventLog.filterEntries(all, DiagnosticEventLog.EventCategory.FAILOVER).size)
        assertEquals(1, DiagnosticEventLog.filterEntries(all, DiagnosticEventLog.EventCategory.DUAL_SIM).size)
        assertEquals(1, DiagnosticEventLog.filterEntries(all, DiagnosticEventLog.EventCategory.OTHER).size)

        DiagnosticEventLog.clear()
        assertTrue(DiagnosticEventLog.entriesFlow.value.isEmpty())
    }
}
