package com.multiroute.automation

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Exported BroadcastReceiver compatible with Tasker, MacroDroid, and intent automation tools.
 * Always requires the master automation switch to be ON and a valid API token.
 */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AutomationProtocol.ACTION_AUTOMATION) return
        // goAsync() moves the pending result out of the receiver, clearing its ordered hint.
        val ordered = isOrderedBroadcast
        val appCtx = context.applicationContext
        val extras = intent.extras
        val commandName = extras?.getString(AutomationProtocol.EXTRA_COMMAND)
        val suppliedToken = extras?.getString(AutomationProtocol.EXTRA_TOKEN)

        val auth = authorizeAutomationRequest(
            enabled = AutomationConfigStore.isEnabled(appCtx),
            source = AutomationSource.BROADCAST,
            callingUid = -1,
            allowRootWithoutToken = false,
            tokenValid = AutomationConfigStore.verifyToken(appCtx, suppliedToken)
        )
        if (!auth.allowed) {
            val res = AutomationExecutionResult(false, auth.code, auth.message)
            AutomationConfigStore.recordAudit(appCtx, AutomationSource.BROADCAST, commandName.orEmpty(), res.message, false, res.code)
            AutomationEvents.notifyChanged()
            if (ordered) {
                resultCode = Activity.RESULT_CANCELED
                resultData = res.toJsonString()
            }
            return
        }

        val params = linkedMapOf<String, String>()
        if (extras != null) {
            for (key in extras.keySet()) {
                if (key == AutomationProtocol.EXTRA_TOKEN || key == AutomationProtocol.EXTRA_COMMAND) continue
                @Suppress("DEPRECATION")
                val value = extras.get(key) ?: continue
                params[key] = value.toString()
            }
        }

        val parsed = parseAutomationCommand(commandName, params)
        if (parsed is ParseCommandResult.Invalid) {
            val res = AutomationExecutionResult(false, parsed.code, parsed.message)
            AutomationConfigStore.recordAudit(appCtx, AutomationSource.BROADCAST, commandName.orEmpty(), res.message, false, res.code)
            AutomationEvents.notifyChanged()
            if (ordered) {
                resultCode = Activity.RESULT_CANCELED
                resultData = res.toJsonString()
            }
            return
        }

        val command = (parsed as ParseCommandResult.Valid).command
        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                val result = withTimeoutOrNull(10_000L) {
                    AutomationCommandExecutor.execute(appCtx, command)
                } ?: AutomationExecutionResult(false, "timeout", "Command execution timed out")
                AutomationConfigStore.recordAudit(
                    appCtx,
                    AutomationSource.BROADCAST,
                    command.name,
                    result.message,
                    result.ok,
                    result.code
                )
                AutomationEvents.notifyChanged()
                if (ordered) {
                    pendingResult.resultCode = if (result.ok) Activity.RESULT_OK else Activity.RESULT_CANCELED
                    pendingResult.resultData = result.toJsonString()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
