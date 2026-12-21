package com.multiroute.cellular

import android.content.Context
import android.os.SystemClock
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.DiagnosticEventLog
import com.multiroute.util.SuHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Manages our root secondary-SIM daemon, including optional auto-enable on boot. */
object DualSimController {
    const val MODE_STOPPED = 0
    const val MODE_COMPAT = 1
    const val MODE_REQUEST = 2
    const val MODE_AUTO = 3
    const val BOOT_SCRIPT_PATH = "/data/adb/service.d/03-multiroute-dualsim.sh"
    const val BOOT_LOG_PATH = "/data/adb/multiroute/last_dualsim_boot.log"
    const val EFFECTIVE_MODE_PATH = "/data/adb/multiroute/dualsim_effective_mode"

    private const val ENTRY = "com.multiroute.cellular.DualSimDaemon"
    private const val APP_PACKAGE = "io.github.linoleic.multiroute"
    private const val EFFECTIVE_MODE_MARKER = "__MR_EFFECTIVE_MODE__="
    private val mutex = Mutex()
    private val autoStartMutex = Mutex()
    private val uiRecoveryGate = RunningDaemonRecoveryGate(SystemClock::elapsedRealtime)
    private val linePattern = Regex("^\\s*(\\d+)\\s+\\S*app_process(?:32|64)?\\s+/system/bin\\s+$ENTRY\\s+([123])\\s*$")

    data class RunningStatus(val configuredMode: Int, val effectiveMode: Int)

    internal enum class RearmResult { REARMED, ALREADY_ONLINE, FAILED }

    internal fun sanitizePreferredMode(mode: Int): Int = if (mode in 1..3) mode else MODE_AUTO

    internal fun parseEffectiveMode(raw: String?, daemonPid: Int, configuredMode: Int): Int {
        if (configuredMode == MODE_STOPPED) return MODE_STOPPED
        if (configuredMode in 1..2) return configuredMode
        val parts = raw?.trim()?.split(':')
        if (parts != null && parts.size == 2) {
            val pid = parts[0].toIntOrNull()
            val eff = parts[1].toIntOrNull()
            if (pid == daemonPid && eff != null && eff in 1..2) {
                return eff
            }
        }
        return MODE_REQUEST
    }

    fun buildBootAutoStartScript(mode: Int, logPath: String = BOOT_LOG_PATH): String {
        val safeMode = sanitizePreferredMode(mode)
        val logDir = logPath.substringBeforeLast('/', "/data/adb/multiroute")
        val template = """
#!/system/bin/sh
# MultiRoute boot-time secondary SIM data daemon launcher
# Generated automatically - do not edit by hand.
mkdir -p @@LOG_DIR@@ && chmod 700 @@LOG_DIR@@

log() {
  echo "[@@(/system/bin/date '+%Y-%m-%d %H:%M:%S')] @@*" >> "@@LOG_PATH@@" && chmod 600 "@@LOG_PATH@@" 2>/dev/null
}

cleanup_if_uninstalled() {
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path android >/dev/null 2>&1; then
    if ! /system/bin/pm path @@APP_PKG@@ >/dev/null 2>&1; then
      rm -f @@BOOT_SCRIPT@@ @@LOG_PATH@@ @@EFF_PATH@@ 2>/dev/null
      exit 0
    fi
  fi
}

cleanup_if_uninstalled

_n=0
while [ "@@_n" -lt 30 ]; do
  cleanup_if_uninstalled
  if [ "@@(getprop sys.boot_completed 2>/dev/null)" = "1" ] && /system/bin/pm path @@APP_PKG@@ >/dev/null 2>&1; then
    break
  fi
  _n=@@((_n + 1))
  sleep 3
done

cleanup_if_uninstalled

if /system/bin/ps -A -o ARGS 2>/dev/null | /system/bin/grep -Eq "app_process(32|64)? /system/bin @@ENTRY@@ [123]( |$)"; then
  log "DualSimDaemon already running; skipping boot launch"
  exit 0
fi

_apk=@@(/system/bin/pm path @@APP_PKG@@ 2>/dev/null | /system/bin/head -n 1 | /system/bin/cut -d: -f2)
if [ -z "@@_apk" ]; then
  log "APK path unavailable; skipping DualSimDaemon boot launch"
  exit 0
fi

log "launching DualSimDaemon mode=@@MODE@@"
if [ -x /system/bin/setsid ]; then
  /system/bin/setsid /system/bin/env CLASSPATH="@@_apk" /system/bin/app_process /system/bin @@ENTRY@@ @@MODE@@ </dev/null >/dev/null 2>&1 &
elif command -v setsid >/dev/null 2>&1; then
  setsid /system/bin/env CLASSPATH="@@_apk" /system/bin/app_process /system/bin @@ENTRY@@ @@MODE@@ </dev/null >/dev/null 2>&1 &
else
  /system/bin/nohup /system/bin/env CLASSPATH="@@_apk" /system/bin/app_process /system/bin @@ENTRY@@ @@MODE@@ </dev/null >/dev/null 2>&1 &
fi
sleep 2
if /system/bin/ps -A -o ARGS 2>/dev/null | /system/bin/grep -Eq "app_process(32|64)? /system/bin @@ENTRY@@ [123]( |$)"; then
  log "DualSimDaemon mode=@@MODE@@ started"
else
  log "DualSimDaemon mode=@@MODE@@ failed to stay alive"
fi
exit 0
"""
        return template
            .trimIndent()
            .replace("@@LOG_DIR@@", logDir)
            .replace("@@LOG_PATH@@", logPath)
            .replace("@@BOOT_SCRIPT@@", BOOT_SCRIPT_PATH)
            .replace("@@EFF_PATH@@", EFFECTIVE_MODE_PATH)
            .replace("@@APP_PKG@@", APP_PACKAGE)
            .replace("@@ENTRY@@", ENTRY)
            .replace("@@MODE@@", safeMode.toString())
            .replace("@@", "$")
    }

