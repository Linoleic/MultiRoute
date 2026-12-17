package com.multiroute.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test

class RollingMetricSplitterTest {

    @Test
    fun splitMetricNumberAndUnit_splitsSpeedAndByteStringsCleanly() {
        assertEquals("0" to " B/s", splitMetricNumberAndUnit("0 B/s"))
        assertEquals("12.4" to " KB/s", splitMetricNumberAndUnit("12.4 KB/s"))
        assertEquals("243" to " KB/s", splitMetricNumberAndUnit("243 KB/s"))
        assertEquals("1.25" to " GB", splitMetricNumberAndUnit("1.25 GB"))
        assertEquals("" to "--", splitMetricNumberAndUnit("--"))
        assertEquals("" to "", splitMetricNumberAndUnit(""))
    }
}
