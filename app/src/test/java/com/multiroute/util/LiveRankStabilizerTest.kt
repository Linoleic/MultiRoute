package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveRankStabilizerTest {

    private data class Item(
        val id: String,
        val speed: Long,
        val tieBreak: Int = 0
    )

    private val secondary = compareByDescending<Item> { it.tieBreak }.thenBy { it.id }

    @Test
    fun initialEmptyOrder_sortsStrictlyByMetricThenSecondary() {
        val items = listOf(
            Item("b", speed = 5_000L, tieBreak = 1),
            Item("a", speed = 10_000L, tieBreak = 1),
            Item("c", speed = 5_000L, tieBreak = 5)
        )
        val sorted = LiveRankStabilizer.stabilizeOrder(
            items = items,
            previousOrder = emptyList<String>(),
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        assertEquals(listOf("a", "c", "b"), sorted.map { it.id })
    }

    @Test
    fun hysteresisHoldsOrderWithinMargin_andSwapsPastMargin() {
        val prev = listOf("a", "b")

        // 'b' leads by 600 B/s (< 1024 B/s minAbsoluteDelta and < 15% of 10_000): hold "a" ahead of "b"
        val withinAbs = listOf(
            Item("a", speed = 10_000L),
            Item("b", speed = 10_600L)
        )
        val held1 = LiveRankStabilizer.stabilizeOrder(
            items = withinAbs,
            previousOrder = prev,
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        assertEquals(listOf("a", "b"), held1.map { it.id })

        // 'b' leads by 1200 B/s (< 15% of 10_000 = 1500): still hold "a" ahead of "b"
        val withinPct = listOf(
            Item("a", speed = 10_000L),
            Item("b", speed = 11_200L)
        )
        val held2 = LiveRankStabilizer.stabilizeOrder(
            items = withinPct,
            previousOrder = prev,
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        assertEquals(listOf("a", "b"), held2.map { it.id })

        // 'b' leads by 2000 B/s (>= max(1024, 1500)): overtake!
        val overtake = listOf(
            Item("a", speed = 10_000L),
            Item("b", speed = 12_000L)
        )
        val swapped = LiveRankStabilizer.stabilizeOrder(
            items = overtake,
            previousOrder = prev,
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        assertEquals(listOf("b", "a"), swapped.map { it.id })
    }

    @Test
    fun zeroSpeedIncumbentsStayStable_whileActiveProcessOvertakesIdle() {
        val prev = listOf("idle1", "idle2", "idle3")
        val items = listOf(
            Item("idle1", speed = 0L, tieBreak = 1),
            Item("idle2", speed = 0L, tieBreak = 99),
            Item("idle3", speed = 28L, tieBreak = 1)
        )
        val result = LiveRankStabilizer.stabilizeOrder(
            items = items,
            previousOrder = prev,
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        // Even 28 B/s (< minAbsoluteDelta) immediately overtakes 0 B/s idle incumbents;
        // idle1 & idle2 remain in incumbent order.
        assertEquals(listOf("idle3", "idle1", "idle2"), result.map { it.id })
    }

    @Test
    fun newcomerInsertsAtCorrectRankWithoutDisruptingIncumbents() {
        val prev = listOf("a", "b")
        val items = listOf(
            Item("a", speed = 10_000L),
            Item("b", speed = 10_500L),
            Item("new_top", speed = 20_000L),
            Item("new_mid", speed = 10_200L)
        )
        val result = LiveRankStabilizer.stabilizeOrder(
            items = items,
            previousOrder = prev,
            keyOf = { it.id },
            primaryMetric = { it.speed },
            secondaryComparator = secondary
        )
        assertEquals("new_top", result.first().id)
        assertEquals(setOf("new_top", "a", "b", "new_mid"), result.map { it.id }.toSet())
    }
}
