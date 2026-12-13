package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun parseAndCompareDetectsUpdateAndUpToDate() {
        val json = """
            {
              "version": "1.16.2",
              "versionCode": 10350,
              "zipUrl": "https://github.com/Linoleic/MultiRoute/releases/download/10350-1.16.2/MultiRoute-10350-1.16.2.apk",
              "changelog": "https://raw.githubusercontent.com/Linoleic/MultiRoute/master/CHANGELOG.md"
            }
        """.trimIndent()

        val newer = UpdateChecker.parseAndCompare(json, 10347, "1.16.1")
        assertTrue(newer is UpdateChecker.UpdateCheckResult.UpdateAvailable)
        val manifest = (newer as UpdateChecker.UpdateCheckResult.UpdateAvailable).manifest
        assertEquals("1.16.2", manifest.version)
        assertEquals(10350, manifest.versionCode)
        assertEquals(
            "https://raw.githubusercontent.com/Linoleic/MultiRoute/master/CHANGELOG.md",
            manifest.changelogUrl
        )

        val same = UpdateChecker.parseAndCompare(json, 10350, "1.16.2")
        assertTrue(same is UpdateChecker.UpdateCheckResult.UpToDate)

        val older = UpdateChecker.parseAndCompare(json, 10351, "1.16.3")
        assertTrue(older is UpdateChecker.UpdateCheckResult.UpToDate)
    }

    @Test
    fun parseAndCompareSupportsApkUrlFallbackAndSanitizesChangelog() {
        val json = """
            {
              "version": "1.16.2",
              "versionCode": 10350,
              "apkUrl": "https://github.com/Linoleic/MultiRoute/releases/download/10350-1.16.2/MultiRoute.apk",
              "changelog": "http://example.com/CHANGELOG.md"
            }
        """.trimIndent()

        val res = UpdateChecker.parseAndCompare(json, 10347, "1.16.1")
        assertTrue(res is UpdateChecker.UpdateCheckResult.UpdateAvailable)
        val manifest = (res as UpdateChecker.UpdateCheckResult.UpdateAvailable).manifest
        assertEquals(
            "https://github.com/Linoleic/MultiRoute/releases/download/10350-1.16.2/MultiRoute.apk",
            manifest.downloadUrl
        )
        assertEquals("", manifest.changelogUrl)
    }

    @Test
    fun parseAndCompareRejectsInsecureOrMalformedManifest() {
        val insecure = """
            {
              "version": "1.16.2",
              "versionCode": 10350,
              "zipUrl": "http://example.com/app.apk"
            }
        """.trimIndent()
        val zeroCode = """
            {
              "version": "1.16.2",
              "versionCode": 0,
              "zipUrl": "https://example.com/app.apk"
            }
        """.trimIndent()
        assertTrue(UpdateChecker.parseAndCompare(insecure, 10347, "1.16.1") is UpdateChecker.UpdateCheckResult.Failed)
        assertTrue(UpdateChecker.parseAndCompare(zeroCode, 10347, "1.16.1") is UpdateChecker.UpdateCheckResult.Failed)
        assertTrue(UpdateChecker.parseAndCompare("bad-json", 10347, "1.16.1") is UpdateChecker.UpdateCheckResult.Failed)
    }
}
