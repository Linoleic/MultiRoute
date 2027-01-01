package com.multiroute.util

import com.multiroute.util.RouteRuleBuilder.BOOT_LOG_PATH
import com.multiroute.util.RouteRuleBuilder.MOBILE_DATA_PREFERRED_UIDS_KEY
import com.multiroute.util.RouteRuleBuilder.RULE_CACHE_PATH
import com.multiroute.util.RouteRuleBuilder.SETTINGS_BIN
import com.multiroute.util.RouteRuleBuilder.buildRouteReadinessProbe
import com.multiroute.util.RouteRuleBuilder.buildUidList
import com.multiroute.util.RouteRuleBuilder.isValidInterfaceName

/** Generate the standalone service.d script and cellular cleanup snippets. */
internal object BootRestoreScript {
    /**
     * Builds a self-healing boot-time recovery script for Magisk/KernelSU `service.d`.
     *
     * `service.d` runs during `late_start`, i.e. usually before Wi-Fi/cellular routing tables exist.
     * Two failure modes were observed on a real device and shape this design:
     *
     *  1. applying too early fails for every interface-dependent rule, and because applying starts with
     *     a cleanup pass it can also *delete* rules another component (the app) already installed;
     *  2. a long-running watch loop is unreliable here - the shell interpreter reads the script file
     *     incrementally, so when the app rewrites it (which it does on every sync) the running
     *     instance can die mid-flight.
     *
     * Therefore the generated script stays short-lived and only applies once **every** referenced
     * channel has a routing table, and otherwise logs and exits, leaving later network changes to the
     * app (which keeps a NetworkCallback and is woken by the module's boot broadcast).
     */
    fun buildBootRestoreScript(
        applyScript: String,
        interfaces: Collection<String>,
        logPath: String = BOOT_LOG_PATH,
        waitAttempts: Int = 36,
        waitIntervalSeconds: Int = 5,
        vpnInterfaces: Set<String> = emptySet(),
        managedCellularUids: Collection<Int> = emptySet(),
        clearCellularOnBootUids: Collection<Int> = emptySet()
    ): String {
        val safeIfaces = interfaces.filter { isValidInterfaceName(it) }.distinct().sorted()
        val logDir = logPath.substringBeforeLast('/', "/data/adb/multiroute")
        val uninstallCellularCleanup = buildUninstallCellularCleanupSnippet(managedCellularUids, indent = "    ")
        val uninstallCellularCleanupIndented = buildUninstallCellularCleanupSnippet(managedCellularUids, indent = "      ")
        val staleCellularCleanup = buildBootStaleCellularCleanupSnippet(clearCellularOnBootUids, logPath, indent = "")

        // Without any channel there is usually nothing to restore, and an empty `for` list would be a
        // shell syntax error - emit a no-op script unless channel-independent rules (e.g. IPv6 disable)
        // or stale dynamic cellular UIDs to clear on boot exist.
        if (safeIfaces.isEmpty()) {
            val trimmedApply = applyScript.trim()
            if (trimmedApply.isEmpty()) {
                val cleanupBlock = if (uninstallCellularCleanup.isNotEmpty()) "\n$uninstallCellularCleanup" else ""
                if (staleCellularCleanup.isEmpty()) {
                    return """
                        |#!/system/bin/sh
                        |# MultiRoute boot-time policy routing recovery
                        |# Generated automatically - do not edit by hand.
                        |mkdir -p $logDir && chmod 700 $logDir
                        |if [ "${'$'}(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
                        |  if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then$cleanupBlock
                        |    rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "$logPath" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
                        |    exit 0
                        |  fi
                        |fi
                        |echo "[${'$'}(date '+%Y-%m-%d %H:%M:%S')] no channels configured; nothing to restore" >> "$logPath" && chmod 600 "$logPath" 2>/dev/null
                        |exit 0
                        """.trimMargin()
                }
                val stalePlaceholder = staleCellularCleanup.replace("$", "@@")
                val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
                    "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
                } else ""
                val staleOnlyTemplate = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}

_mr_wait=0
while [ "@@_mr_wait" -lt 15 ]; do
  cleanup_if_uninstalled
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
    break
  fi
  _mr_wait=@@((_mr_wait + 1))
  sleep 2
done
cleanup_if_uninstalled
@@STALE_CELLULAR_CLEANUP@@
log "no channels configured; nothing to restore"
exit 0
"""
                return staleOnlyTemplate
                    .trimIndent()
                    .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
                    .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
                    .replace("@@LOG_DIR@@", logDir)
                    .replace("@@LOG_PATH@@", logPath)
                    .replace("@@", "$")
            }
            val indentedIndependent = trimmedApply.lines().joinToString("\n") { "  $it" }
            val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
                "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
            } else ""
            val stalePlaceholder = if (staleCellularCleanup.isNotEmpty()) {
                "\n${staleCellularCleanup.replace("$", "@@")}\n"
            } else ""
            val independentTemplate = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

cleanup_if_uninstalled

log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}@@STALE_CELLULAR_CLEANUP@@

apply_rules() {
@@BODY@@
}

log "applying channel-independent rules"
apply_rules
log "apply finished (rc=@@?)"
exit 0
"""
            return independentTemplate
                .trimIndent()
                .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
                .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
                .replace("@@BODY@@", indentedIndependent)
                .replace("@@LOG_DIR@@", logDir)
                .replace("@@LOG_PATH@@", logPath)
                .replace("@@", "$")
        }

