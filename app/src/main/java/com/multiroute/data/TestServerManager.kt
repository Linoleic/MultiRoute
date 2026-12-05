package com.multiroute.data

import android.content.Context
import com.multiroute.model.TestServerConfig

object TestServerManager {
    internal const val PREF_NAME = "multiroute_test_server"
    internal const val KEY_PRESET_ID = "selected_preset_id"
    internal const val KEY_CUSTOM_URL = "custom_url"
    internal const val KEY_VPN_PRESET_ID = "vpn_preset_id"
    internal const val KEY_VPN_CUSTOM_URL = "vpn_custom_url"

    fun getConfig(context: Context): TestServerConfig {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val presetId = sp.getString(KEY_PRESET_ID, TestServerConfig.DEFAULT_PRESET_ID) ?: TestServerConfig.DEFAULT_PRESET_ID
        val customUrl = sp.getString(KEY_CUSTOM_URL, "") ?: ""
        val rawVpnPreset = sp.getString(KEY_VPN_PRESET_ID, TestServerConfig.PRESET_VPN_AUTO)
            ?: TestServerConfig.PRESET_VPN_AUTO
        val vpnPresetId = rawVpnPreset.takeIf { TestServerConfig.isValidVpnPresetId(it) }
            ?: TestServerConfig.PRESET_VPN_AUTO
        val vpnCustomUrl = sp.getString(KEY_VPN_CUSTOM_URL, "") ?: ""

        val isCustom = presetId == TestServerConfig.PRESET_CUSTOM
        val activeUrl = if (isCustom && customUrl.isNotBlank()) {
            customUrl.trim()
        } else {
            TestServerConfig.PRESETS.firstOrNull { it.id == presetId }?.url ?: TestServerConfig.DEFAULT_URL
        }

        val activeDisplayName = if (isCustom) {
            ""
        } else {
            TestServerConfig.DEFAULT_DISPLAY_NAME
        }

        return TestServerConfig(
            selectedPresetId = presetId,
            customUrl = customUrl,
            activeUrl = activeUrl,
            activeDisplayName = activeDisplayName,
            vpnPresetId = vpnPresetId,
            vpnCustomUrl = vpnCustomUrl
        )
    }

    fun saveConfig(
        context: Context,
        presetId: String,
        customUrl: String? = null,
        vpnPresetId: String? = null,
        vpnCustomUrl: String? = null
    ): TestServerConfig {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val editor = sp.edit()
        editor.putString(KEY_PRESET_ID, presetId)
        if (customUrl != null) {
            editor.putString(KEY_CUSTOM_URL, customUrl.trim())
        }
        if (vpnPresetId != null && TestServerConfig.isValidVpnPresetId(vpnPresetId)) {
            editor.putString(KEY_VPN_PRESET_ID, vpnPresetId)
        }
        if (vpnCustomUrl != null) {
            editor.putString(KEY_VPN_CUSTOM_URL, vpnCustomUrl.trim())
        }
        editor.apply()
        return getConfig(context)
    }
}
