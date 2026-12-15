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

    @Test
    fun normalizeDetectedUrlValidatesHttpAndHttpsSchemes() {
        assertEquals(
            "https://connect.rom.miui.com/generate_204",
            CaptivePortalPolicy.normalizeDetectedUrl("  https://connect.rom.miui.com/generate_204 ")
        )
        assertEquals(
            "http://connect.rom.miui.com/generate_204",
            CaptivePortalPolicy.normalizeDetectedUrl("http://connect.rom.miui.com/generate_204")
        )
        assertEquals("", CaptivePortalPolicy.normalizeDetectedUrl(null))
        assertEquals("", CaptivePortalPolicy.normalizeDetectedUrl(""))
        assertEquals("", CaptivePortalPolicy.normalizeDetectedUrl("null"))
        assertEquals("", CaptivePortalPolicy.normalizeDetectedUrl("NULL"))
        assertEquals("", CaptivePortalPolicy.normalizeDetectedUrl("ftp://example.com/204"))
    }

    @Test
    fun parseDeviceConfigOutputExtractsHttpAndHttpsIgnoringNull() {
        val parsed = CaptivePortalPolicy.parseDeviceConfigOutput(
            listOf(
                "https=https://connect.rom.miui.com/generate_204",
                "http=null",
                "noise=ignored"
            )
        )
        assertEquals("" to "https://connect.rom.miui.com/generate_204", parsed)

        val both = CaptivePortalPolicy.parseDeviceConfigOutput(
            listOf(
                "https=https://www.google.com/generate_204",
                "http=http://connectivitycheck.gstatic.com/generate_204"
            )
        )
        assertEquals(
            "http://connectivitycheck.gstatic.com/generate_204" to "https://www.google.com/generate_204",
            both
        )
    }

    @Test
    fun resolveSystemDefaultUrlsPrefersDeviceConfigOverResources() {
        val resolved = CaptivePortalPolicy.resolveSystemDefaultUrls(
            deviceConfigHttp = "",
            deviceConfigHttps = "https://custom.dc/generate_204",
            resourceHttp = "http://connect.rom.miui.com/generate_204",
            resourceHttps = "https://connect.rom.miui.com/generate_204"
        )
        assertEquals(
            "http://connect.rom.miui.com/generate_204" to "https://custom.dc/generate_204",
            resolved
        )
    }

    @Test
    fun effectiveDefaultUrlAndEffectiveUrlFallBackGracefully() {
        val defaultOnly = CaptivePortalPolicy.SystemCaptivePortalState(
            systemDefaultHttpUrl = "http://connect.rom.miui.com/generate_204",
            systemDefaultHttpsUrl = "https://connect.rom.miui.com/generate_204"
        )
        assertEquals("https://connect.rom.miui.com/generate_204", defaultOnly.effectiveDefaultUrl())
        assertEquals("https://connect.rom.miui.com/generate_204", defaultOnly.effectiveUrl())

        val httpOnlyDefault = CaptivePortalPolicy.SystemCaptivePortalState(
            systemDefaultHttpUrl = "http://connect.rom.miui.com/generate_204"
        )
        assertEquals("http://connect.rom.miui.com/generate_204", httpOnlyDefault.effectiveDefaultUrl())

        val overridden = defaultOnly.copy(
            httpsUrl = "https://wifi.vivo.com.cn/generate_204"
        )
        assertEquals("https://connect.rom.miui.com/generate_204", overridden.effectiveDefaultUrl())
        assertEquals("https://wifi.vivo.com.cn/generate_204", overridden.effectiveUrl())
    }

    @Test
    fun validateCustomUrlAndBuildCommandValidateAndDeriveEndpoints() {
        assertEquals(
            "https://cp.cloudflare.com/generate_204",
            CaptivePortalPolicy.validateCustomUrl("  https://cp.cloudflare.com/generate_204 ")
        )
        assertEquals(
            "http://192.168.1.1:8080/generate_204",
            CaptivePortalPolicy.validateCustomUrl("http://192.168.1.1:8080/generate_204")
        )
        assertNull(CaptivePortalPolicy.validateCustomUrl(""))
        assertNull(CaptivePortalPolicy.validateCustomUrl("ftp://cp.cloudflare.com/204"))
        assertNull(CaptivePortalPolicy.validateCustomUrl("https://"))
        assertNull(CaptivePortalPolicy.validateCustomUrl("https://example.com/204;id"))
        assertNull(CaptivePortalPolicy.validateCustomUrl("https://example.com/204'"))
        assertNull(CaptivePortalPolicy.validateCustomUrl("https://example.com/204\$x"))
        assertNull(CaptivePortalPolicy.validateCustomUrl("https://example.com/with space"))

        assertEquals(
            Triple(
                "http://cp.cloudflare.com/generate_204",
                "https://cp.cloudflare.com/generate_204",
                "http://cp.cloudflare.com/generate_204"
            ),
            CaptivePortalPolicy.deriveEndpointsForCustomUrl("https://cp.cloudflare.com/generate_204")
        )
        assertEquals(
            Triple(
                "http://captive.apple.com/hotspot-detect.html",
                "https://captive.apple.com/hotspot-detect.html",
                "http://captive.apple.com/hotspot-detect.html"
            ),
            CaptivePortalPolicy.deriveEndpointsForCustomUrl("http://captive.apple.com/hotspot-detect.html")
        )

        val cmd = CaptivePortalPolicy.buildApplyCustomCommand("https://cp.cloudflare.com/generate_204")
        assertTrue(cmd != null)
        assertTrue(cmd!!.contains("/system/bin/settings put global captive_portal_http_url 'http://cp.cloudflare.com/generate_204'"))
        assertTrue(cmd.contains("/system/bin/settings put global captive_portal_https_url 'https://cp.cloudflare.com/generate_204'"))
        assertTrue(cmd.contains("/system/bin/settings put global captive_portal_fallback_url 'http://cp.cloudflare.com/generate_204'"))
        assertNull(CaptivePortalPolicy.buildApplyCustomCommand("https://bad.host/204`id`"))
    }

    @Test
    fun resolveEffectiveAppProbeUrlAndProbeClassificationWorkAcrossModes() {
        val cpState = CaptivePortalPolicy.SystemCaptivePortalState(
            httpsUrl = "https://connect.rom.miui.com/generate_204"
        )
        assertNull(CaptivePortalPolicy.resolveEffectiveAppProbeUrl("", cpState))
        assertEquals(
            "https://connect.rom.miui.com/generate_204",
            CaptivePortalPolicy.resolveEffectiveAppProbeUrl(CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP, cpState)
        )
        assertEquals(
            "http://cp.cloudflare.com/generate_204",
            CaptivePortalPolicy.resolveEffectiveAppProbeUrl("http://cp.cloudflare.com/generate_204", cpState)
        )
        assertEquals(CaptivePortalPolicy.EndpointProbeOutcome.OK_204, CaptivePortalPolicy.classifyHttpCode(204))
        assertEquals(CaptivePortalPolicy.EndpointProbeOutcome.CAPTIVE_PORTAL, CaptivePortalPolicy.classifyHttpCode(302))
        assertEquals(CaptivePortalPolicy.EndpointProbeOutcome.CAPTIVE_PORTAL, CaptivePortalPolicy.classifyHttpCode(200))
        assertEquals(CaptivePortalPolicy.EndpointProbeOutcome.HTTP_ERROR, CaptivePortalPolicy.classifyHttpCode(500))
        assertEquals(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT, CaptivePortalPolicy.classifyHttpCode(null))

        val okBoth = CaptivePortalPolicy.CaptivePortalProbeResult(
            targetId = "cloudflare",
            http = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.OK_204, 204, 42L),
            https = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.OK_204, 204, 58L)
        )
        assertEquals(CaptivePortalPolicy.CaptivePortalProbeSummary.ALL_OK, okBoth.summaryStatus())
        assertEquals(58L, okBoth.bestRttMs)

        val httpOnly = CaptivePortalPolicy.CaptivePortalProbeResult(
            targetId = "google",
            http = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.OK_204, 204, 30L),
            https = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT)
        )
        assertEquals(CaptivePortalPolicy.CaptivePortalProbeSummary.HTTP_ONLY, httpOnly.summaryStatus())

        val portal = CaptivePortalPolicy.CaptivePortalProbeResult(
            targetId = "miui",
            http = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.CAPTIVE_PORTAL, 302, 15L),
            https = CaptivePortalPolicy.SingleEndpointProbeResult(CaptivePortalPolicy.EndpointProbeOutcome.TIMEOUT)
        )
        assertEquals(CaptivePortalPolicy.CaptivePortalProbeSummary.PORTAL_DETECTED, portal.summaryStatus())
    }
}
