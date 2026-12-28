package com.multiroute.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchInternetBlockStateTest {
    @Test fun `unblocked selection can only be blocked`() {
        val state = resolveBatchInternetBlockState(setOf("a", "b"), emptySet())

        assertTrue(state.canBlock)
        assertFalse(state.canUnblock)
    }

    @Test fun `fully blocked selection can only be unblocked`() {
        val state = resolveBatchInternetBlockState(setOf("a", "b"), setOf("a", "b"))

        assertFalse(state.canBlock)
        assertTrue(state.canUnblock)
    }

    @Test fun `mixed selection offers both actions`() {
        val state = resolveBatchInternetBlockState(setOf("a", "b"), setOf("a"))

        assertTrue(state.canBlock)
        assertTrue(state.canUnblock)
    }

    @Test fun `empty selection offers no actions`() {
        val state = resolveBatchInternetBlockState(emptySet(), setOf("a"))

        assertFalse(state.canBlock)
        assertFalse(state.canUnblock)
    }
}
