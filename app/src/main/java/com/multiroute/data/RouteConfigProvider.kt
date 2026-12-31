package com.multiroute.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Binder
import kotlinx.coroutines.runBlocking
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.util.ChannelFailoverResolver
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnIntranetPassthroughPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * A rule target: the display key (`pkg` for the primary user, `pkg@<userId>` for an OEM clone space
 * or work profile) plus the UID the kernel rule is built from. Carrying the UID explicitly is what
 * lets a clone install and the primary install of the same package be configured independently.
 */
data class RuleTarget(val key: String, val uid: Int)

class RouteConfigProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.multiroute.provider"
        const val METHOD_RESYNC_VPN_ROUTES = "resyncVpnRoutes"
        const val METHOD_RESTORE_RULES = "restoreRules"
        const val EXTRA_ROUTES_ONLY = "routes_only"
        const val PREF_NAME = "multiroute_rules"
        const val METHOD_GET_ROUTE = "getRoute"
        const val METHOD_SET_ROUTE = "setRoute"
        const val KEY_CHANNEL_ID = "channel_id"

        internal fun isAuthorizedSystemCallUid(callingUid: Int): Boolean =
            callingUid == android.os.Process.SYSTEM_UID

        internal fun isAuthorizedInternalCallUid(callingUid: Int, ownUid: Int): Boolean =
            callingUid == android.os.Process.SYSTEM_UID || callingUid == ownUid
        const val KEY_KEEP_SLAVE_WIFI_SCREEN_OFF = "keep_slave_wifi_screen_off"
        private const val KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL = "dual_wifi_keep_screen_off_original"

        /**
         * Bookkeeping for the UID list this app merged into the platform's `mobile_data_preferred_uids`
         * setting. Only those UIDs are ever taken back out again, so entries owned by the system or by
         * another tool are left alone. Not a rule key: excluded from [getAllRules] and ignored by the
         * module, which only reads `uid_<n>` keys.
         */
        const val KEY_MERGED_CELLULAR_UIDS = "merged_cellular_uids"

        /**
         * Whether an assigned app resolves DNS through its assigned channel. On by default: without it an
         * app can query a resolver that is only reachable over a different link, which is a real failure
         * mode rather than a preference.
         */
        const val KEY_DNS_FOLLOWS_CHANNEL = "dns_follows_channel"

        /**
         * Whether auto failover is enabled: when an assigned channel disconnects or loses default route,
         * its assigned apps fall back to the system default network immediately.
         */
        const val KEY_AUTO_FAILOVER_ENABLED = "auto_failover_enabled"

        /**
         * Hold-off debounce delay in seconds before restoring rules or switching scenarios when a recovered channel reappears.
         * Default: 3 seconds.
         */
        const val KEY_FAILOVER_HOLD_OFF_SECONDS = "failover_hold_off_seconds"

        /**
         * Whether auto failover verifies real internet connectivity via lightweight HTTP 204 probing.
         * When enabled, interfaces that are connected to LAN but have no Internet access (e.g. captive portals
         * or broken WAN links) trigger failover to keep apps reachable. Default: true.
         */
        const val KEY_FAILOVER_PROBE_INTERNET = "failover_probe_internet"
        const val KEY_FAILOVER_PROBE_URL = "failover_probe_url"
        const val KEY_DUAL_WIFI_AUTO_RECONNECT = "dual_wifi_auto_reconnect"
        private const val KEY_DUAL_WIFI_DISABLED = "dual_wifi_disabled"
        const val KEY_DUAL_WIFI_LAST_SSID = "dual_wifi_last_ssid"
        const val KEY_DUAL_WIFI_LAST_PASS = "dual_wifi_last_pass"
        const val KEY_DUAL_WIFI_LAST_FREQ = "dual_wifi_last_freq"
        const val KEY_DUAL_WIFI_LAST_BSSID = "dual_wifi_last_bssid"
        const val KEY_DUAL_WIFI_LAST_CAPS = "dual_wifi_last_caps"
        const val KEY_DUAL_WIFI_SCHEME = "dual_wifi_scheme"

        // --- Appearance / language. Stored here so the settings survive a reinstall of the rules file
        // --- and so everything the app needs at startup is read from one place.
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_THEME_AMOLED = "theme_amoled"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_THEME_KEY_COLOR = "theme_key_color"
        const val KEY_THEME_PALETTE_STYLE = "theme_palette_style"
        const val KEY_THEME_COLOR_SPEC = "theme_color_spec"
        const val KEY_THEME_BOTTOM_BAR_STYLE = "theme_bottom_bar_style"
        const val KEY_THEME_BOTTOM_BAR_SWIPE = "theme_bottom_bar_swipe"
        const val KEY_PREDICTIVE_BACK = "predictive_back_enabled"
        const val KEY_LANGUAGE = "language"

        // Mirror of wireless ADB trigger flags so RemotePreferences in system_server can consult them.
        const val KEY_ADB_RESTORE_ON_BOOT = "adb_restore_on_boot"
        const val KEY_ADB_AUTO_ON_WIFI = "adb_auto_on_wifi"
        const val KEY_ADB_TAKE_OVER_SYSTEM = "adb_take_over_system"
        const val KEY_ADB_TRUSTED_SSIDS = "adb_trusted_ssids"

        // Secondary SIM data channel auto-start preferences (off by default).
        const val KEY_SECONDARY_CELLULAR_AUTO_START = "secondary_cellular_auto_start"
        const val KEY_SECONDARY_CELLULAR_PREFERRED_MODE = "secondary_cellular_preferred_mode"

        // Per-channel failover backup target map (JSON object) and optional foreground RTT auto-probe (off by default).
        const val KEY_CHANNEL_BACKUP_MAP = "channel_backup_map"
        const val KEY_CHANNEL_HEALTH_AUTO_PROBE = "channel_health_auto_probe"
        const val KEY_TRAFFIC_BG_SNAPSHOT = "traffic_bg_snapshot_enabled"
        const val KEY_SIM_TRAFFIC_QUOTAS = "sim_traffic_quotas_json"
        const val KEY_MULTI_VPN_ENABLED = "multi_vpn_enabled"
        const val KEY_MULTI_VPN_SECONDARY_PACKAGES = "multi_vpn_secondary_packages"
        const val KEY_MULTI_VPN_CIDR_PASSTHROUGH_PACKAGES = "multi_vpn_cidr_passthrough_packages"
        const val KEY_MULTI_VPN_CIDR_HOTSPOT_PACKAGES = "multi_vpn_cidr_hotspot_packages"
        const val KEY_MULTI_VPN_CIDR_OVERRIDES = "multi_vpn_cidr_overrides"
        const val KEY_VPN_HIDE_ENABLED = "vpn_hide_enabled"
        const val KEY_VPN_HIDE_PACKAGES = "vpn_hide_packages"
        const val KEY_INTERNET_BLOCKED = "internet_blocked_rule_keys"
        const val KEY_IPV6_DISABLED_RULE_KEYS = "ipv6_disabled_rule_keys"

        fun isMultiVpnEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MULTI_VPN_ENABLED, false)

        fun setMultiVpnEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MULTI_VPN_ENABLED, enabled)
                .apply()
        }

        fun getMultiVpnSecondaryPackages(context: Context): Set<String> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_MULTI_VPN_SECONDARY_PACKAGES, emptySet())
                .orEmpty()
            return raw.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
        }

        fun setMultiVpnSecondaryPackages(context: Context, packages: Set<String>) {
            val sanitized = packages.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_MULTI_VPN_SECONDARY_PACKAGES, sanitized)
                .apply()
        }

        fun getMultiVpnCidrPassthroughPackages(context: Context): Set<String> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_MULTI_VPN_CIDR_PASSTHROUGH_PACKAGES, emptySet())
                .orEmpty()
            return raw.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
        }

        fun setMultiVpnCidrPassthroughPackages(context: Context, packages: Set<String>) {
            val sanitized = packages.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_MULTI_VPN_CIDR_PASSTHROUGH_PACKAGES, sanitized)
                .apply()
        }

        fun getMultiVpnCidrHotspotPackages(context: Context): Set<String> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_MULTI_VPN_CIDR_HOTSPOT_PACKAGES, emptySet())
                .orEmpty()
            return raw.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
        }

        fun setMultiVpnCidrHotspotPackages(context: Context, packages: Set<String>) {
            val sanitized = packages.map { it.trim() }
                .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                .toSortedSet()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_MULTI_VPN_CIDR_HOTSPOT_PACKAGES, sanitized)
                .apply()
        }

        fun parseMultiVpnCidrOverridesJson(raw: String?): Map<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = JSONObject(raw)
                val result = linkedMapOf<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val pkg = keys.next().trim()
                    if (!com.multiroute.hook.MultiVpnPolicy.isValidPackageName(pkg)) continue
                    val obj = root.optJSONObject(pkg) ?: continue
                    val extraRaw = obj.optJSONArray("extra")
                    val excludeRaw = obj.optJSONArray("exclude")
                    val extraList = buildList {
                        if (extraRaw != null) {
                            for (i in 0 until extraRaw.length()) add(extraRaw.optString(i, ""))
                        }
                    }
                    val excludeList = buildList {
                        if (excludeRaw != null) {
                            for (i in 0 until excludeRaw.length()) add(excludeRaw.optString(i, ""))
                        }
                    }
                    val (validExtra, _) = VpnIntranetPassthroughPolicy.parseCidrList(extraList.joinToString("\n"))
                    val (validExclude, _) = VpnIntranetPassthroughPolicy.parseCidrList(excludeList.joinToString("\n"))
                    val cfg = VpnIntranetPassthroughPolicy.CidrOverrideConfig(
                        extraCidrs = validExtra,
                        excludeCidrs = validExclude
                    )
                    if (!cfg.isEmpty) {
                        result[pkg] = cfg
                    }
                }
                result
            }.getOrDefault(emptyMap())
        }

        fun encodeMultiVpnCidrOverridesJson(
            overrides: Map<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig>
        ): String {
            val root = JSONObject()
            for ((pkg, cfg) in overrides.toSortedMap()) {
                val cleanPkg = pkg.trim()
                if (!com.multiroute.hook.MultiVpnPolicy.isValidPackageName(cleanPkg)) continue
                val (validExtra, _) = VpnIntranetPassthroughPolicy.parseCidrList(cfg.extraCidrs.joinToString("\n"))
                val (validExclude, _) = VpnIntranetPassthroughPolicy.parseCidrList(cfg.excludeCidrs.joinToString("\n"))
                if (validExtra.isEmpty() && validExclude.isEmpty()) continue
                val obj = JSONObject()
                if (validExtra.isNotEmpty()) obj.put("extra", JSONArray(validExtra))
                if (validExclude.isNotEmpty()) obj.put("exclude", JSONArray(validExclude))
                root.put(cleanPkg, obj)
            }
            return root.toString()
        }

        fun getMultiVpnCidrOverrides(context: Context): Map<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MULTI_VPN_CIDR_OVERRIDES, null)
            return parseMultiVpnCidrOverridesJson(raw)
        }

        fun setMultiVpnCidrOverrides(
            context: Context,
            overrides: Map<String, VpnIntranetPassthroughPolicy.CidrOverrideConfig>
        ) {
            val encoded = encodeMultiVpnCidrOverridesJson(overrides)
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .apply {
                    if (encoded == "{}") remove(KEY_MULTI_VPN_CIDR_OVERRIDES)
                    else putString(KEY_MULTI_VPN_CIDR_OVERRIDES, encoded)
                }
                .apply()
        }

        fun isVpnHideEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_VPN_HIDE_ENABLED, false)

        fun setVpnHideEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_VPN_HIDE_ENABLED, enabled)
                .apply()
        }

        fun getVpnHidePackages(context: Context): Set<String> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_VPN_HIDE_PACKAGES, emptySet())
                .orEmpty()
            return raw.map { it.trim() }
                .filter(com.multiroute.hook.VpnHidePolicy::isValidPackageName)
                .toSortedSet()
        }

        fun setVpnHidePackages(context: Context, packages: Set<String>) {
            val sanitized = packages.map { it.trim() }
                .filter(com.multiroute.hook.VpnHidePolicy::isValidPackageName)
                .toSortedSet()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_VPN_HIDE_PACKAGES, sanitized)
                .apply()
        }

        // Upgrade legacy base policies in one edit. Scenario overrides live in another store.
        @Synchronized
        fun getInternetBlockedRuleKeys(context: Context): Set<String> {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val blocked = prefs.getStringSet(KEY_INTERNET_BLOCKED, emptySet()).orEmpty()
                .filter(::isValidRuleKey).toMutableSet()
            val legacy = prefs.all.filter { (key, value) ->
                value == com.multiroute.model.CHANNEL_BLOCK && isValidRuleKey(key)
            }.keys
            if (legacy.isNotEmpty()) {
                blocked.addAll(legacy)
                val edit = prefs.edit()
                legacy.forEach { edit.remove(it) }
                edit.putStringSet(KEY_INTERNET_BLOCKED, blocked.toSet()).apply()
            }
            return blocked
        }

        @Synchronized
        fun setInternetBlocked(context: Context, keys: Collection<String>, enabled: Boolean) {
            val blocked = getInternetBlockedRuleKeys(context).toMutableSet()
            val valid = keys.filter(::isValidRuleKey)
            if (enabled) blocked.addAll(valid) else blocked.removeAll(valid.toSet())
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_INTERNET_BLOCKED, blocked).apply()
        }

        fun getIpv6DisabledRuleKeys(context: Context): Set<String> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_IPV6_DISABLED_RULE_KEYS, emptySet())
                .orEmpty()
            return raw.map { it.trim() }
                .filter(::isValidRuleKey)
                .toSortedSet()
        }

        fun setIpv6DisabledRuleKeys(context: Context, ruleKeys: Set<String>) {
            val sanitized = ruleKeys.map { it.trim() }
                .filter(::isValidRuleKey)
                .toSortedSet()
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .apply {
                    if (sanitized.isEmpty()) remove(KEY_IPV6_DISABLED_RULE_KEYS)
                    else putStringSet(KEY_IPV6_DISABLED_RULE_KEYS, sanitized)
                }
                .apply()
        }

        fun isIpv6Disabled(context: Context, ruleKey: String): Boolean =
            isValidRuleKey(ruleKey) && ruleKey in getIpv6DisabledRuleKeys(context)

        fun setIpv6Disabled(context: Context, ruleKey: String, disabled: Boolean) {
            if (!isValidRuleKey(ruleKey)) return
            val current = getIpv6DisabledRuleKeys(context).toMutableSet()
            val changed = if (disabled) current.add(ruleKey) else current.remove(ruleKey)
            if (changed) setIpv6DisabledRuleKeys(context, current)
        }

        fun isTrafficBackgroundSnapshotEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_TRAFFIC_BG_SNAPSHOT, true)

        fun setTrafficBackgroundSnapshotEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_TRAFFIC_BG_SNAPSHOT, enabled)
                .apply()
        }

        fun getSimTrafficQuotas(context: Context): Map<String, SimTrafficQuota> {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SIM_TRAFFIC_QUOTAS, null)
            return SimTrafficQuotaPolicy.decodeJson(raw)
        }

        fun setSimTrafficQuotas(context: Context, quotas: Map<String, SimTrafficQuota>) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_SIM_TRAFFIC_QUOTAS, SimTrafficQuotaPolicy.encodeJson(quotas))
                .apply()
        }

        fun parseChannelBackupMapJson(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val parsed = LinkedHashMap<String, String>()
                obj.keys().forEach { key ->
                    val value = obj.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) {
                        parsed[key] = value
                    }
                }
                ChannelFailoverResolver.sanitizeBackupMap(parsed)
            } catch (_: Exception) {
                emptyMap()
            }
        }

        fun encodeChannelBackupMapJson(map: Map<String, String>): String {
            val sanitized = ChannelFailoverResolver.sanitizeBackupMap(map)
            val obj = JSONObject()
            sanitized.toSortedMap().forEach { (k, v) -> obj.put(k, v) }
            return obj.toString()
        }

        fun getChannelBackupMap(context: Context): Map<String, String> {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return parseChannelBackupMapJson(sp.getString(KEY_CHANNEL_BACKUP_MAP, null))
        }

        fun setChannelBackupMap(context: Context, map: Map<String, String>) {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val sanitized = ChannelFailoverResolver.sanitizeBackupMap(map)
            if (sanitized.isEmpty()) {
                sp.edit().remove(KEY_CHANNEL_BACKUP_MAP).apply()
            } else {
                sp.edit().putString(KEY_CHANNEL_BACKUP_MAP, encodeChannelBackupMapJson(sanitized)).apply()
            }
        }

        fun setChannelBackup(context: Context, sourceChannel: String, backupChannel: String?): Boolean {
            if (!ChannelFailoverResolver.isValidBackupTarget(sourceChannel)) return false
            val current = getChannelBackupMap(context).toMutableMap()
            if (backupChannel.isNullOrBlank() || backupChannel == CHANNEL_DEFAULT) {
                current.remove(sourceChannel)
                setChannelBackupMap(context, current)
                return true
            }
            if (!ChannelFailoverResolver.isValidBackupValue(backupChannel)) return false
            if (ChannelFailoverResolver.wouldCreateCycle(current, sourceChannel, backupChannel)) {
                return false
            }
            current[sourceChannel] = backupChannel
            setChannelBackupMap(context, current)
            return true
        }

        fun isChannelHealthAutoProbeEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_CHANNEL_HEALTH_AUTO_PROBE, false)
        }

        fun setChannelHealthAutoProbeEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_CHANNEL_HEALTH_AUTO_PROBE, enabled).apply()
        }

        fun isSecondaryCellularAutoStartEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_SECONDARY_CELLULAR_AUTO_START, false)
        }

        fun setSecondaryCellularAutoStartEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SECONDARY_CELLULAR_AUTO_START, enabled).apply()
        }

        fun getSecondaryCellularPreferredMode(context: Context): Int {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val saved = sp.getInt(KEY_SECONDARY_CELLULAR_PREFERRED_MODE, 3)
            return if (saved in 1..3) saved else 3
        }

        fun setSecondaryCellularPreferredMode(context: Context, mode: Int) {
            if (mode !in 1..3) return
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_SECONDARY_CELLULAR_PREFERRED_MODE, mode).apply()
        }

        /** `system` (default), `light`, or `dark` (migrates legacy `amoled` to `dark`). */
        fun getThemeMode(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = sp.getString(KEY_THEME_MODE, "system") ?: "system"
            return if (raw == "amoled") "dark" else raw
        }

        fun setThemeMode(context: Context, mode: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME_MODE, mode).apply()
        }

        /** True-black AMOLED background applied whenever dark theme is active. */
        fun isThemeAmoled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return if (sp.contains(KEY_THEME_AMOLED)) {
                sp.getBoolean(KEY_THEME_AMOLED, false)
            } else {
                sp.getString(KEY_THEME_MODE, "system") == "amoled"
            }
        }

        fun setThemeAmoled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_THEME_AMOLED, enabled).apply()
        }

        /** Material You dynamic palette (Android 12+); on by default. */
        fun isDynamicColor(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_DYNAMIC_COLOR, true)
        }

        fun setDynamicColor(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        }

        /** `0` = dynamic wallpaper color (Android 12+); non-zero = ARGB seed color. */
        fun getThemeKeyColor(context: Context): Int {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return if (sp.contains(KEY_THEME_KEY_COLOR)) {
                sp.getInt(KEY_THEME_KEY_COLOR, 0)
            } else {
                legacyThemeKeyColor(isDynamicColor(context))
            }
        }

        internal fun legacyThemeKeyColor(dynamic: Boolean): Int =
            if (dynamic) 0 else com.multiroute.theme.DEFAULT_STATIC_SEED_ARGB

        fun setThemeKeyColor(context: Context, argb: Int) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_THEME_KEY_COLOR, argb)
                .putBoolean(KEY_DYNAMIC_COLOR, argb == 0)
                .apply()
        }

        fun getThemePaletteStyle(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(KEY_THEME_PALETTE_STYLE, com.multiroute.theme.ThemePaletteStyle.TonalSpot.name)
                ?: com.multiroute.theme.ThemePaletteStyle.TonalSpot.name
        }

        fun setThemePaletteStyle(context: Context, styleName: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME_PALETTE_STYLE, styleName).apply()
        }

        fun getThemeColorSpec(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(KEY_THEME_COLOR_SPEC, com.multiroute.theme.ThemeColorSpec.SPEC_2025.wireName)
                ?: com.multiroute.theme.ThemeColorSpec.SPEC_2025.wireName
        }

        fun setThemeColorSpec(context: Context, specName: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME_COLOR_SPEC, specName).apply()
        }

        fun getThemeBottomBarStyle(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(KEY_THEME_BOTTOM_BAR_STYLE, com.multiroute.theme.BottomBarStyle.STANDARD.wireName)
                ?: com.multiroute.theme.BottomBarStyle.STANDARD.wireName
        }

        fun setThemeBottomBarStyle(context: Context, styleWireName: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME_BOTTOM_BAR_STYLE, styleWireName).apply()
        }

        fun isThemeBottomBarSwipeEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_THEME_BOTTOM_BAR_SWIPE, true)
        }

        fun setThemeBottomBarSwipeEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_THEME_BOTTOM_BAR_SWIPE, enabled).apply()
        }

        /** Predictive back animations and edge-swipe previews (Android 13+); on by default. */
        fun isPredictiveBackEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_PREDICTIVE_BACK, true)
        }

        fun setPredictiveBackEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PREDICTIVE_BACK, enabled).apply()
        }

        /** BCP-47 tag such as `zh-CN` or `en`, or empty for "follow the system". */
        fun getLanguage(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(KEY_LANGUAGE, "") ?: ""
        }

        fun setLanguage(context: Context, tag: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_LANGUAGE, tag).apply()
        }

        fun isDnsFollowsChannel(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_DNS_FOLLOWS_CHANNEL, true)
        }

        fun setDnsFollowsChannel(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DNS_FOLLOWS_CHANNEL, enabled).apply()
        }

        fun isAutoFailoverEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_AUTO_FAILOVER_ENABLED, true)
        }

        fun setAutoFailoverEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_FAILOVER_ENABLED, enabled).apply()
        }

        fun getFailoverHoldOffSeconds(context: Context): Int {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getInt(KEY_FAILOVER_HOLD_OFF_SECONDS, 3).coerceIn(1, 15)
        }

        fun setFailoverHoldOffSeconds(context: Context, seconds: Int) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_FAILOVER_HOLD_OFF_SECONDS, seconds.coerceIn(1, 15)).apply()
        }

        fun isFailoverProbeInternet(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_FAILOVER_PROBE_INTERNET, true)
        }

        fun setFailoverProbeInternet(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FAILOVER_PROBE_INTERNET, enabled).apply()
        }

        fun getFailoverProbeUrl(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = sp.getString(KEY_FAILOVER_PROBE_URL, null)?.trim().orEmpty()
            return if (raw == com.multiroute.util.CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ||
                (raw.isNotEmpty() && com.multiroute.util.NetworkUtils.isValidProbeUrl(raw))
            ) raw else ""
        }

        fun setFailoverProbeUrl(context: Context, url: String): Boolean {
            val trimmed = url.trim()
            val editor = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            if (trimmed.isEmpty()) {
                editor.remove(KEY_FAILOVER_PROBE_URL).apply()
                return true
            }
            if (trimmed != com.multiroute.util.CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP &&
                !com.multiroute.util.NetworkUtils.isValidProbeUrl(trimmed)
            ) return false
            editor.putString(KEY_FAILOVER_PROBE_URL, trimmed).apply()
            return true
        }

        fun isDualWifiAutoReconnectEnabled(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_DUAL_WIFI_AUTO_RECONNECT, true)
        }

        fun setDualWifiAutoReconnectEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DUAL_WIFI_AUTO_RECONNECT, enabled).apply()
        }

        fun isDualWifiDisabled(context: Context): Boolean {
            return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_DUAL_WIFI_DISABLED, false)
        }

        fun setDualWifiDisabled(context: Context, disabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DUAL_WIFI_DISABLED, disabled).apply()
        }

        fun saveLastSecondaryWifi(
            context: Context,
            ssid: String,
            pass: String?,
            freq: Int,
            bssid: String?,
            caps: String?
        ) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_DUAL_WIFI_LAST_SSID, ssid)
                .putString(KEY_DUAL_WIFI_LAST_PASS, pass ?: "")
                .putInt(KEY_DUAL_WIFI_LAST_FREQ, freq)
                .putString(KEY_DUAL_WIFI_LAST_BSSID, bssid ?: "")
                .putString(KEY_DUAL_WIFI_LAST_CAPS, caps ?: "")
                .apply()
        }

        fun getLastSecondaryWifi(context: Context): Map<String, Any?> {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val ssid = sp.getString(KEY_DUAL_WIFI_LAST_SSID, null) ?: return emptyMap()
            return mapOf(
                "ssid" to ssid,
                "pass" to sp.getString(KEY_DUAL_WIFI_LAST_PASS, ""),
                "freq" to sp.getInt(KEY_DUAL_WIFI_LAST_FREQ, 0),
                "bssid" to sp.getString(KEY_DUAL_WIFI_LAST_BSSID, null),
                "caps" to sp.getString(KEY_DUAL_WIFI_LAST_CAPS, null)
            )
        }

        fun clearLastSecondaryWifi(context: Context) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .remove(KEY_DUAL_WIFI_LAST_SSID)
                .remove(KEY_DUAL_WIFI_LAST_PASS)
                .remove(KEY_DUAL_WIFI_LAST_FREQ)
                .remove(KEY_DUAL_WIFI_LAST_BSSID)
                .remove(KEY_DUAL_WIFI_LAST_CAPS)
                .apply()
        }

        fun getDualWifiScheme(context: Context): String {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(KEY_DUAL_WIFI_SCHEME, "auto") ?: "auto"
        }

        fun setDualWifiScheme(context: Context, scheme: String) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_DUAL_WIFI_SCHEME, scheme)
                .apply()
        }

        private val SAFE_PKG_REGEX = Regex("^[a-zA-Z0-9_.]+$")
        private val SAFE_CHANNEL_REGEX = Regex("^[a-zA-Z0-9_.]{1,15}$")

        fun isValidPackageName(pkg: String): Boolean {
            return pkg.isNotEmpty() && pkg.length <= 128 && SAFE_PKG_REGEX.matches(pkg)
        }

        fun isValidChannelId(channelId: String): Boolean {
            return channelId == CHANNEL_DEFAULT ||
                com.multiroute.model.PolicyTargets.isPolicyTarget(channelId) ||
                com.multiroute.cellular.CellularTargets.isSim(channelId) ||
                com.multiroute.util.VpnTargets.isVpn(channelId) ||
                SAFE_CHANNEL_REGEX.matches(channelId)
        }

        fun isKeepSlaveWifiScreenOff(context: Context): Boolean {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getBoolean(KEY_KEEP_SLAVE_WIFI_SCREEN_OFF, false)
        }

        fun setKeepSlaveWifiScreenOff(context: Context, enabled: Boolean) {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            sp.edit().putBoolean(KEY_KEEP_SLAVE_WIFI_SCREEN_OFF, enabled).apply()
        }

        /** Records the user's value before Dual Wi-Fi temporarily forces Xiaomi's slave radio awake. */
        fun recordKeepSlaveWifiScreenOffBeforeDualWifi(context: Context) {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (!sp.contains(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL)) {
                sp.edit().putBoolean(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL,
                    sp.getBoolean(KEY_KEEP_SLAVE_WIFI_SCREEN_OFF, false)).commit()
            }
        }

        fun getKeepSlaveWifiScreenOffBeforeDualWifi(context: Context): Boolean? {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return if (sp.contains(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL))
                sp.getBoolean(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL, false) else null
        }

        fun clearKeepSlaveWifiScreenOffBeforeDualWifi(context: Context) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .remove(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL).apply()
        }

        /** A direct settings change becomes the new user value, not a temporary module override. */
        fun setKeepSlaveWifiScreenOffByUser(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_KEEP_SLAVE_WIFI_SCREEN_OFF, enabled)
                .remove(KEY_DUAL_WIFI_KEEP_SCREEN_OFF_ORIGINAL)
                .apply()
        }

        fun getTargetChannel(context: Context, ruleKey: String): String {
            getInternetBlockedRuleKeys(context)
            if (!isValidRuleKey(ruleKey)) return CHANNEL_DEFAULT
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return sp.getString(ruleKey, null) ?: CHANNEL_DEFAULT
        }

        /**
         * A rule target: the display key (`pkg` for the primary user, `pkg@<userId>` for a clone space
         * or work profile) plus the UID the kernel rule is built from.
         */
        fun isValidRuleKey(key: String): Boolean {
            val (pkg, userId) = com.multiroute.util.RouteRuleBuilder.parseRuleKey(key)
            // Settings share this preference file. A setting such as dual_wifi_last_pass is not
            // a package, even though its characters are safe to pass to a shell.
            return isValidPackageName(pkg) && userId in 0..999 &&
                (pkg == "android" || Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+").matches(pkg))
        }

        fun setTargetChannel(context: Context, target: RuleTarget, channelId: String) {
            setTargetChannels(context, listOf(target), channelId)
        }

        fun setTargetChannels(context: Context, targets: Collection<RuleTarget>, channelId: String) {
            getInternetBlockedRuleKeys(context)
            if (targets.isEmpty()) return
            val sanitizedChannel = if (isValidChannelId(channelId)) channelId else CHANNEL_DEFAULT
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val editor = sp.edit()
            for (target in targets) {
                if (!isValidRuleKey(target.key)) continue
                if (sanitizedChannel == CHANNEL_DEFAULT || sanitizedChannel.isEmpty()) {
                    editor.remove(target.key)
                    if (target.uid > 0) editor.remove("uid_${target.uid}")
                } else {
                    editor.putString(target.key, sanitizedChannel)
                    if (RouteRuleBuilder.isValidUid(target.uid)) {
                        editor.putString("uid_${target.uid}", sanitizedChannel)
                    }
                }
            }
            editor.apply()
        }

        /**
         * UID→channel map, i.e. exactly the `uid_<n>` keys the injected module reads. This is the single
         * source of truth for kernel rules, so clone-space UIDs are routed like any other UID.
         */
        fun getUidRules(context: Context): Map<Int, String> {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val result = mutableMapOf<Int, String>()
            sp.all.forEach { (key, value) ->
                if (key.startsWith("uid_") && value is String) {
                    key.removePrefix("uid_").toIntOrNull()?.let { result[it] = value }
                }
            }
            return result
        }

        fun getAllRules(context: Context): Map<String, String> {
            getInternetBlockedRuleKeys(context)
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val result = mutableMapOf<String, String>()
            sp.all.forEach { (key, value) ->
                if (isValidRuleKey(key) && value is String && isValidChannelId(value)) {
                    result[key] = value
                }
            }
            return result
        }

        fun getMergedCellularUids(context: Context): Set<Int> {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = sp.getString(KEY_MERGED_CELLULAR_UIDS, null) ?: return emptySet()
            return com.multiroute.util.RouteRuleBuilder.parseUidList(raw)
        }

        fun setMergedCellularUids(context: Context, uids: Collection<Int>) {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val text = com.multiroute.util.RouteRuleBuilder.buildUidList(uids)
            if (text.isEmpty()) sp.edit().remove(KEY_MERGED_CELLULAR_UIDS).apply()
            else sp.edit().putString(KEY_MERGED_CELLULAR_UIDS, text).apply()
        }

        internal fun reconcileUidRulesMap(
            packageRules: Map<String, String>,
            existingUidRules: Map<Int, String>,
            resolveUid: (String) -> Int,
            secondaryLookupFailed: Boolean = false
        ): Map<Int, String> {
            val fresh = mutableMapOf<Int, String>()
            for ((ruleKey, channelId) in packageRules) {
                val uid = resolveUid(ruleKey)
                if (RouteRuleBuilder.isValidUid(uid)) {
                    fresh[uid] = channelId
                }
            }
            if (secondaryLookupFailed && packageRules.keys.any { RouteRuleBuilder.parseRuleKey(it).second > 0 }) {
                for ((uid, channelId) in existingUidRules) {
                    if (uid >= 100_000 && uid !in fresh) {
                        fresh[uid] = channelId
                    }
                }
            }
            return fresh
        }

        fun replaceUidRules(context: Context, freshUidRules: Map<Int, String>): Boolean {
            if (getUidRules(context) == freshUidRules) return false
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val editor = sp.edit()
            sp.all.keys.filter { Regex("uid_[0-9]+").matches(it) }.forEach(editor::remove)
            freshUidRules.forEach { (uid, channelId) ->
                if (RouteRuleBuilder.isValidUid(uid) && isValidChannelId(channelId)) {
                    editor.putString("uid_$uid", channelId)
                }
            }
            editor.apply()
            return true
        }

        fun clearAllRules(context: Context) {
            getInternetBlockedRuleKeys(context)
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val editor = sp.edit()
            sp.all.keys.filter(::isStoredRuleKey).forEach(editor::remove)
            // Keep cellular UID ownership until the next sync can remove our platform entries.
            editor.apply()
        }

        internal fun isStoredRuleKey(key: String): Boolean =
            isValidRuleKey(key) || Regex("uid_[0-9]+").matches(key)

        fun migrateLegacyVpnTargets(context: Context, ifaceToPersistentId: Map<String, String>): Boolean {
            if (ifaceToPersistentId.isEmpty()) return false
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val editor = sp.edit()
            var changed = false
            for ((key, value) in sp.all) {
                if (value !is String) continue
                if (isStoredRuleKey(key)) {
                    val migrated = ifaceToPersistentId[value]?.takeIf(com.multiroute.util.VpnTargets::isVpn)
                    if (migrated != null && migrated != value) {
                        editor.putString(key, migrated)
                        changed = true
                    }
                }
            }
            val backups = getChannelBackupMap(context)
            val migratedBackups = com.multiroute.util.VpnTargets.migrateBackupMap(backups, ifaceToPersistentId)
            if (migratedBackups != backups) {
                val json = org.json.JSONObject()
                migratedBackups.forEach { (k, v) -> json.put(k, v) }
                if (json.length() == 0) editor.remove(KEY_CHANNEL_BACKUP_MAP)
                else editor.putString(KEY_CHANNEL_BACKUP_MAP, json.toString())
                changed = true
            }
            if (changed) editor.apply()
            return changed
        }
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val bundle = Bundle()

        when (method) {
            METHOD_RESTORE_RULES -> {
                if (!isAuthorizedSystemCallUid(Binder.getCallingUid())) return null
                val identity = Binder.clearCallingIdentity()
                try {
                    val routesOnly = extras?.getBoolean(EXTRA_ROUTES_ONLY, false) == true
                    val reason = arg?.takeIf { it.isNotBlank() }
                        ?: com.multiroute.receiver.BootCompletedReceiver.REASON_BOOT
                    val ok = runBlocking {
                        com.multiroute.receiver.BootRestoreRunner.execute(
                            ctx.applicationContext,
                            reason,
                            routesOnly
                        )
                    }
                    bundle.putBoolean("success", ok)
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
                return bundle
            }
            METHOD_RESYNC_VPN_ROUTES -> {
                if (!isAuthorizedSystemCallUid(Binder.getCallingUid())) return null
                val identity = Binder.clearCallingIdentity()
                try {
                    val appCtx = ctx.applicationContext
                    val ok = runBlocking { SuHelper.syncAllRouteRules(appCtx) }
                    if (isSecondaryCellularAutoStartEnabled(appCtx)) {
                        runCatching {
                            runBlocking {
                                com.multiroute.cellular.DualSimController.autoStartIfEnabled(
                                    appCtx,
                                    maxAttempts = 1,
                                    retryDelayMs = 0L,
                                    waitForNetworkPolls = 0,
                                    waitPollDelayMs = 0L
                                )
                            }
                        }
                    }
                    bundle.putBoolean("success", ok)
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
                return bundle
            }
            METHOD_GET_ROUTE -> {
                if (!isAuthorizedInternalCallUid(Binder.getCallingUid(), android.os.Process.myUid())) return null
                val ruleKey = arg ?: return null
                if (!isValidRuleKey(ruleKey)) return null
                bundle.putString(KEY_CHANNEL_ID, getTargetChannel(ctx, ruleKey))
                return bundle
            }
            METHOD_SET_ROUTE -> {
                if (!isAuthorizedInternalCallUid(Binder.getCallingUid(), android.os.Process.myUid())) return null
                val ruleKey = arg ?: return null
                if (!isValidRuleKey(ruleKey)) return null
                val channelId = extras?.getString(KEY_CHANNEL_ID, CHANNEL_DEFAULT) ?: CHANNEL_DEFAULT
                if (!isValidChannelId(channelId)) return null
                val uid = SuHelper.resolveUidForRuleKey(ctx, ruleKey)
                if (!RouteRuleBuilder.isValidUid(uid)) {
                    bundle.putBoolean("success", false)
                    return bundle
                }
                setTargetChannel(ctx, RuleTarget(ruleKey, uid), channelId)
                bundle.putBoolean("success", true)
                return bundle
            }
        }
        return null
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
