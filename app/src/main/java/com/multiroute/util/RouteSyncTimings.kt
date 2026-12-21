package com.multiroute.util

/** Per-call monotonic timings. Keep queue delay separate from time spent holding the route lock. */
internal class RouteSyncTimings(private val nowNs: () -> Long = System::nanoTime) {
    private val start = nowNs()
    private var previous = start
    private val stages = StringBuilder()

    fun mark(stage: String) {
        val now = nowNs()
        stages.append(" $stage=").append((now - previous) / 1_000_000)
        previous = now
    }

    fun summary(success: Boolean): String {
        mark(if (stages.isEmpty()) "sharedWait" else "finish")
        return "Route sync finished ok=$success totalMs=${(previous - start) / 1_000_000}$stages"
    }
}
