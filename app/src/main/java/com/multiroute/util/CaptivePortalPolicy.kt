package com.multiroute.util

/**
 * Pure policy & shell-command builder for inspecting and switching Android's global
 * Captive Portal 204 validation endpoints (`captive_portal_{http,https,fallback}_url`).
 */
object CaptivePortalPolicy {
    const val SETTINGS_BIN = "/system/bin/settings"
    const val DEVICE_CONFIG_BIN = "/system/bin/device_config"

    val NETWORK_STACK_PACKAGES = listOf(
        "com.google.android.networkstack",
        "com.android.networkstack",
        "com.google.android.networkstack.inprocess",
        "com.android.networkstack.inprocess"
    )
    val RESOURCE_HTTPS_URL_ARRAYS = listOf("config_captive_portal_https_urls")
    val RESOURCE_HTTP_URL_ARRAYS = listOf("config_captive_portal_http_urls")
    val RESOURCE_HTTPS_URL_STRINGS = listOf(
        "config_captive_portal_https_url",
        "default_captive_portal_https_url"
    )
    val RESOURCE_HTTP_URL_STRINGS = listOf(
        "config_captive_portal_http_url",
        "default_captive_portal_http_url"
    )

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
        val fallbackUrl: String = "",
        val systemDefaultHttpUrl: String = "",
        val systemDefaultHttpsUrl: String = ""
    ) {
        fun summaryUrl(): String = httpsUrl.ifBlank { httpUrl }.ifBlank { fallbackUrl }.trim()

        fun effectiveDefaultUrl(): String = systemDefaultHttpsUrl.ifBlank { systemDefaultHttpUrl }.trim()

        fun effectiveUrl(): String = summaryUrl().ifBlank { effectiveDefaultUrl() }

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

    fun normalizeDetectedUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return ""
        val lower = trimmed.lowercase()
        return if (lower.startsWith("http://") || lower.startsWith("https://")) trimmed else ""
    }

    fun buildReadDeviceConfigCommand(): String =
        "echo \"https=$($DEVICE_CONFIG_BIN get connectivity captive_portal_https_url 2>/dev/null)\"; " +
            "echo \"http=$($DEVICE_CONFIG_BIN get connectivity captive_portal_http_url 2>/dev/null)\""

    fun parseDeviceConfigOutput(lines: List<String>): Pair<String, String> {
        var http = ""
        var https = ""
        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("https=") -> {
                    val value = normalizeDetectedUrl(trimmed.removePrefix("https="))
                    if (value.isNotEmpty()) https = value
                }
                trimmed.startsWith("http=") -> {
                    val value = normalizeDetectedUrl(trimmed.removePrefix("http="))
                    if (value.isNotEmpty()) http = value
                }
            }
        }
        return http to https
    }

    fun resolveSystemDefaultUrls(
        deviceConfigHttp: String,
        deviceConfigHttps: String,
        resourceHttp: String,
        resourceHttps: String
    ): Pair<String, String> {
        val effectiveHttp = normalizeDetectedUrl(deviceConfigHttp).ifBlank { normalizeDetectedUrl(resourceHttp) }
        val effectiveHttps = normalizeDetectedUrl(deviceConfigHttps).ifBlank { normalizeDetectedUrl(resourceHttps) }
        return effectiveHttp to effectiveHttps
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

    private val DISALLOWED_SHELL_CHARS = charArrayOf('\'', '"', '`', '$', ';', '|', '&', '<', '>', '\\')

    fun validateCustomUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it in DISALLOWED_SHELL_CHARS }) {
            return null
        }
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return trimmed
    }

    fun deriveEndpointsForCustomUrl(validUrl: String): Triple<String, String, String> {
        return if (validUrl.startsWith("https://", ignoreCase = true)) {
            val httpUrl = "http://" + validUrl.substring(8)
            Triple(httpUrl, validUrl, httpUrl)
        } else {
            val httpsUrl = "https://" + validUrl.substring(7)
            Triple(validUrl, httpsUrl, validUrl)
        }
    }

    fun buildApplyCustomCommand(rawUrl: String): String? {
        val validUrl = validateCustomUrl(rawUrl) ?: return null
        val (httpUrl, httpsUrl, fallbackUrl) = deriveEndpointsForCustomUrl(validUrl)
        return "$SETTINGS_BIN put global captive_portal_http_url '$httpUrl'; " +
            "$SETTINGS_BIN put global captive_portal_https_url '$httpsUrl'; " +
            "$SETTINGS_BIN put global captive_portal_fallback_url '$fallbackUrl'"
    }
}
