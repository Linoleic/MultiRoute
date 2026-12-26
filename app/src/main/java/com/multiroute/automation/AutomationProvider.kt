package com.multiroute.automation

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Exported synchronous automation endpoint for Root/ADB (`content call`) and authorized callers.
 * Using a ContentProvider also lets Android thaw frozen processes on HyperOS/AOSP automatically.
 */
class AutomationProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context?.applicationContext ?: return resultBundle(false, "no_context", "Provider context unavailable")
        val callingUid = Binder.getCallingUid()
        val suppliedToken = extras?.getString(AutomationProtocol.EXTRA_TOKEN)

        val identity = Binder.clearCallingIdentity()
        return try {
            val auth = authorizeAutomationRequest(
                enabled = AutomationConfigStore.isEnabled(ctx),
                source = AutomationSource.PROVIDER,
                callingUid = callingUid,
                allowRootWithoutToken = AutomationConfigStore.isAllowRootWithoutToken(ctx),
                tokenValid = AutomationConfigStore.verifyToken(ctx, suppliedToken)
            )
            if (!auth.allowed) {
                AutomationConfigStore.recordAudit(ctx, AutomationSource.PROVIDER, method, auth.message, false, auth.code)
                AutomationEvents.notifyChanged()
                return resultBundle(false, auth.code, auth.message)
            }

            val params = bundleToParams(extras, arg)
            when (val parsed = parseAutomationCommand(method, params)) {
                is ParseCommandResult.Invalid -> {
                    AutomationConfigStore.recordAudit(ctx, AutomationSource.PROVIDER, method, parsed.message, false, parsed.code)
                    AutomationEvents.notifyChanged()
                    resultBundle(false, parsed.code, parsed.message)
                }
                is ParseCommandResult.Valid -> {
                    val timeoutMs = if (parsed.command is AutomationCommand.ProbeChannel) 30_000L else 15_000L
                    val result = runBlocking {
                        withTimeoutOrNull(timeoutMs) {
                            AutomationCommandExecutor.execute(ctx, parsed.command)
                        }
                    } ?: AutomationExecutionResult(false, "timeout", "Command execution timed out")
                    AutomationConfigStore.recordAudit(
                        ctx,
                        AutomationSource.PROVIDER,
                        parsed.command.name,
                        result.message,
                        result.ok,
                        result.code
                    )
                    AutomationEvents.notifyChanged()
                    resultBundle(result.ok, result.code, result.message, result.dataJson)
                }
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun bundleToParams(extras: Bundle?, arg: String?): Map<String, String> {
        val map = linkedMapOf<String, String>()
        if (extras != null) {
            for (key in extras.keySet()) {
                if (key == AutomationProtocol.EXTRA_TOKEN) continue
                @Suppress("DEPRECATION")
                val value = extras.get(key) ?: continue
                map[key] = value.toString()
            }
        }
        if (!arg.isNullOrBlank() && AutomationProtocol.KEY_TARGET !in map && AutomationProtocol.KEY_NAME !in map) {
            map["arg"] = arg
        }
        return map
    }

    private fun resultBundle(ok: Boolean, code: String, message: String, data: String? = null): Bundle =
        Bundle().apply {
            putBoolean(AutomationProtocol.RESULT_OK, ok)
            putString(AutomationProtocol.RESULT_CODE, code)
            putString(AutomationProtocol.RESULT_MESSAGE, message)
            if (data != null) putString(AutomationProtocol.RESULT_DATA, data)
        }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
