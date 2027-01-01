package com.multiroute.data

import android.content.SharedPreferences
import com.multiroute.data.RouteConfigProvider.Companion.KEY_CHANNEL_BACKUP_MAP
import com.multiroute.data.RouteConfigProvider.Companion.isStoredRuleKey
import com.multiroute.data.RouteConfigProvider.Companion.isValidChannelId
import com.multiroute.data.RouteConfigProvider.Companion.isValidRuleKey
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnTargets

internal class RouteRuleStore(private val sp: SharedPreferences) {
    fun getTargetChannel(ruleKey: String): String {
        if (!isValidRuleKey(ruleKey)) return CHANNEL_DEFAULT
        return sp.getString(ruleKey, null) ?: CHANNEL_DEFAULT
    }

    fun setTargetChannels(targets: Collection<RuleTarget>, channelId: String) {
        if (targets.isEmpty()) return
        val sanitizedChannel = if (isValidChannelId(channelId)) channelId else CHANNEL_DEFAULT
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
    fun getUidRules(): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        sp.all.forEach { (key, value) ->
            if (key.startsWith("uid_") && value is String) {
                key.removePrefix("uid_").toIntOrNull()?.let { result[it] = value }
            }
        }
        return result
    }

    fun getAllRules(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        sp.all.forEach { (key, value) ->
            if (isValidRuleKey(key) && value is String && isValidChannelId(value)) {
                result[key] = value
            }
        }
        return result
    }

    fun replaceUidRules(freshUidRules: Map<Int, String>): Boolean {
        if (getUidRules() == freshUidRules) return false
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

    fun clearAllRules() {
        val editor = sp.edit()
        sp.all.keys.filter(::isStoredRuleKey).forEach(editor::remove)
        // Keep cellular UID ownership until the next sync can remove our platform entries.
        editor.apply()
    }

    fun migrateLegacyVpnTargets(ifaceToPersistentId: Map<String, String>): Boolean {
        if (ifaceToPersistentId.isEmpty()) return false
        val changes = legacyVpnRuleChanges(sp.all, ifaceToPersistentId)
        val backups = RouteConfigProvider.parseChannelBackupMapJson(sp.getString(KEY_CHANNEL_BACKUP_MAP, null))
        val migrated = VpnTargets.migrateBackupMap(backups, ifaceToPersistentId)
        if (changes.isEmpty() && migrated == backups) return false

        val editor = sp.edit()
        changes.forEach { (key, value) -> editor.putString(key, value) }
        if (migrated != backups) {
            if (migrated.isEmpty()) editor.remove(KEY_CHANNEL_BACKUP_MAP)
            else editor.putString(KEY_CHANNEL_BACKUP_MAP, RouteConfigProvider.encodeChannelBackupMapJson(migrated))
        }
        editor.apply()
        return true
    }
}

internal fun legacyVpnRuleChanges(
    entries: Map<String, *>,
    ifaceToPersistentId: Map<String, String>
): Map<String, String> = buildMap {
    for ((key, value) in entries) {
        if (value !is String || !isStoredRuleKey(key)) continue
        val migrated = ifaceToPersistentId[value] ?: continue
        if (migrated != value && VpnTargets.isVpn(migrated)) put(key, migrated)
    }
}
