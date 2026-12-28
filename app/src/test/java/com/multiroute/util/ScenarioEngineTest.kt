package com.multiroute.util

import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioObservation
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.ScenarioTrigger
import com.multiroute.model.ScenarioVpnCondition
import com.multiroute.model.ScenarioVpnFilterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The interesting rules of scenario profiles: priority, first match, manual pinning, forced-default
 * overrides and the fallback to the base assignments.
 */
class ScenarioEngineTest {
    @Test
    fun pauseSuspendsAutomaticAndManualActivationWithoutLosingSelection() {
        val auto = ScenarioProfile("a", "Auto", trigger = ScenarioTrigger.Always)
        val manual = ScenarioProfile("m", "Manual", trigger = ScenarioTrigger.Manual)
        val profiles = listOf(auto, manual)
        val observation = ScenarioObservation()
        val manualIds = setOf(manual.id)
        for ((mode, expected) in listOf(
            ScenarioEngine.SelectionMode.AUTOMATIC to listOf(auto),
            ScenarioEngine.SelectionMode.MANUAL to listOf(manual),
            ScenarioEngine.SelectionMode.DISABLED to emptyList()
        )) {
            for (paused in listOf(false, true, false)) {
                val active = ScenarioEngine.selectProfiles(profiles, observation, mode, manualIds, paused)
                val resolution = ScenarioEngine.resolve(
                    emptyMap(), profiles, observation, mode = mode, manualIds = manualIds, routingPaused = paused
                )
                assertEquals(if (paused) emptyList() else expected, active)
                assertEquals(resolution.activeNames, active.map { it.name })
                assertTrue(ScenarioEngine.matches(auto, observation))
                assertFalse(ScenarioEngine.matches(manual, observation))
            }
        }
    }

    @Test
    fun independentBlocksSurvivePauseAndOverridesWithoutMutatingRoutes() {
        val base = mapOf(10001 to "wlan0", 10002 to "wlan1")
        val plan = ScenarioProfile(
            id = "pause", name = "Pause", trigger = ScenarioTrigger.Always,
            priority = 10, bypassBaseRules = true
        )
        for (paused in listOf(false, true)) {
            val result = ScenarioEngine.resolve(
                base, listOf(plan), ScenarioObservation(), routingPaused = paused,
                overridesByUid = { mapOf(10001 to "wlan2", 10003 to CHANNEL_DEFAULT) }
            )
            val blocked = ScenarioEngine.withInternetBlocks(result, setOf(10001, 10003, -1, 1000))
            assertEquals(mapOf(10001 to "policy:block", 10003 to "policy:block"), blocked.effectiveRules)
            assertEquals(if (paused) null else "wlan2", result.effectiveRules[10001])
            assertEquals(result, ScenarioEngine.withInternetBlocks(result, emptySet()))
        }
        assertEquals("wlan0", base[10001])
    }

    @Test
    fun vpnPassthroughExcludesOwnerAndAdjacentBlockedUids() {
        val ranges = VpnIntranetPassthroughPolicy.buildExcludedOwnerUidRanges(
            10001, setOf(10000, 10001, 10002, 10005)
        )
        assertEquals(listOf(0..9999, 10003..10004, 10006..VpnIntranetPassthroughPolicy.MAX_UID_RANGE), ranges)
    }


    private fun channel(iface: String, transport: String, ssid: String? = null) = NetworkChannel(
        id = iface,
        interfaceName = iface,
        transportType = transport,
        shortName = iface,
        ssid = ssid,
        ipAddress = "10.0.0.2"
    )

    private val wifi5 = channel("wlan0", "WLAN", "H3C_CA202C")
    private val wifi24 = channel("wlan1", "WLAN", "Hpkt")
    private val cellular = channel("rmnet_data3", "cellular")

    @Test
    fun testObservationFromChannels() {
        val twoWifi = ScenarioObservation.fromChannels(listOf(wifi5, wifi24, cellular))
        assertEquals(2, twoWifi.wifiLinkCount)
        assertEquals(listOf("H3C_CA202C", "Hpkt"), twoWifi.wifiSsids)
        assertTrue(twoWifi.hasCellular)

        // Cellular only: no Wi-Fi link at all, and a channel without an SSID must not be counted as one.
        val onlyCellular = ScenarioObservation.fromChannels(listOf(cellular))
        assertEquals(0, onlyCellular.wifiLinkCount)
        assertTrue(onlyCellular.wifiSsids.isEmpty())
        assertTrue(onlyCellular.hasCellular)

        val unknownSsid = ScenarioObservation.fromChannels(listOf(channel("wlan0", "WLAN", null)))
        assertEquals(1, unknownSsid.wifiLinkCount)
        assertTrue(unknownSsid.wifiSsids.isEmpty())
    }

