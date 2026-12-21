package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.IP_BIN

/** Live sync only. A batch is ordered, not atomic: stop at the first failed phase. */
internal object IpRuleBatch {
    private val families = listOf("-4", "-6")

    // Require stdin processing of multiple commands, numeric priorities and pipeline error handling.
    val probe = "set -o pipefail && " + families.joinToString(" && ") { family ->
        "n=\$({ echo rule show; echo rule show; } | $IP_BIN $family -batch - | /system/bin/grep -c '^0:') && [ \"\$n\" = 2 ]"
    }

    fun cleanup(prefs: List<Int>): List<String> {
        val keys = prefs.joinToString("|") { "$it:" }
        return families.map { family ->
            // Finish the dump before deleting anything. A live dump can skip entries during deletion.
            "rules=\$($IP_BIN $family rule show) || exit 1; " +
                "echo \"\$rules\" | while read -r key rest; do case \"\$key\" in " +
                "$keys) echo \"rule del pref \${key%:}\";; esac; done | " +
                "$IP_BIN $family -batch - || exit 1;"
        }
    }

    /** Only accepts individual sanitized rule additions emitted by RouteRuleBuilder. */
    fun install(commands: List<String>): List<String> {
        val byFamily = commands.groupBy { if (it.startsWith("$IP_BIN -6 ")) "-6" else "-4" }
        return families.mapNotNull { family ->
            val rules = byFamily[family] ?: return@mapNotNull null
            val prefix = if (family == "-4") "$IP_BIN " else "$IP_BIN -6 "
            buildString {
                append("{ ")
                for (command in rules) {
                    require(command.startsWith("${prefix}rule add ") && command.endsWith(';'))
                    val rule = command.substring(prefix.length, command.lastIndex)
                    require(rule.none { it in "';\r\n" })
                    append("echo '$rule'; ")
                }
                append("} | $IP_BIN $family -batch - || exit 1;")
            }
        }
    }
}
