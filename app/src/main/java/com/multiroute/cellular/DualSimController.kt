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
    private const val ENTRY = "com.multiroute.cellular.DualSimDaemon"
    private val mutex = Mutex()
    private val autoStartMutex = Mutex()
    private val uiRecoveryGate = RunningDaemonRecoveryGate(SystemClock::elapsedRealtime)
    private val linePattern = Regex("^\\s*(\\d+)\\s+\\S*app_process(?:32|64)?\\s+/system/bin\\s+$ENTRY\\s+([12])\\s*$")

    internal enum class RearmResult { REARMED, ALREADY_ONLINE, FAILED }

    internal fun sanitizePreferredMode(mode: Int): Int = if (mode in 1..2) mode else 2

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
        currentMode in 1..2 &&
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
            if (currentMode in 1..2) {
                CellularSubscriptions.invalidate()
                val subs = CellularSubscriptions.read(context)
                if (!shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = currentMode, subscriptions = subs)) {
                    return@withLock false
                }
                val rearmed = rearm(context)
                if (rearmed) {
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
                    if (rearmed) {
                        waitForSecondaryNetwork(context, maxPolls = waitForNetworkPolls, pollDelayMs = waitPollDelayMs)
                    }
                    return@withLock rearmed
                }
                CellularSubscriptions.invalidate()
                val subs = CellularSubscriptions.read(context)
                if (shouldAutoStart(autoStartEnabled = true, currentMode = 0, subscriptions = subs)) {
                    val started = select(context, preferredMode)
                    if (started) {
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
        require(selected in 0..2)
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
