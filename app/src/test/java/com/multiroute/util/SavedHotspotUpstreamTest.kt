package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavedHotspotUpstreamTest {
    private val result = ShellExecResult(0, listOf("wlan0"), completedCleanly = true)

    @Test fun readsSavedTargetAndDistinguishesMissingSettingFromFailure() {
        assertEquals("wlan0", parseSavedHotspotUpstream(result))
        assertEquals("default", parseSavedHotspotUpstream(result.copy(output = listOf("null"))))
        assertNull(parseSavedHotspotUpstream(result.copy(output = emptyList())))
        assertNull(parseSavedHotspotUpstream(result.copy(output = listOf("Permission denied"))))
        assertNull(parseSavedHotspotUpstream(result.copy(exitCode = 1)))
        assertNull(parseSavedHotspotUpstream(result.copy(timedOut = true)))
        assertNull(parseSavedHotspotUpstream(result.copy(completedCleanly = false)))
    }
}
