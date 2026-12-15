package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptivePortalPolicyTest {

    @Test
    fun detectPresetRecognizesDefaultAllPresetsPartialMatchAndCustom() {
        assertEquals(
            CaptivePortalPolicy.Preset.SYSTEM_DEFAULT,
            CaptivePortalPolicy.SystemCaptivePortalState().detectPreset()
        )

        for (preset in CaptivePortalPolicy.Preset.entries) {
            if (preset == CaptivePortalPolicy.Preset.SYSTEM_DEFAULT) continue
            val state = CaptivePortalPolicy.SystemCaptivePortalState(
                httpUrl = preset.httpUrl.orEmpty(),
                httpsUrl = preset.httpsUrl.orEmpty(),
                fallbackUrl = preset.fallbackUrl.orEmpty()
            )
            assertEquals(preset, state.detectPreset())
        }

        // Partial HTTPS-only setting still matches MIUI
        assertEquals(
            CaptivePortalPolicy.Preset.MIUI,
            CaptivePortalPolicy.SystemCaptivePortalState(
                httpsUrl = "HTTPS://CONNECT.ROM.MIUI.COM/generate_204"
            ).detectPreset()
        )

        // Conflicting HTTP/HTTPS or unrecognized custom URL returns null
        assertNull(
            CaptivePortalPolicy.SystemCaptivePortalState(
                httpUrl = "http://custom.example.com/204",
                httpsUrl = "https://custom.example.com/204"
            ).detectPreset()
        )
        assertNull(
            CaptivePortalPolicy.SystemCaptivePortalState(
                httpUrl = "http://wifi.vivo.com.cn/generate_204",
                httpsUrl = "https://connect.rom.miui.com/generate_204"
            ).detectPreset()
        )
    }

    @Test
    fun buildApplyCommandUsesAbsoluteSettingsBinary() {
        val resetCmd = CaptivePortalPolicy.buildApplyCommand(CaptivePortalPolicy.Preset.SYSTEM_DEFAULT)
        assertTrue(resetCmd.contains("/system/bin/settings delete global captive_portal_http_url"))
        assertTrue(resetCmd.contains("/system/bin/settings delete global captive_portal_https_url"))
        assertTrue(resetCmd.contains("/system/bin/settings delete global captive_portal_fallback_url"))

        val miuiCmd = CaptivePortalPolicy.buildApplyCommand(CaptivePortalPolicy.Preset.MIUI)
        assertTrue(miuiCmd.contains("/system/bin/settings put global captive_portal_http_url 'http://connect.rom.miui.com/generate_204'"))
        assertTrue(miuiCmd.contains("/system/bin/settings put global captive_portal_https_url 'https://connect.rom.miui.com/generate_204'"))
        assertTrue(miuiCmd.contains("/system/bin/settings put global captive_portal_fallback_url 'http://connect.rom.miui.com/generate_204'"))
    }
}
