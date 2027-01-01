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
    fun restoreSyncTimeoutIsRelaxedForFullBootRestoreOnly() {
        assertEquals(45_000L, BootRestoreWatchdog.restoreSyncTimeoutMs(routesOnly = false))
        assertEquals(25_000L, BootRestoreWatchdog.restoreSyncTimeoutMs(routesOnly = true))
    }

    @Test
    fun restoreBroadcastIncludesStoppedPackagesFlag() {
        val sourceFile = listOf(
            File("src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt"),
            File("app/src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt")
        ).first { it.isFile }
        val source = sourceFile.readText()
        assertTrue(source.contains("RouteConfigProvider.METHOD_RESTORE_RULES"))
        assertTrue(source.contains("Intent.FLAG_RECEIVER_FOREGROUND"))
        assertTrue(source.contains("Intent.FLAG_INCLUDE_STOPPED_PACKAGES"))
        assertTrue(source.contains("\"0x11000020\""))
    }

    @Test
    fun vpnWatcherSupportsCrossUidRequestsAndLifecycleNotifications() {
        val sourceFile = listOf(
            File("src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt"),
            File("app/src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt")
        ).first { it.isFile }
        val source = sourceFile.readText()
        assertTrue(source.contains("setIncludeOtherUidNetworks"))
        assertTrue(source.contains("fun notifyVpnLifecycleChanged("))
        assertTrue(source.contains("buildVpnLinkSignature("))
        assertTrue(source.contains("VpnSyncTriggerState()"))
    }

    @Test
    fun restoreDispatchCoalescerMergesOverlapsAndPrioritizesFullRestore() {
        val coalescer = HookPolicyHelpers.RestoreDispatchCoalescer()

        val first = coalescer.submit("link_changed", routesOnly = true)
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("link_changed", routesOnly = true),
            first
        )

        // Overlapping requests queue behind the active run
        assertEquals(null, coalescer.submit("link_changed", routesOnly = true))
        assertEquals(null, coalescer.submit("boot", routesOnly = true))
        // Upgrading boot from routesOnly=true to false must stick
        assertEquals(null, coalescer.submit("boot", routesOnly = false))
        assertEquals(null, coalescer.submit("boot", routesOnly = true))

        // Next drained request prefers full restore (routesOnly=false)
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("boot", routesOnly = false),
            coalescer.completeAndNext()
        )
        // Remaining link_changed runs once
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("link_changed", routesOnly = true),
            coalescer.completeAndNext()
        )
        // Queue is empty; subsequent submit starts immediately again
        assertEquals(null, coalescer.completeAndNext())
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("user_unlocked", routesOnly = false),
            coalescer.submit("user_unlocked", routesOnly = false)
        )
    }

    @Test
    fun restoreDispatchCoalescerTimeoutAdvancesAndIgnoresStaleCompletion() {
        val coalescer = HookPolicyHelpers.RestoreDispatchCoalescer()

        val first = coalescer.submit("link_changed", routesOnly = true)
        val firstToken = coalescer.currentToken()
        assertEquals("link_changed", first?.reason)

        // Queue a full boot restore while the first request is stuck.
        assertEquals(null, coalescer.submit("boot", routesOnly = false))

        // Timeout unlocks the stuck run and advances to the queued full restore.
        val (timedOut, next) = coalescer.timeoutAndNext(firstToken)
        assertTrue(timedOut)
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("boot", routesOnly = false),
            next
        )
        val secondToken = coalescer.currentToken()
        assertTrue(secondToken != firstToken)

        // A late completion or duplicate timeout from the stale token must be ignored.
        assertEquals(null, coalescer.completeAndNext(firstToken))
        assertEquals(false to null, coalescer.timeoutAndNext(firstToken))

        // Completing the active second token clears the coalescer cleanly.
        assertEquals(null, coalescer.completeAndNext(secondToken))
        assertEquals(
            HookPolicyHelpers.RestoreDispatchCoalescer.RestoreRequest("user_unlocked", routesOnly = false),
            coalescer.submit("user_unlocked", routesOnly = false)
        )
    }

    @Test
    fun routeConfigProviderIsExportedWithDumpPermissionAndAuthChecks() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).first { it.isFile }
        val manifest = manifestFile.readText()
        val providerBlock = Regex("""<provider[^>]*android:name="\.data\.RouteConfigProvider"[^>]*/>""")
            .find(manifest)
            ?.value
        assertTrue("RouteConfigProvider declaration not found in manifest", providerBlock != null)
        assertTrue(providerBlock!!.contains("""android:exported="true""""))
        assertTrue(providerBlock.contains("""android:permission="android.permission.DUMP""""))

        val providerFile = listOf(
            File("src/main/java/com/multiroute/data/RouteConfigProvider.kt"),
            File("app/src/main/java/com/multiroute/data/RouteConfigProvider.kt")
        ).first { it.isFile }
        val providerSource = providerFile.readText()
        val getRouteSection = providerSource.substringAfter("METHOD_GET_ROUTE ->").substringBefore("METHOD_SET_ROUTE ->")
        val setRouteSection = providerSource.substringAfter("METHOD_SET_ROUTE ->").substringBefore("return null\n    }")
        assertTrue("METHOD_GET_ROUTE must check isAuthorizedInternalCallUid", getRouteSection.contains("isAuthorizedInternalCallUid"))
        assertTrue("METHOD_SET_ROUTE must check isAuthorizedInternalCallUid", setRouteSection.contains("isAuthorizedInternalCallUid"))
    }

    @Test
    fun watchdogIncludesUser0AndExternalProviderFallbacks() {
        val sourceFile = listOf(
            File("src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt"),
            File("app/src/main/java/com/multiroute/hook/BootRestoreWatchdog.kt")
        ).first { it.isFile }
        val source = sourceFile.readText()
        assertTrue(source.contains("createContextAsUser"))
        assertTrue(source.contains("getContentProviderExternal"))
        assertTrue(source.contains("removeContentProviderExternal"))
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
