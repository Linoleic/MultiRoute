package com.multiroute.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotBridgeOutputParserTest {
    @Test
    fun startAndStopRequireAnExplicitOkLine() {
        for (command in listOf("start-tethering", "stop-tethering")) {
            assertTrue(HotspotBridgeOutputParser.parse(arrayOf(command, "wifi"), listOf("OK")).isSuccess)
            assertFalse(HotspotBridgeOutputParser.parse(arrayOf(command, "wifi"), emptyList()).isSuccess)
            assertFalse(HotspotBridgeOutputParser.parse(arrayOf(command, "wifi"), listOf("starting")).isSuccess)
        }
    }

    @Test
    fun explicitBridgeErrorWinsEvenWhenOutputContainsOk() {
        val result = HotspotBridgeOutputParser.parse(
            arrayOf("start-tethering", "wifi"),
            listOf("OK", "ERR:start_tethering_state_timeout")
        )

        assertTrue(result.isFailure)
        assertEquals("start_tethering_state_timeout", result.exceptionOrNull()?.message)
    }

    @Test
    fun readOnlyConfigOutputDoesNotNeedOkButCannotBeEmpty() {
        assertTrue(HotspotBridgeOutputParser.parse(arrayOf("get-config"), listOf("{\"ssid\":\"x\"}")).isSuccess)
        assertFalse(HotspotBridgeOutputParser.parse(arrayOf("get-config"), emptyList()).isSuccess)
    }
}
