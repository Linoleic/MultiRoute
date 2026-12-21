package com.multiroute.hook

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BootRestoreWatchdogTest {

    @Test
    fun receiverFlagsMatchExportedSetting() {
        assertEquals(Context.RECEIVER_EXPORTED, BootRestoreWatchdog.receiverFlags(exported = true))
        assertEquals(Context.RECEIVER_NOT_EXPORTED, BootRestoreWatchdog.receiverFlags(exported = false))
    }

    @Test
    fun runReceiverSafelyExecutesNormallyAndCatchesFailures() {
        var executed = false
        var failed = false
        BootRestoreWatchdog.runReceiverSafely(
            tag = "[KeepAlive]",
            onFailure = { _, _ -> failed = true }
        ) {
            executed = true
        }
        assertTrue(executed)
        assertFalse(failed)

        val expected = IllegalStateException("boom")
        var capturedTag: String? = null
        var capturedError: Throwable? = null
        BootRestoreWatchdog.runReceiverSafely(
            tag = "[Hotspot]",
            onFailure = { tag, error ->
                capturedTag = tag
                capturedError = error
            }
        ) {
            throw expected
        }
        assertEquals("[Hotspot]", capturedTag)
        assertSame(expected, capturedError)
    }

    @Test
    fun watchdogNeverRegistersReceiversOrCallbacksOnMainLooper() {
        val sourceFile = listOf(
            File("src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt"),
            File("app/src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt")
        ).first { it.isFile }
        val source = sourceFile.readText()

        assertFalse(
            "BootRestoreWatchdog must not reference Looper.getMainLooper()",
            source.contains("Looper.getMainLooper()")
        )

        val registerReceiverCalls = Regex("""context\.registerReceiver\(([^)]*)\)""")
            .findAll(source)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("Expected context.registerReceiver calls", registerReceiverCalls.isNotEmpty())
        for (args in registerReceiverCalls) {
            assertTrue(
                "registerReceiver call must pass callbackHandler: $args",
                args.contains("callbackHandler")
            )
        }

        val networkCallbackCalls = extractCallArguments(source, "cm.registerNetworkCallback(")
        assertEquals(3, networkCallbackCalls.size)
        for (args in networkCallbackCalls) {
            assertTrue(
                "registerNetworkCallback call must pass a background Handler: $args",
                args.contains("callbackHandler") || args.contains("handler")
            )
        }
    }

    @Test
    fun postUnlockRetryDelaysAreNonEmptyAndAscending() {
        val delays = BootRestoreWatchdog.POST_UNLOCK_RETRY_DELAYS_MS
        assertTrue(delays.isNotEmpty())
        for (i in 1 until delays.size) {
            assertTrue("Expected ascending retry delays", delays[i] > delays[i - 1])
        }
    }

    @Test
    fun restoreBroadcastIncludesStoppedPackagesFlag() {
        val sourceFile = listOf(
            File("src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt"),
            File("app/src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt")
        ).first { it.isFile }
        val source = sourceFile.readText()
        assertTrue(source.contains("Intent.FLAG_INCLUDE_STOPPED_PACKAGES"))
        assertTrue(source.contains("\"0x01000020\""))
    }

    private fun extractCallArguments(source: String, prefix: String): List<String> {
        val calls = mutableListOf<String>()
        var searchFrom = 0
        while (true) {
            val start = source.indexOf(prefix, searchFrom)
            if (start < 0) break
            var index = start + prefix.length
            var depth = 1
            while (index < source.length && depth > 0) {
                when (source[index]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                index++
            }
            calls += source.substring(start + prefix.length, index - 1)
            searchFrom = index
        }
        return calls
    }
}
