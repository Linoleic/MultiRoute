package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.DNS6_FILTER_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_NAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS6_SNAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_MANGLE_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_NAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.DNS_SNAT_CHAIN
import com.multiroute.util.RouteRuleBuilder.IP6TABLES_BIN
import com.multiroute.util.RouteRuleBuilder.IPTABLES_BIN

/** Shared DNS rule bodies, rendered either as individual commands or table-scoped transactions. */
internal class DnsFirewall(
    private val restore: Boolean,
    private val ipv6: Ipv6KernelCapabilities? = null
) {
    private val binary = if (ipv6 == null) IPTABLES_BIN else IP6TABLES_BIN
    private val commands = mutableListOf<String>()
    private val entries = mutableMapOf<String, MutableList<String>>()

    fun legacy(command: String) {
        if (!restore) commands += command
    }

    fun policy(command: String) {
        commands += if (restore) command.removeSuffix(";") + " || exit 1;" else command
    }

    fun append(table: String, chain: String, args: String) {
        val rule = "-A $chain $args"
        if (restore) {
            require(rule.none { it in "'\r\n" })
            entries.getOrPut(chain) { mutableListOf() } += rule
        } else {
            commands += "$binary -t $table $rule;"
        }
    }

    fun build(): List<String> {
        if (!restore) return commands
        if (ipv6 == null || ipv6.ip6tablesMangle) {
            table("mangle", if (ipv6 == null) DNS_MANGLE_CHAIN else DNS6_MANGLE_CHAIN)
        }
        if (ipv6 == null) {
            table("nat", DNS_NAT_CHAIN, DNS_SNAT_CHAIN)
        } else {
            if (ipv6.ip6tablesNat) table("nat", DNS6_NAT_CHAIN, DNS6_SNAT_CHAIN)
            if (ipv6.ip6tablesFilter) table("filter", DNS6_FILTER_CHAIN)
        }
        return commands
    }

    private fun table(table: String, vararg chains: String) {
        // Count only exact, unconditional jumps. Never interpolate a line from the system ruleset
        // into restore input. A concurrent removal makes the transaction fail instead of flushing.
        val body = StringBuilder("{ echo '*$table'; ")
        for (chain in chains) body.append("echo ':$chain - [0:0]'; ")
        for (chain in chains) {
            val hook = if (chain == DNS_SNAT_CHAIN || chain == DNS6_SNAT_CHAIN) "POSTROUTING" else "OUTPUT"
            val jump = "$hook -j $chain"
            val count = "mr_$hook"
            commands += "$count=\$($binary -w 2 -t $table -S $hook | " +
                "/system/bin/awk '\$0 == \"-A $jump\" { n++ } END { print n+0 }') || exit 1;"
            val rules = entries[chain].orEmpty()
            body.append("echo '-F $chain'; ")
            for (rule in rules) body.append("echo '$rule'; ")
            if (ipv6 == null && table == "nat" && rules.isNotEmpty()) {
                // Existing IPv4 NAT jumps keep their position relative to other apps.
                body.append("if [ \"\$$count\" -eq 0 ]; then echo '-A $jump'; fi; ")
                continue
            }
            body.append("while [ \"\$$count\" -gt 0 ]; do echo '-D $jump'; $count=\$(( $count - 1 )); done; ")
            when {
                rules.isEmpty() && ipv6 != null -> body.append("echo '-X $chain'; ")
                rules.isEmpty() -> Unit
                table == "mangle" -> body.append("echo '-I OUTPUT 1 -j $chain'; ")
                else -> body.append("echo '-A $jump'; ")
            }
        }
        body.append("echo COMMIT; } | $binary-restore --noflush -w 2 || exit 1;")
        commands += body.toString()
    }

    companion object {
        /** Dry-run a private chain, without committing or assuming IPv6 NAT support. */
        fun probe(ipv6: Boolean): String {
            val binary = if (ipv6) IP6TABLES_BIN else IPTABLES_BIN
            val table = if (ipv6) "filter" else "nat"
            return "set -o pipefail && $binary -w 2 -t $table -S OUTPUT | " +
                "/system/bin/awk 'END { exit (NR == 0) }' && " +
                "{ echo '*$table'; echo ':MR_DNS_PROBE - [0:0]'; echo '-F MR_DNS_PROBE'; " +
                "echo '-X MR_DNS_PROBE'; echo COMMIT; } | $binary-restore --noflush -w 2 --test"
        }
    }
}