        val body = applyScript.trim().ifEmpty { ":" }
        val indentedBody = body.lines().joinToString("\n") { "  $it" }
        val cleanupPlaceholder = if (uninstallCellularCleanupIndented.isNotEmpty()) {
            "\n${uninstallCellularCleanupIndented.replace("$", "@@")}"
        } else ""
        val stalePlaceholder = if (staleCellularCleanup.isNotEmpty()) {
            "\n${staleCellularCleanup.replace("$", "@@")}\n"
        } else ""

        val template = """
#!/system/bin/sh
# MultiRoute boot-time policy routing recovery
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

# Remove leftover root artifacts on post-boot invocation if the package was uninstalled.
cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path io.github.linoleic.multiroute >/dev/null 2>&1; then@@CELLULAR_CLEANUP@@
      rm -f /data/adb/service.d/00-multiroute-restore.sh /data/adb/service.d/01-multiroute-dualwifi.sh /data/adb/service.d/02-multiroute-adb.sh /data/adb/service.d/03-multiroute-dualsim.sh /data/system/multiroute_active /data/system/multiroute_rules_cache /data/system/multiroute_scenario_plans /data/system/multiroute_configured_route_interfaces "@@LOG_PATH@@" /data/adb/multiroute/adb_boot_status /data/adb/multiroute/last_adb_boot.log /data/adb/multiroute/last_dualsim_boot.log /data/adb/multiroute/dualsim_effective_mode 2>/dev/null
      exit 0
    fi
  fi
}

cleanup_if_uninstalled

# service.d scripts are launched with busybox in PATH, whose `ip` applet does not support
# `ip route show table <name>` - so the readiness probe would always report "not ready".
# Absolute paths to the platform tools are therefore mandatory here.
log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}@@STALE_CELLULAR_CLEANUP@@

# VPN channels can have split routes instead of a default route.
is_ready() {
  case "@@1" in
@@READY_CASES@@
    *) return 1 ;;
  esac
}

# Readiness mask of all channels, e.g. "10" = first ready, second not ready yet.
ready_state() {
  _st=""
  for _f in @@IFACES@@; do
    if is_ready "@@_f"; then _st="@@_st""1"; else _st="@@_st""0"; fi
  done
  echo "@@_st"
}

apply_rules() {
@@BODY@@
}

# service.d runs before the interfaces are connected, so wait (bounded) for their routing tables.
# Applying while a table is missing would both fail and wipe rules the app may already have set.
_n=0
while [ "@@_n" -lt @@WAIT_ATTEMPTS@@ ]; do
  cleanup_if_uninstalled
  _state="@@(ready_state)"
  case "@@_state" in
    *0*) ;;
    *) break ;;
  esac
  _n=@@((_n + 1))
  sleep @@WAIT_INTERVAL@@
done

cleanup_if_uninstalled

_state="@@(ready_state)"
case "@@_state" in
  *0*)
    log "channels not ready (mask @@_state) after @@_n attempt(s); skipping apply - the MultiRoute app will apply once networks are up"
    ;;
  *)
    log "all channels ready (mask @@_state); applying rules"
    apply_rules
    log "apply finished (rc=@@?)"
    ;;
esac
exit 0
"""

