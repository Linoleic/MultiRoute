package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveProcessTrafficMonitorTest {

    @Test
    fun parsePsUidMap_and_parseSsSockets_handleUid0AndOrphanTimeWait() {
        val psLines = listOf(
            "  UID USER           PID NAME",
            "    0 root         20177 adbd",
            " 1020 mdnsr        20215 mdnsd",
            "10315 u0_a315      20114 com.tencent.mm"
        )
        val uidMap = LiveProcessTrafficParser.parsePsUidMap(psLines)
        assertEquals(0, uidMap[20177])
        assertEquals(1020, uidMap[20215])
        assertEquals(10315, uidMap[20114])

        val ssLines = listOf(
            "tcp    LISTEN     0      4096   127.0.0.1:9091   0.0.0.0:*   users:((\"netproxyctl\",pid=7527,fd=11)) ino:109343 sk:3106 <->",
            "tcp    ESTAB      0      24     [::ffff:192.168.1.207]:5555 [::ffff:192.168.1.158]:12521 users:((\"adbd\",pid=20177,fd=19)) ino:190898 sk:9283 <->",
            "\t bytes_acked:1000 bytes_received:2000",
            "tcp    TIME-WAIT  0      0      192.168.1.207:44444 1.2.3.4:443 timer:(timewait,10sec,0) ino:0 sk:999 -->",
            "udp    UNCONN     0      0      0.0.0.0:5353     0.0.0.0:*   users:((\"mdnsd\",pid=20215,fd=5)) uid:1020 ino:4426595 sk:366b0 <->"
        )
        val sockets = LiveProcessTrafficParser.parseSsSockets(ssLines, uidMap)
        assertEquals(3, sockets.size)
        assertTrue(sockets[0].isLoopbackListen)
        assertEquals(0, sockets[1].uid)
        assertEquals(2000L, sockets[1].rxBytes)
        assertEquals(1000L, sockets[1].txBytes)
        assertEquals(1020, sockets[2].uid)
        assertFalse(sockets[2].isLoopbackListen)
    }

    @Test
    fun tracker_computesDeltaTcpRates_clampsDecreases_andResetsOnStaleGap() {
        val tracker = LiveProcessTrafficTracker(staleGapMs = 10_000L)

        fun sampleLines(rx: Long, tx: Long): List<String> = listOf(
            "  UID USER           PID NAME",
            "    0 root         20177 adbd",
            "__MR_SS_START__",
            "__MR_SS_OK__",
            "tcp    ESTAB      0      0   [::ffff:192.168.1.207]:5555 [::ffff:192.168.1.158]:12521 users:((\"adbd\",pid=20177,fd=19)) ino:190898 sk:9283 <->",
            "\t bytes_acked:$tx bytes_received:$rx"
        )

        val s0 = tracker.processSample(sampleLines(rx = 10_000L, tx = 2_000L), nowMs = 1_000L)
        assertTrue(s0.hasRootAccess)
        assertTrue(s0.socketProbeAvailable)
        assertEquals(1, s0.processes.size)
        assertEquals(0L, s0.processes[0].rxBytesPerSec)
        assertEquals(0L, s0.processes[0].txBytesPerSec)

        // +2s, +20_000 RX, +4_000 TX => 10_000 B/s RX, 2_000 B/s TX, records lastActiveAtMs
        val s1 = tracker.processSample(sampleLines(rx = 30_000L, tx = 6_000L), nowMs = 3_000L)
        assertEquals(10_000L, s1.processes[0].rxBytesPerSec)
        assertEquals(2_000L, s1.processes[0].txBytesPerSec)
        assertEquals(3_000L, s1.processes[0].lastActiveAtMs)

        // Counter reset/decrease => clamped to 0, preserves lastActiveAtMs = 3_000L
        val s2 = tracker.processSample(sampleLines(rx = 500L, tx = 100L), nowMs = 5_000L)
        assertEquals(0L, s2.processes[0].rxBytesPerSec)
        assertEquals(0L, s2.processes[0].txBytesPerSec)
        assertEquals(3_000L, s2.processes[0].lastActiveAtMs)

        // Stale gap (> 10s) => baseline reset, rates 0
        val s3 = tracker.processSample(sampleLines(rx = 50_000L, tx = 10_000L), nowMs = 20_000L)
        assertEquals(0L, s3.processes[0].rxBytesPerSec)
    }

    @Test
    fun parser_prefersFullPsNameOverTruncatedSsComm() {
        val psLines = listOf(
            "  UID USER           PID NAME",
            "10398 u0_a398      15670 com.follow.clash"
        )
        val psMap = LiveProcessTrafficParser.parsePsProcessMap(psLines)
        assertEquals("com.follow.clash", psMap[15670]?.name)
        assertEquals(10398, psMap[15670]?.uid)

        val ssLines = listOf(
            "tcp    ESTAB      0      0   10.0.0.2:44321 1.1.1.1:443 users:((\"om.follow.clash\",pid=15670,fd=42)) ino:555 sk:12 <->",
            "\t bytes_acked:1200 bytes_received:3400"
        )
        val sockets = LiveProcessTrafficParser.parseSsSockets(
            lines = ssLines,
            uidByPid = psMap.mapValues { it.value.uid },
            nameByPid = psMap.mapValues { it.value.name }
        )
        assertEquals(1, sockets.size)
        assertEquals("com.follow.clash", sockets[0].processName)
        assertEquals(10398, sockets[0].uid)
    }
}
