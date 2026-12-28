package com.multiroute.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The pure part of the configuration export/import: what counts as a routable assignment, and the names the
 * exported files get. The JSON plumbing itself is exercised on device.
 */
class ConfigTransferTest {

    @Test
    fun testNormalizeAssignmentsKeepsOnlyRoutableEntries() {
        val raw = mapOf(
            "com.example.app" to "wlan1",
            "com.example.clone@999" to "wlan0",
            "" to "wlan1",                                  // no rule key
            "com.example.nochannel" to "",                  // no channel
            "com.example.forcedefault" to "default",        // not an assignment
            "not a package!" to "wlan1",                    // invalid package
            "com.example.oddchannel" to "this-name-is-too-long" // not a plausible interface
        )
        val normalized = ConfigTransfer.normalizeAssignments(raw)
        assertEquals(setOf("com.example.app", "com.example.clone@999"), normalized.keys)
        assertEquals("wlan1", normalized["com.example.app"])
        assertEquals("wlan0", normalized["com.example.clone@999"])
    }

    @Test
    fun testNormalizeAssignmentsOnEmptyInput() {
        assertTrue(ConfigTransfer.normalizeAssignments(emptyMap()).isEmpty())
    }

    @Test
    fun testExportFileNameAndPath() {
        val name = ConfigTransfer.exportFileName(1_700_000_000_000L)
        assertTrue("unexpected name: $name", Regex("^MultiRoute-config-\\d{8}-\\d{6}\\.json$").matches(name))
        assertEquals("${ConfigTransfer.EXPORT_DIR}/$name", ConfigTransfer.exportPath(1_700_000_000_000L))
        assertTrue(ConfigTransfer.EXPORT_DIR.startsWith("/sdcard/"))
    }

    @Test
    fun testTimestampShape() {
        assertTrue(Regex("^\\d{8}-\\d{6}$").matches(ConfigTransfer.timestamp(1_700_000_000_000L)))
    }

    private fun document(version: Int = 2) = JSONObject().put("format", ConfigTransfer.FORMAT).put("version", version)
    private fun profile(id: String) = JSONObject().put("id", id).put("name", id)
        .put("trigger", JSONObject().put("kind", "manual")).put("overrides", JSONObject())

    @Test
    fun settingsAndUidCachesAreNeverAssignments() {
        val raw = mapOf("dual_wifi_last_pass" to "wlan0", "dual_wifi_last_ssid" to "wlan1",
            "dual_wifi_scheme" to "auto", "uid_10267" to "wlan0", "theme_mode" to "dark", "com.example.app" to "wlan0")
        assertEquals(mapOf("com.example.app" to "wlan0"), ConfigTransfer.normalizeAssignments(raw))
        assertFalse(RouteConfigProvider.isValidRuleKey("com..app"))
        assertFalse(RouteConfigProvider.isValidRuleKey("com.app@1000"))
        assertTrue(RouteConfigProvider.isValidRuleKey("com.app@999"))
    }

    @Test
    fun v2RetainsAutomaticModeAndAllManualSelections() {
        val plans = org.json.JSONArray().put(profile("a")).put(profile("b"))
        val root = document().put("scenarios", JSONObject().put("profiles", plans).put("mode", "auto")
            .put("manualIds", org.json.JSONArray(listOf("a", "b"))))
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals("auto", parsed.mode)
        assertEquals(setOf("a", "b"), parsed.manualIds)
        assertEquals(setOf(ConfigTransfer.Section.SCENARIOS), parsed.sections)
    }

    @Test
    fun v1SinglePinMigratesToManualMode() {
        val root = document(1).put("assignments", JSONObject())
            .put("scenarios", org.json.JSONArray().put(profile("a")))
            .put("settings", JSONObject().put("manualScenarioId", "a"))
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals("manual", parsed.mode)
        assertEquals(setOf("a"), parsed.manualIds)
        assertFalse(ConfigTransfer.Section.APPEARANCE in parsed.sections)
        assertFalse(ConfigTransfer.Section.DUAL_WIFI in parsed.sections)
    }

