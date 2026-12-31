package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookPolicyHelpersTest {

    @Test
    fun keepAlivePrecedenceFollowsTransientThenPersistentThenRemotePref() {
        assertTrue(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = "1",
                persistentProp = "0",
                hasRemotePref = true,
                remotePrefValue = false
            )
        )
        assertFalse(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = "0",
                persistentProp = "1",
                hasRemotePref = true,
                remotePrefValue = true
            )
        )
        assertTrue(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = null,
                persistentProp = "1",
                hasRemotePref = true,
                remotePrefValue = false
            )
        )
        assertFalse(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = null,
                persistentProp = "0",
                hasRemotePref = true,
                remotePrefValue = true
            )
        )
        assertTrue(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = null,
                persistentProp = null,
                hasRemotePref = true,
                remotePrefValue = true
            )
        )
        assertFalse(
            HookPolicyHelpers.resolveKeepAlivePreference(
                transientProp = null,
                persistentProp = null,
                hasRemotePref = false,
                remotePrefValue = true
            )
        )
    }

    @Test
    fun serviceAndBinderMatchersIdentifyConnectivityAndDualWifiTargets() {
        assertTrue(HookPolicyHelpers.isConnectivityServiceName("com.android.server.ConnectivityService"))
        assertTrue(HookPolicyHelpers.isConnectivityServiceName("android.net.connectivity.com.android.server.ConnectivityService"))
        assertFalse(HookPolicyHelpers.isConnectivityServiceName("com.android.server.wifi.WifiService"))

        assertTrue(HookPolicyHelpers.isWifiServiceName("com.android.server.wifi.WifiService"))
        assertTrue(HookPolicyHelpers.isWifiServiceName("com.android.server.wifi.SlaveWifiService"))
        assertTrue(HookPolicyHelpers.isWifiServiceName("DualStaManager"))
        assertFalse(HookPolicyHelpers.isWifiServiceName("com.android.server.ConnectivityService"))

        assertTrue(HookPolicyHelpers.isSlaveWifiBinderName("SlaveWifiService"))
        assertTrue(HookPolicyHelpers.isSlaveWifiBinderName("DualStaService"))
        assertFalse(HookPolicyHelpers.isSlaveWifiBinderName("wifi"))
        assertFalse(HookPolicyHelpers.isSlaveWifiBinderName(null))
    }

    @Test
    fun senderAuthorizationAllowsSystemRootSelfAndAppOnly() {
        val systemServerUid = 1000
        val appUid = 10245

        assertTrue(HookPolicyHelpers.isAuthorizedSenderUid(null, systemServerUid, appUid))
        assertTrue(HookPolicyHelpers.isAuthorizedSenderUid(0, systemServerUid, appUid))
        assertTrue(HookPolicyHelpers.isAuthorizedSenderUid(1000, systemServerUid, appUid))
        assertTrue(HookPolicyHelpers.isAuthorizedSenderUid(appUid, systemServerUid, appUid))

        assertFalse(HookPolicyHelpers.isAuthorizedSenderUid(10199, systemServerUid, appUid))
        assertFalse(HookPolicyHelpers.isAuthorizedSenderUid(10199, systemServerUid, null))
        assertFalse(HookPolicyHelpers.isAuthorizedSenderUid(-1, systemServerUid, -1))
    }

    @Test
    fun wifiAdbTransitionTrackerPreventsDualWifiPingPongAndPreservesDebouncedTransitions() {
        val tracker = HookPolicyHelpers.WifiAdbTransitionTracker<String>(debounceMs = 2000L)

        // While locked, capabilities do not wake and do not consume the SSID transition
        assertNull(
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = false, nowMs = 1_000L) { true }
        )

        // Once unlocked, the first observation of wlan0 -> Home5G wakes
        assertEquals(
            "Home5G",
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = true, nowMs = 1_500L) { true }
        )

        // Secondary Wi-Fi connecting within the 2s debounce window is throttled, not swallowed
        assertNull(
            tracker.onCapabilities("wlan1", "\"Home24G\"", unlocked = true, nowMs = 2_500L) { true }
        )
        assertEquals(
            "Home24G",
            tracker.onCapabilities("wlan1", "\"Home24G\"", unlocked = true, nowMs = 3_600L) { true }
        )

        // Subsequent RSSI updates on both dual-Wi-Fi links never ping-pong
        assertNull(
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = true, nowMs = 7_000L) { true }
        )
        assertNull(
            tracker.onCapabilities("wlan1", "\"Home24G\"", unlocked = true, nowMs = 10_000L) { true }
        )

        // Disconnecting and reconnecting wlan0 wakes again
        tracker.onLost("wlan0")
        assertEquals(
            "Home5G",
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = true, nowMs = 13_000L) { true }
        )
    }

    @Test
    fun adbTriggerConfigStoreOnlyRequestsTrackerResetOnFirstInitOrPolicyChange() {
        val store = HookPolicyHelpers.AdbTriggerConfigStore()
        val tracker = HookPolicyHelpers.WifiAdbTransitionTracker<String>(debounceMs = 2000L)

        val initialConfig = HookPolicyHelpers.AdbTriggerConfig(
            restoreOnBoot = true,
            autoOnWifi = false,
            takeOverSystem = false,
            trustedSsids = setOf("Home5G")
        )
        assertTrue(store.update(initialConfig))
        assertTrue(store.isInitialized())
        assertTrue(store.snapshot().shouldWakeOnUnlock())
        assertTrue(store.snapshot().shouldWakeForSsid("Home5G"))
        assertFalse(store.snapshot().shouldWakeForSsid("CoffeeShop"))

        // Initial connection to CoffeeShop is skipped and remembered; Home5G wakes once.
        assertNull(
            tracker.onCapabilities("wlan1", "\"CoffeeShop\"", unlocked = true, nowMs = 1_000L) {
                store.snapshot().shouldWakeForSsid(it)
            }
        )
        assertEquals(
            "Home5G",
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = true, nowMs = 2_000L) {
                store.snapshot().shouldWakeForSsid(it)
            }
        )

        // Identical config re-broadcast must NOT reset the tracker, preventing RSSI wakeup loops.
        assertFalse(store.update(initialConfig.copy()))
        assertNull(
            tracker.onCapabilities("wlan0", "\"Home5G\"", unlocked = true, nowMs = 6_000L) {
                store.snapshot().shouldWakeForSsid(it)
            }
        )

        // Changing policy (adding CoffeeShop or enabling autoOnWifi) MUST reset so connected Wi-Fi re-evaluates.
        val expandedConfig = initialConfig.copy(trustedSsids = setOf("Home5G", "CoffeeShop"))
        assertTrue(store.update(expandedConfig))
        tracker.reset()
        assertEquals(
            "CoffeeShop",
            tracker.onCapabilities("wlan1", "\"CoffeeShop\"", unlocked = true, nowMs = 9_000L) {
                store.snapshot().shouldWakeForSsid(it)
            }
        )
    }

    @Test
    fun upstreamMonitorCandidatesIncludeAospAndConnectivityApex() {
        assertTrue(
            "com.android.networkstack.tethering.UpstreamNetworkMonitor" in
                HookPolicyHelpers.UPSTREAM_MONITOR_CLASS_CANDIDATES
        )
        assertTrue(
            "android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor" in
                HookPolicyHelpers.UPSTREAM_MONITOR_CLASS_CANDIDATES
        )
    }

    @Test
    fun resolveUpstreamMonitorClassHandlesDirectCandidateAndTetheringServiceFallback() {
        val directResolved = HookPolicyHelpers.resolveUpstreamMonitorClass { name ->
            if (name == "android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor") {
                StubUpstreamMonitor::class.java
            } else {
                null
            }
        }
        assertEquals(StubUpstreamMonitor::class.java, directResolved)

        val serviceFallbackResolved = HookPolicyHelpers.resolveUpstreamMonitorClass { name ->
            if (name == "com.android.networkstack.tethering.TetheringService") {
                StubTetheringService::class.java
            } else {
                null
            }
        }
        assertEquals(StubUpstreamMonitor::class.java, serviceFallbackResolved)

        val emptyLoader = object : ClassLoader(null) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                throw ClassNotFoundException(name)
            }
        }
        assertNull(HookPolicyHelpers.resolveUpstreamMonitorClass(emptyLoader))
    }

    @Test
    fun resolveVpnClassHandlesJarJarClassicAndManagerServiceFallback() {
        val jarjarResolved = HookPolicyHelpers.resolveVpnClass { name ->
            if (name == "android.net.connectivity.com.android.server.connectivity.Vpn") {
                Vpn::class.java
            } else {
                null
            }
        }
        assertEquals(Vpn::class.java, jarjarResolved)

        val classicResolved = HookPolicyHelpers.resolveVpnClass { name ->
            if (name == "com.android.server.connectivity.Vpn") Vpn::class.java else null
        }
        assertEquals(Vpn::class.java, classicResolved)

        val managerFallback = HookPolicyHelpers.resolveVpnClass { name ->
            if (name == "com.android.server.VpnManagerService") StubVpnManagerService::class.java else null
        }
        assertEquals(Vpn::class.java, managerFallback)

        assertNull(HookPolicyHelpers.resolveVpnClass { null })
    }

    @Test
    fun shouldTriggerVpnSyncCoversPhysicalOnlyRoutesAndEmptyChanges() {
        assertFalse(HookPolicyHelpers.shouldTriggerVpnSync(emptySet(), setOf("wlan0"), hasScenarioPlans = true))
        assertFalse(HookPolicyHelpers.shouldTriggerVpnSync(emptySet(), emptySet(), hasScenarioPlans = false, hasQcomSla = true))
        assertFalse(HookPolicyHelpers.shouldTriggerVpnSync(setOf("tun0"), emptySet(), hasScenarioPlans = false))
        assertTrue(HookPolicyHelpers.shouldTriggerVpnSync(setOf("tun0"), setOf("wlan0"), hasScenarioPlans = false))
        assertTrue(HookPolicyHelpers.shouldTriggerVpnSync(setOf("vpn:available"), emptySet(), hasScenarioPlans = true))
        assertTrue(HookPolicyHelpers.shouldTriggerVpnSync(setOf("tun0"), emptySet(), hasScenarioPlans = false, hasQcomSla = true))
    }

    @Test
    fun buildVpnLinkSignatureDetectsIfIndexAndNetworkHandleRebuilds() {
        val base = HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = 1001L,
            interfaceName = "tun1",
            ifIndex = 51,
            linkAddresses = listOf("100.64.0.1/32", "fd7a::1/128"),
            routes = listOf("100.100.100.100/32", "192.168.10.0/24"),
            dnsServers = listOf("100.100.100.100", "fd7a::53")
        )
        val reordered = HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = 1001L,
            interfaceName = "tun1",
            ifIndex = 51,
            linkAddresses = listOf("fd7a::1/128", "100.64.0.1/32"),
            routes = listOf("192.168.10.0/24", "100.100.100.100/32"),
            dnsServers = listOf("fd7a::53", "100.100.100.100")
        )
        val rebuiltSameName = HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = 1001L,
            interfaceName = "tun1",
            ifIndex = 57,
            linkAddresses = listOf("100.64.0.1/32", "fd7a::1/128"),
            routes = listOf("100.100.100.100/32", "192.168.10.0/24"),
            dnsServers = listOf("100.100.100.100", "fd7a::53")
        )
        val newHandle = HookPolicyHelpers.buildVpnLinkSignature(
            networkHandle = 1002L,
            interfaceName = "tun1",
            ifIndex = 51,
            linkAddresses = listOf("100.64.0.1/32", "fd7a::1/128"),
            routes = listOf("100.100.100.100/32", "192.168.10.0/24"),
            dnsServers = listOf("100.100.100.100", "fd7a::53")
        )

        assertEquals(base, reordered)
        assertTrue(base != rebuiltSameName)
        assertTrue(base != newHandle)
    }

    @Test
    fun vpnSyncTriggerStateCoalescesInFlightChangesAndIgnoresStaleTimeoutCompletion() {
        val state = HookPolicyHelpers.VpnSyncTriggerState()

        assertNull(state.tryBegin())
        assertTrue(state.enqueue("tun1"))
        val first = state.tryBegin()
        assertEquals(setOf("tun1"), first?.changed)
        assertNull(state.tryBegin())

        // Event arriving during an active sync stays queued for follow-up.
        assertFalse(state.enqueue("tun2"))
        assertTrue(state.hasPending())

        // Timeout releases the stuck run and lets the queued follow-up start immediately.
        assertTrue(state.timeoutIfActive(first!!.runId))
        val second = state.tryBegin()
        assertEquals(setOf("tun2"), second?.changed)

        // Late completion from the timed-out run must NOT clear the active second run.
        assertFalse(state.complete(first.runId))
        assertNull(state.tryBegin())

        // Normal completion of the second run finishes cleanly with no pending work.
        assertFalse(state.complete(second!!.runId))
        assertFalse(state.hasPending())
    }

    @Test
    fun linkStateFingerprintTrackerSuppressesDuplicateCapabilitiesAndLinkProperties() {
        val tracker = HookPolicyHelpers.LinkStateFingerprintTracker<Int>()

        assertTrue(tracker.onCapabilities(100, "true|false|false|true|true|Home"))
        assertFalse(tracker.onCapabilities(100, "true|false|false|true|true|Home"))
        assertTrue(tracker.onCapabilities(100, "true|false|false|true|false|Home"))
        assertTrue(tracker.onCapabilities(100, "true|false|false|true|false|Work"))

        assertTrue(tracker.onLinkProperties(100, "wlan0"))
        assertFalse(tracker.onLinkProperties(100, "wlan0"))
        assertTrue(tracker.onLinkProperties(100, "wlan1"))

        assertTrue(tracker.onLost(100))
        assertFalse(tracker.onLost(100))
        assertTrue(tracker.onCapabilities(100, "true|false|false|true|false|Work"))
        assertTrue(tracker.onLinkProperties(100, "wlan1"))
    }

    @Test
    fun trailingDebounceSchedulerCoalescesBurstAndRespectsMaxWaitAndCancel() {
        var now = 0L
        var scheduledDelay: Long? = null
        var scheduledAction: (() -> Unit)? = null
        var firedCount = 0
        var cancelCount = 0

        val scheduler = HookPolicyHelpers.TrailingDebounceScheduler(
            debounceMs = 1_800L,
            maxWaitMs = 4_500L,
            nowMs = { now },
            schedule = { delay, action ->
                scheduledDelay = delay
                scheduledAction = action
            },
            cancelPending = {
                cancelCount++
                scheduledAction = null
                scheduledDelay = null
            },
            onFire = { firedCount++ }
        )

        // Burst: onAvailable (T=0) -> onLinkProperties (T=100) -> onCapabilities(VALIDATED) (T=1200)
        scheduler.request()
        assertEquals(1_800L, scheduledDelay)
        assertEquals(0, firedCount)

        now = 100L
        scheduler.request()
        assertEquals(1_800L, scheduledDelay)
        assertEquals(0, firedCount)

        now = 1_200L
        scheduler.request()
        assertEquals(1_800L, scheduledDelay)
        assertEquals(0, firedCount)

        // Scheduled task fires once at T=3000 (1200 + 1800)
        now = 3_000L
        val pending = scheduledAction
        pending?.invoke()
        assertEquals(1, firedCount)
        // Stale double-invoke must be ignored
        pending?.invoke()
        assertEquals(1, firedCount)

        // Continuous churn beyond maxWaitMs (4500ms) forces immediate fire without starvation
        now = 10_000L
        scheduler.request()
        assertEquals(1_800L, scheduledDelay)
        now = 11_700L
        scheduler.request()
        assertEquals(1_800L, scheduledDelay)
        now = 13_400L
        scheduler.request()
        assertEquals(1_100L, scheduledDelay)
        now = 14_500L
        scheduler.request()
        assertEquals(2, firedCount)

        // Cancel clears pending task
        now = 20_000L
        scheduler.request()
        val cancelledTask = scheduledAction
        scheduler.cancel()
        assertNull(scheduledAction)
        cancelledTask?.invoke()
        assertEquals(2, firedCount)
        assertTrue(cancelCount > 0)
    }

    @Test
    fun invokeProviderWithFallbackStopsOnFirstNonNullResult() {
        val called = mutableListOf<String>()
        val outcome = HookPolicyHelpers.invokeProviderWithFallback(
            listOf(
                HookPolicyHelpers.ProviderCallAttempt("default") { called += "default"; "ok" },
                HookPolicyHelpers.ProviderCallAttempt("user0") { called += "user0"; "fallback" },
                HookPolicyHelpers.ProviderCallAttempt("external") { called += "external"; "ext" }
            )
        )
        assertEquals("ok", outcome.result)
        assertEquals("default", outcome.strategy)
        assertEquals(emptyList<String>(), outcome.errors)
        assertEquals(listOf("default"), called)
    }

    @Test
    fun invokeProviderWithFallbackRecoversViaUser0AfterUnknownAuthority() {
        val called = mutableListOf<String>()
        val outcome = HookPolicyHelpers.invokeProviderWithFallback(
            listOf(
                HookPolicyHelpers.ProviderCallAttempt("default") {
                    called += "default"
                    throw IllegalArgumentException("Unknown authority com.multiroute.provider")
                },
                HookPolicyHelpers.ProviderCallAttempt("user0") {
                    called += "user0"
                    "recovered"
                },
                HookPolicyHelpers.ProviderCallAttempt("external") {
                    called += "external"
                    "ext"
                }
            )
        )
        assertEquals("recovered", outcome.result)
        assertEquals("user0", outcome.strategy)
        assertEquals(listOf("default: Unknown authority com.multiroute.provider"), outcome.errors)
        assertEquals(listOf("default", "user0"), called)
    }

    @Test
    fun invokeProviderWithFallbackRecoversViaExternalAfterThrowAndNull() {
        val outcome = HookPolicyHelpers.invokeProviderWithFallback(
            listOf(
                HookPolicyHelpers.ProviderCallAttempt("default") {
                    throw IllegalArgumentException("Unknown authority com.multiroute.provider")
                },
                HookPolicyHelpers.ProviderCallAttempt("user0") { null },
                HookPolicyHelpers.ProviderCallAttempt("external") { "ext_ok" }
            )
        )
        assertEquals("ext_ok", outcome.result)
        assertEquals("external", outcome.strategy)
        assertEquals(
            listOf(
                "default: Unknown authority com.multiroute.provider",
                "user0: null"
            ),
            outcome.errors
        )
    }

    @Test
    fun invokeProviderWithFallbackReturnsAllErrorsWhenEveryStrategyFails() {
        val outcome = HookPolicyHelpers.invokeProviderWithFallback<String>(
            listOf(
                HookPolicyHelpers.ProviderCallAttempt("default") { throw SecurityException("denied") },
                HookPolicyHelpers.ProviderCallAttempt("user0") { null },
                HookPolicyHelpers.ProviderCallAttempt("external") { throw IllegalStateException() }
            )
        )
        assertNull(outcome.result)
        assertNull(outcome.strategy)
        assertEquals(
            listOf(
                "default: denied",
                "user0: null",
                "external: IllegalStateException"
            ),
            outcome.errors
        )
    }

    private class Vpn

    private class StubVpnManagerService {
        @Suppress("unused")
        fun createVpn(): Vpn? = null
    }

    private class StubUpstreamMonitor

    private class StubTethering {
        @Suppress("unused")
        val mUpstreamNetworkMonitor: StubUpstreamMonitor? = null
    }

    private class StubTetheringService {
        @Suppress("unused")
        fun makeTethering(): StubTethering? = null
    }
}
