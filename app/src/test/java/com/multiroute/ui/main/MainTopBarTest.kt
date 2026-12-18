package com.multiroute.ui.main

import com.multiroute.R
import org.junit.Assert.assertEquals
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
}