    @Test
    fun v1EmptyOrDeletedPinMigratesToAutomatic() {
        for (id in listOf("", "deleted")) {
            val root = document(1).put("scenarios", org.json.JSONArray())
                .put("settings", JSONObject().put("manualScenarioId", id))
            val parsed = ConfigTransfer.parse(root.toString())!!
            assertEquals("auto", parsed.mode)
            assertTrue(parsed.manualIds.isEmpty())
        }
    }

    @Test
    fun invalidTypesAndFutureVersionsRejectWholeDocument() {
        val bad = listOf(
            document().put("assignments", "wrong"),
            document().put("assignments", JSONObject().put("com.app", 123)),
            document().put("settings", JSONObject().put("autoFailoverEnabled", "false")),
            document().put("settings", JSONObject().put("failoverHoldOffSeconds", 0)),
            document().put("settings", JSONObject().put("failoverHoldOffSeconds", 1.5)),
            document(999).put("assignments", JSONObject()), document(),
            document().put("appearance", JSONObject().put("themeMode", "dark"))
        )
        bad.forEach { assertNull(it.toString(), ConfigTransfer.parse(it.toString())) }
    }

    @Test
    fun invalidScenarioDoesNotBecomeAnEmptyReplacement() {
        val duplicate = org.json.JSONArray().put(profile("a")).put(profile("a"))
        val unknownTrigger = org.json.JSONArray().put(profile("a").put("trigger", JSONObject().put("kind", "new-kind")))
        for (plans in listOf(duplicate, unknownTrigger)) {
            val root = document().put("scenarios", JSONObject().put("profiles", plans)
                .put("mode", "auto").put("manualIds", org.json.JSONArray()))
            assertNull(ConfigTransfer.parse(root.toString()))
        }
    }

    @Test
    fun missingSelectionIsRejectedInsteadOfSilentlyLosingIt() {
        val root = document().put("scenarios", JSONObject().put("profiles", org.json.JSONArray())
            .put("mode", "manual").put("manualIds", org.json.JSONArray(listOf("missing"))))
        assertNull(ConfigTransfer.parse(root.toString()))
    }

    @Test
    fun legacySettingsAreIgnoredEvenWhenTheirValuesLookLikeInterfaces() {
        val parsed = ConfigTransfer.parse(document(1).put("assignments", JSONObject()
            .put("dual_wifi_last_pass", "wlan0").put("com.app", "wlan1")).toString())!!
        assertEquals(mapOf("com.app" to "wlan1"), parsed.assignments)
        assertEquals(1, parsed.ignored)
    }

