package com.multiroute.util

/**
 * In-memory evidence for the last successful route sync. Reads and updates share the route gate.
 * Never reuse a previous process's traffic as evidence for a newly adopted route.
 */
internal class EgressVerificationWindow(
    val expected: Map<Int, String> = emptyMap(),
    private val baseline: Map<Int, Map<String, Long>> = emptyMap()
) {
    fun summarize(counters: StatsCounters): Map<Int, AppTrafficSnapshot> {
        // An installed TX row exists even at zero packets. A missing row is not an idle route.
        val confirmed = expected.filter { (uid, iface) -> counters[uid]?.containsKey(iface) == true }
        return AppTrafficStatsParser.summarizeBidirectional(counters, confirmed, baseline)
    }

    fun applied(routes: Map<String, List<Int>>, updates: List<StatsUpdate>): EgressVerificationWindow {
        val targets = buildMap {
            for ((iface, uids) in routes) for (uid in uids) put(uid, iface)
        }
        // The inventory precedes the edit. Only retained rows contribute to the next baseline.
        val next = targets.mapValues { (uid, iface) ->
            val previous = baseline[uid].orEmpty()
            val retained = mutableMapOf<String, Long>()
            var replaced = false
            for (update in updates) {
                for ((name, counter) in update.counters[uid].orEmpty()) {
                    val removed = update.removed[uid]?.get(name)?.txPackets ?: 0L
                    if (removed > 0) replaced = true
                    val packets = counter.txPackets - removed
                    if (packets > 0) retained[name] = (retained[name] ?: 0L) + packets
                }
            }
            if (expected[uid] == iface && !replaced && previous.all { (name, n) -> (retained[name] ?: 0L) >= n }) {
                previous
            } else retained
        }
        return EgressVerificationWindow(targets, next)
    }
}
