package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.STATS_IN_MANGLE_CHAIN as IN
import com.multiroute.util.RouteRuleBuilder.STATS_MANGLE_CHAIN as OUT

internal typealias StatsCounters = Map<Int, Map<String, BidirectionalCounter>>

/** A table-local edit script. Never redeclare or flush a live chain: both reset its counters. */
internal data class StatsUpdate(
    val binary: String,
    val edits: List<String>,
    val counters: StatsCounters,
    val removed: StatsCounters
) {
    fun script(restore: Boolean, test: Boolean = false): String {
        require(!test || restore)
        if (edits.isEmpty()) return ""
        if (!restore) return edits.joinToString(" ") { "$binary -t mangle $it || exit 1;" }
        val body = edits.joinToString(" ") { "echo '$it';" }
        val dryRun = if (test) " --test" else ""
        return "{ echo '*mangle'; $body echo COMMIT; } | $binary-restore --noflush -w 2$dryRun || exit 1;"
    }
}

internal object StatsFirewall {
    private val counts = Regex(""" -c (\d+) (\d+)""")
    private val selector = Regex("""(-m (?:owner --uid-owner|connmark --mark) \S+) ((?:! )?-[iosd] \S+)""")
    private val stamp = Regex("""--uid-owner (\d+) -j CONNMARK --set-xmark (\S+)""")
    private val traffic = Regex("""(! )?-[oi] (\S+) -m (owner --uid-owner|connmark --mark) (\S+) -j RETURN$""")
    private val hooks = mapOf(OUT to "POSTROUTING", IN to "INPUT")

    fun read(binary: String, wait: Boolean) =
        if (wait) "$binary -w 2 -t mangle -S -v" else "$binary -t mangle -S -v"

    // Match the inventory used for pre-edit checkpoints. Never replace a combined
    // baseline with a partial family total, even when the other family succeeded.
    fun sample(includeV6: Boolean, readTable: (String) -> ShellExecResult): StatsCounters? {
        val binaries = listOfNotNull(RouteRuleBuilder.IPTABLES_BIN,
            RouteRuleBuilder.IP6TABLES_BIN.takeIf { includeV6 })
        return try {
            sum(binaries.map { binary ->
                val result = readTable(binary)
                if (!result.completedCleanly || result.timedOut || result.exitCode != 0) return null
                // An empty target exposes all existing counters. No edits are executed.
                plan(binary, result.output, emptyList()).counters
            })
        } catch (_: IllegalArgumentException) {
            null // Incomplete inventory or unrecognized vendor output.
        }
    }

    // Filter before parsing. Avoid spawning a shell pipeline and copying the whole table
    // through a shell variable on every link resync.
    private fun managed(line: String): Boolean =
        line.startsWith("-A $OUT ") || line.startsWith("-A $IN ") ||
            (line.startsWith("-A INPUT ") && " -j $IN" in line) ||
            (line.startsWith("-A POSTROUTING ") && " -j $OUT" in line)

    private data class Rule(val text: String, val packets: Long, val bytes: Long)

    // xtables prints interface/address selectors before the owner/connmark extension.
    private fun canonical(line: String) = selector.replace(line, "$2 $1")

