package com.multiroute.util

/** Share the same lazy probes for DNS and accounting, without assuming IPv6 filter == mangle. */
internal class FirewallSupport(private val shell: RootShellExecutor) {
    val restore4 by lazy { shell.executeCommand(DnsFirewall.probe(ipv6 = false)) }
    val restore6 by lazy { shell.executeCommand(DnsFirewall.probe(ipv6 = true)) }
}

internal class KernelRouteExecutor(
    private val shell: RootShellExecutor,
    private val firewall: FirewallSupport = FirewallSupport(shell),
    private val legacyTimeoutSeconds: Long = 15L
) {
    private val batch by lazy { shell.executeCommand(IpRuleBatch.probe) }

    data class Result(val success: Boolean, val scriptMs: Long, val batch: Boolean,
                      val restore4: Boolean, val restore6: Boolean)

    fun apply(plan: KernelRoutePlan, cleanup: Boolean): Result {
        val restore4 = firewall.restore4
        val restore6 = plan.ipv6.probed && plan.ipv6.ip6tablesFilter && firewall.restore6
        val script = plan.liveScript(batch, restore4, restore6)
        val start = System.nanoTime()
        // A partial batch may already protect UIDs. Disable implicit pooled-session
        // replay too, and give only legacy non-cleanup scripts a second attempt.
        val retry = !cleanup && !batch && !restore4 && !restore6
        fun attempt(): Boolean {
            val result = shell.runCommand(script, timeoutSeconds = if (retry) legacyTimeoutSeconds else 30L,
                retryStaleSession = false)
            return result.completedCleanly && !result.timedOut && result.exitCode == 0
        }
        val success = attempt() || (retry && attempt())
        return Result(success, (System.nanoTime() - start) / 1_000_000, batch, restore4, restore6)
    }
}
