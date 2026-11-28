package com.multiroute.cellular

import android.content.Context
import com.multiroute.data.RouteConfigProvider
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
    private val linePattern = Regex("^\\s*(\\d+)\\s+\\S*app_process(?:32|64)?\\s+/system/bin\\s+$ENTRY\\s+([12])\\s*$")

    internal fun sanitizePreferredMode(mode: Int): Int = if (mode in 1..2) mode else 2

    internal fun shouldAutoStart(
        autoStartEnabled: Boolean,
        currentMode: Int,
        subscriptions: List<CellularSubscription>
    ): Boolean = autoStartEnabled &&
        currentMode == 0 &&
        subscriptions.size == 2 &&
        subscriptions.count { !it.isDefault } == 1

    private fun processes(): List<Pair<Int, Int>> =
        SuHelper.executeShellWithOutput("ps -A -o PID,ARGS", timeoutSeconds = 5).mapNotNull { line ->
            linePattern.matchEntire(line)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        }

    suspend fun status(): Int = withContext(Dispatchers.IO) { processes().singleOrNull()?.second ?: 0 }

    suspend fun autoStartIfEnabled(
        context: Context,
        maxAttempts: Int = 4,
        retryDelayMs: Long = 2000L
    ): Boolean = withContext(Dispatchers.IO) {
        if (!RouteConfigProvider.isSecondaryCellularAutoStartEnabled(context)) return@withContext false
        if (!SuHelper.isRootAvailable()) return@withContext false
        if (status() != 0) return@withContext false

        val preferredMode = sanitizePreferredMode(RouteConfigProvider.getSecondaryCellularPreferredMode(context))
        for (attempt in 0 until maxAttempts) {
            if (status() != 0) return@withContext false
            CellularSubscriptions.invalidate()
            val subs = CellularSubscriptions.read(context)
            if (shouldAutoStart(autoStartEnabled = true, currentMode = 0, subscriptions = subs)) {
                return@withContext select(context, preferredMode)
            }
            if (attempt + 1 < maxAttempts) {
                delay(retryDelayMs)
            }
        }
        false
    }

    suspend fun select(context: Context, selected: Int): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(selected in 0..2)
            if (!SuHelper.isRootAvailable()) return@withLock false
            val running = processes()
            if (running.size == 1 && running[0].second == selected) return@withLock true
            val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
            for ((pid, _) in running) {
                // Android app_process may exit on SIGTERM without running Java shutdown hooks.
                // Ask the daemon to release requests and restore properties before acknowledging.
                if (!SuHelper.executeCommand("/system/bin/env CLASSPATH='$apk' /system/bin/app_process /system/bin $ENTRY stop $pid",
                        timeoutSeconds = 8)) return@withLock false
            }
            var attempts = 0
            while (attempts++ < 30 && processes().isNotEmpty()) {
                delay(100)
            }
            if (processes().isNotEmpty()) return@withLock false
            if (selected == 0) return@withLock true
            val command = "setsid /system/bin/env CLASSPATH='$apk' /system/bin/app_process /system/bin $ENTRY $selected </dev/null >/dev/null 2>&1 &"
            if (!SuHelper.executeCommand(command, timeoutSeconds = 5)) return@withLock false
            delay(1200)
            processes().singleOrNull()?.second == selected
        }
    }
}