    @Test
    fun testSsidMatchIgnoresCase() {
        val trigger = ScenarioTrigger.SsidMatch(listOf("hpkt", "OTHER"))
        assertTrue(ScenarioEngine.matches(trigger, ScenarioObservation(wifiSsids = listOf("Hpkt"))))
        assertFalse(ScenarioEngine.matches(trigger, ScenarioObservation(wifiSsids = listOf("H3C_CA202C"))))
        assertEquals(
            "Hpkt",
            ScenarioEngine.matchedSsid(trigger, ScenarioObservation(wifiSsids = listOf("Hpkt")))
        )
    }

    @Test
    fun testLinkCountAndCellularOnly() {
        val atLeastTwo = ScenarioTrigger.WifiLinkCount(min = 2)
        assertFalse(ScenarioEngine.matches(atLeastTwo, ScenarioObservation(wifiLinkCount = 1)))
        assertTrue(ScenarioEngine.matches(atLeastTwo, ScenarioObservation(wifiLinkCount = 2)))

        val exactlyOne = ScenarioTrigger.WifiLinkCount(min = 1, max = 1)
        assertTrue(ScenarioEngine.matches(exactlyOne, ScenarioObservation(wifiLinkCount = 1)))
        assertFalse(ScenarioEngine.matches(exactlyOne, ScenarioObservation(wifiLinkCount = 2)))

        assertTrue(ScenarioEngine.matches(ScenarioTrigger.CellularOnly, ScenarioObservation(wifiLinkCount = 0)))
        assertFalse(ScenarioEngine.matches(ScenarioTrigger.CellularOnly, ScenarioObservation(wifiLinkCount = 1)))
    }

    @Test
    fun testLowestPriorityWins() {
        val low = ScenarioProfile("b", "B", priority = 20, trigger = ScenarioTrigger.Always)
        val high = ScenarioProfile("c", "C", priority = 50, trigger = ScenarioTrigger.Always)
        val (chosen, _) = ScenarioEngine.selectProfile(listOf(high, low), ScenarioObservation())
        assertEquals("b", chosen?.id)
    }

    @Test
    fun testDisabledProfilesAreSkipped() {
        val disabled = ScenarioProfile(
            "a", "A", enabled = false, priority = 1, trigger = ScenarioTrigger.Always
        )
        val enabled = ScenarioProfile("b", "B", priority = 9, trigger = ScenarioTrigger.Always)
        val (chosen, _) = ScenarioEngine.selectProfile(listOf(disabled, enabled), ScenarioObservation())
        assertEquals("b", chosen?.id)

        val (none, _) = ScenarioEngine.selectProfile(listOf(disabled), ScenarioObservation())
        assertNull(none)
    }

    @Test
    fun testManualPinningWinsAndDisabledPinIsIgnored() {
        val automatic = ScenarioProfile(
            "auto", "Auto", priority = 1,
            trigger = ScenarioTrigger.SsidMatch(listOf("Hpkt")), overrides = mapOf("a" to "wlan1")
        )
        val pinned = ScenarioProfile(
            "pin", "Pinned", priority = 99,
            trigger = ScenarioTrigger.Manual, overrides = mapOf("a" to "wlan2")
        )
        val observation = ScenarioObservation(wifiSsids = listOf("Hpkt"), wifiLinkCount = 1)

        val (chosen, _) = ScenarioEngine.selectProfile(listOf(automatic, pinned), observation, manualId = "pin")
        assertEquals("pin", chosen?.id)

        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(automatic, pinned),
            observation = observation,
            manualId = "pin",
            overridesByUid = { profile -> if (profile.id == "pin") mapOf(1 to "wlan2") else mapOf(1 to "wlan1") }
        )
        assertEquals("wlan2", resolution.effectiveRules[1])
        assertTrue(resolution.appliedManually)

