package com.multiroute.util

/**
 * Hysteresis-based rank stabilizer for 1 Hz live traffic lists.
 *
 * Displayed speeds always remain real instantaneous values, while list ordering
 * only swaps two previously ordered items when the trailing item exceeds the
 * leading item by at least [minAbsoluteDelta] and [minRelativeMargin] of the leader.
 */
object LiveRankStabilizer {

    fun <T, K> stabilizeOrder(
        items: List<T>,
        previousOrder: List<K>,
        keyOf: (T) -> K,
        primaryMetric: (T) -> Long,
        secondaryComparator: Comparator<T>,
        minAbsoluteDelta: Long = 256L,
        minRelativeMargin: Double = 0.15
    ): List<T> {
        if (items.size <= 1) return items
        val strictComparator = compareByDescending(primaryMetric).then(secondaryComparator)
        if (previousOrder.isEmpty()) {
            return items.sortedWith(strictComparator)
        }

        val prevIndexByKey = HashMap<K, Int>(previousOrder.size)
        previousOrder.forEachIndexed { idx, key -> prevIndexByKey.putIfAbsent(key, idx) }

        val incumbents = ArrayList<T>(items.size)
        val newcomers = ArrayList<T>()
        for (item in items) {
            if (prevIndexByKey.containsKey(keyOf(item))) {
                incumbents.add(item)
            } else {
                newcomers.add(item)
            }
        }
        incumbents.sortBy { prevIndexByKey.getValue(keyOf(it)) }
        newcomers.sortWith(strictComparator)

        val working = ArrayList<T>(items.size)
        working.addAll(incumbents)
        working.addAll(newcomers)

        var changed = true
        while (changed) {
            changed = false
            for (i in 0 until working.size - 1) {
                val left = working[i]
                val right = working[i + 1]
                if (shouldSwap(
                        left = left,
                        right = right,
                        prevIndexByKey = prevIndexByKey,
                        keyOf = keyOf,
                        primaryMetric = primaryMetric,
                        secondaryComparator = secondaryComparator,
                        minAbsoluteDelta = minAbsoluteDelta,
                        minRelativeMargin = minRelativeMargin
                    )
                ) {
                    working[i] = right
                    working[i + 1] = left
                    changed = true
                }
            }
        }
        return working
    }

    private fun <T, K> shouldSwap(
        left: T,
        right: T,
        prevIndexByKey: Map<K, Int>,
        keyOf: (T) -> K,
        primaryMetric: (T) -> Long,
        secondaryComparator: Comparator<T>,
        minAbsoluteDelta: Long,
        minRelativeMargin: Double
    ): Boolean {
        val leftMetric = primaryMetric(left)
        val rightMetric = primaryMetric(right)
        val leftPrevIdx = prevIndexByKey[keyOf(left)]
        val rightPrevIdx = prevIndexByKey[keyOf(right)]

        if (leftPrevIdx != null && rightPrevIdx != null && leftPrevIdx < rightPrevIdx) {
            if (rightMetric <= leftMetric) return false
            // Never trap an actively transmitting item behind an idle (0 B/s) incumbent.
            if (leftMetric == 0L && rightMetric > 0L) return true
            val requiredGain = maxOf(minAbsoluteDelta, (leftMetric * minRelativeMargin).toLong())
            return (rightMetric - leftMetric) >= requiredGain
        }

        if (rightMetric > leftMetric) return true
        if (rightMetric < leftMetric) return false
        return secondaryComparator.compare(right, left) < 0
    }
}
