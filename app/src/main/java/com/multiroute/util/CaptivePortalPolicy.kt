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
        CLOUDFLARE(
            id = "cloudflare",
            httpUrl = "http://cp.cloudflare.com/generate_204",
            httpsUrl = "https://cp.cloudflare.com/generate_204",
            fallbackUrl = "http://cp.cloudflare.com/generate_204"
        ),
        GOOGLE(
            id = "google",
            httpUrl = "http://connectivitycheck.gstatic.com/generate_204",
            httpsUrl = "https://www.google.com/generate_204",
            fallbackUrl = "http://www.google.com/gen_204"
        )
    }

    const val APP_PROBE_FOLLOW_SYSTEM_CP = "follow_system_cp"

    val DEFAULT_APP_PROBE_URLS: List<String> = listOf(
        Preset.MIUI.httpUrl!!,
        Preset.HUAWEI.httpUrl!!,
        Preset.CLOUDFLARE.httpUrl!!,
        Preset.GOOGLE.httpUrl!!
    )

    enum class EndpointProbeOutcome {
        OK_204,
        CAPTIVE_PORTAL,
        HTTP_ERROR,
        DNS_FAILED,
        TIMEOUT,
        UNREACHABLE
    }

    enum class CaptivePortalProbeSummary {
        ALL_OK,
        HTTP_ONLY,
        HTTPS_ONLY,
        PORTAL_DETECTED,
        FAILED
    }

    data class SingleEndpointProbeResult(
        val outcome: EndpointProbeOutcome,
        val httpCode: Int? = null,
        val rttMs: Long? = null
    )

    data class CaptivePortalProbeTarget(
        val id: String,
        val httpUrl: String?,
        val httpsUrl: String?
    )

    data class CaptivePortalProbeResult(
        val targetId: String,
        val http: SingleEndpointProbeResult?,
        val https: SingleEndpointProbeResult?
    ) {
        val bestRttMs: Long?
            get() = https?.takeIf { it.outcome == EndpointProbeOutcome.OK_204 }?.rttMs
                ?: http?.takeIf { it.outcome == EndpointProbeOutcome.OK_204 }?.rttMs

        fun summaryStatus(): CaptivePortalProbeSummary {
            val httpOk = http?.outcome == EndpointProbeOutcome.OK_204
            val httpsOk = https?.outcome == EndpointProbeOutcome.OK_204
            val allPresentOk = (http == null || httpOk) && (https == null || httpsOk) && (http != null || https != null)
            return when {
                allPresentOk -> CaptivePortalProbeSummary.ALL_OK
                http?.outcome == EndpointProbeOutcome.CAPTIVE_PORTAL ||
                    https?.outcome == EndpointProbeOutcome.CAPTIVE_PORTAL -> CaptivePortalProbeSummary.PORTAL_DETECTED
                httpOk -> CaptivePortalProbeSummary.HTTP_ONLY
                httpsOk -> CaptivePortalProbeSummary.HTTPS_ONLY
                else -> CaptivePortalProbeSummary.FAILED
            }
        }
    }

    fun classifyHttpCode(code: Int?): EndpointProbeOutcome = when (code) {
        null -> EndpointProbeOutcome.TIMEOUT
        204 -> EndpointProbeOutcome.OK_204
        200, 301, 302, 303, 307, 308 -> EndpointProbeOutcome.CAPTIVE_PORTAL
        else -> EndpointProbeOutcome.HTTP_ERROR
    }

    fun resolveEffectiveAppProbeUrl(
        savedSetting: String,
        systemCpState: SystemCaptivePortalState
    ): String? {
        val trimmed = savedSetting.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed == APP_PROBE_FOLLOW_SYSTEM_CP) {
            return systemCpState.effectiveUrl().ifBlank { null }
        }
        return validateCustomUrl(trimmed)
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

    fun readSystemState(
        context: android.content.Context,
        includeDeviceConfig: Boolean
    ): SystemCaptivePortalState {
        val resolver = context.contentResolver
        val mode = runCatching { android.provider.Settings.Global.getInt(resolver, "captive_portal_mode", 1) }.getOrDefault(1)
        val http = runCatching { android.provider.Settings.Global.getString(resolver, "captive_portal_http_url") }.getOrNull().orEmpty()
        val https = runCatching { android.provider.Settings.Global.getString(resolver, "captive_portal_https_url") }.getOrNull().orEmpty()
        val fallback = runCatching { android.provider.Settings.Global.getString(resolver, "captive_portal_fallback_url") }.getOrNull().orEmpty()

        val (resHttp, resHttps) = readNetworkStackDefaultUrls(context)
        val (dcHttp, dcHttps) = if (includeDeviceConfig) {
            runCatching {
                val lines = SuHelper.executeShellWithOutput(buildReadDeviceConfigCommand(), timeoutSeconds = 3)
                parseDeviceConfigOutput(lines)
            }.getOrDefault("" to "")
        } else {
            "" to ""
        }
        val (defaultHttp, defaultHttps) = resolveSystemDefaultUrls(
            deviceConfigHttp = dcHttp,
            deviceConfigHttps = dcHttps,
            resourceHttp = resHttp,
            resourceHttps = resHttps
        )

        return SystemCaptivePortalState(
            mode = mode,
            httpUrl = http,
            httpsUrl = https,
            fallbackUrl = fallback,
            systemDefaultHttpUrl = defaultHttp,
            systemDefaultHttpsUrl = defaultHttps
        )
    }

    fun readNetworkStackDefaultUrls(context: android.content.Context): Pair<String, String> {
        val pm = context.packageManager
        for (pkg in NETWORK_STACK_PACKAGES) {
            val res = runCatching { pm.getResourcesForApplication(pkg) }.getOrNull() ?: continue
            val https = readFirstResourceUrl(
                res = res,
                pkg = pkg,
                arrayNames = RESOURCE_HTTPS_URL_ARRAYS,
                stringNames = RESOURCE_HTTPS_URL_STRINGS
            )
            val http = readFirstResourceUrl(
                res = res,
                pkg = pkg,
                arrayNames = RESOURCE_HTTP_URL_ARRAYS,
                stringNames = RESOURCE_HTTP_URL_STRINGS
            )
            if (https.isNotEmpty() || http.isNotEmpty()) {
                return http to https
            }
        }
        val sysRes = android.content.res.Resources.getSystem()
        val sysHttps = readFirstResourceUrl(
            res = sysRes,
            pkg = "android",
            arrayNames = emptyList(),
            stringNames = RESOURCE_HTTPS_URL_STRINGS
        )
        val sysHttp = readFirstResourceUrl(
            res = sysRes,
            pkg = "android",
            arrayNames = emptyList(),
            stringNames = RESOURCE_HTTP_URL_STRINGS
        )
        return sysHttp to sysHttps
    }

    private fun readFirstResourceUrl(
        res: android.content.res.Resources,
        pkg: String,
        arrayNames: List<String>,
        stringNames: List<String>
    ): String {
        for (name in arrayNames) {
            val id = res.getIdentifier(name, "array", pkg)
            if (id != 0) {
                val arr = runCatching { res.getStringArray(id) }.getOrNull()
                if (arr != null) {
                    for (item in arr) {
                        val normalized = normalizeDetectedUrl(item)
                        if (normalized.isNotEmpty()) return normalized
                    }
                }
            }
        }
        for (name in stringNames) {
            val id = res.getIdentifier(name, "string", pkg)
            if (id != 0) {
                val raw = runCatching { res.getString(id) }.getOrNull()
                val normalized = normalizeDetectedUrl(raw)
                if (normalized.isNotEmpty()) return normalized
            }
        }
        return ""
    }
}
