package com.multiroute.ui.main

import com.multiroute.automation.AutomationCommand
import com.multiroute.automation.AutomationProtocol
import com.multiroute.automation.ScenarioAction
import com.multiroute.automation.ParseCommandResult
import com.multiroute.automation.parseAutomationCommand
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.ScenarioTrigger
import com.multiroute.util.ScenarioEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationGeneratorLogicTest {
    private val sim1 = NetworkChannel(
        id = "sim_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        interfaceName = "rmnet_data3",
        transportType = "cellular",
        shortName = "SIM 1",
        ipAddress = null,
        subscriptionId = 11
    )
    private val sim2 = sim1.copy(
        id = "sim_fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
        interfaceName = "rmnet_data4",
        shortName = "SIM 2",
        subscriptionId = 22
    )
    private val restrictedSim = sim2.copy(id = "sim:restricted", cellularRestricted = true)
    private val vpn = NetworkChannel(
        id = "vpn:com.example.vpn",
        interfaceName = "tun0",
        transportType = "VPN",
        shortName = "VPN",
        ipAddress = null,
        isVpn = true
    )

    @Test
    fun hotspotOptionsUseSubscriptionTargetsForMultipleSimsAndKeepStableVpnId() {
        val options = buildAutomationHotspotUpstreamOptions(
            listOf(sim1, sim2, restrictedSim, vpn),
            supportsCellularData = true
        )

        assertEquals(listOf("default", "sub:11", "sub:22", "vpn:com.example.vpn"), options.map { it.target })
        val simCommand = parseAutomationCommand(
            AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM,
            mapOf(AutomationProtocol.KEY_TARGET to options[1].target)
        )
        assertTrue(simCommand is ParseCommandResult.Valid)
        assertEquals(
            AutomationCommand.SetHotspotUpstream("sub:11", null),
            (simCommand as ParseCommandResult.Valid).command
        )
    }

    @Test
    fun singleUsableSimUsesGenericCellularAndWifiOnlyDevicesHaveNoStandbySim() {
        assertEquals(listOf("default", "cellular"), buildAutomationHotspotUpstreamOptions(
            listOf(sim1, restrictedSim), supportsCellularData = true
        ).map { it.target })
        assertEquals(listOf("default"), buildAutomationHotspotUpstreamOptions(emptyList(), false).map { it.target })
    }

    @Test
    fun invalidHotspotSelectionFallsBackToDefaultAndParses() {
        val options = buildAutomationHotspotUpstreamOptions(listOf(sim1, vpn), supportsCellularData = true)
        val target = resolveAutomationHotspotTarget("sim:removed", options)

        assertEquals("default", target)
        assertTrue(
            parseAutomationCommand(
                AutomationProtocol.CMD_SET_HOTSPOT_UPSTREAM,
                mapOf(AutomationProtocol.KEY_TARGET to target)
            ) is ParseCommandResult.Valid
        )
    }

    @Test
    fun scenarioSelectionUsesIdAndInvalidSelectionDoesNotChooseAnotherProfile() {
        val first = ScenarioProfile("id-one", "Same name", trigger = ScenarioTrigger.Manual)
        val second = ScenarioProfile("id-two", "Same name", trigger = ScenarioTrigger.Manual)
        val profiles = listOf(first, second)

        assertEquals(second, resolveAutomationScenarioProfile("id-two", profiles))
        assertNull(resolveAutomationScenarioProfile("removed", profiles))
        assertEquals("Same name · id-one", automationScenarioOptionLabel(first, profiles))

        val parsed = parseAutomationCommand(
            AutomationProtocol.CMD_SET_SCENARIO,
            automationScenarioParams("manual", "replace", resolveAutomationScenarioProfile(second.id, profiles), first.name)
        )
        assertEquals(
            AutomationCommand.SetScenario(
                ScenarioEngine.SelectionMode.MANUAL,
                second.id,
                null,
                ScenarioAction.REPLACE
            ),
            (parsed as ParseCommandResult.Valid).command
        )
    }
}