    fun plan(binary: String, lines: List<String>, commands: List<String>): StatsUpdate {
        require(lines.any { it.startsWith("-P INPUT ") } && lines.any { it.startsWith("-P POSTROUTING ") })
        val rules = lines.filter(::managed).map { line ->
            val match = requireNotNull(counts.find(line))
            Rule(canonical(line.removeRange(match.range)), match.groupValues[1].toLong(), match.groupValues[2].toLong())
        }
        val prefix = "$binary -t mangle "
        val desired = commands.filter { it.startsWith("$prefix-A $OUT") }
            .map { canonical(it.removePrefix(prefix).removeSuffix(";")) }
        fun owners(rows: List<String>) = rows.mapNotNull { stamp.find(it) }.associate {
            it.groupValues[2] to it.groupValues[1].toInt()
        }
        val oldOwners = owners(rules.map { it.text })
        val newOwners = owners(desired)
        val edits = mutableListOf<String>()
        val before = mutableMapOf<Int, MutableMap<String, BidirectionalCounter>>()
        val removed = mutableMapOf<Int, MutableMap<String, BidirectionalCounter>>()

        for ((chain, hook) in hooks) {
            val existing = lines.contains("-N $chain")
            val current = rules.filter { it.text.startsWith("-A $chain ") }
            val target = desired.filter { it.startsWith("-A $chain ") }
            val jumps = rules.count { it.text == "-A $hook -j $chain" }
            require(existing || (current.isEmpty() && jumps == 0))
            if (!existing && target.isNotEmpty()) edits += "-N $chain"
            val wantedJumps = if (target.isEmpty()) 0 else 1
            repeat((jumps - wantedJumps).coerceAtLeast(0)) { edits += "-D $hook -j $chain" }

            // Keep the ordered common rows in place. UID and interface lists are sorted by the
            // builder. Inbound rows also belong to the UID behind their mark, not just its number.
            val positions = target.withIndex().associate { it.value to it.index }
            val keep = mutableSetOf<Int>()
            var last = -1
            val deletes = mutableListOf<String>()
            for ((index, rule) in current.withIndex()) {
                val row = positions[rule.text]
                val mark = if (chain == IN) rule.text.substringAfter("--mark ", "").substringBefore(' ') else ""
                val sameOwner = mark.isEmpty() || (oldOwners[mark] != null && oldOwners[mark] == newOwners[mark])
                val retained = row != null && row > last && sameOwner
                if (retained) {
                    last = requireNotNull(row)
                    keep += last
                } else {
                    deletes += "-D $chain ${index + 1}"
                }
                val match = traffic.find(rule.text)
                if (match == null) {
                    // A vendor format we cannot attribute must not silently discard traffic.
                    require(retained || !rule.text.endsWith(" -j RETURN") ||
                        (" -i " !in rule.text && " -o " !in rule.text))
                    continue
                }
                val uid = if (chain == IN) requireNotNull(oldOwners[match.groupValues[4]])
                    else match.groupValues[4].toInt()
                val iface = if (match.groupValues[1].isEmpty()) match.groupValues[2]
                    else AppTrafficStatsParser.OTHER_INTERFACE_KEY
                fun add(to: MutableMap<Int, MutableMap<String, BidirectionalCounter>>) {
                    val byIface = to.getOrPut(uid) { mutableMapOf() }
                    val prev = byIface[iface] ?: BidirectionalCounter()
                    byIface[iface] = if (chain == IN) {
                        prev.copy(rxBytes = prev.rxBytes + rule.bytes, rxPackets = prev.rxPackets + rule.packets)
                    } else {
                        prev.copy(txBytes = prev.txBytes + rule.bytes, txPackets = prev.txPackets + rule.packets)
                    }
                }
                add(before)
                if (!retained) add(removed)
            }
            edits += deletes.asReversed()
            target.forEachIndexed { index, rule ->
                if (index !in keep) {
                    edits += if (index > last) rule
                        else "-I $chain ${index + 1} " + rule.removePrefix("-A $chain ")
                }
            }
            if (existing && target.isEmpty()) edits += "-X $chain"
            if (jumps < wantedJumps) edits += "-A $hook -j $chain"
        }
        return StatsUpdate(binary, edits, before, removed)
    }

    fun sum(snapshots: List<StatsCounters>): StatsCounters {
        val result = mutableMapOf<Int, MutableMap<String, BidirectionalCounter>>()
        for (snapshot in snapshots) for ((uid, counters) in snapshot) for ((iface, value) in counters) {
            val byIface = result.getOrPut(uid) { mutableMapOf() }
            val prev = byIface[iface] ?: BidirectionalCounter()
            byIface[iface] = BidirectionalCounter(
                prev.rxBytes + value.rxBytes, prev.rxPackets + value.rxPackets,
                prev.txBytes + value.txBytes, prev.txPackets + value.txPackets
            )
        }
        return result
    }
}