        return template
            .trimIndent()
            .replace("@@CELLULAR_CLEANUP@@", cleanupPlaceholder)
            .replace("@@STALE_CELLULAR_CLEANUP@@", stalePlaceholder)
            .replace("@@BODY@@", indentedBody)
            .replace("@@READY_CASES@@", safeIfaces.joinToString("\n") { iface ->
                "    $iface) ${buildRouteReadinessProbe(iface, iface in vpnInterfaces)} ;;"
            })
            .replace("@@IFACES@@", safeIfaces.joinToString(" "))
            .replace("@@WAIT_ATTEMPTS@@", waitAttempts.toString())
            .replace("@@WAIT_INTERVAL@@", waitIntervalSeconds.toString())
            .replace("@@LOG_DIR@@", logDir)
            .replace("@@LOG_PATH@@", logPath)
            .replace("@@", "$")
    }

    /**
     * Builds a POSIX `/system/bin/sh` snippet executed on boot before the app has published a fresh
     * `#boot:<boot_count>` rule snapshot. Removes only stale dynamic [staleUids] from
     * `Settings.Secure.mobile_data_preferred_uids` so Wi-Fi LAN access is never blocked by leftover
     * SIM preferences from the previous boot.
     */
    fun buildBootStaleCellularCleanupSnippet(
        staleUids: Collection<Int>,
        logPath: String = BOOT_LOG_PATH,
        indent: String = ""
    ): String {
        val managed = buildUidList(staleUids)
        if (managed.isEmpty()) return ""
        val removal = buildUninstallCellularCleanupSnippet(staleUids, indent = "$indent  ")
        return buildString {
            appendLine("${indent}_mr_boot=\$($SETTINGS_BIN get global boot_count 2>/dev/null)")
            appendLine("${indent}_mr_cache_boot=\$(/system/bin/head -n 1 $RULE_CACHE_PATH 2>/dev/null)")
            appendLine("${indent}if [ -n \"\$_mr_boot\" ] && [ \"\$_mr_boot\" != \"null\" ] && [ \"\$_mr_cache_boot\" != \"#boot:\$_mr_boot\" ]; then")
            appendLine(removal)
            appendLine("${indent}  echo \"[\$(/system/bin/date '+%Y-%m-%d %H:%M:%S')] cleared stale dynamic cellular preferred UIDs\" >> \"$logPath\" && chmod 600 \"$logPath\" 2>/dev/null")
            append("${indent}fi")
        }
    }

    /**
     * Builds a POSIX `/system/bin/sh` snippet run on uninstall to remove only [managedUids]
     * from `Settings.Secure.mobile_data_preferred_uids` while preserving third-party/system UIDs.
     */
    fun buildUninstallCellularCleanupSnippet(
        managedUids: Collection<Int>,
        indent: String = "    "
    ): String {
        val managed = buildUidList(managedUids)
        if (managed.isEmpty()) return ""
        return buildString {
            appendLine("${indent}_mr_mdp=\$($SETTINGS_BIN get secure $MOBILE_DATA_PREFERRED_UIDS_KEY 2>/dev/null)")
            appendLine("${indent}if [ -n \"\$_mr_mdp\" ] && [ \"\$_mr_mdp\" != \"null\" ]; then")
            appendLine("${indent}  _mr_keep=\"\"")
            appendLine("${indent}  _mr_old_ifs=\"\$IFS\"")
            appendLine("${indent}  IFS=\";\"")
            appendLine("${indent}  for _mr_u in \$_mr_mdp; do")
            appendLine("${indent}    case \";$managed;\" in")
            appendLine("${indent}      *\";\$_mr_u;\"*) ;;")
            appendLine("${indent}      *) [ -n \"\$_mr_u\" ] && _mr_keep=\"\${_mr_keep:+\$_mr_keep;}\$_mr_u\" ;;")
            appendLine("${indent}    esac")
            appendLine("${indent}  done")
            appendLine("${indent}  IFS=\"\$_mr_old_ifs\"")
            appendLine("${indent}  if [ -n \"\$_mr_keep\" ]; then")
            appendLine("${indent}    $SETTINGS_BIN put secure $MOBILE_DATA_PREFERRED_UIDS_KEY \"\$_mr_keep\" 2>/dev/null || true")
            appendLine("${indent}  else")
            appendLine("${indent}    $SETTINGS_BIN delete secure $MOBILE_DATA_PREFERRED_UIDS_KEY 2>/dev/null || true")
            appendLine("${indent}  fi")
            append("${indent}fi")
        }
    }
}