    @Test
    fun legacyAppearanceReplacesBothColorPreferencesDuringMerge() {
        val custom = 0xFF009688.toInt()
        for ((previous, dynamic, expected) in listOf(
            Triple(custom, true, 0),
            Triple(0, false, com.multiroute.theme.DEFAULT_STATIC_SEED_ARGB)
        )) {
            val appearance = JSONObject().put("themeMode", "system").put("dynamicColor", dynamic)
                .put("language", "").put("predictiveBack", true)
            val parsed = ConfigTransfer.parse(document(3).put("appearance", appearance).toString())!!
            val current = mutableMapOf<String, Any>(
                RouteConfigProvider.KEY_THEME_KEY_COLOR to previous,
                RouteConfigProvider.KEY_DYNAMIC_COLOR to (previous == 0),
                RouteConfigProvider.KEY_THEME_PALETTE_STYLE to "Vibrant"
            )
            current.putAll(parsed.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE))
            assertEquals(expected, current[RouteConfigProvider.KEY_THEME_KEY_COLOR])
            assertEquals(dynamic, current[RouteConfigProvider.KEY_DYNAMIC_COLOR])
            assertEquals("Vibrant", current[RouteConfigProvider.KEY_THEME_PALETTE_STYLE])
        }
    }

    @Test
    fun explicitSeedTakesPrecedenceAndMalformedColorIsRejected() {
        val appearance = JSONObject().put("themeMode", "system").put("language", "")
        for (seed in listOf(0, 0xFF009688.toInt())) {
            appearance.put("keyColor", seed).put("dynamicColor", seed != 0)
            val parsed = ConfigTransfer.parse(document(3).put("appearance", appearance).toString())!!
            val settings = parsed.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)
            assertEquals(seed, settings[RouteConfigProvider.KEY_THEME_KEY_COLOR])
            assertEquals(seed == 0, settings[RouteConfigProvider.KEY_DYNAMIC_COLOR])
        }
        for (invalid in listOf(JSONObject.NULL, "0", 1.5, Long.MAX_VALUE)) {
            appearance.put("keyColor", invalid)
            assertNull(ConfigTransfer.parse(document(3).put("appearance", appearance).toString()))
        }
    }

    @Test
    fun partialAppearanceHasNoImplicitRoutingSections() {
        val parsed = ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("dynamicColor", false).put("language", "en")).toString())!!
        assertEquals(setOf(ConfigTransfer.Section.APPEARANCE), parsed.sections)
        assertEquals("dark", parsed.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)[RouteConfigProvider.KEY_THEME_MODE])

        val withPredictiveBack = ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "light").put("dynamicColor", true)
            .put("predictiveBack", false).put("language", "zh-CN")).toString())!!
        assertEquals(
            false,
            withPredictiveBack.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)[RouteConfigProvider.KEY_PREDICTIVE_BACK]
        )

        val extended = ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "amoled").put("dynamicColor", false)
            .put("keyColor", 0xFF009688.toInt())
            .put("paletteStyle", "Vibrant")
            .put("colorSpec", "SPEC_2021")
            .put("bottomBarStyle", "floating_capsule")
            .put("predictiveBack", true).put("language", "en")).toString())!!
        val extSettings = extended.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)
        assertEquals("dark", extSettings[RouteConfigProvider.KEY_THEME_MODE])
        assertEquals(true, extSettings[RouteConfigProvider.KEY_THEME_AMOLED])
        assertEquals(0xFF009688.toInt(), extSettings[RouteConfigProvider.KEY_THEME_KEY_COLOR])
        assertEquals("Vibrant", extSettings[RouteConfigProvider.KEY_THEME_PALETTE_STYLE])
        assertEquals("SPEC_2021", extSettings[RouteConfigProvider.KEY_THEME_COLOR_SPEC])
        assertEquals("floating_capsule", extSettings[RouteConfigProvider.KEY_THEME_BOTTOM_BAR_STYLE])

        val expandingBar = ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("dynamicColor", true)
            .put("bottomBarStyle", "floating_expanding")
            .put("bottomBarSwipe", false).put("language", "zh-CN")).toString())!!
        val expSettings = expandingBar.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)
        assertEquals("floating_expanding", expSettings[RouteConfigProvider.KEY_THEME_BOTTOM_BAR_STYLE])
        assertEquals(false, expSettings[RouteConfigProvider.KEY_THEME_BOTTOM_BAR_SWIPE])

        val explicitAmoled = ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("amoled", true)
            .put("dynamicColor", true).put("language", "zh-CN")).toString())!!
        val amoledSettings = explicitAmoled.rulesSettings.getValue(ConfigTransfer.Section.APPEARANCE)
        assertEquals("dark", amoledSettings[RouteConfigProvider.KEY_THEME_MODE])
        assertEquals(true, amoledSettings[RouteConfigProvider.KEY_THEME_AMOLED])

        assertNull(ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("dynamicColor", true)
            .put("paletteStyle", "Bogus").put("language", "en")).toString()))
        assertNull(ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("dynamicColor", true)
            .put("colorSpec", "SPEC_9999").put("language", "en")).toString()))
        assertNull(ConfigTransfer.parse(document().put("appearance", JSONObject()
            .put("themeMode", "dark").put("dynamicColor", true)
            .put("bottomBarStyle", "bogus_bar").put("language", "en")).toString()))
    }

    @Test
    fun unsafeHotspotTargetsAndUrlCredentialsAreRejected() {
        assertNull(ConfigTransfer.parse(document().put("hotspot", JSONObject().put("upstream", "wlan0;id")).toString()))
        assertNull(ConfigTransfer.parse(document().put("testServer", JSONObject()
            .put("presetId", "custom").put("customUrl", "https://user:secret@example.com/ip")).toString()))
        assertNull(ConfigTransfer.parse(document().put("testServer", JSONObject()
            .put("presetId", "ipip").put("customUrl", "")
            .put("vpnPresetId", "custom").put("vpnCustomUrl", "https://user:secret@example.com/vpn")).toString()))

        val validVpnServer = ConfigTransfer.parse(document().put("testServer", JSONObject()
            .put("presetId", "ipip").put("customUrl", "")
            .put("vpnPresetId", "cloudflare").put("vpnCustomUrl", "")).toString())!!
        assertEquals(
            "cloudflare",
            validVpnServer.testServer[TestServerManager.KEY_VPN_PRESET_ID]
        )
    }

    @Test
    fun hotspotIpModeRoundTripsDefaultsAndRejectsInvalidValues() {
        fun hotspotDoc(settings: JSONObject) = document().put(
            "hotspot",
            JSONObject()
                .put("upstream", "default")
                .put("settings", settings)
        )
        fun baseSettings() = JSONObject()
            .put("vpnShareTarget", "")
            .put("clientStatsEnabled", false)
            .put("fixedTtlEnabled", false)
            .put("fixedTtlValue", 64)

        val legacy = ConfigTransfer.parse(hotspotDoc(baseSettings()).toString())!!
        assertEquals(com.multiroute.hotspot.HotspotIpMode.DUAL_STACK, legacy.hotspotSettings?.ipMode)

        val v4Only = ConfigTransfer.parse(hotspotDoc(baseSettings().put("ipMode", "ipv4_only")).toString())!!
        assertEquals(com.multiroute.hotspot.HotspotIpMode.IPV4_ONLY, v4Only.hotspotSettings?.ipMode)

        val v6Only = ConfigTransfer.parse(hotspotDoc(baseSettings().put("ipMode", "ipv6_only")).toString())!!
        assertEquals(com.multiroute.hotspot.HotspotIpMode.IPV6_ONLY, v6Only.hotspotSettings?.ipMode)

        assertNull(ConfigTransfer.parse(hotspotDoc(baseSettings().put("ipMode", "ipv9_only")).toString()))
    }

    @Test
    fun deviceSpecificSchemeCannotCrossManufacturers() {
        assertTrue(ConfigTransfer.isSchemeCompatible("auto", "Xiaomi", "Google"))
        assertFalse(ConfigTransfer.isSchemeCompatible("xiaomi_slave", "Xiaomi", "Google"))
        assertFalse(ConfigTransfer.isSchemeCompatible("xiaomi_slave", "Google", "Google"))
        assertTrue(ConfigTransfer.isSchemeCompatible("xiaomi_slave", "Xiaomi", "Xiaomi"))
        assertFalse(ConfigTransfer.isSchemeCompatible("xiaomi_slave", "Xiaomi", "Xiaomi", destinationHasSlaveWifi = false))
    }

    @Test
    fun scenarioBypassBaseRulesRoundTripsAndRejectsNonBoolean() {
        val bypassProfile = profile("home").put("bypassBaseRules", true)
        val root = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(bypassProfile))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals(1, parsed.profiles.size)
        assertTrue(parsed.profiles.single().bypassBaseRules)

        val invalidProfile = profile("home").put("bypassBaseRules", "yes")
        val badRoot = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(invalidProfile))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        assertNull(ConfigTransfer.parse(badRoot.toString()))
    }

    @Test
    fun disabledScenarioModeAndRoutingPausedRoundTrip() {
        val root = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(profile("a")))
                .put("mode", "disabled")
                .put("manualIds", org.json.JSONArray())
                .put("routingPaused", true)
        )
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals("disabled", parsed.mode)
        assertEquals(true, parsed.routingPaused)
    }

    @Test
    fun scenarioVpnConditionRoundTripsAndRejectsInvalidValues() {
        val connectedProfile = profile("cell_vpn").put("vpnCondition", "connected")
        val disconnectedProfile = profile("home_novpn").put("vpnCondition", "disconnected")
        val root = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(connectedProfile).put(disconnectedProfile))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals(
            com.multiroute.model.ScenarioVpnCondition.CONNECTED,
            parsed.profiles[0].vpnCondition
        )
        assertEquals(
            com.multiroute.model.ScenarioVpnCondition.DISCONNECTED,
            parsed.profiles[1].vpnCondition
        )

        val invalidProfile = profile("bad").put("vpnCondition", "always")
        val badRoot = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(invalidProfile))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        assertNull(ConfigTransfer.parse(badRoot.toString()))

        val filteredProfile = profile("exclude_ts")
            .put("vpnCondition", "connected")
            .put("vpnFilterMode", "exclude")
            .put("vpnFilterPackages", org.json.JSONArray().put("com.tailscale.ipn"))
        val filteredRoot = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(filteredProfile))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        val parsedFiltered = ConfigTransfer.parse(filteredRoot.toString())!!
        assertEquals(
            com.multiroute.model.ScenarioVpnFilterMode.EXCLUDE,
            parsedFiltered.profiles.single().vpnFilterMode
        )
        assertEquals(setOf("com.tailscale.ipn"), parsedFiltered.profiles.single().vpnFilterPackages)

        // Quick policy targets (policy:block / policy:wifi_only / policy:vpn_only) must round-trip in assignments and overrides.
        val policyDoc = document()
            .put("assignments", JSONObject()
                .put("com.example.block", com.multiroute.model.CHANNEL_BLOCK)
                .put("com.example.wifi", com.multiroute.model.CHANNEL_WIFI_ONLY)
                .put("com.example.vpn", com.multiroute.model.CHANNEL_VPN_ONLY))
            .put("scenarios", JSONObject()
                .put("profiles", org.json.JSONArray().put(
                    profile("pol").put("overrides", JSONObject()
                        .put("com.example.block", com.multiroute.model.CHANNEL_BLOCK)
                        .put("com.example.wifi", com.multiroute.model.CHANNEL_WIFI_ONLY)
                        .put("com.example.vpn", com.multiroute.model.CHANNEL_VPN_ONLY))
                ))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray()))
        assertTrue(ConfigTransfer.parse(policyDoc.toString())!!.routesUnderBlock.isEmpty())
        policyDoc.put("routesUnderBlock", JSONObject()
            .put("com.example.block", "wlan1")
            .put("com.example.wifi", "wlan0"))
        val parsedPolicy = ConfigTransfer.parse(policyDoc.toString())!!
        assertEquals(mapOf("com.example.block" to "wlan1"), parsedPolicy.routesUnderBlock)
        assertEquals(com.multiroute.model.CHANNEL_BLOCK, parsedPolicy.assignments["com.example.block"])
        assertEquals(com.multiroute.model.CHANNEL_WIFI_ONLY, parsedPolicy.assignments["com.example.wifi"])
        assertEquals(com.multiroute.model.CHANNEL_VPN_ONLY, parsedPolicy.assignments["com.example.vpn"])
        assertEquals(com.multiroute.model.CHANNEL_BLOCK, parsedPolicy.profiles.single().overrides["com.example.block"])
        assertEquals(com.multiroute.model.CHANNEL_WIFI_ONLY, parsedPolicy.profiles.single().overrides["com.example.wifi"])
        assertEquals(com.multiroute.model.CHANNEL_VPN_ONLY, parsedPolicy.profiles.single().overrides["com.example.vpn"])

        val badModeRoot = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(profile("badm").put("vpnFilterMode", "only")))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        assertNull(ConfigTransfer.parse(badModeRoot.toString()))

        val badPkgRoot = document().put(
            "scenarios",
            JSONObject()
                .put("profiles", org.json.JSONArray().put(
                    profile("badp").put("vpnFilterMode", "include")
                        .put("vpnFilterPackages", org.json.JSONArray().put("bad pkg;id"))
                ))
                .put("mode", "auto")
                .put("manualIds", org.json.JSONArray())
        )
        assertNull(ConfigTransfer.parse(badPkgRoot.toString()))
    }

    @Test
    fun hotspotSubscriptionTargetRoundTripsValidation() {
        val root = document().put("hotspot", JSONObject().put("upstream", "sub:3"))
        val parsed = ConfigTransfer.parse(root.toString())!!
        assertEquals("sub:3", parsed.hotspot)
    }

    @Test
    fun secondaryCellularAutoStartSettingsRoundTripAndValidate() {
        val valid = document().put(
            "settings",
            JSONObject()
                .put("secondaryCellularAutoStart", true)
                .put("secondaryCellularPreferredMode", 1)
                .put("failoverProbeUrl", com.multiroute.util.CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP)
        )
        val parsed = ConfigTransfer.parse(valid.toString())!!
        val settings = parsed.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)
        assertEquals(true, settings[RouteConfigProvider.KEY_SECONDARY_CELLULAR_AUTO_START])
        assertEquals(1, settings[RouteConfigProvider.KEY_SECONDARY_CELLULAR_PREFERRED_MODE])
        assertEquals(
            com.multiroute.util.CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP,
            settings[RouteConfigProvider.KEY_FAILOVER_PROBE_URL]
        )

        val autoMode = document().put(
            "settings",
            JSONObject().put("secondaryCellularPreferredMode", 3)
        )
        val parsedAuto = ConfigTransfer.parse(autoMode.toString())!!
        assertEquals(
            3,
            parsedAuto.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)[RouteConfigProvider.KEY_SECONDARY_CELLULAR_PREFERRED_MODE]
        )

        val badMode = document().put(
            "settings",
            JSONObject().put("secondaryCellularPreferredMode", 4)
        )
        assertNull(ConfigTransfer.parse(badMode.toString()))

        val badFlag = document().put(
            "settings",
            JSONObject().put("secondaryCellularAutoStart", "yes")
        )
        assertNull(ConfigTransfer.parse(badFlag.toString()))
    }

    @Test
    fun channelBackupsAndHealthAutoProbeRoundTripAndRejectCycles() {
        assertFalse(RouteConfigProvider.isValidRuleKey(RouteConfigProvider.KEY_CHANNEL_BACKUP_MAP))
        assertFalse(RouteConfigProvider.isValidRuleKey(RouteConfigProvider.KEY_CHANNEL_HEALTH_AUTO_PROBE))

        val simTarget = "sim_" + "a".repeat(64)
        val valid = document().put(
            "settings",
            JSONObject()
                .put("channelHealthAutoProbe", true)
                .put("channelBackups", JSONObject().put("wlan1", "wlan0").put("wlan0", simTarget))
        )
        val parsed = ConfigTransfer.parse(valid.toString())!!
        val settings = parsed.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)
        assertEquals(true, settings[RouteConfigProvider.KEY_CHANNEL_HEALTH_AUTO_PROBE])
        assertEquals(
            mapOf("wlan1" to "wlan0", "wlan0" to simTarget),
            RouteConfigProvider.parseChannelBackupMapJson(settings[RouteConfigProvider.KEY_CHANNEL_BACKUP_MAP] as String)
        )

        val blockDoc = document().put(
            "settings",
            JSONObject().put(
                "channelBackups",
                JSONObject().put(simTarget, com.multiroute.util.ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE)
            )
        )
        val parsedBlock = ConfigTransfer.parse(blockDoc.toString())!!
        assertEquals(
            mapOf(simTarget to com.multiroute.util.ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE),
            RouteConfigProvider.parseChannelBackupMapJson(
                parsedBlock.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)[RouteConfigProvider.KEY_CHANNEL_BACKUP_MAP] as String
            )
        )

        val invalidBlockAsSource = document().put(
            "settings",
            JSONObject().put(
                "channelBackups",
                JSONObject().put(com.multiroute.util.ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE, "wlan0")
            )
        )
        assertNull(ConfigTransfer.parse(invalidBlockAsSource.toString()))

        val cyclic = document().put(
            "settings",
            JSONObject().put("channelBackups", JSONObject().put("wlan1", "wlan0").put("wlan0", "wlan1"))
        )
        assertNull(ConfigTransfer.parse(cyclic.toString()))

        val selfLoop = document().put(
            "settings",
            JSONObject().put("channelBackups", JSONObject().put("wlan1", "wlan1"))
        )
        assertNull(ConfigTransfer.parse(selfLoop.toString()))

        val badAutoProbe = document().put(
            "settings",
            JSONObject().put("channelHealthAutoProbe", "yes")
        )
        assertNull(ConfigTransfer.parse(badAutoProbe.toString()))

        assertFalse(RouteConfigProvider.isValidRuleKey(RouteConfigProvider.KEY_FAILOVER_PROBE_URL))
        val customProbeDoc = document().put(
            "settings",
            JSONObject().put("failoverProbeUrl", " https://cp.cloudflare.com/generate_204 ")
        )
        val parsedProbe = ConfigTransfer.parse(customProbeDoc.toString())!!
        assertEquals(
            "https://cp.cloudflare.com/generate_204",
            parsedProbe.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)[RouteConfigProvider.KEY_FAILOVER_PROBE_URL]
        )
        val blankProbeDoc = document().put(
            "settings",
            JSONObject().put("failoverProbeUrl", "")
        )
        assertEquals(
            "",
            ConfigTransfer.parse(blankProbeDoc.toString())!!
                .rulesSettings.getValue(ConfigTransfer.Section.ROUTING)[RouteConfigProvider.KEY_FAILOVER_PROBE_URL]
        )
        val invalidProbeDoc = document().put(
            "settings",
            JSONObject().put("failoverProbeUrl", "ftp://example.com/204")
        )
        assertNull(ConfigTransfer.parse(invalidProbeDoc.toString()))
    }

    @Test
    fun hotspotSettingsAndClientPoliciesAreParsedAndValidated() {
        val valid = document(3).put(
            "hotspot",
            JSONObject()
                .put("upstream", "default")
                .put(
                    "settings",
                    JSONObject()
                        .put("vpnShareTarget", "tun0")
                        .put("vpnKillSwitchEnabled", true)
                        .put("clientStatsEnabled", true)
                        .put("fixedTtlEnabled", false)
                        .put("fixedTtlValue", 64)
                        .put("clientIsolationEnabled", true)
                )
                .put(
                    "clientPolicies",
                    JSONObject().put(
                        "AA:BB:CC:DD:EE:FF",
                        JSONObject()
                            .put("blocked", false)
                            .put("routeTarget", "wlan0")
                            .put("alias", "Work Laptop")
                    )
                )
        )
        val parsed = ConfigTransfer.parse(valid.toString())!!
        assertEquals(setOf(ConfigTransfer.Section.HOTSPOT), parsed.sections)
        assertEquals("tun0", parsed.hotspotSettings?.vpnShareTarget)
        assertTrue(parsed.hotspotSettings?.vpnKillSwitchEnabled == true)
        assertTrue(parsed.hotspotSettings?.clientStatsEnabled == true)
        assertTrue(parsed.hotspotSettings?.clientIsolationEnabled == true)
        val policy = parsed.hotspotClientPolicies?.get("aa:bb:cc:dd:ee:ff")
        assertEquals("wlan0", policy?.routeTarget)
        assertEquals("Work Laptop", policy?.alias)

        // Legacy v2/v3 hotspot object with only upstream still works
        val legacyHotspot = document(2).put("hotspot", JSONObject().put("upstream", "wlan1"))
        val parsedLegacy = ConfigTransfer.parse(legacyHotspot.toString())!!
        assertEquals("wlan1", parsedLegacy.hotspot)
        assertNull(parsedLegacy.hotspotSettings)
        assertNull(parsedLegacy.hotspotClientPolicies)

        // Malformed MAC or TTL must be rejected
        val badMac = document(3).put(
            "hotspot",
            JSONObject()
                .put("upstream", "default")
                .put("clientPolicies", JSONObject().put("not-a-mac", JSONObject().put("blocked", true).put("routeTarget", "default").put("alias", "")))
        )
        assertNull(ConfigTransfer.parse(badMac.toString()))
    }

    @Test
    fun parseHandlesMultiVpnCidrPassthroughPackages() {
        val doc = document(3).put(
            "settings",
            JSONObject()
                .put("multiVpnEnabled", true)
                .put("multiVpnSecondaryPackages", JSONArray(listOf("com.tailscale.ipn")))
                .put("multiVpnCidrPassthroughPackages", JSONArray(listOf("com.tailscale.ipn", "bad pkg!")))
                .put("multiVpnCidrHotspotPackages", JSONArray(listOf("com.tailscale.ipn")))
                .put(
                    "multiVpnCidrOverrides",
                    JSONObject().put(
                        "com.tailscale.ipn",
                        JSONObject()
                            .put("extra", JSONArray(listOf("100.64.0.0/10")))
                            .put("exclude", JSONArray(listOf("192.168.1.0/24", "0.0.0.0/0")))
                    )
                )
        )
        val parsed = ConfigTransfer.parse(doc.toString())!!
        val routingSettings = parsed.rulesSettings[ConfigTransfer.Section.ROUTING]!!
        @Suppress("UNCHECKED_CAST")
        val cidrPkgs = routingSettings[RouteConfigProvider.KEY_MULTI_VPN_CIDR_PASSTHROUGH_PACKAGES] as Set<String>
        assertEquals(setOf("com.tailscale.ipn"), cidrPkgs)
        @Suppress("UNCHECKED_CAST")
        val hotspotPkgs = routingSettings[RouteConfigProvider.KEY_MULTI_VPN_CIDR_HOTSPOT_PACKAGES] as Set<String>
        assertEquals(setOf("com.tailscale.ipn"), hotspotPkgs)
        val overridesJson = routingSettings[RouteConfigProvider.KEY_MULTI_VPN_CIDR_OVERRIDES] as String
        val decodedOverrides = RouteConfigProvider.parseMultiVpnCidrOverridesJson(overridesJson)
        assertEquals(listOf("100.64.0.0/10"), decodedOverrides["com.tailscale.ipn"]?.extraCidrs)
        assertEquals(listOf("192.168.1.0/24"), decodedOverrides["com.tailscale.ipn"]?.excludeCidrs)
    }

    @Test
    fun persistentVpnTargetsRoundTripInRulesHotspotShareAndClientPolicies() {
        val vpnTarget = "vpn:com.tailscale.ipn"
        val doc = document()
            .put("assignments", JSONObject().put("com.example.app", vpnTarget))
            .put(
                "hotspot",
                JSONObject()
                    .put("upstream", "default")
                    .put(
                        "settings",
                        JSONObject()
                            .put("vpnShareTarget", vpnTarget)
                            .put("vpnKillSwitchEnabled", true)
                            .put("clientStatsEnabled", true)
                            .put("fixedTtlEnabled", false)
                            .put("fixedTtlValue", 64)
                            .put("clientIsolationEnabled", false)
                    )
                    .put(
                        "clientPolicies",
                        JSONObject().put(
                            "aa:bb:cc:dd:ee:ff",
                            JSONObject()
                                .put("blocked", false)
                                .put("routeTarget", vpnTarget)
                                .put("alias", "Desk")
                        )
                    )
            )
        val parsed = ConfigTransfer.parse(doc.toString())!!
        assertEquals(vpnTarget, parsed.assignments["com.example.app"])
        assertEquals(vpnTarget, parsed.hotspotSettings?.vpnShareTarget)
        assertEquals(vpnTarget, parsed.hotspotClientPolicies?.get("aa:bb:cc:dd:ee:ff")?.routeTarget)
    }

    @Test
    fun ipv6DisabledAppsRoundTripFiltersInvalidKeys() {
        val doc = document().put(
            "settings",
            JSONObject().put(
                "ipv6DisabledApps",
                JSONArray(listOf("com.example.app", "com.tencent.mm@999", "invalid key!", "com.app@1000"))
            )
        )
        val parsed = ConfigTransfer.parse(doc.toString())!!
        val routingSettings = parsed.rulesSettings[ConfigTransfer.Section.ROUTING]!!
        @Suppress("UNCHECKED_CAST")
        val keys = routingSettings[RouteConfigProvider.KEY_IPV6_DISABLED_RULE_KEYS] as Set<String>
        assertEquals(setOf("com.example.app", "com.tencent.mm@999"), keys)
    }

    @Test
    fun simTrafficQuotasAndTrafficBgSnapshotRoundTrip() {
        val doc = document().put(
            "settings",
            JSONObject()
                .put("trafficBgSnapshotEnabled", false)
                .put(
                    "simTrafficQuotas",
                    JSONObject().put(
                        "sim:sub:3",
                        JSONObject().put("startDay", 15).put("quotaMb", 30720).put("warnPct", 85)
                    )
                )
        )
        val parsed = ConfigTransfer.parse(doc.toString())!!
        val settings = parsed.rulesSettings.getValue(ConfigTransfer.Section.ROUTING)
        assertEquals(false, settings[RouteConfigProvider.KEY_TRAFFIC_BG_SNAPSHOT])
        val decodedQuotas = SimTrafficQuotaPolicy.decodeJson(
            settings[RouteConfigProvider.KEY_SIM_TRAFFIC_QUOTAS] as String
        )
        assertEquals(SimTrafficQuota(15, 30720L, 85), decodedQuotas["sim:sub:3"])
    }
}