    suspend fun syncBootAutoStartScript(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!SuHelper.isRootAvailable()) return@withContext false
        if (!RouteConfigProvider.isSecondaryCellularAutoStartEnabled(context)) {
            return@withContext SuHelper.executeCommand("rm -f $BOOT_SCRIPT_PATH", timeoutSeconds = 5)
        }
        val mode = sanitizePreferredMode(RouteConfigProvider.getSecondaryCellularPreferredMode(context))
        val scriptContent = buildBootAutoStartScript(mode)
        val cmd = "mkdir -p /data/adb/service.d /data/adb/multiroute && " +
            "chmod 700 /data/adb/multiroute && " +
            "cat << 'MCROUTE_DS_EOF' > $BOOT_SCRIPT_PATH\n" +
            "$scriptContent\n" +
            "MCROUTE_DS_EOF\n" +
            "chmod 755 $BOOT_SCRIPT_PATH"
        SuHelper.executeCommand(cmd, timeoutSeconds = 5)
    }

    internal fun hasSecondaryNetwork(subscriptions: List<CellularSubscription>): Boolean =
        subscriptions.size == 2 &&
            subscriptions.singleOrNull { !it.isDefault }?.networks?.isNotEmpty() == true

    internal fun shouldAutoStart(
        autoStartEnabled: Boolean,
        currentMode: Int,
        subscriptions: List<CellularSubscription>
    ): Boolean = autoStartEnabled &&
        currentMode == 0 &&
        subscriptions.size == 2 &&
        subscriptions.count { !it.isDefault } == 1

    internal fun shouldRearmRunningDaemon(
        autoStartEnabled: Boolean,
        currentMode: Int,
        subscriptions: List<CellularSubscription>
    ): Boolean = autoStartEnabled &&
        currentMode in 1..3 &&
        subscriptions.size == 2 &&
        subscriptions.singleOrNull { !it.isDefault }?.networks?.isEmpty() == true

    internal fun parseRearmOutput(output: List<String>): RearmResult = when {
        output.any { it.trim() == "${DualSimDaemon.REARM_PREFIX}REARMED" } -> RearmResult.REARMED
        output.any { it.trim() == "${DualSimDaemon.REARM_PREFIX}ALREADY_ONLINE" } -> RearmResult.ALREADY_ONLINE
        else -> RearmResult.FAILED
    }

    private fun processes(): List<Pair<Int, Int>> =
        SuHelper.executeShellWithOutput("ps -A -o PID,ARGS", timeoutSeconds = 5).mapNotNull { line ->
            linePattern.matchEntire(line)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        }

    suspend fun status(): Int = withContext(Dispatchers.IO) { processes().singleOrNull()?.second ?: 0 }

    suspend fun detailedStatus(): RunningStatus = withContext(Dispatchers.IO) {
        val output = SuHelper.executeShellWithOutput(
            "ps -A -o PID,ARGS; echo -n '$EFFECTIVE_MODE_MARKER'; cat $EFFECTIVE_MODE_PATH 2>/dev/null || true",
            timeoutSeconds = 5
        )
        val procs = output.mapNotNull { line ->
            linePattern.matchEntire(line)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        }
        val running = procs.singleOrNull() ?: return@withContext RunningStatus(MODE_STOPPED, MODE_STOPPED)
        val rawEff = output.firstOrNull { it.startsWith(EFFECTIVE_MODE_MARKER) }
            ?.removePrefix(EFFECTIVE_MODE_MARKER)
        RunningStatus(
            configuredMode = running.second,
            effectiveMode = parseEffectiveMode(rawEff, running.first, running.second)
        )
    }

    private suspend fun waitForSecondaryNetwork(
        context: Context,
        maxPolls: Int = 3,
        pollDelayMs: Long = 1500L
    ): Boolean {
        for (poll in 0 until maxPolls) {
            delay(pollDelayMs)
            CellularSubscriptions.invalidate()
            val subs = CellularSubscriptions.read(context)
            if (hasSecondaryNetwork(subs)) return true
        }
        return false
    }

    suspend fun autoStartIfEnabled(
        context: Context,
        maxAttempts: Int = 4,
        retryDelayMs: Long = 1500L,
        waitForNetworkPolls: Int = 3,
        waitPollDelayMs: Long = 1500L
    ): Boolean = withContext(Dispatchers.IO) {
        autoStartMutex.withLock {
            if (!RouteConfigProvider.isSecondaryCellularAutoStartEnabled(context)) return@withLock false
            if (!SuHelper.isRootAvailable()) return@withLock false

            val currentMode = status()
            if (currentMode in 1..3) {
                CellularSubscriptions.invalidate()
                val subs = CellularSubscriptions.read(context)
                if (!shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = currentMode, subscriptions = subs)) {
                    return@withLock false
                }
                val rearmed = rearm(context)
                if (rearmed && waitForNetworkPolls > 0) {
                    waitForSecondaryNetwork(context, maxPolls = waitForNetworkPolls, pollDelayMs = waitPollDelayMs)
                }
                return@withLock rearmed
            }

            val preferredMode = sanitizePreferredMode(RouteConfigProvider.getSecondaryCellularPreferredMode(context))
            for (attempt in 0 until maxAttempts) {
                val runningMode = status()
                if (runningMode != 0) {
                    CellularSubscriptions.invalidate()
                    val subs = CellularSubscriptions.read(context)
                    if (!shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = runningMode, subscriptions = subs)) {
                        return@withLock false
                    }
                    val rearmed = rearm(context)
                    if (rearmed && waitForNetworkPolls > 0) {
                        waitForSecondaryNetwork(context, maxPolls = waitForNetworkPolls, pollDelayMs = waitPollDelayMs)
                    }
                    return@withLock rearmed
                }
                CellularSubscriptions.invalidate()
                val subs = CellularSubscriptions.read(context)
                if (shouldAutoStart(autoStartEnabled = true, currentMode = 0, subscriptions = subs)) {
                    val started = select(context, preferredMode)
                    if (started && waitForNetworkPolls > 0) {
                        waitForSecondaryNetwork(context, maxPolls = waitForNetworkPolls, pollDelayMs = waitPollDelayMs)
                    }
                    return@withLock started
                }
                if (attempt + 1 < maxAttempts) {
                    delay(retryDelayMs)
                }
            }
            false
        }
    }

    suspend fun recoverRunningDaemonIfOffline(
        context: Context,
        currentMode: Int,
        subscriptions: List<CellularSubscription>
    ): Boolean = withContext(Dispatchers.IO) {
        val defaultSubId = subscriptions.singleOrNull { it.isDefault }?.subId
        val hasSecondarySim = subscriptions.size == 2 && subscriptions.count { !it.isDefault } == 1
        val hasSecondaryOnline = hasSecondaryNetwork(subscriptions)
        if (!uiRecoveryGate.shouldTrigger(currentMode, defaultSubId, hasSecondarySim, hasSecondaryOnline)) {
            return@withContext false
        }
        DiagnosticEventLog.record(
            "DualSim",
            "Running daemon secondary offline (mode=$currentMode, defaultSub=$defaultSubId); triggering rearm"
        )
        val rearmed = rearm(context)
        if (rearmed) {
            waitForSecondaryNetwork(context, maxPolls = 2, pollDelayMs = 1200L)
        }
        rearmed
    }

    suspend fun rearm(context: Context): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!SuHelper.isRootAvailable()) return@withLock false
            val running = processes()
            if (running.size != 1) return@withLock false
            val (pid, mode) = running[0]
            val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
            val output = SuHelper.executeShellWithOutput(
                "/system/bin/env CLASSPATH='$apk' /system/bin/app_process /system/bin $ENTRY rearm $pid",
                timeoutSeconds = 8
            )
            when (parseRearmOutput(output)) {
                RearmResult.REARMED -> true
                RearmResult.ALREADY_ONLINE -> false
                RearmResult.FAILED -> selectLocked(context, mode, forceRestart = true)
            }
        }
    }

    suspend fun select(context: Context, selected: Int): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            selectLocked(context, selected)
        }
    }

    private suspend fun selectLocked(
        context: Context,
        selected: Int,
        forceRestart: Boolean = false
    ): Boolean {
        require(selected in 0..3)
        if (!SuHelper.isRootAvailable()) return false
        val running = processes()
        if (!forceRestart && running.size == 1 && running[0].second == selected) return true
        val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
        for ((pid, _) in running) {
            // Android app_process may exit on SIGTERM without running Java shutdown hooks.
            // Ask the daemon to release requests and restore properties before acknowledging.
            if (!SuHelper.executeCommand("/system/bin/env CLASSPATH='$apk' /system/bin/app_process /system/bin $ENTRY stop $pid",
                    timeoutSeconds = 8)) return false
        }
        var attempts = 0
        while (attempts++ < 30 && processes().isNotEmpty()) {
            delay(100)
        }
        if (processes().isNotEmpty()) return false
        if (selected == 0) return true
        val command = "setsid /system/bin/env CLASSPATH='$apk' /system/bin/app_process /system/bin $ENTRY $selected </dev/null >/dev/null 2>&1 &"
        if (!SuHelper.executeCommand(command, timeoutSeconds = 5)) return false
        delay(1200)
        return processes().singleOrNull()?.second == selected
    }
}