        // A pin that no longer exists (or was disabled) falls back to automatic selection.
        val (fallback, _) = ScenarioEngine.selectProfile(listOf(automatic, pinned), observation, manualId = "gone")
        assertEquals("auto", fallback?.id)
        val disabledPin = pinned.copy(enabled = false)
        val (afterDisable, _) = ScenarioEngine.selectProfile(
            listOf(automatic, disabledPin), observation, manualId = "pin"
        )
        assertEquals("auto", afterDisable?.id)
    }

    @Test
    fun testOverridesCanAlsoRemoveAnAppFromRouting() {
        val base = mapOf(1001 to "wlan0", 1002 to "wlan1")
        val (effective, forced) = ScenarioEngine.applyOverrides(
            base,
            mapOf(1001 to CHANNEL_DEFAULT, 1002 to "rmnet_data3", 1003 to "wlan1")
        )
        assertFalse(effective.containsKey(1001))
        assertEquals("rmnet_data3", effective[1002])
        assertEquals("wlan1", effective[1003])
        assertEquals(1, forced)
        // Removing a UID that was not routed in the first place is not counted as a forced default.
        val (_, noneForced) = ScenarioEngine.applyOverrides(base, mapOf(9999 to CHANNEL_DEFAULT))
        assertEquals(0, noneForced)

        val (untouched, _) = ScenarioEngine.applyOverrides(base, emptyMap())
        assertEquals(base, untouched)
    }

    @Test
    fun testNoMatchKeepsTheBaseAssignments() {
        val profile = ScenarioProfile(
            "p", "P", trigger = ScenarioTrigger.SsidMatch(listOf("Hpkt")), overrides = mapOf("a" to "wlan1")
        )
        val base = mapOf(1001 to "wlan0")
        val resolution = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(profile),
            observation = ScenarioObservation(wifiSsids = listOf("SomewhereElse")),
            overridesByUid = { mapOf(1001 to "wlan1") }
        )
        assertNull(resolution.activeId)
        assertEquals(base, resolution.effectiveRules)
        assertEquals(0, resolution.overridden)
    }

    @Test
    fun testMatchingPlansLayerInsteadOfReplacingEachOther() {
        // Dual Wi-Fi: one plan per link, both connected at the same time.
        val planA = ScenarioProfile(
            "a", "A", priority = 10,
            trigger = ScenarioTrigger.SsidMatch(listOf("Hpkt")), overrides = mapOf("x" to "wlan0")
        )
        val planB = ScenarioProfile(
            "b", "B", priority = 20,
            trigger = ScenarioTrigger.SsidMatch(listOf("H3C_CA202C")), overrides = mapOf("y" to "wlan1")
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(planB, planA),
            observation = ScenarioObservation(
                wifiSsids = listOf("Hpkt", "H3C_CA202C"), wifiLinkCount = 2
            ),
            overridesByUid = { profile ->
                when (profile.id) {
                    "a" -> mapOf(1 to "wlan0", 2 to "wlan0")
                    "b" -> mapOf(2 to "wlan1")
                    else -> emptyMap()
                }
            }
        )
        assertEquals(listOf("A", "B"), resolution.activeNames)
        assertEquals("A", resolution.activeName)
        assertEquals("wlan0", resolution.effectiveRules[1])
        assertEquals("wlan1", resolution.effectiveRules[2])
    }

    @Test
    fun testLaterPlanWinsOnConflict() {
        val low = ScenarioProfile("a", "A", priority = 10, trigger = ScenarioTrigger.Always)
        val high = ScenarioProfile("b", "B", priority = 20, trigger = ScenarioTrigger.Always)
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(low, high),
            observation = ScenarioObservation(),
            overridesByUid = { profile -> if (profile.id == "a") mapOf(1 to "wlan1") else mapOf(1 to "wlan2") }
        )
        assertEquals("wlan2", resolution.effectiveRules[1])
        assertEquals(listOf("A", "B"), resolution.activeNames)
    }

    @Test
    fun testManualPinStillAppliesOnlyThatPlan() {
        val planA = ScenarioProfile(
            "a", "A", priority = 10,
            trigger = ScenarioTrigger.SsidMatch(listOf("Hpkt")), overrides = mapOf("x" to "wlan0")
        )
        val planB = ScenarioProfile(
            "b", "B", priority = 20,
            trigger = ScenarioTrigger.SsidMatch(listOf("H3C_CA202C")), overrides = mapOf("y" to "wlan1")
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(planA, planB),
            observation = ScenarioObservation(wifiSsids = listOf("Hpkt", "H3C_CA202C"), wifiLinkCount = 2),
            manualId = "b",
            overridesByUid = { profile ->
                if (profile.id == "a") mapOf(1 to "wlan0", 2 to "wlan0") else mapOf(2 to "wlan1")
            }
        )
        assertEquals(listOf("B"), resolution.activeNames)
        assertTrue(resolution.appliedManually)
        assertEquals("wlan0", resolution.effectiveRules[1])
        assertEquals("wlan1", resolution.effectiveRules[2])
    }

    @Test
    fun testSymbolicSsidOverrideResolvesToTheCurrentInterface() {
        val symbolic = ScenarioEngine.symbolicSsid("Hpkt")
        val profile = ScenarioProfile(
            "p", "P", trigger = ScenarioTrigger.Always, overrides = mapOf("a" to symbolic)
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(profile),
            observation = ScenarioObservation(
                wifiSsids = listOf("Hpkt"), wifiLinkCount = 1, ssidToInterface = mapOf("Hpkt" to "wlan1")
            ),
            overridesByUid = { mapOf(1 to symbolic) }
        )
        assertEquals("wlan1", resolution.effectiveRules[1])
        assertEquals(0, resolution.unresolved)
    }

    @Test
    fun testSymbolicSsidThatIsNotConnectedLeavesTheBaseAlone() {
        val profile = ScenarioProfile("p", "P", trigger = ScenarioTrigger.Always)
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(profile),
            observation = ScenarioObservation(
                wifiSsids = listOf("Other"), wifiLinkCount = 1, ssidToInterface = mapOf("Other" to "wlan0")
            ),
            overridesByUid = { mapOf(1 to ScenarioEngine.symbolicSsid("Hpkt")) }
        )
        assertEquals("wlan0", resolution.effectiveRules[1])
        assertEquals(1, resolution.unresolved)
        assertEquals(0, resolution.overridden)
    }

    @Test
    fun testManualModeIgnoresTriggersAndAppliesSeveralPlans() {
        // Neither condition matches the current links, yet manual mode applies both plans - that is the
        // whole point: no trigger is evaluated, and several plans can be on at once.
        val planA = ScenarioProfile(
            "a", "A", priority = 10,
            trigger = ScenarioTrigger.SsidMatch(listOf("NoSuchNetwork")), overrides = mapOf("x" to "wlan0")
        )
        val planB = ScenarioProfile(
            "b", "B", priority = 20,
            trigger = ScenarioTrigger.SsidMatch(listOf("AlsoMissing")), overrides = mapOf("y" to "wlan1")
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(planA, planB),
            observation = ScenarioObservation(wifiSsids = listOf("Hpkt"), wifiLinkCount = 1),
            mode = ScenarioEngine.SelectionMode.MANUAL,
            manualIds = setOf("a", "b"),
            overridesByUid = { profile ->
                if (profile.id == "a") mapOf(1 to "wlan0", 2 to "wlan0") else mapOf(3 to "wlan1")
            }
        )
        assertEquals(listOf("A", "B"), resolution.activeNames)
        assertTrue(resolution.appliedManually)
        assertEquals("wlan0", resolution.effectiveRules[1])
        assertEquals("wlan0", resolution.effectiveRules[2])
        assertEquals("wlan1", resolution.effectiveRules[3])
    }

    @Test
    fun testManualModeWithNothingSwitchedOnAppliesNoPlan() {
        val plan = ScenarioProfile("a", "A", trigger = ScenarioTrigger.Always, overrides = mapOf("x" to "wlan1"))
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(plan),
            observation = ScenarioObservation(),
            mode = ScenarioEngine.SelectionMode.MANUAL,
            manualIds = emptySet(),
            overridesByUid = { mapOf(1 to "wlan1") }
        )
        assertNull(resolution.activeId)
        assertEquals(mapOf(1 to "wlan0"), resolution.effectiveRules)
    }

    @Test
    fun testAutomaticModeStillMatchesByCondition() {
        val plan = ScenarioProfile(
            "a", "A",
            trigger = ScenarioTrigger.SsidMatch(listOf("Hpkt")), overrides = mapOf("x" to "wlan1")
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0"),
            profiles = listOf(plan),
            observation = ScenarioObservation(wifiSsids = listOf("Hpkt"), wifiLinkCount = 1),
            mode = ScenarioEngine.SelectionMode.AUTOMATIC,
            overridesByUid = { mapOf(1 to "wlan1") }
        )
        assertEquals(listOf("A"), resolution.activeNames)
        assertFalse(resolution.appliedManually)
        assertEquals("wlan1", resolution.effectiveRules[1])
    }
    @Test
    fun testConflictingPlansReportWhichPlanWasOverridden() {
        val low = ScenarioProfile("a", "A", priority = 10, trigger = ScenarioTrigger.Always)
        val high = ScenarioProfile("b", "B", priority = 20, trigger = ScenarioTrigger.Always)
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1 to "wlan0", 2 to "wlan0"),
            profiles = listOf(low, high),
            observation = ScenarioObservation(),
            overridesByUid = { profile ->
                if (profile.id == "a") mapOf(1 to "wlan1", 2 to "wlan2") else mapOf(1 to "wlan2")
            }
        )
        // The later plan wins on the app both set, and the loser is named instead of silently dropped.
        assertEquals("wlan2", resolution.effectiveRules[1])
        assertEquals("wlan2", resolution.effectiveRules[2])
        assertEquals(mapOf(1 to "A"), resolution.overriddenBy)
    }

    @Test
    fun testOverridesToMissingChannelsAreDropped() {
        val profile = ScenarioProfile(
            "p", "P", trigger = ScenarioTrigger.Always,
            overrides = mapOf("a" to "wlan1", "b" to "wlan9")
        )
        val resolution = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0", 1002 to "wlan0"),
            profiles = listOf(profile),
            observation = ScenarioObservation(),
            overridesByUid = { mapOf(1001 to "wlan1", 1002 to "wlan9") },
            hasChannel = { it == "wlan1" }
        )
        assertEquals("wlan1", resolution.effectiveRules[1001])
        // wlan9 no longer exists, so the base assignment survives rather than pointing at a dead link.
        assertEquals("wlan0", resolution.effectiveRules[1002])
        assertEquals(1, resolution.overridden)
    }

    @Test
    fun testBypassBaseRulesClearsBaseAndSupportsExceptionsAndLayering() {
        val homeBypass = ScenarioProfile(
            id = "home",
            name = "Home",
            priority = 20,
            trigger = ScenarioTrigger.SsidMatch(listOf("HomeWiFi")),
            bypassBaseRules = true
        )
        val cleared = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0", 1002 to "rmnet_data0"),
            profiles = listOf(homeBypass),
            observation = ScenarioObservation(wifiSsids = listOf("HomeWiFi"), wifiLinkCount = 1),
            overridesByUid = { emptyMap() }
        )
        assertTrue(cleared.effectiveRules.isEmpty())
        assertEquals(2, cleared.forcedDefault)
        assertTrue(cleared.overriddenBy.isEmpty())

        val withException = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0", 1002 to "rmnet_data0"),
            profiles = listOf(homeBypass),
            observation = ScenarioObservation(wifiSsids = listOf("HomeWiFi"), wifiLinkCount = 1),
            overridesByUid = { mapOf(1002 to "wlan0") }
        )
        assertEquals(mapOf(1002 to "wlan0"), withException.effectiveRules)
        assertEquals(2, withException.forcedDefault)
        assertEquals(1, withException.overridden)
        assertTrue(withException.overriddenBy.isEmpty())

        val earlier = ScenarioProfile("early", "Early", priority = 10, trigger = ScenarioTrigger.Always)
        val layered = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0"),
            profiles = listOf(homeBypass, earlier),
            observation = ScenarioObservation(wifiSsids = listOf("HomeWiFi"), wifiLinkCount = 1),
            overridesByUid = { profile ->
                if (profile.id == "early") mapOf(1001 to "wlan1", 1003 to "wlan1") else emptyMap()
            }
        )
        assertTrue(layered.effectiveRules.isEmpty())
        assertEquals(2, layered.forcedDefault)
        assertEquals(mapOf(1001 to "Early", 1003 to "Early"), layered.overriddenBy)
    }

    @Test
    fun testDisabledModeAndGlobalRoutingPaused() {
        val plan = ScenarioProfile(
            id = "always",
            name = "Always",
            trigger = ScenarioTrigger.Always,
            overrides = mapOf("x" to "wlan1")
        )
        val disabled = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0"),
            profiles = listOf(plan),
            observation = ScenarioObservation(),
            mode = ScenarioEngine.SelectionMode.DISABLED,
            overridesByUid = { mapOf(1001 to "wlan1") }
        )
        assertNull(disabled.activeId)
        assertEquals(mapOf(1001 to "wlan0"), disabled.effectiveRules)

        val pausedWithProfiles = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0", 1002 to "rmnet0"),
            profiles = listOf(plan),
            observation = ScenarioObservation(),
            mode = ScenarioEngine.SelectionMode.AUTOMATIC,
            overridesByUid = { mapOf(1001 to "wlan1") },
            routingPaused = true
        )
        assertNull(pausedWithProfiles.activeId)
        assertTrue(pausedWithProfiles.effectiveRules.isEmpty())
        assertEquals(2, pausedWithProfiles.forcedDefault)

        val pausedWithoutProfiles = ScenarioEngine.resolve(
            base = mapOf(1001 to "wlan0"),
            profiles = emptyList(),
            observation = ScenarioObservation(),
            routingPaused = true
        )
        assertTrue(pausedWithoutProfiles.effectiveRules.isEmpty())
        assertEquals(1, pausedWithoutProfiles.forcedDefault)
    }

    @Test
    fun shouldQueryRootWifiSsidsRequiresActiveWifiLink() {
        val ssidPlan = ScenarioProfile("s", "S", trigger = ScenarioTrigger.SsidMatch(listOf("Home")))
        val disabledSsidPlan = ssidPlan.copy(enabled = false)
        val cellularPlan = ScenarioProfile("c", "C", trigger = ScenarioTrigger.CellularOnly)

        assertFalse(
            shouldQueryRootWifiSsids(
                listOf(ssidPlan),
                ScenarioObservation(wifiSsids = emptyList(), wifiLinkCount = 0, hasCellular = true)
            )
        )
        assertTrue(
            shouldQueryRootWifiSsids(
                listOf(ssidPlan),
                ScenarioObservation(wifiSsids = emptyList(), wifiLinkCount = 1, hasCellular = true)
            )
        )
        assertFalse(
            shouldQueryRootWifiSsids(
                listOf(ssidPlan),
                ScenarioObservation(wifiSsids = listOf("Home"), wifiLinkCount = 1, hasCellular = true)
            )
        )
        assertFalse(
            shouldQueryRootWifiSsids(
                listOf(disabledSsidPlan, cellularPlan),
                ScenarioObservation(wifiSsids = emptyList(), wifiLinkCount = 1, hasCellular = true)
            )
        )
    }

    @Test
    fun testReorderProfilesReassignsPrioritiesAndPreservesUnlisted() {
        val a = ScenarioProfile("a", "A", priority = 10, trigger = ScenarioTrigger.Always)
        val b = ScenarioProfile("b", "B", priority = 20, trigger = ScenarioTrigger.Always)
        val c = ScenarioProfile("c", "C", priority = 30, trigger = ScenarioTrigger.Always)

        val reordered = ScenarioEngine.reorderProfiles(listOf(a, b, c), listOf("c", "unknown", "a"))

        assertEquals(listOf("c", "a", "b"), reordered.map { it.id })
        assertEquals(listOf(10, 20, 30), reordered.map { it.priority })
    }

    @Test
    fun testVpnConditionCombinesWithTriggersAndIgnoresManualMode() {
        val cellularVpnBypass = ScenarioProfile(
            id = "cell_vpn",
            name = "Cellular + VPN",
            trigger = ScenarioTrigger.CellularOnly,
            vpnCondition = com.multiroute.model.ScenarioVpnCondition.CONNECTED,
            bypassBaseRules = true
        )
        val homeNoVpn = ScenarioProfile(
            id = "home_no_vpn",
            name = "Home no VPN",
            trigger = ScenarioTrigger.SsidMatch(listOf("Home")),
            vpnCondition = com.multiroute.model.ScenarioVpnCondition.DISCONNECTED,
            overrides = mapOf("a" to "wlan0")
        )
        val base = mapOf(1001 to "rmnet_data0")

        // Cellular + VPN on -> matches and pauses base routing.
        val cellWithVpn = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(cellularVpnBypass, homeNoVpn),
            observation = ScenarioObservation(wifiLinkCount = 0, hasCellular = true, hasVpn = true),
            overridesByUid = { emptyMap() }
        )
        assertEquals("cell_vpn", cellWithVpn.activeId)
        assertTrue(cellWithVpn.effectiveRules.isEmpty())

        // Cellular + VPN off -> does not match, base routing stays active.
        val cellNoVpn = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(cellularVpnBypass, homeNoVpn),
            observation = ScenarioObservation(wifiLinkCount = 0, hasCellular = true, hasVpn = false),
            overridesByUid = { emptyMap() }
        )
        assertNull(cellNoVpn.activeId)
        assertEquals(base, cellNoVpn.effectiveRules)

        // Wi-Fi + VPN on -> neither CellularOnly+CONNECTED nor Home+DISCONNECTED matches.
        val wifiWithVpn = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(cellularVpnBypass, homeNoVpn),
            observation = ScenarioObservation(wifiSsids = listOf("Home"), wifiLinkCount = 1, hasVpn = true),
            overridesByUid = { mapOf(1001 to "wlan0") }
        )
        assertNull(wifiWithVpn.activeId)
        assertEquals(base, wifiWithVpn.effectiveRules)

        // Wi-Fi + VPN off -> Home+DISCONNECTED matches.
        val wifiNoVpn = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(cellularVpnBypass, homeNoVpn),
            observation = ScenarioObservation(wifiSsids = listOf("Home"), wifiLinkCount = 1, hasVpn = false),
            overridesByUid = { mapOf(1001 to "wlan0") }
        )
        assertEquals("home_no_vpn", wifiNoVpn.activeId)
        assertEquals(mapOf(1001 to "wlan0"), wifiNoVpn.effectiveRules)

        // Manual mode ignores vpnCondition.
        val manual = ScenarioEngine.resolve(
            base = base,
            profiles = listOf(cellularVpnBypass),
            observation = ScenarioObservation(wifiLinkCount = 1, hasVpn = false),
            mode = ScenarioEngine.SelectionMode.MANUAL,
            manualIds = setOf("cell_vpn"),
            overridesByUid = { emptyMap() }
        )
        assertEquals("cell_vpn", manual.activeId)
        assertTrue(manual.effectiveRules.isEmpty())
    }

    @Test
    fun testObservationFromChannelsDetectsVpn() {
        val noVpn = ScenarioObservation.fromChannels(
            listOf(
                com.multiroute.model.NetworkChannel(
                    id = "wlan0",
                    interfaceName = "wlan0",
                    transportType = "WLAN",
                    shortName = "wlan0",
                    ssid = "Home",
                    ipAddress = "192.168.1.2"
                )
            )
        )
        assertFalse(noVpn.hasVpn)

        val withVpn = ScenarioObservation.fromChannels(
            listOf(
                com.multiroute.model.NetworkChannel(
                    id = "tun0",
                    interfaceName = "tun0",
                    transportType = "vpn",
                    shortName = "tun0",
                    ipAddress = "10.0.0.2",
                    isVpn = true
                )
            )
        )
        assertTrue(withVpn.hasVpn)
    }

    @Test
    fun testCountBackgroundReactivePlansFiltersInactiveAndManualProfiles() {
        val disabledSsid = ScenarioProfile("d", "Disabled", enabled = false, trigger = ScenarioTrigger.SsidMatch(listOf("Home")))
        val manualOnly = ScenarioProfile("m", "Manual", enabled = true, trigger = ScenarioTrigger.Manual)
        val standingAlways = ScenarioProfile("a", "Always", enabled = true, trigger = ScenarioTrigger.Always, overrides = mapOf("app" to "wlan0"))
        val vpnAlways = ScenarioProfile(
            "va", "VpnAlways", enabled = true, trigger = ScenarioTrigger.Always,
            vpnCondition = com.multiroute.model.ScenarioVpnCondition.CONNECTED
        )
        val symbolicAlways = ScenarioProfile(
            "sa", "SymAlways", enabled = true, trigger = ScenarioTrigger.Always,
            overrides = mapOf("app" to ScenarioEngine.symbolicSsid("Home"))
        )
        val ssidMatch = ScenarioProfile("s", "Ssid", enabled = true, trigger = ScenarioTrigger.SsidMatch(listOf("Home")))
        val linkCount = ScenarioProfile("l", "Links", enabled = true, trigger = ScenarioTrigger.WifiLinkCount(min = 2))
        val cellularOnly = ScenarioProfile("c", "Cell", enabled = true, trigger = ScenarioTrigger.CellularOnly)

        val inactiveSet = listOf(disabledSsid, manualOnly, standingAlways)
        assertEquals(
            0,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = inactiveSet,
                baseTargets = listOf("wlan0"),
                mode = ScenarioEngine.SelectionMode.AUTOMATIC
            )
        )

        val mixedSet = inactiveSet + listOf(vpnAlways, symbolicAlways, ssidMatch, linkCount, cellularOnly)
        assertEquals(
            5,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = mixedSet,
                baseTargets = listOf("wlan0"),
                mode = ScenarioEngine.SelectionMode.AUTOMATIC
            )
        )

        // Paused routing suppresses all background wakeups even when reactive plans exist.
        assertEquals(
            0,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = mixedSet,
                baseTargets = listOf("sim_1"),
                mode = ScenarioEngine.SelectionMode.AUTOMATIC,
                routingPaused = true,
                isDynamicTarget = { it.startsWith("sim_") || ScenarioEngine.isSymbolicChannel(it) }
            )
        )

        // Disabled scenario mode ignores profiles, but still counts dynamic SIM base targets.
        assertEquals(
            0,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = mixedSet,
                baseTargets = listOf("wlan0"),
                mode = ScenarioEngine.SelectionMode.DISABLED
            )
        )
        assertEquals(
            1,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = mixedSet,
                baseTargets = listOf("sim_1", "wlan0"),
                mode = ScenarioEngine.SelectionMode.DISABLED,
                isDynamicTarget = { it.startsWith("sim_") || ScenarioEngine.isSymbolicChannel(it) }
            )
        )

        // Manual mode counts only pinned, enabled profiles that carry dynamic targets.
        assertEquals(
            1,
            ScenarioEngine.countBackgroundReactivePlans(
                profiles = mixedSet,
                baseTargets = emptyList(),
                mode = ScenarioEngine.SelectionMode.MANUAL,
                manualIds = setOf("a", "sa", "s")
            )
        )
    }

    @Test
    fun testVpnIncludeAndExcludeFiltersAcrossAllCombinations() {
        val tailscaleOnly = ScenarioObservation(
            hasVpn = true,
            activeVpnPackages = setOf("com.tailscale.ipn")
        )
        val clashOnly = ScenarioObservation(
            hasVpn = true,
            activeVpnPackages = setOf("com.follow.clash")
        )
        val both = ScenarioObservation(
            hasVpn = true,
            activeVpnPackages = setOf("com.tailscale.ipn", "com.follow.clash")
        )
        val none = ScenarioObservation(hasVpn = false)
        val unknownOnly = ScenarioObservation(hasVpn = true, hasUnknownVpn = true)
        val unknownAndTailscale = ScenarioObservation(
            hasVpn = true,
            activeVpnPackages = setOf("com.tailscale.ipn"),
            hasUnknownVpn = true
        )

        // CONNECTED + EXCLUDE [tailscale]: active only when another VPN (or unknown VPN) is up
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), tailscaleOnly))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), clashOnly))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), both))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), none))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), unknownOnly))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), unknownAndTailscale))

        // DISCONNECTED + EXCLUDE [tailscale]: treats tailscale-only as disconnected
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), tailscaleOnly))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), clashOnly))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), both))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), none))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.EXCLUDE, setOf("com.tailscale.ipn"), unknownOnly))

        // CONNECTED + INCLUDE [clash]: matches only when clash is up (ignores unknown/other)
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), tailscaleOnly))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), clashOnly))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), both))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), none))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), unknownOnly))

        // DISCONNECTED + INCLUDE [clash]: matches whenever clash is NOT up
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), tailscaleOnly))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), clashOnly))
        assertFalse(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), both))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), none))
        assertTrue(ScenarioEngine.matchesVpn(ScenarioVpnCondition.DISCONNECTED, ScenarioVpnFilterMode.INCLUDE, setOf("com.follow.clash"), unknownOnly))

        // Empty package list or ANY collapses cleanly to ALL
        assertEquals(
            ScenarioVpnFilterMode.ALL to emptySet<String>(),
            ScenarioEngine.normalizeVpnFilter(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.EXCLUDE, emptyList())
        )
        assertEquals(
            ScenarioVpnFilterMode.ALL to emptySet<String>(),
            ScenarioEngine.normalizeVpnFilter(ScenarioVpnCondition.ANY, ScenarioVpnFilterMode.INCLUDE, listOf("com.follow.clash"))
        )
        assertEquals(
            ScenarioVpnFilterMode.INCLUDE to setOf("com.follow.clash"),
            ScenarioEngine.normalizeVpnFilter(ScenarioVpnCondition.CONNECTED, ScenarioVpnFilterMode.INCLUDE, listOf(" com.follow.clash ", "bad pkg!"))
        )
    }

    @Test
    fun testObservationFromChannelsExtractsActiveAndUnknownVpns() {
        val channels = listOf(
            NetworkChannel(id = "wlan0", interfaceName = "wlan0", transportType = "WLAN", shortName = "wlan0", ssid = "Home", ipAddress = "192.168.1.2"),
            NetworkChannel(id = "vpn:com.tailscale.ipn", interfaceName = "tun0", transportType = "vpn", shortName = "tun0", ipAddress = "100.64.0.1", isVpn = true, vpnOwnerPackage = "com.tailscale.ipn"),
            NetworkChannel(id = "tun1", interfaceName = "tun1", transportType = "vpn", shortName = "tun1", ipAddress = "10.0.0.2", isVpn = true, vpnOwnerPackage = null)
        )
        val obs = ScenarioObservation.fromChannels(channels)
        assertTrue(obs.hasVpn)
        assertEquals(setOf("com.tailscale.ipn"), obs.activeVpnPackages)
        assertTrue(obs.hasUnknownVpn)
    }

    @Test
    fun testScenarioStoreEncodesAndParsesVpnFilterFields() {
        val profile = ScenarioProfile(
            id = "p1",
            name = "Exclude Tailscale",
            trigger = ScenarioTrigger.Always,
            vpnCondition = ScenarioVpnCondition.CONNECTED,
            vpnFilterMode = ScenarioVpnFilterMode.EXCLUDE,
            vpnFilterPackages = setOf("com.tailscale.ipn")
        )
        val encoded = com.multiroute.data.ScenarioStore.encodeProfiles(listOf(profile))
        val parsed = com.multiroute.data.ScenarioStore.parseProfiles(encoded).single()
        assertEquals(ScenarioVpnCondition.CONNECTED, parsed.vpnCondition)
        assertEquals(ScenarioVpnFilterMode.EXCLUDE, parsed.vpnFilterMode)
        assertEquals(setOf("com.tailscale.ipn"), parsed.vpnFilterPackages)
    }
}
