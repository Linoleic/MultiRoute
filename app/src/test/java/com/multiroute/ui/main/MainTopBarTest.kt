package com.multiroute.ui.main

import com.multiroute.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTopBarTest {

    @Test
    fun mapsEachTabToDedicatedTitleAndOverridesInSelectionMode() {
        assertEquals(R.string.tab_routing, mainTopBarTitleRes(selectedTab = 0, isSelectionMode = false))
        assertEquals(R.string.tab_channels, mainTopBarTitleRes(selectedTab = 1, isSelectionMode = false))
        assertEquals(R.string.stats_top_bar_title, mainTopBarTitleRes(selectedTab = 2, isSelectionMode = false))
        assertEquals(R.string.tab_tools, mainTopBarTitleRes(selectedTab = 3, isSelectionMode = false))
        assertEquals(R.string.tab_settings, mainTopBarTitleRes(selectedTab = 4, isSelectionMode = false))

        for (tab in 0..4) {
            assertEquals(R.string.ui_batch_title, mainTopBarTitleRes(selectedTab = tab, isSelectionMode = true))
        }
    }

    @Test
    fun showsScenarioPillOn360dpPhonesUnlessAccessibilityFontIsLarge() {
        assertFalse(shouldUseCompactScenarioIcon(maxWidthDp = 369f, fontScale = 1.0f))
        assertEquals(124f, scenarioButtonMaxWidthDp(maxWidthDp = 369f), 0.01f)

        assertTrue(shouldUseCompactScenarioIcon(maxWidthDp = 369f, fontScale = 1.3f))
        assertTrue(shouldUseCompactScenarioIcon(maxWidthDp = 320f, fontScale = 1.0f))

        assertFalse(shouldUseCompactScenarioIcon(maxWidthDp = 420f, fontScale = 1.3f))
        assertEquals(148f, scenarioButtonMaxWidthDp(maxWidthDp = 420f), 0.01f)

        assertFalse(shouldUseCompactScenarioIcon(maxWidthDp = 600f, fontScale = 1.0f))
        assertEquals(180f, scenarioButtonMaxWidthDp(maxWidthDp = 600f), 0.01f)
    }
}
