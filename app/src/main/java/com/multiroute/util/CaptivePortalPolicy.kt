package com.multiroute.util

/**
 * Pure policy & shell-command builder for inspecting and switching Android's global
 * Captive Portal 204 validation endpoints (`captive_portal_{http,https,fallback}_url`).
 */
object CaptivePortalPolicy {
    const val SETTINGS_BIN = "/system/bin/settings"

    enum class Preset(
        val id: String,
        val httpUrl: String?,
        val httpsUrl: String?,
        val fallbackUrl: String?
    ) {
        SYSTEM_DEFAULT("system_default", null, null, null),
        MIUI(
            id = "miui",
            httpUrl = "http://connect.rom.miui.com/generate_204",
            httpsUrl = "https://connect.rom.miui.com/generate_204",
            fallbackUrl = "http://connect.rom.miui.com/generate_204"
        ),
        HUAWEI(
            id = "huawei",
            httpUrl = "http://connectivitycheck.platform.hicloud.com/generate_204",
            httpsUrl = "https://connectivitycheck.platform.hicloud.com/generate_204",
            fallbackUrl = "http://connectivitycheck.platform.hicloud.com/generate_204"
        ),
        VIVO(
            id = "vivo",
            httpUrl = "http://wifi.vivo.com.cn/generate_204",
            httpsUrl = "https://wifi.vivo.com.cn/generate_204",
            fallbackUrl = "http://wifi.vivo.com.cn/generate_204"
        ),
        GOOGLE(
            id = "google",
            httpUrl = "http://connectivitycheck.gstatic.com/generate_204",
            httpsUrl = "https://www.google.com/generate_204",
            fallbackUrl = "http://www.google.com/gen_204"
        )
    }

    data class SystemCaptivePortalState(
        val mode: Int = 1,
        val httpUrl: String = "",
        val httpsUrl: String = "",
        val fallbackUrl: String = ""
    ) {
        fun summaryUrl(): String = httpsUrl.ifBlank { httpUrl }.ifBlank { fallbackUrl }.trim()

        fun detectPreset(): Preset? {
            val http = httpUrl.trim().lowercase()
            val https = httpsUrl.trim().lowercase()
            val fallback = fallbackUrl.trim().lowercase()
            if (http.isEmpty() && https.isEmpty() && fallback.isEmpty()) {
                return Preset.SYSTEM_DEFAULT
            }
            return Preset.entries.firstOrNull { preset ->
                if (preset == Preset.SYSTEM_DEFAULT) return@firstOrNull false
                val pHttp = preset.httpUrl.orEmpty().lowercase()
                val pHttps = preset.httpsUrl.orEmpty().lowercase()
                val httpsMatches = https.isNotEmpty() && https == pHttps
                val httpMatches = http.isNotEmpty() && http == pHttp
                val noHttpConflict = http.isEmpty() || http == pHttp
                val noHttpsConflict = https.isEmpty() || https == pHttps
                (httpsMatches && noHttpConflict) || (httpMatches && noHttpsConflict)
            }
        }
    }

    fun buildApplyCommand(preset: Preset): String {
        if (preset == Preset.SYSTEM_DEFAULT) {
            return "$SETTINGS_BIN delete global captive_portal_http_url; " +
                "$SETTINGS_BIN delete global captive_portal_https_url; " +
                "$SETTINGS_BIN delete global captive_portal_fallback_url"
        }
        return "$SETTINGS_BIN put global captive_portal_http_url '${preset.httpUrl}'; " +
            "$SETTINGS_BIN put global captive_portal_https_url '${preset.httpsUrl}'; " +
            "$SETTINGS_BIN put global captive_portal_fallback_url '${preset.fallbackUrl}'"
    }
}
