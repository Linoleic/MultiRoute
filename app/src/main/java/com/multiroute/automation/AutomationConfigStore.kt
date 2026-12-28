package com.multiroute.automation

import android.content.Context
import com.multiroute.util.DiagnosticEventLog
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

data class AutomationAuditEntry(
    val timestampMs: Long,
    val source: String,
    val command: String,
    val summary: String,
    val ok: Boolean,
    val code: String
)

/**
 * Isolated automation preferences. Intentionally kept outside [com.multiroute.data.RouteConfigProvider]
 * and [com.multiroute.data.ConfigTransfer] so API tokens and exposure toggles are never exported in backups.
 */
object AutomationConfigStore {
    internal const val PREF_NAME = "multiroute_automation"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ALLOW_ROOT_NO_TOKEN = "allow_root_no_token"
    private const val KEY_TOKEN = "token"
    private const val KEY_AUDIT_LOG = "audit_log"
    private const val TOKEN_BYTES = 16 // 32 hex characters (128-bit entropy)
    private const val MAX_AUDIT_ENTRIES = 30

    private val secureRandom = SecureRandom()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled) getOrCreateToken(context)
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        DiagnosticEventLog.record("Automation", "Automation API ${if (enabled) "enabled" else "disabled"}")
    }

    fun isAllowRootWithoutToken(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ALLOW_ROOT_NO_TOKEN, true)

    fun setAllowRootWithoutToken(context: Context, allow: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALLOW_ROOT_NO_TOKEN, allow).apply()
    }

    fun getOrCreateToken(context: Context): String {
        val sp = prefs(context)
        val existing = sp.getString(KEY_TOKEN, null)?.trim()
        if (!existing.isNullOrEmpty() && existing.length == TOKEN_BYTES * 2) return existing
        val generated = generateToken()
        sp.edit().putString(KEY_TOKEN, generated).commit()
        return generated
    }

    fun resetToken(context: Context): String {
        val generated = generateToken()
        prefs(context).edit().putString(KEY_TOKEN, generated).commit()
        DiagnosticEventLog.record("Automation", "Automation token rotated")
        return generated
    }

    fun verifyToken(context: Context, supplied: String?): Boolean {
        val expected = prefs(context).getString(KEY_TOKEN, null)?.trim().orEmpty()
        val candidate = supplied?.trim().orEmpty()
        if (expected.isEmpty() || candidate.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            candidate.toByteArray(StandardCharsets.UTF_8)
        )
    }

    fun maskedToken(token: String): String {
        val suffix = if (token.length >= 4) token.takeLast(4) else token
        return "••••••••••••$suffix"
    }

    fun recordAudit(
        context: Context,
        source: AutomationSource,
        command: String,
        summary: String,
        ok: Boolean,
        code: String
    ) {
        val entry = AutomationAuditEntry(
            timestampMs = System.currentTimeMillis(),
            source = source.wireName,
            command = command.ifBlank { "unknown" },
            summary = summary.take(120),
            ok = ok,
            code = code
        )
        synchronized(this) {
            val current = loadAuditEntries(context).toMutableList()
            current.add(0, entry)
            val trimmed = current.take(MAX_AUDIT_ENTRIES)
            val arr = JSONArray()
            trimmed.forEach { item ->
                arr.put(
                    JSONObject()
                        .put("ts", item.timestampMs)
                        .put("src", item.source)
                        .put("cmd", item.command)
                        .put("sum", item.summary)
                        .put("ok", item.ok)
                        .put("code", item.code)
                )
            }
            prefs(context).edit().putString(KEY_AUDIT_LOG, arr.toString()).apply()
        }
        AutomationEvents.audit.notifyChanged()
        DiagnosticEventLog.record(
            "Automation",
            "${source.wireName}:${entry.command} -> $code (${entry.summary})",
            level = if (ok) "I" else "W"
        )
    }

    fun loadAuditEntries(context: Context): List<AutomationAuditEntry> {
        val raw = prefs(context).getString(KEY_AUDIT_LOG, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                AutomationAuditEntry(
                    timestampMs = obj.optLong("ts"),
                    source = obj.optString("src"),
                    command = obj.optString("cmd"),
                    summary = obj.optString("sum"),
                    ok = obj.optBoolean("ok"),
                    code = obj.optString("code")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun clearAuditEntries(context: Context) {
        prefs(context).edit().remove(KEY_AUDIT_LOG).apply()
        AutomationEvents.audit.notifyChanged()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}
