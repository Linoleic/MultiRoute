package com.multiroute.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePaletteTest {

    @Test
    fun allPaletteStylesGenerateValidSchemesAcrossModes() {
        val seed = DEFAULT_SEED_COLOR.toArgb()
        for (style in ThemePaletteStyle.entries) {
            val light = buildColorScheme(seed, isDark = false, isAmoled = false, style = style, spec = ThemeColorSpec.SPEC_2025)
            val dark = buildColorScheme(seed, isDark = true, isAmoled = false, style = style, spec = ThemeColorSpec.SPEC_2025)
            val amoled = buildColorScheme(seed, isDark = true, isAmoled = true, style = style, spec = ThemeColorSpec.SPEC_2025)

            assertTrue("Light surface should be brighter than dark for $style", light.surface.luminance() > dark.surface.luminance())
            assertEquals("AMOLED background must be black for $style", Color.Black, amoled.background)
            assertEquals("AMOLED surface must be black for $style", Color.Black, amoled.surface)
        }
    }

    @Test
    fun colorSpecEffectiveForRespectsStyleSupport() {
        val spec2025Styles = setOf(
            ThemePaletteStyle.TonalSpot,
            ThemePaletteStyle.Neutral,
            ThemePaletteStyle.Vibrant,
            ThemePaletteStyle.Expressive
        )
        for (style in ThemePaletteStyle.entries) {
            val effective = ThemeColorSpec.SPEC_2025.effectiveFor(style)
            val expected = if (style in spec2025Styles) ThemeColorSpec.SPEC_2025 else ThemeColorSpec.SPEC_2021
            assertEquals("Effective spec mismatch for $style", expected, effective)
            assertEquals(ThemeColorSpec.SPEC_2021, ThemeColorSpec.SPEC_2021.effectiveFor(style))
        }
    }

    @Test
    fun amoledSurfacePreservesAscendingCardHierarchy() {
        val base = buildColorScheme(
            seedArgb = DEFAULT_SEED_COLOR.toArgb(),
            isDark = true,
            isAmoled = false,
            style = ThemePaletteStyle.TonalSpot,
            spec = ThemeColorSpec.SPEC_2025
        )
        val amoled = base.applyAmoledSurface(true)
        assertEquals(Color.Black, amoled.background)
        assertEquals(Color.Black, amoled.surface)
        assertEquals(Color.Black, amoled.surfaceContainerLowest)
        assertTrue(amoled.surfaceContainerLowest.luminance() < amoled.surfaceContainerLow.luminance())
        assertTrue(amoled.surfaceContainerLow.luminance() < amoled.surfaceContainer.luminance())
        assertTrue(amoled.surfaceContainer.luminance() < amoled.surfaceContainerHigh.luminance())
        assertTrue(amoled.surfaceContainerHigh.luminance() < amoled.surfaceContainerHighest.luminance())
    }

    @Test
    fun allKeyColorOptionsProduceValidButtonPalettes() {
        assertEquals(15, keyColorOptions.size)
        for (seed in keyColorOptions) {
            val palette = computeColorButtonPalette(
                seedArgb = seed,
                isDark = true,
                isAmoled = true,
                style = ThemePaletteStyle.TonalSpot,
                spec = ThemeColorSpec.SPEC_2025
            )
            assertEquals(Color(0xFF121212), palette.surfaceContainer)
            assertTrue(palette.primary.alpha == 1f)
            assertTrue(palette.primaryContainer.alpha == 1f)
            assertTrue(palette.tertiaryContainer.alpha == 1f)
        }
    }

    @Test
    fun bottomBarStyleParsingAndFloatingFlag() {
        assertEquals(BottomBarStyle.STANDARD, BottomBarStyle.fromName(null))
        assertEquals(BottomBarStyle.STANDARD, BottomBarStyle.fromName("unknown"))
        assertEquals(BottomBarStyle.STANDARD, BottomBarStyle.fromName("standard"))
        assertEquals(BottomBarStyle.FLOATING_CAPSULE, BottomBarStyle.fromName(" floating_capsule "))
        assertEquals(BottomBarStyle.FLOATING_EXPANDING, BottomBarStyle.fromName("FLOATING_EXPANDING"))
        assertTrue(!BottomBarStyle.STANDARD.isFloating)
        assertTrue(BottomBarStyle.FLOATING_CAPSULE.isFloating)
        assertTrue(BottomBarStyle.FLOATING_EXPANDING.isFloating)
    }

    @Test
    fun bottomBarDragMappingClampsAndMapsMidpoints() {
        assertEquals(0, com.multiroute.ui.main.resolveBottomBarDragIndex(50f, 0f, 5))
        assertEquals(0, com.multiroute.ui.main.resolveBottomBarDragIndex(50f, 500f, 1))
        assertEquals(0, com.multiroute.ui.main.resolveBottomBarDragIndex(-20f, 500f, 5))
        assertEquals(0, com.multiroute.ui.main.resolveBottomBarDragIndex(50f, 500f, 5))
        assertEquals(1, com.multiroute.ui.main.resolveBottomBarDragIndex(100f, 500f, 5))
        assertEquals(2, com.multiroute.ui.main.resolveBottomBarDragIndex(250f, 500f, 5))
        assertEquals(4, com.multiroute.ui.main.resolveBottomBarDragIndex(499f, 500f, 5))
        assertEquals(4, com.multiroute.ui.main.resolveBottomBarDragIndex(999f, 500f, 5))

        assertEquals(0f, com.multiroute.ui.main.resolveBottomBarDragPosition(50f, 0f, 5), 0.001f)
        assertEquals(0f, com.multiroute.ui.main.resolveBottomBarDragPosition(-10f, 500f, 5), 0.001f)
        assertEquals(0f, com.multiroute.ui.main.resolveBottomBarDragPosition(50f, 500f, 5), 0.001f)
        assertEquals(2f, com.multiroute.ui.main.resolveBottomBarDragPosition(250f, 500f, 5), 0.001f)
        assertEquals(4f, com.multiroute.ui.main.resolveBottomBarDragPosition(450f, 500f, 5), 0.001f)
        assertEquals(4f, com.multiroute.ui.main.resolveBottomBarDragPosition(999f, 500f, 5), 0.001f)
    }
}
