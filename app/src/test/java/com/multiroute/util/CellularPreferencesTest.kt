package com.multiroute.util

import org.junit.Assert.*
import org.junit.Test

class CellularPreferencesTest {
    @Test fun failedOrMalformedReadNeverOverwritesPlatformSettings() {
        for (read in listOf(
            ShellExecResult(1, listOf("null"), completedCleanly = true),
            ShellExecResult(0, emptyList(), completedCleanly = true),
            ShellExecResult(0, listOf("10001;bad"), completedCleanly = true),
            ShellExecResult(0, listOf("10001"), timedOut = true)
        )) {
            val result = reconcileCellularPreferences(setOf(10002), setOf(10003),
                read = { read.checkedSetting() }, write = { error("Unexpected write") })
            assertFalse(result.success)
            assertEquals(setOf(10003), result.owned)
        }
    }

    @Test fun failedWriteRetainsOwnershipAndRetryPreservesOtherUids() {
        val before = setOf(10002)
        val failed = reconcileCellularPreferences(setOf(10003), before, { "10001;10002" }) { false }
        assertFalse(failed.success)
        assertEquals(before, failed.owned)
        val retry = reconcileCellularPreferences(setOf(10003), failed.owned, { "10001;10002" }) {
            assertEquals(setOf(10001, 10003), it)
            true
        }
        assertTrue(retry.success)
        assertEquals(setOf(10003), retry.owned)
        assertNull(ShellExecResult(0, listOf("null"), completedCleanly = true).checkedSetting())
        assertEquals("", ShellExecResult(0, listOf(""), completedCleanly = true).checkedSetting())
        val fromEmpty = reconcileCellularPreferences(
            assigned = setOf(10005),
            owned = emptySet(),
            read = { ShellExecResult(0, listOf(""), completedCleanly = true).checkedSetting() },
            write = { it == setOf(10005) }
        )
        assertTrue(fromEmpty.success)
        assertEquals(setOf(10005), fromEmpty.owned)
    }
}
