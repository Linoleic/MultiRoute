package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundKeepAlivePolicyTest {

    @Test
    fun detectOemGuideIdentifiesMajorRomsAndFallsBackToGeneric() {
        assertEquals(
            OemBackgroundGuide.COLOROS,
            BackgroundKeepAlivePolicy.detectOemGuide("realme", "realme")
        )
        assertEquals(
            OemBackgroundGuide.COLOROS,
            BackgroundKeepAlivePolicy.detectOemGuide("OnePlus", "OnePlus")
        )
        assertEquals(
            OemBackgroundGuide.COLOROS,
            BackgroundKeepAlivePolicy.detectOemGuide("OPPO", "OPPO")
        )
        assertEquals(
            OemBackgroundGuide.COLOROS,
            BackgroundKeepAlivePolicy.detectOemGuide("unknown", "unknown", oplusProp = "V15.0.0")
        )
        assertEquals(
            OemBackgroundGuide.HYPEROS,
            BackgroundKeepAlivePolicy.detectOemGuide("Xiaomi", "Redmi")
        )
        assertEquals(
            OemBackgroundGuide.HYPEROS,
            BackgroundKeepAlivePolicy.detectOemGuide("unknown", "unknown", miuiProp = "V816")
        )
        assertEquals(
            OemBackgroundGuide.ORIGINOS,
            BackgroundKeepAlivePolicy.detectOemGuide("vivo", "iQOO")
        )
        assertEquals(
            OemBackgroundGuide.ORIGINOS,
            BackgroundKeepAlivePolicy.detectOemGuide("unknown", "unknown", vivoProp = "5.0")
        )
        assertEquals(
            OemBackgroundGuide.GENERIC,
            BackgroundKeepAlivePolicy.detectOemGuide("Google", "google")
        )
    }

    @Test
    fun parseDeviceIdleWhitelistMatchesExactPackageOnly() {
        val lines = listOf(
            "system-excidle,com.android.providers.downloads,10050",
            "system,com.android.shell,2000",
            "user,io.github.linoleic.multiroute.debug,10900",
            "user,io.github.linoleic.multiroute,10891",
            ""
        )
        assertTrue(
            BackgroundKeepAlivePolicy.parseDeviceIdleWhitelistContains(
                lines,
                "io.github.linoleic.multiroute"
            )
        )
        assertFalse(
            BackgroundKeepAlivePolicy.parseDeviceIdleWhitelistContains(
                lines.filterNot { it.endsWith("10891") },
                "io.github.linoleic.multiroute"
            )
        )
        assertFalse(BackgroundKeepAlivePolicy.parseDeviceIdleWhitelistContains(lines, ""))
    }

    @Test
    fun parseProcessCgroupSummarySelectsFreezerCpusetAndCgroup2() {
        val lines = listOf(
            "4:freezer:/frozen",
            "3:cpuset:/background",
            "2:cpu:/background",
            "1:blkio:/",
            "0::/apps/uid_10891/pid_12142"
        )
        assertEquals(
            "freezer:/frozen · cpuset:/background · cgroup2:/apps/uid_10891/pid_12142",
            BackgroundKeepAlivePolicy.parseProcessCgroupSummary(lines)
        )
        assertEquals("", BackgroundKeepAlivePolicy.parseProcessCgroupSummary(emptyList()))
        assertEquals(
            "1:memory:/a",
            BackgroundKeepAlivePolicy.parseProcessCgroupSummary(listOf("1:memory:/a"))
        )
    }

    @Test
    fun buildWhitelistCommandsUsesAbsolutePathsAndRejectsInvalidPackageNames() {
        val cmd = BackgroundKeepAlivePolicy.buildWhitelistCommands("io.github.linoleic.multiroute")
        assertEquals(
            "/system/bin/dumpsys deviceidle whitelist +io.github.linoleic.multiroute; " +
                "/system/bin/cmd appops set io.github.linoleic.multiroute RUN_ANY_IN_BACKGROUND allow",
            cmd
        )
        assertNull(BackgroundKeepAlivePolicy.buildWhitelistCommands("bad;rm -rf /"))
        assertNull(BackgroundKeepAlivePolicy.buildWhitelistCommands(""))
    }

    @Test
    fun backgroundKeepAliveStatusNeedsAttentionReflectsBatteryAndRestrictionFlags() {
        assertFalse(
            BackgroundKeepAliveStatus(
                ignoringBatteryOptimizations = true,
                backgroundRestricted = false,
                oemGuide = OemBackgroundGuide.COLOROS
            ).needsAttention
        )
        assertTrue(
            BackgroundKeepAliveStatus(
                ignoringBatteryOptimizations = false,
                backgroundRestricted = false,
                oemGuide = OemBackgroundGuide.COLOROS
            ).needsAttention
        )
        assertTrue(
            BackgroundKeepAliveStatus(
                ignoringBatteryOptimizations = true,
                backgroundRestricted = true,
                oemGuide = OemBackgroundGuide.COLOROS
            ).needsAttention
        )
    }
}
