package com.multiroute.automation

import com.multiroute.adb.AdbMode
import com.multiroute.hotspot.TetherType
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.ScenarioTrigger
import com.multiroute.util.ScenarioEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationProtocolTest {

    @Test
    fun authorizeRequestRespectsMasterSwitchRootExemptAndBroadcastToken() {
        // Disabled rejects even root on provider and valid token on broadcast
        assertFalse(authorizeAutomationRequest(false, AutomationSource.PROVIDER, 0, true, true).allowed)
        assertEquals("disabled", authorizeAutomationRequest(false, AutomationSource.PROVIDER, 0, true, true).code)
        assertFalse(authorizeAutomationRequest(false, AutomationSource.BROADCAST, 0, true, true).allowed)

        // Provider exempts root (0) and shell (2000) only when allowed
        val rootOk = authorizeAutomationRequest(true, AutomationSource.PROVIDER, 0, true, false)
        assertTrue(rootOk.allowed && rootOk.usedRootExempt)
        val shellOk = authorizeAutomationRequest(true, AutomationSource.PROVIDER, 2000, true, false)
        assertTrue(shellOk.allowed && shellOk.usedRootExempt)
        assertFalse(authorizeAutomationRequest(true, AutomationSource.PROVIDER, 0, false, false).allowed)
        assertTrue(authorizeAutomationRequest(true, AutomationSource.PROVIDER, 0, false, true).allowed)
        assertFalse(authorizeAutomationRequest(true, AutomationSource.PROVIDER, 10200, true, false).allowed)
        assertTrue(authorizeAutomationRequest(true, AutomationSource.PROVIDER, 10200, true, true).allowed)

        // Broadcast never UID-exempts
        assertFalse(authorizeAutomationRequest(true, AutomationSource.BROADCAST, 0, true, false).allowed)
        assertEquals("invalid_token", authorizeAutomationRequest(true, AutomationSource.BROADCAST, 0, true, false).code)
        assertTrue(authorizeAutomationRequest(true, AutomationSource.BROADCAST, -1, false, true).allowed)
    }

    @Test
    fun parseCommandCoversAllTenCommandsAndAliases() {
        val pause = (parseAutomationCommand("set_pause", mapOf("paused" to "true")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetPause(true, false), pause)

        val toggle = (parseAutomationCommand("set_pause", mapOf("toggle" to "1")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetPause(null, true), toggle)

        assertTrue(parseAutomationCommand("set_pause", emptyMap()) is ParseCommandResult.Invalid)

        val block = (parseAutomationCommand("set_app_route", mapOf("package" to "com.example.app", "target" to "block")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetAppRoute("com.example.app", CHANNEL_BLOCK), block)
        assertEquals(
            AutomationCommand.SetAppRoute("com.example.app", CHANNEL_DEFAULT),
            (parseAutomationCommand("set_app_route", mapOf("package" to "com.example.app", "target" to "default")) as ParseCommandResult.Valid).command
        )
        assertEquals(
            AutomationCommand.SetAppBlock("com.example.app", true),
            (parseAutomationCommand("set_app_block", mapOf("package" to "com.example.app", "blocked" to "true")) as ParseCommandResult.Valid).command
        )
        assertEquals(
            AutomationCommand.SetAppBlock("com.example.app@999", false),
            (parseAutomationCommand("set_app_block", mapOf("rule_key" to "com.example.app@999", "blocked" to "off")) as ParseCommandResult.Valid).command
        )
        assertEquals("missing_param", (parseAutomationCommand("set_app_block", mapOf("blocked" to "true")) as ParseCommandResult.Invalid).code)
        assertEquals("invalid_param", (parseAutomationCommand("set_app_block", mapOf("package" to "com.example.app", "blocked" to "maybe")) as ParseCommandResult.Invalid).code)
        assertEquals(CHANNEL_WIFI_ONLY, normalizeRouteTarget("wifi_only"))
        assertEquals(CHANNEL_VPN_ONLY, normalizeRouteTarget("vpn-only"))
        assertEquals(CHANNEL_DEFAULT, normalizeRouteTarget("default"))

        val ipv6 = (parseAutomationCommand("set_app_ipv6", mapOf("rule_key" to "com.a@999", "disabled" to "on")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetAppIpv6("com.a@999", true), ipv6)

        assertEquals(AutomationCommand.SyncRules, (parseAutomationCommand("sync_rules", emptyMap()) as ParseCommandResult.Valid).command)

        val adb = (parseAutomationCommand("set_wireless_adb", mapOf("enabled" to "true", "mode" to "tcp", "port" to "5555")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetWirelessAdb(true, AdbMode.TCP, 5555), adb)
        assertTrue(parseAutomationCommand("set_wireless_adb", mapOf("enabled" to "true", "port" to "80")) is ParseCommandResult.Invalid)

        val hs = (parseAutomationCommand("set_hotspot", mapOf("enabled" to "true", "type" to "usb")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetHotspot(true, TetherType.USB), hs)

        val hsu = (parseAutomationCommand("set_hotspot_upstream", mapOf("target" to "vpn:com.follow.clash", "vpn_kill_switch" to "true")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.SetHotspotUpstream("vpn:com.follow.clash", true), hsu)

        assertEquals(AutomationCommand.GetStatus, (parseAutomationCommand("get_status", emptyMap()) as ParseCommandResult.Valid).command)
        assertEquals("unknown_command", (parseAutomationCommand("nope", emptyMap()) as ParseCommandResult.Invalid).code)
    }

    @Test
    fun resolveScenarioMutationHandlesReplaceAddRemoveToggleAndAmbiguousNames() {
        val profiles = listOf(
            ScenarioProfile(id = "p1", name = "Work", trigger = ScenarioTrigger.Manual, overrides = emptyMap()),
            ScenarioProfile(id = "p2", name = "Home", trigger = ScenarioTrigger.Manual, overrides = emptyMap()),
            ScenarioProfile(id = "p3", name = "Dup", trigger = ScenarioTrigger.Manual, overrides = emptyMap()),
            ScenarioProfile(id = "p4", name = "Dup", trigger = ScenarioTrigger.Manual, overrides = emptyMap())
        )

        val replaced = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.MANUAL,
            setOf("p2"),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, null, "Work", ScenarioAction.REPLACE)
        )
        assertTrue(replaced.ok)
        assertEquals(setOf("p1"), replaced.manualIds)

        val added = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.MANUAL,
            setOf("p1"),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, "p2", null, ScenarioAction.ADD)
        )
        assertEquals(setOf("p1", "p2"), added.manualIds)

        val removed = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.MANUAL,
            setOf("p1", "p2"),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, "p1", null, ScenarioAction.REMOVE)
        )
        assertEquals(setOf("p2"), removed.manualIds)

        val toggled = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.MANUAL,
            setOf("p2"),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, "p2", null, ScenarioAction.TOGGLE)
        )
        assertEquals(emptySet<String>(), toggled.manualIds)

        val ambiguous = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.AUTOMATIC,
            emptySet(),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, null, "Dup", ScenarioAction.REPLACE)
        )
        assertFalse(ambiguous.ok)
        assertEquals("ambiguous_scenario_name", ambiguous.code)

        val byId = resolveScenarioMutation(
            profiles,
            ScenarioEngine.SelectionMode.AUTOMATIC,
            emptySet(),
            AutomationCommand.SetScenario(ScenarioEngine.SelectionMode.MANUAL, "p3", "Dup", ScenarioAction.REPLACE)
        )
        assertTrue(byId.ok)
        assertEquals(setOf("p3"), byId.manualIds)
    }

    @Test
    fun templateBuilderFormatsShellAndTaskerSpecs() {
        val shellNoToken = AutomationTemplateBuilder.buildContentCallCommand(
            "set_app_route",
            mapOf("package" to "com.example.app", "target" to "block"),
            includeToken = false,
            token = "abc123"
        )
        assertTrue(shellNoToken.startsWith("content call --uri content://io.github.linoleic.multiroute.automation --method set_app_route"))
        assertTrue(shellNoToken.contains("--extra target:s:block"))
        assertFalse(shellNoToken.contains("token"))

        val shellWithToken = AutomationTemplateBuilder.buildContentCallCommand(
            "get_status",
            emptyMap(),
            includeToken = true,
            token = "abc123"
        )
        assertTrue(shellWithToken.contains("--extra token:s:abc123"))

        val tasker = AutomationTemplateBuilder.buildTaskerIntentSpec(
            "set_pause",
            mapOf("paused" to "true"),
            token = "abc123"
        )
        assertTrue(tasker.contains("Action: io.github.linoleic.multiroute.ACTION_AUTOMATION"))
        assertTrue(tasker.contains("Extra: cmd:set_pause"))
        assertTrue(tasker.contains("Extra: token:abc123"))
        assertTrue(tasker.contains("Extra: paused:true"))
    }

    @Test
    fun parseDeveloperCommandsAndSafetyGuards() {
        assertEquals(10, AutomationProtocol.TEMPLATE_COMMANDS.size)
        assertEquals(7, AutomationProtocol.DEV_COMMANDS.size)
        assertEquals(17, AutomationProtocol.ALL_COMMANDS.size)

        val expectedReadOnly = setOf(
            "get_status",
            "list_channels",
            "list_rules",
            "list_scenarios",
            "get_diagnostics",
            "probe_channel",
            "get_app_traffic"
        )
        assertEquals(7, AutomationProtocol.ALL_COMMANDS.count { AutomationProtocol.isReadOnlyCommand(it) })
        AutomationProtocol.ALL_COMMANDS.forEach { cmd ->
            assertEquals(cmd in expectedReadOnly, AutomationProtocol.isReadOnlyCommand(cmd))
        }

        val adbNoToken = AutomationTemplateBuilder.buildAdbShellCommand(
            "list_channels",
            emptyMap(),
            includeToken = false,
            token = "secret"
        )
        assertEquals(
            "adb shell su -c \"content call --uri content://io.github.linoleic.multiroute.automation --method list_channels\"",
            adbNoToken
        )
        val adbEscaped = AutomationTemplateBuilder.buildAdbShellCommand(
            "set_scenario",
            mapOf("name" to "Office \"A\" \$1"),
            includeToken = true,
            token = "tok123"
        )
        assertTrue(adbEscaped.startsWith("adb shell su -c \""))
        assertTrue(adbEscaped.endsWith("\""))
        assertTrue(adbEscaped.contains("--extra name:s:'Office \\\"A\\\" \\$1'"))
        assertTrue(adbEscaped.contains("--extra token:s:tok123"))

        assertEquals(
            AutomationCommand.ListChannels,
            (parseAutomationCommand("list_channels", emptyMap()) as ParseCommandResult.Valid).command
        )
        assertEquals(
            AutomationCommand.ListScenarios,
            (parseAutomationCommand("list_scenarios", emptyMap()) as ParseCommandResult.Valid).command
        )
        assertEquals(
            AutomationCommand.GetDiagnostics,
            (parseAutomationCommand("get_diagnostics", emptyMap()) as ParseCommandResult.Valid).command
        )

        val rulesDefault = (parseAutomationCommand("list_rules", emptyMap()) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ListRules(ruleKey = null, includeEffective = true), rulesDefault)
        val rulesFiltered = (parseAutomationCommand(
            "list_rules",
            mapOf("package" to "com.example.app", "effective" to "false")
        ) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ListRules(ruleKey = "com.example.app", includeEffective = false), rulesFiltered)
        assertEquals(
            "invalid_param",
            (parseAutomationCommand("list_rules", mapOf("effective" to "maybe")) as ParseCommandResult.Invalid).code
        )

        val probeAll = (parseAutomationCommand("probe_channel", emptyMap()) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ProbeChannel(target = null), probeAll)
        val probeOne = (parseAutomationCommand("probe_channel", mapOf("target" to "wlan0")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ProbeChannel(target = "wlan0"), probeOne)

        val resetPkg = (parseAutomationCommand("reset_app", mapOf("package" to "com.example.app")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ResetApp(ruleKey = "com.example.app", resetAll = false), resetPkg)
        val resetClone = (parseAutomationCommand("reset_app", mapOf("rule_key" to "com.example.app@999")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ResetApp(ruleKey = "com.example.app@999", resetAll = false), resetClone)
        assertEquals(
            "missing_param",
            (parseAutomationCommand("reset_app", emptyMap()) as ParseCommandResult.Invalid).code
        )
        assertEquals(
            "confirm_required",
            (parseAutomationCommand("reset_app", mapOf("all" to "true")) as ParseCommandResult.Invalid).code
        )
        assertEquals(
            "confirm_required",
            (parseAutomationCommand("reset_app", mapOf("all" to "true", "confirm" to "false")) as ParseCommandResult.Invalid).code
        )
        assertEquals(
            "invalid_param",
            (parseAutomationCommand("reset_app", mapOf("all" to "notbool")) as ParseCommandResult.Invalid).code
        )
        val resetAll = (parseAutomationCommand("reset_app", mapOf("all" to "true", "confirm" to "true")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.ResetApp(ruleKey = null, resetAll = true), resetAll)

        val trafficPkg = (parseAutomationCommand("get_app_traffic", mapOf("package" to "com.example.app")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.GetAppTraffic("com.example.app"), trafficPkg)
        val trafficClone = (parseAutomationCommand("get_app_traffic", mapOf("rule_key" to "com.example.app@999")) as ParseCommandResult.Valid).command
        assertEquals(AutomationCommand.GetAppTraffic("com.example.app@999"), trafficClone)
        assertEquals(
            "missing_param",
            (parseAutomationCommand("get_app_traffic", emptyMap()) as ParseCommandResult.Invalid).code
        )
    }
}
