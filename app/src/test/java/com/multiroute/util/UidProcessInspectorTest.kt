package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UidProcessInspectorTest {

    @Test
    fun systemUidCatalog_matchesStandardAospAndPseudoUidsOnly() {
        val expected = listOf(0, 1000, 1001, 1002, 1010, 1014, 1020, 1021, 1027, 1029, 1051, 1068, 1073, 2000, 9999, -4, -5)
        for (uid in expected) {
            assertNotNull("Expected SystemUidCatalog entry for UID $uid", SystemUidCatalog.find(uid))
            assertTrue(SystemUidCatalog.isSystemOrSpecialUid(uid))
        }
        assertNull(SystemUidCatalog.find(10315))
        assertNull(SystemUidCatalog.find(6110))
        assertFalse(SystemUidCatalog.isSystemOrSpecialUid(10315))
    }

    @Test
    fun parsePsOutput_excludesKernelThreadsAndTracksUidByPid() {
        val lines = listOf(
            "  UID USER           PID NAME",
            "    0 root             1 init",
            "    0 root             2 [kthreadd]",
            "    0 root           123 [kworker/u16:2]",
            "    0 root         20177 adbd",
            " 1020 mdnsr        20215 mdnsd",
            "10315 u0_a315      20114 com.tencent.mm"
        )
        val parsed = UidProcessInspector.parsePsOutput(lines, targetUid = 0)
        assertEquals(2, parsed.kernelThreadCount)
        assertEquals(listOf("init", "adbd"), parsed.userProcesses.map { it.name })
        assertEquals(0, parsed.uidByPid[20177])
        assertEquals(1020, parsed.uidByPid[20215])
        assertEquals(10315, parsed.uidByPid[20114])
    }

    @Test
    fun parseSsOutput_handlesOmittedUid0_tcpInfoBytes_andOrphanTimeWait() {
        val uidByPid = mapOf(
            7527 to 0,
            20177 to 0,
            20215 to 1020
        )
        val ssLines = listOf(
            "tcp    LISTEN     0      4096   127.0.0.1:9091               0.0.0.0:*                   users:((\"netproxyctl\",pid=7527,fd=11)) ino:109343 sk:3106 <->",
            "tcp    ESTAB      0      24       [::ffff:192.168.1.207]:5555                 [::ffff:192.168.1.158]:12521           users:((\"adbd\",pid=20177,fd=19)) ino:190898 sk:9283 fwmark:0x1f0064 <->",
            "\t sack cubic wscale:8,9 rto:228 bytes_acked:46905415 bytes_received:259221997 segs_out:67213",
            "tcp    TIME-WAIT  0      0        192.168.1.207:44444          1.2.3.4:443                timer:(timewait,10sec,0) ino:0 sk:999 -->",
            "udp    UNCONN     0      0      0.0.0.0:5353               0.0.0.0:*                   users:((\"mdnsd\",pid=20215,fd=5)) uid:1020 ino:4426595 sk:366b0 <->",
            "udp    UNCONN     0      0      [::]:5353               [::]:*                   users:((\"mdnsd\",pid=20215,fd=7)) uid:1020 ino:4426597 sk:366b2 v6only:1 <->"
        )

        val uid0Procs = UidProcessInspector.parseSsOutput(ssLines, targetUid = 0, uidByPid = uidByPid)
        assertEquals(2, uid0Procs.size)
        // adbd has external activity + bytes, so it sorts before loopback-only netproxyctl
        val adbd = uid0Procs[0]
        assertEquals("adbd", adbd.processName)
        assertEquals(20177, adbd.pid)
        assertTrue(adbd.hasExternalActivity)
        assertEquals(1, adbd.tcpCount)
        assertEquals(259221997L, adbd.tcpRxBytes)
        assertEquals(46905415L, adbd.tcpTxBytes)
        assertEquals(listOf(5555), adbd.samplePorts)

        val netproxy = uid0Procs[1]
        assertEquals("netproxyctl", netproxy.processName)
        assertFalse(netproxy.hasExternalActivity)
        assertEquals(1, netproxy.listenCount)

        val uid1020Procs = UidProcessInspector.parseSsOutput(ssLines, targetUid = 1020, uidByPid = uidByPid)
        assertEquals(1, uid1020Procs.size)
        assertEquals("mdnsd", uid1020Procs[0].processName)
        assertEquals(2, uid1020Procs[0].udpCount)
        assertEquals(listOf(5353), uid1020Procs[0].samplePorts)
    }

    @Test
    fun parseCombinedShellOutput_supportsSsAvailableAndUnavailable() {
        val withSs = listOf(
            "  UID USER           PID NAME",
            "    0 root             1 init",
            "    0 root             2 [kthreadd]",
            "    0 root         20177 adbd",
            "__MR_SS_START__",
            "__MR_SS_OK__",
            "tcp    ESTAB      0      0      [::ffff:192.168.1.207]:5555   [::ffff:192.168.1.158]:12345   users:((\"adbd\",pid=20177,fd=19)) ino:1 sk:2 <->",
            "\t bytes_acked:1000 bytes_received:2000"
        )
        val resOk = UidProcessInspector.parseCombinedShellOutput(withSs, targetUid = 0, sampledAtMs = 123L)
        assertTrue(resOk.socketProbeAvailable)
        assertTrue(resOk.hasRootAccess)
        assertEquals(1, resOk.activeSocketProcesses.size)
        assertEquals("adbd", resOk.activeSocketProcesses[0].processName)
        assertEquals(listOf("init"), resOk.otherRunningProcesses.map { it.name })
        assertEquals(1, resOk.kernelThreadCount)

        val withoutSs = listOf(
            "  UID USER           PID NAME",
            " 1020 mdnsr        20215 mdnsd",
            "__MR_SS_START__",
            "__MR_SS_UNAVAILABLE__"
        )
        val resNoSs = UidProcessInspector.parseCombinedShellOutput(withoutSs, targetUid = 1020, sampledAtMs = 456L)
        assertFalse(resNoSs.socketProbeAvailable)
        assertTrue(resNoSs.activeSocketProcesses.isEmpty())
        assertEquals(listOf("mdnsd"), resNoSs.otherRunningProcesses.map { it.name })
    }
}
