package com.multiroute.util

import com.multiroute.data.TrafficHistoryCodec
import com.multiroute.data.TrafficHistoryLedger
import com.multiroute.data.TrafficHistoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsFirewallTest {
    private val bin = RouteRuleBuilder.IPTABLES_BIN
    private val base = listOf("-P INPUT ACCEPT -c 0 0", "-P POSTROUTING ACCEPT -c 0 0")
    private val old = base + listOf(
        "-N MULTIROUTE_STATS",
        "-N MULTIROUTE_STATS_IN",
        "-A POSTROUTING -c 2 300 -j MULTIROUTE_STATS",
        "-A INPUT -c 1 900 -j MULTIROUTE_STATS_IN",
        "-A MULTIROUTE_STATS -d 10.0.0.0/8 -m owner --uid-owner 10234 -c 8 800 -j RETURN",
        "-A MULTIROUTE_STATS -m owner --uid-owner 10234 -c 7 700 -j CONNMARK --set-xmark 0x20400000/0x3fc00000",
        "-A MULTIROUTE_STATS -o wlan0 -m owner --uid-owner 10234 -c 2 300 -j RETURN",
        "-A MULTIROUTE_STATS ! -o lo -m owner --uid-owner 10234 -c 0 0 -j RETURN",
        "-A MULTIROUTE_STATS_IN -i wlan0 -m connmark --mark 0x20400000/0x3fc00000 -c 1 900 -j RETURN"
    )
    private val desired = listOf(
        "-A MULTIROUTE_STATS -m owner --uid-owner 10234 -d 10.0.0.0/8 -j RETURN",
        "-A MULTIROUTE_STATS -m owner --uid-owner 10234 -j CONNMARK --set-xmark 0x20400000/0x3fc00000",
        "-A MULTIROUTE_STATS -m owner --uid-owner 10234 -o wlan0 -j RETURN",
        "-A MULTIROUTE_STATS -m owner --uid-owner 10234 ! -o lo -j RETURN",
        "-A MULTIROUTE_STATS_IN -m connmark --mark 0x20400000/0x3fc00000 -i wlan0 -j RETURN"
    ).map { "$bin -t mangle $it;" }

    @Test fun failedFamilyReadDoesNotResetHistoryOrLoseInterfaceSamples() {
        val state = TrafficHistoryState()
        fun sample(bytes: Long, v6: ShellExecResult) {
            val counters = StatsFirewall.sample(includeV6 = true) { binary ->
                if (binary == bin) ShellExecResult(0, old, completedCleanly = true) else v6
            }
            TrafficHistoryLedger.recordSnapshotBidirectional(state,
                mapOf("wlan0" to InterfaceByteCounters(bytes, 0)), counters.orEmpty(), 1)
        }
        val ok = ShellExecResult(0, old, completedCleanly = true)
        sample(100, ok)
        sample(110, ShellExecResult(1, base, completedCleanly = true))
        sample(120, ShellExecResult(0, old.take(1), completedCleanly = true))
        sample(130, ok)
        val totals = state.appDaily.values.single().values.single().getValue("wlan0")
        assertEquals(600L, totals.txBytes)
        assertEquals(1800L, totals.rxBytes)
        assertEquals(30L, state.channelDaily.values.single().getValue("wlan0").rxBytes)
        assertEquals(300L, StatsFirewall.sample(false) { ok }!![10234]!!["wlan0"]!!.txBytes)
    }

    @Test fun coldStartAdoptsBothDirectionsWithoutResetOrDoubleCounting() {
        val update = StatsFirewall.plan(bin, old, desired)
        assertTrue(update.edits.isEmpty())
        assertTrue(update.removed.isEmpty())
        assertEquals(BidirectionalCounter(900, 1, 300, 2), update.counters[10234]?.get("wlan0"))
        assertTrue(update.counters[10234]!!.containsKey(AppTrafficStatsParser.OTHER_INTERFACE_KEY))
    }

    @Test fun otherChainsAndConditionalJumpsAreNotManaged() {
        val mixed = old + listOf(
            "-A MULTIROUTE_STATS_EXTRA -j RETURN",
            "-A INPUT -p tcp -c 4 700 -j MULTIROUTE_STATS_IN",
            "-A OUTPUT -p udp -j RETURN",
            "-A POSTROUTING -c 0 0 -j MULTIROUTE_STATS"
        )
        val update = StatsFirewall.plan(bin, mixed, desired)
        assertEquals(listOf("-D POSTROUTING -j MULTIROUTE_STATS"), update.edits)
        assertTrue(update.removed.isEmpty())
    }

    @Test fun installUsesScopedBatchAndPortableFallback() {
        for (binary in listOf(bin, RouteRuleBuilder.IP6TABLES_BIN)) {
            val update = StatsFirewall.plan(binary, base, RouteRuleBuilder.buildStatsAccountingCommands(
                listOf(10234), listOf("wlan0"), true
            ))
            val batch = update.script(true)
            assertTrue(batch.contains("$binary-restore --noflush -w 2 || exit 1;"))
            assertTrue(batch.contains("-N MULTIROUTE_STATS_IN"))
            assertTrue(batch.contains("-A INPUT -j MULTIROUTE_STATS_IN"))
            assertTrue(batch.contains("-A POSTROUTING -j MULTIROUTE_STATS"))
            assertFalse(batch.contains("-F "))
            assertFalse(batch.contains("-Z "))
            assertTrue(update.script(false).startsWith("$binary -t mangle -N MULTIROUTE_STATS"))
            assertTrue(update.script(true, test = true).contains("--test"))
        }
    }

    @Test fun addingInterfaceAndRestoringMissingHookDoesNotReplaceOtherRows() {
        val add = desired.toMutableList()
        add.add(2, desired[2].replace("wlan0", "eth0"))
        val update = StatsFirewall.plan(bin, old.filterNot { it.startsWith("-A INPUT ") }, add)
        assertEquals(listOf(
            "-I MULTIROUTE_STATS 3 -o eth0 -m owner --uid-owner 10234 -j RETURN",
            "-A INPUT -j MULTIROUTE_STATS_IN"
        ), update.edits)
        assertTrue(update.removed.isEmpty())
    }

    @Test fun recycledMarkCannotTransferRxToAnotherUid() {
        val update = StatsFirewall.plan(bin, old, desired.map { it.replace("10234", "10235") })
        assertEquals(900L, update.removed[10234]?.get("wlan0")?.rxBytes)
        assertTrue(update.edits.contains("-D MULTIROUTE_STATS_IN 1"))
        assertFalse(update.counters.containsKey(10235))
    }

    @Test fun cleanupDeletesInReverseOrderAndPreservesDailyHistoryAcrossRecreation() {
        val update = StatsFirewall.plan(bin, old, emptyList())
        assertEquals(update.counters, update.removed)
        assertEquals(listOf(4, 3, 2, 1), update.edits.filter { it.startsWith("-D MULTIROUTE_STATS ") }
            .map { it.substringAfterLast(' ').toInt() })
        val state = TrafficHistoryState()
        fun record(values: StatsCounters) = TrafficHistoryLedger.recordSnapshotBidirectional(
            state, emptyMap(), values, bootCount = 7
        )
        val both = StatsFirewall.sum(listOf(update.counters, update.counters))
        record(both)
        record(both)
        TrafficHistoryLedger.retireCounters(state, update.removed)
        assertEquals(1200L, state.lastAppCounters["10234:wlan0"]?.bytes)
        record(update.counters)
        TrafficHistoryLedger.retireCounters(state, update.removed)
        // Recreated counters already exceed the old values before the next sample.
        record(both)
        val totals = state.appDaily.values.flatMap { it.values }.flatMap { it.values }
        assertEquals(4800L, totals.sumOf { it.bytes })
        assertEquals(3600L, totals.sumOf { it.rxBytes })
        assertEquals(1200L, totals.sumOf { it.txBytes })
        assertEquals(12L, totals.sumOf { it.packets })
    }

    @Test fun incompleteReadCannotBeMistakenForEmptyCounters() {
        assertTrue(runCatching { StatsFirewall.plan(bin, emptyList(), desired) }.isFailure)
        assertTrue(runCatching {
            StatsFirewall.plan(bin, old.map { it.replace("-c 2 300 ", "") }, emptyList())
        }.isFailure)
        assertTrue(runCatching { TrafficHistoryCodec.decode("{", strict = true) }.isFailure)
    }
}
