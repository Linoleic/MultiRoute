package com.multiroute.hotspot

import android.content.Context
import org.json.JSONObject

/**
 * Persistence store for per-client hotspot policies keyed by normalized MAC address.
 */
internal object HotspotPolicyStore {

    internal const val PREF_NAME = "multiroute_hotspot_policies"
    internal const val KEY_POLICIES_JSON = "policies_json"
    internal const val KEY_SETTINGS_JSON = "hotspot_settings_json"

    fun parseSettingsJson(raw: String?): HotspotSettings {
        if (raw.isNullOrBlank()) return HotspotSettings()
        return runCatching {
            val obj = JSONObject(raw)
            HotspotSettings(
                vpnShareTarget = obj.optString("vpnShareTarget", "").trim(),
                vpnKillSwitchEnabled = obj.optBoolean("vpnKillSwitchEnabled", false),
                clientStatsEnabled = obj.optBoolean("clientStatsEnabled", false),
                fixedTtlEnabled = obj.optBoolean("fixedTtlEnabled", false),
                fixedTtlValue = obj.optInt("fixedTtlValue", 64).coerceIn(1, 255),
                clientIsolationEnabled = obj.optBoolean("clientIsolationEnabled", false),
                ipMode = HotspotIpMode.fromWireName(if (obj.has("ipMode")) obj.optString("ipMode", "") else null)
            )
        }.getOrDefault(HotspotSettings())
    }

    fun encodeSettingsJson(settings: HotspotSettings): String = JSONObject().apply {
        put("vpnShareTarget", settings.vpnShareTarget.trim())
        put("vpnKillSwitchEnabled", settings.vpnKillSwitchEnabled)
        put("clientStatsEnabled", settings.clientStatsEnabled)
        put("fixedTtlEnabled", settings.fixedTtlEnabled)
        put("fixedTtlValue", settings.fixedTtlValue.coerceIn(1, 255))
        put("clientIsolationEnabled", settings.clientIsolationEnabled)
        put("ipMode", settings.ipMode.wireName)
    }.toString()

    fun loadSettings(context: Context): HotspotSettings {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return parseSettingsJson(prefs.getString(KEY_SETTINGS_JSON, null))
    }

    internal fun commitSettings(context: Context, settings: HotspotSettings): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SETTINGS_JSON, encodeSettingsJson(settings)).commit()

    fun saveSettings(context: Context, settings: HotspotSettings) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SETTINGS_JSON, encodeSettingsJson(settings)).apply()
    }

    fun parseJson(raw: String?): Map<String, HotspotClientPolicy> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = linkedMapOf<String, HotspotClientPolicy>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val rawMac = keys.next()
                val mac = HotspotClientParser.normalizeMac(rawMac) ?: continue
                val obj = root.optJSONObject(rawMac) ?: continue
                val policy = HotspotClientPolicy(
                    mac = mac,
                    blocked = obj.optBoolean("blocked", false),
                    routeTarget = obj.optString("routeTarget", "default").ifBlank { "default" },
                    alias = obj.optString("alias", "")
                )
                if (policy.isMeaningful()) {
                    result[mac] = policy
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun encodeJson(policies: Map<String, HotspotClientPolicy>): String {
        val root = JSONObject()
        for ((rawMac, policy) in policies.toSortedMap()) {
            val mac = HotspotClientParser.normalizeMac(rawMac) ?: continue
            if (!policy.isMeaningful()) continue
            root.put(
                mac,
                JSONObject().apply {
                    put("blocked", policy.blocked)
                    put("routeTarget", policy.routeTarget.ifBlank { "default" })
                    put("alias", policy.alias)
                }
            )
        }
        return root.toString()
    }

    fun loadPolicies(context: Context): Map<String, HotspotClientPolicy> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return parseJson(prefs.getString(KEY_POLICIES_JSON, null))
    }

    fun savePolicies(context: Context, policies: Map<String, HotspotClientPolicy>) {
        val cleaned = policies.values
            .mapNotNull { policy ->
                val mac = HotspotClientParser.normalizeMac(policy.mac) ?: return@mapNotNull null
                val normalized = policy.copy(mac = mac)
                if (normalized.isMeaningful()) mac to normalized else null
            }
            .toMap()
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_POLICIES_JSON, encodeJson(cleaned)).apply()
    }

    fun updatePolicy(
        context: Context,
        mac: String,
        transform: (HotspotClientPolicy) -> HotspotClientPolicy
    ): Map<String, HotspotClientPolicy> {
        val normalizedMac = HotspotClientParser.normalizeMac(mac) ?: return loadPolicies(context)
        val current = loadPolicies(context).toMutableMap()
        val existing = current[normalizedMac] ?: HotspotClientPolicy(mac = normalizedMac)
        val updated = transform(existing).copy(mac = normalizedMac)
        if (updated.isMeaningful()) {
            current[normalizedMac] = updated
        } else {
            current.remove(normalizedMac)
        }
        savePolicies(context, current)
        return loadPolicies(context)
    }

    fun removePolicy(context: Context, mac: String): Map<String, HotspotClientPolicy> {
        val normalizedMac = HotspotClientParser.normalizeMac(mac) ?: return loadPolicies(context)
        val current = loadPolicies(context).toMutableMap()
        current.remove(normalizedMac)
        savePolicies(context, current)
        return loadPolicies(context)
    }

    fun clearAll(context: Context): Map<String, HotspotClientPolicy> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_POLICIES_JSON).apply()
        return emptyMap()
    }

    fun migrateLegacyVpnTargets(context: Context, ifaceToPersistentId: Map<String, String>): Boolean {
        if (ifaceToPersistentId.isEmpty()) return false
        var changed = false
        val settings = loadSettings(context)
        val migratedShare = ifaceToPersistentId[settings.vpnShareTarget]?.takeIf(com.multiroute.util.VpnTargets::isVpn)
        if (migratedShare != null && migratedShare != settings.vpnShareTarget) {
            saveSettings(context, settings.copy(vpnShareTarget = migratedShare))
            changed = true
        }
        val policies = loadPolicies(context)
        if (policies.isNotEmpty()) {
            var policiesChanged = false
            val updated = policies.mapValues { (_, policy) ->
                val migratedRoute = ifaceToPersistentId[policy.routeTarget]?.takeIf(com.multiroute.util.VpnTargets::isVpn)
                if (migratedRoute != null && migratedRoute != policy.routeTarget) {
                    policiesChanged = true
                    policy.copy(routeTarget = migratedRoute)
                } else {
                    policy
                }
            }
            if (policiesChanged) {
                savePolicies(context, updated)
                changed = true
            }
        }
        return changed
    }
}
