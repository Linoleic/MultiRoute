package com.multiroute.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import com.multiroute.cellular.CellularTargets
import com.multiroute.hotspot.HotspotClientParser
import com.multiroute.hotspot.HotspotClientPolicy
import com.multiroute.hotspot.HotspotPolicyStore
import com.multiroute.hotspot.HotspotSettings
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.TestServerConfig
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnTargets
import com.multiroute.wifi.DualWifiManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

/** Portable user settings. Passwords, UID caches and runtime system state are never serialized. */
object ConfigTransfer {
    const val FORMAT = "multiroute-config"
    const val VERSION = 3
    const val EXPORT_DIR = "/sdcard/Download"
    private const val HOTSPOT_KEY = "multiroute_hotspot_upstream"

    enum class Section(val key: String) {
        ASSIGNMENTS("assignments"), SCENARIOS("scenarios"), ROUTING("settings"),
        DUAL_WIFI("dualWifi"), HOTSPOT("hotspot"), APPEARANCE("appearance"), TEST_SERVER("testServer")
    }
    data class Document(
        val sections: Set<Section>, val assignments: Map<String, String> = emptyMap(),
        val profiles: List<ScenarioProfile> = emptyList(), val mode: String? = null,
        val manualIds: Set<String> = emptySet(),
        val routingPaused: Boolean? = null,
        val rulesSettings: Map<Section, Map<String, Any>> = emptyMap(),
        val testServer: Map<String, Any> = emptyMap(), val hotspot: String? = null,
        val hotspotSettings: HotspotSettings? = null,
        val hotspotClientPolicies: Map<String, HotspotClientPolicy>? = null,
        val wifiManufacturer: String? = null, val wifiNetwork: Map<String, Any>? = null,
        val ignored: Int = 0,
        val routesUnderBlock: Map<String, String> = emptyMap()
    )
    data class Preview(
        val document: Document, val targets: Map<String, Int>, val missingApps: List<String>,
        val unavailableChannels: List<String>, val incompatibleScheme: Boolean
    )
    data class ImportResult(
        val assignments: Int, val scenarios: Int, val skipped: Int, val settings: Int,
        val backupPath: String, val unavailableChannels: List<String>
    )
    class ImportFailedException(cause: Throwable? = null) : Exception("Configuration import failed", cause)

    fun timestamp(epochMillis: Long): String =
        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(epochMillis))
    fun exportFileName(epochMillis: Long): String = "MultiRoute-config-${timestamp(epochMillis)}.json"
    fun exportPath(epochMillis: Long): String = "$EXPORT_DIR/${exportFileName(epochMillis)}"
    fun normalizeAssignments(raw: Map<String, String>): Map<String, String> = raw.filter { (key, channel) ->
        RouteConfigProvider.isValidRuleKey(key) && channel != CHANNEL_DEFAULT && RouteConfigProvider.isValidChannelId(channel)
    }
    private val networkBooleans = mapOf(
        "dnsFollowsChannel" to RouteConfigProvider.KEY_DNS_FOLLOWS_CHANNEL,
        "keepSlaveWifiScreenOff" to RouteConfigProvider.KEY_KEEP_SLAVE_WIFI_SCREEN_OFF,
        "autoFailoverEnabled" to RouteConfigProvider.KEY_AUTO_FAILOVER_ENABLED,
        "failoverProbeInternet" to RouteConfigProvider.KEY_FAILOVER_PROBE_INTERNET,
        "secondaryCellularAutoStart" to RouteConfigProvider.KEY_SECONDARY_CELLULAR_AUTO_START,
        "channelHealthAutoProbe" to RouteConfigProvider.KEY_CHANNEL_HEALTH_AUTO_PROBE,
        "multiVpnEnabled" to RouteConfigProvider.KEY_MULTI_VPN_ENABLED,
        "vpnHideEnabled" to RouteConfigProvider.KEY_VPN_HIDE_ENABLED,
        "trafficBgSnapshotEnabled" to RouteConfigProvider.KEY_TRAFFIC_BG_SNAPSHOT
    )
    private val schemes = setOf("auto", "aosp_overlay", "xiaomi_slave", "root_direct")

    suspend fun exportJson(context: Context, now: Long): String = SuHelper.withRouteConfigLock {
        DualWifiManager.withHotspotPreferenceLock { buildJson(context, now) }
    }

    fun buildJson(context: Context, now: Long): String {
        val root = JSONObject().put("format", FORMAT).put("version", VERSION).put("exportedAt", now)
        // Older readers still see a block. New readers also restore the underlying route.
        val routes = normalizeAssignments(RouteConfigProvider.getAllRules(context))
        val blocked = RouteConfigProvider.getInternetBlockedRuleKeys(context)
        root.put("assignments", JSONObject(routes + blocked.associateWith { com.multiroute.model.CHANNEL_BLOCK }))
        root.put("routesUnderBlock", JSONObject(routes.filterKeys { it in blocked }))
        val profiles = ScenarioStore.load(context)
        val scenarioMode = when (ScenarioStore.getMode(context)) {
            ScenarioEngine.SelectionMode.MANUAL -> ScenarioStore.MODE_MANUAL
            ScenarioEngine.SelectionMode.DISABLED -> ScenarioStore.MODE_DISABLED
            ScenarioEngine.SelectionMode.AUTOMATIC -> ScenarioStore.MODE_AUTOMATIC
        }
        val scenariosJson = JSONObject()
            .put("profiles", ScenarioStore.encodeProfiles(profiles))
            .put("mode", scenarioMode)
            .put("manualIds", JSONArray(ScenarioStore.getManualIds(context).filter { id -> profiles.any { it.id == id } }.sorted()))
        if (ScenarioStore.isRoutingPaused(context)) {
            scenariosJson.put("routingPaused", true)
        }
        root.put("scenarios", scenariosJson)
        val channelBackups = RouteConfigProvider.getChannelBackupMap(context)
        val multiVpnPackages = RouteConfigProvider.getMultiVpnSecondaryPackages(context)
        val multiVpnCidrPackages = RouteConfigProvider.getMultiVpnCidrPassthroughPackages(context)
        val multiVpnCidrHotspotPackages = RouteConfigProvider.getMultiVpnCidrHotspotPackages(context)
        val multiVpnCidrOverrides = RouteConfigProvider.getMultiVpnCidrOverrides(context)
        val vpnHidePackages = RouteConfigProvider.getVpnHidePackages(context)
        val ipv6DisabledApps = RouteConfigProvider.getIpv6DisabledRuleKeys(context)
        val simQuotas = RouteConfigProvider.getSimTrafficQuotas(context)
        val settingsObj = JSONObject()
            .put("dnsFollowsChannel", RouteConfigProvider.isDnsFollowsChannel(context))
            .put("keepSlaveWifiScreenOff", RouteConfigProvider.isKeepSlaveWifiScreenOff(context))
            .put("autoFailoverEnabled", RouteConfigProvider.isAutoFailoverEnabled(context))
            .put("failoverHoldOffSeconds", RouteConfigProvider.getFailoverHoldOffSeconds(context))
            .put("failoverProbeInternet", RouteConfigProvider.isFailoverProbeInternet(context))
            .put("secondaryCellularAutoStart", RouteConfigProvider.isSecondaryCellularAutoStartEnabled(context))
            .put("secondaryCellularPreferredMode", RouteConfigProvider.getSecondaryCellularPreferredMode(context))
            .put("channelHealthAutoProbe", RouteConfigProvider.isChannelHealthAutoProbeEnabled(context))
            .put("trafficBgSnapshotEnabled", RouteConfigProvider.isTrafficBackgroundSnapshotEnabled(context))
            .put("multiVpnEnabled", RouteConfigProvider.isMultiVpnEnabled(context))
            .put("vpnHideEnabled", RouteConfigProvider.isVpnHideEnabled(context))
        val probeUrl = RouteConfigProvider.getFailoverProbeUrl(context)
        if (probeUrl.isNotEmpty()) {
            settingsObj.put("failoverProbeUrl", probeUrl)
        }
        if (multiVpnPackages.isNotEmpty()) {
            settingsObj.put("multiVpnSecondaryPackages", JSONArray(multiVpnPackages.sorted()))
        }
        if (multiVpnCidrPackages.isNotEmpty()) {
            settingsObj.put("multiVpnCidrPassthroughPackages", JSONArray(multiVpnCidrPackages.sorted()))
        }
        if (multiVpnCidrHotspotPackages.isNotEmpty()) {
            settingsObj.put("multiVpnCidrHotspotPackages", JSONArray(multiVpnCidrHotspotPackages.sorted()))
        }
        if (multiVpnCidrOverrides.isNotEmpty()) {
            settingsObj.put(
                "multiVpnCidrOverrides",
                JSONObject(RouteConfigProvider.encodeMultiVpnCidrOverridesJson(multiVpnCidrOverrides))
            )
        }
        if (vpnHidePackages.isNotEmpty()) {
            settingsObj.put("vpnHidePackages", JSONArray(vpnHidePackages.sorted()))
        }
        if (ipv6DisabledApps.isNotEmpty()) {
            settingsObj.put("ipv6DisabledApps", JSONArray(ipv6DisabledApps.sorted()))
        }
        if (channelBackups.isNotEmpty()) {
            settingsObj.put("channelBackups", JSONObject(channelBackups.toSortedMap()))
        }
        if (simQuotas.isNotEmpty()) {
            settingsObj.put("simTrafficQuotas", JSONObject(SimTrafficQuotaPolicy.encodeJson(simQuotas)))
        }
        root.put("settings", settingsObj)
        root.put("appearance", JSONObject()
            .put("themeMode", RouteConfigProvider.getThemeMode(context))
            .put("amoled", RouteConfigProvider.isThemeAmoled(context))
            .put("dynamicColor", RouteConfigProvider.isDynamicColor(context))
            .put("keyColor", RouteConfigProvider.getThemeKeyColor(context))
            .put("paletteStyle", RouteConfigProvider.getThemePaletteStyle(context))
            .put("colorSpec", RouteConfigProvider.getThemeColorSpec(context))
            .put("bottomBarStyle", RouteConfigProvider.getThemeBottomBarStyle(context))
            .put("bottomBarSwipe", RouteConfigProvider.isThemeBottomBarSwipeEnabled(context))
            .put("predictiveBack", RouteConfigProvider.isPredictiveBackEnabled(context))
            .put("language", RouteConfigProvider.getLanguage(context)))
        val last = RouteConfigProvider.getLastSecondaryWifi(context)
        val network = if (last["ssid"] is String) JSONObject()
            .put("ssid", last["ssid"]).put("frequencyMhz", last["freq"] ?: 0)
            .put("bssid", last["bssid"] ?: "").put("capabilities", last["caps"] ?: "") else null
        root.put("dualWifi", JSONObject()
            .put("autoReconnect", RouteConfigProvider.isDualWifiAutoReconnectEnabled(context))
            .put("scheme", RouteConfigProvider.getDualWifiScheme(context).takeIf { it in schemes } ?: "auto")
            .put("manufacturer", Build.MANUFACTURER).put("lastNetwork", network ?: JSONObject.NULL))
        val hotspotObj = JSONObject()
            .put("upstream", Settings.Global.getString(context.contentResolver, HOTSPOT_KEY) ?: "default")
            .put("settings", JSONObject(HotspotPolicyStore.encodeSettingsJson(HotspotPolicyStore.loadSettings(context))))
            .put("clientPolicies", JSONObject(HotspotPolicyStore.encodeJson(HotspotPolicyStore.loadPolicies(context))))
        root.put("hotspot", hotspotObj)
        val server = TestServerManager.getConfig(context)
        val safeUrl = server.customUrl.takeIf { it.isEmpty() || isSafeServerUrl(it) }.orEmpty()
        val safeVpnUrl = server.vpnCustomUrl.takeIf { it.isEmpty() || isSafeServerUrl(it) }.orEmpty()
        val effectiveVpnPreset = if (server.vpnPresetId == TestServerConfig.PRESET_CUSTOM && safeVpnUrl.isEmpty()) {
            TestServerConfig.PRESET_VPN_AUTO
        } else {
            server.vpnPresetId
        }
        root.put("testServer", JSONObject()
            .put("presetId", if (server.isCustom && safeUrl.isEmpty()) TestServerConfig.DEFAULT_PRESET_ID else server.selectedPresetId)
            .put("customUrl", safeUrl)
            .put("vpnPresetId", effectiveVpnPreset)
            .put("vpnCustomUrl", safeVpnUrl))
        return root.toString(2)
    }

    /** Validate the complete document before resolving packages or modifying preferences. */
    fun parse(json: String): Document? = try {
        val root = JSONObject(json)
        require(root.get("format") == FORMAT)
        val version = root.integer("version"); require(version in 1..VERSION)
        val sections = mutableSetOf<Section>()
        val ruleSettings = mutableMapOf<Section, Map<String, Any>>()
        var assignments = emptyMap<String, String>()
        var profiles = emptyList<ScenarioProfile>()
        var mode: String? = null
        var manualIds = emptySet<String>()
        var routingPaused: Boolean? = null
        var ignored = 0
        if (root.has("assignments")) {
            val raw = root.obj("assignments").strings()
            assignments = normalizeAssignments(raw); ignored += raw.size - assignments.size
            sections += Section.ASSIGNMENTS
        }
        if (root.has("scenarios")) {
            val array = (if (version == 1) root.get("scenarios") else root.obj("scenarios").get("profiles")) as? JSONArray
                ?: error("profiles must be an array")
            validateProfiles(array); profiles = ScenarioStore.parseProfiles(array)
            require(profiles.size == array.length() && profiles.map { it.id }.distinct().size == profiles.size)
            if (version >= 2) {
                val s = root.obj("scenarios")
                mode = s.string("mode").also { require(it in setOf("auto", "manual", "disabled")) }
                manualIds = s.stringArray("manualIds").toSet()
                require(manualIds.all { id -> profiles.any { it.id == id } })
                routingPaused = if (s.has("routingPaused")) s.boolean("routingPaused") else false
            }
            sections += Section.SCENARIOS
        }
        if (root.has("settings")) {
            val s = root.obj("settings"); val values = mutableMapOf<String, Any>()
            networkBooleans.forEach { (jsonKey, prefKey) -> if (s.has(jsonKey)) values[prefKey] = s.boolean(jsonKey) }
            if (s.has("failoverHoldOffSeconds")) values[RouteConfigProvider.KEY_FAILOVER_HOLD_OFF_SECONDS] =
                s.integer("failoverHoldOffSeconds").also { require(it in 1..15) }
            if (s.has("failoverProbeUrl")) {
                val url = s.string("failoverProbeUrl").trim()
                require(
                    url.isEmpty() ||
                        url == com.multiroute.util.CaptivePortalPolicy.APP_PROBE_FOLLOW_SYSTEM_CP ||
                        com.multiroute.util.NetworkUtils.isValidProbeUrl(url)
                )
                values[RouteConfigProvider.KEY_FAILOVER_PROBE_URL] = url
            }
            if (s.has("secondaryCellularPreferredMode")) values[RouteConfigProvider.KEY_SECONDARY_CELLULAR_PREFERRED_MODE] =
                s.integer("secondaryCellularPreferredMode").also { require(it in 1..3) }
            if (s.has("channelBackups")) {
                val rawBackups = s.obj("channelBackups").strings()
                require(rawBackups.all { (k, v) ->
                    com.multiroute.util.ChannelFailoverResolver.isValidBackupTarget(k) &&
                        com.multiroute.util.ChannelFailoverResolver.isValidBackupValue(v) &&
                        k != v
                })
                val sanitized = com.multiroute.util.ChannelFailoverResolver.sanitizeBackupMap(rawBackups)
                require(sanitized.size == rawBackups.size)
                values[RouteConfigProvider.KEY_CHANNEL_BACKUP_MAP] =
                    RouteConfigProvider.encodeChannelBackupMapJson(sanitized)
            }
            if (s.has("multiVpnSecondaryPackages")) {
                val pkgs = s.stringArray("multiVpnSecondaryPackages")
                    .map { it.trim() }
                    .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                    .toSortedSet()
                values[RouteConfigProvider.KEY_MULTI_VPN_SECONDARY_PACKAGES] = pkgs
            }
            if (s.has("multiVpnCidrPassthroughPackages")) {
                val pkgs = s.stringArray("multiVpnCidrPassthroughPackages")
                    .map { it.trim() }
                    .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                    .toSortedSet()
                values[RouteConfigProvider.KEY_MULTI_VPN_CIDR_PASSTHROUGH_PACKAGES] = pkgs
            }
            if (s.has("multiVpnCidrHotspotPackages")) {
                val pkgs = s.stringArray("multiVpnCidrHotspotPackages")
                    .map { it.trim() }
                    .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
                    .toSortedSet()
                values[RouteConfigProvider.KEY_MULTI_VPN_CIDR_HOTSPOT_PACKAGES] = pkgs
            }
            if (s.has("multiVpnCidrOverrides")) {
                val parsedOverrides = RouteConfigProvider.parseMultiVpnCidrOverridesJson(s.obj("multiVpnCidrOverrides").toString())
                val encoded = RouteConfigProvider.encodeMultiVpnCidrOverridesJson(parsedOverrides)
                values[RouteConfigProvider.KEY_MULTI_VPN_CIDR_OVERRIDES] = encoded
            }
            if (s.has("vpnHidePackages")) {
                val pkgs = s.stringArray("vpnHidePackages")
                    .map { it.trim() }
                    .filter(com.multiroute.hook.VpnHidePolicy::isValidPackageName)
                    .toSortedSet()
                values[RouteConfigProvider.KEY_VPN_HIDE_PACKAGES] = pkgs
            }
            if (s.has("ipv6DisabledApps")) {
                val keys = s.stringArray("ipv6DisabledApps")
                    .map { it.trim() }
                    .filter(RouteConfigProvider::isValidRuleKey)
                    .toSortedSet()
                values[RouteConfigProvider.KEY_IPV6_DISABLED_RULE_KEYS] = keys
            }
            if (s.has("simTrafficQuotas")) {
                val parsedQuotas = SimTrafficQuotaPolicy.decodeJson(s.obj("simTrafficQuotas").toString())
                values[RouteConfigProvider.KEY_SIM_TRAFFIC_QUOTAS] = SimTrafficQuotaPolicy.encodeJson(parsedQuotas)
            }
            ruleSettings[Section.ROUTING] = values; sections += Section.ROUTING
            if (version == 1 && s.has("manualScenarioId")) {
                require(Section.SCENARIOS in sections)
                val id = s.string("manualScenarioId")
                manualIds = setOf(id).filter { it.isNotEmpty() && profiles.any { p -> p.id == it } }.toSet()
                mode = if (manualIds.isEmpty()) "auto" else "manual"
            }
        }
        if (version == 1 && Section.SCENARIOS in sections && mode == null) mode = "auto"
        var manufacturer: String? = null
        var wifiNetwork: Map<String, Any>? = null
        var hotspot: String? = null
        var hotspotSettings: HotspotSettings? = null
        var hotspotClientPolicies: Map<String, HotspotClientPolicy>? = null
        var server = emptyMap<String, Any>()
        if (version >= 2) {
            if (root.has("appearance")) {
                val a = root.obj("appearance")
                ruleSettings[Section.APPEARANCE] = buildMap {
                    val rawMode = a.string("themeMode").also { require(it in setOf("system", "light", "dark", "amoled")) }
                    val migratedMode = if (rawMode == "amoled") "dark" else rawMode
                    put(RouteConfigProvider.KEY_THEME_MODE, migratedMode)
                    if (a.has("amoled")) {
                        put(RouteConfigProvider.KEY_THEME_AMOLED, a.boolean("amoled"))
                    } else if (rawMode == "amoled") {
                        put(RouteConfigProvider.KEY_THEME_AMOLED, true)
                    }
                    // Older backups have only the switch. Replace both keys on merge so a
                    // previously selected seed cannot override the imported preference.
                    val dynamic = a.boolean("dynamicColor")
                    val keyColor = if (a.has("keyColor")) {
                        a.get("keyColor") as? Int ?: error("keyColor must be an integer")
                    } else {
                        RouteConfigProvider.legacyThemeKeyColor(dynamic)
                    }
                    put(RouteConfigProvider.KEY_THEME_KEY_COLOR, keyColor)
                    put(RouteConfigProvider.KEY_DYNAMIC_COLOR, keyColor == 0)
                    if (a.has("paletteStyle")) {
                        val style = a.string("paletteStyle")
                        val validStyles = com.multiroute.theme.ThemePaletteStyle.entries.map { it.name }.toSet()
                        require(style in validStyles)
                        put(RouteConfigProvider.KEY_THEME_PALETTE_STYLE, style)
                    }
                    if (a.has("colorSpec")) {
                        val spec = a.string("colorSpec")
                        val validSpecs = com.multiroute.theme.ThemeColorSpec.entries.map { it.wireName }.toSet()
                        require(spec in validSpecs)
                        put(RouteConfigProvider.KEY_THEME_COLOR_SPEC, spec)
                    }
                    if (a.has("bottomBarStyle")) {
                        val barStyle = a.string("bottomBarStyle")
                        val validBars = com.multiroute.theme.BottomBarStyle.entries.map { it.wireName }.toSet()
                        require(barStyle in validBars)
                        put(RouteConfigProvider.KEY_THEME_BOTTOM_BAR_STYLE, barStyle)
                    }
                    if (a.has("bottomBarSwipe")) {
                        put(RouteConfigProvider.KEY_THEME_BOTTOM_BAR_SWIPE, a.boolean("bottomBarSwipe"))
                    }
                    if (a.has("predictiveBack")) {
                        put(RouteConfigProvider.KEY_PREDICTIVE_BACK, a.boolean("predictiveBack"))
                    }
                    put(RouteConfigProvider.KEY_LANGUAGE, a.string("language").also { require(it in setOf("", "zh-CN", "en")) })
                }
                sections += Section.APPEARANCE
            }
            if (root.has("dualWifi")) {
                val w = root.obj("dualWifi")
                ruleSettings[Section.DUAL_WIFI] = mapOf(
                    RouteConfigProvider.KEY_DUAL_WIFI_AUTO_RECONNECT to w.boolean("autoReconnect"),
                    RouteConfigProvider.KEY_DUAL_WIFI_SCHEME to w.string("scheme").also { require(it in schemes) })
                manufacturer = w.string("manufacturer"); require(w.has("lastNetwork"))
                if (!w.isNull("lastNetwork")) {
                    val n = w.obj("lastNetwork")
                    wifiNetwork = mapOf(
                        RouteConfigProvider.KEY_DUAL_WIFI_LAST_SSID to n.string("ssid").also { require(it.isNotBlank() && it.length <= 32) },
                        RouteConfigProvider.KEY_DUAL_WIFI_LAST_FREQ to n.integer("frequencyMhz").also { require(it in 0..7125) },
                        RouteConfigProvider.KEY_DUAL_WIFI_LAST_BSSID to n.string("bssid").also { require(it.isEmpty() || Regex("[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}").matches(it)) },
                        RouteConfigProvider.KEY_DUAL_WIFI_LAST_CAPS to n.string("capabilities"))
                }
                sections += Section.DUAL_WIFI
            }
            if (root.has("hotspot")) {
                val h = root.obj("hotspot")
                hotspot = h.string("upstream")
                require(hotspot == "default" || hotspot == "cellular" ||
                    com.multiroute.util.HotspotUpstreamPolicy.subscriptionIdOf(hotspot) != null ||
                    RouteRuleBuilder.isValidInterfaceName(hotspot))
                if (h.has("settings")) {
                    val hs = h.obj("settings")
                    val vpnTarget = hs.string("vpnShareTarget").trim()
                    require(
                        vpnTarget.isEmpty() ||
                            VpnTargets.isVpn(vpnTarget) ||
                            RouteRuleBuilder.isValidInterfaceName(vpnTarget)
                    )
                    val vpnKillSwitchEnabled = if (hs.has("vpnKillSwitchEnabled")) hs.boolean("vpnKillSwitchEnabled") else false
                    val statsEnabled = hs.boolean("clientStatsEnabled")
                    val ttlEnabled = hs.boolean("fixedTtlEnabled")
                    val ttlValue = hs.integer("fixedTtlValue").also { require(it in 1..255) }
                    val isolationEnabled = if (hs.has("clientIsolationEnabled")) hs.boolean("clientIsolationEnabled") else false
                    val ipMode = if (hs.has("ipMode")) {
                        com.multiroute.hotspot.HotspotIpMode.parseStrict(hs.string("ipMode"))
                            ?: error("Invalid hotspot ipMode")
                    } else {
                        com.multiroute.hotspot.HotspotIpMode.DUAL_STACK
                    }
                    hotspotSettings = HotspotSettings(
                        vpnShareTarget = vpnTarget,
                        vpnKillSwitchEnabled = vpnKillSwitchEnabled,
                        clientStatsEnabled = statsEnabled,
                        fixedTtlEnabled = ttlEnabled,
                        fixedTtlValue = ttlValue,
                        clientIsolationEnabled = isolationEnabled,
                        ipMode = ipMode
                    )
                }
                if (h.has("clientPolicies")) {
                    val cpObj = h.obj("clientPolicies")
                    val parsedPolicies = linkedMapOf<String, HotspotClientPolicy>()
                    val keys = cpObj.keys()
                    while (keys.hasNext()) {
                        val rawMac = keys.next()
                        val mac = HotspotClientParser.normalizeMac(rawMac) ?: error("Invalid hotspot client MAC")
                        val entry = cpObj.obj(rawMac)
                        val blocked = entry.boolean("blocked")
                        val routeTarget = entry.string("routeTarget").ifBlank { "default" }
                        require(
                            routeTarget == "default" ||
                                com.multiroute.util.HotspotUpstreamPolicy.subscriptionIdOf(routeTarget) != null ||
                                CellularTargets.isSim(routeTarget) ||
                                VpnTargets.isVpn(routeTarget) ||
                                RouteRuleBuilder.isValidInterfaceName(routeTarget)
                        )
                        val alias = entry.string("alias").also { require(it.length <= 64) }
                        val policy = HotspotClientPolicy(
                            mac = mac,
                            blocked = blocked,
                            routeTarget = routeTarget,
                            alias = alias
                        )
                        if (policy.isMeaningful()) {
                            parsedPolicies[mac] = policy
                        }
                    }
                    hotspotClientPolicies = parsedPolicies
                }
                sections += Section.HOTSPOT
            }
            if (root.has("testServer")) {
                val s = root.obj("testServer"); val preset = s.string("presetId")
                require(preset == TestServerConfig.PRESET_CUSTOM || TestServerConfig.PRESETS.any { it.id == preset })
                val url = s.string("customUrl")
                require((url.isEmpty() && preset != TestServerConfig.PRESET_CUSTOM) || isSafeServerUrl(url))
                val vpnPreset = if (s.has("vpnPresetId")) s.string("vpnPresetId") else TestServerConfig.PRESET_VPN_AUTO
                require(TestServerConfig.isValidVpnPresetId(vpnPreset))
                val vpnUrl = if (s.has("vpnCustomUrl")) s.string("vpnCustomUrl") else ""
                require((vpnUrl.isEmpty() && vpnPreset != TestServerConfig.PRESET_CUSTOM) || isSafeServerUrl(vpnUrl))
                server = mapOf(
                    TestServerManager.KEY_PRESET_ID to preset,
                    TestServerManager.KEY_CUSTOM_URL to url,
                    TestServerManager.KEY_VPN_PRESET_ID to vpnPreset,
                    TestServerManager.KEY_VPN_CUSTOM_URL to vpnUrl
                )
                sections += Section.TEST_SERVER
            }
        }
        require(sections.isNotEmpty())
        val underlying = if (root.has("routesUnderBlock")) {
            normalizeAssignments(root.obj("routesUnderBlock").strings()).filter { (key, route) ->
                assignments[key] == com.multiroute.model.CHANNEL_BLOCK && route != com.multiroute.model.CHANNEL_BLOCK
            }
        } else emptyMap()
        Document(sections, assignments, profiles, mode, manualIds, routingPaused, ruleSettings, server, hotspot, hotspotSettings, hotspotClientPolicies, manufacturer, wifiNetwork, ignored, underlying)
    } catch (_: Exception) { null }

    suspend fun preview(context: Context, json: String): Preview? {
        val doc = parse(json) ?: return null
        val keys = doc.assignments.keys + doc.profiles.flatMap { it.overrides.keys }
        val secondary = if (keys.any { '@' in it }) SuHelper.listSecondaryUserInstalls() else emptyList()
        val targets = keys.associateWith { SuHelper.resolveUidForRuleKey(context, it, secondary) }
        val active = NetworkUtils.getActiveChannels(context)
        val channels = active.flatMap { listOf(it.id, it.interfaceName) }.toSet()
        val wanted = doc.assignments.values + doc.profiles.flatMap { it.overrides.values } + listOfNotNull(doc.hotspot)
        val configuredScheme = doc.rulesSettings[Section.DUAL_WIFI]?.get(RouteConfigProvider.KEY_DUAL_WIFI_SCHEME) as? String ?: "auto"
        val destHasSlaveWifi = if (configuredScheme == "xiaomi_slave") {
            com.multiroute.wifi.DeviceCapabilityDetector.isSlaveWifiServiceAvailable()
        } else {
            false
        }
        return Preview(doc, targets, targets.filterValues { it < 10000 }.keys.sorted(),
            wanted.filter { target ->
                val ssid = ScenarioEngine.symbolicSsidOf(target)
                if (ssid != null) active.none { it.ssid.equals(ssid, ignoreCase = true) }
                else !com.multiroute.model.PolicyTargets.isPolicyTarget(target) && target !in setOf("default", "cellular") && target !in channels
            }.distinct().sorted(),
            !isSchemeCompatible(configuredScheme, doc.wifiManufacturer, Build.MANUFACTURER, destHasSlaveWifi))
    }

    internal fun isSchemeCompatible(
        scheme: String,
        source: String?,
        destination: String,
        destinationHasSlaveWifi: Boolean = destination.lowercase() in setOf("xiaomi", "redmi", "poco")
    ): Boolean =
        scheme == "auto" || (source.equals(destination, ignoreCase = true) &&
            (scheme != "xiaomi_slave" || destinationHasSlaveWifi))

    /** Missing sections and concurrent unrelated keys are preserved, including during rollback. */
    suspend fun apply(context: Context, json: String, now: Long, selected: Set<Section>? = null): ImportResult? =
        SuHelper.withRouteConfigLock {
          DualWifiManager.withHotspotPreferenceLock {
            val preview = preview(context, json) ?: return@withHotspotPreferenceLock null
            val doc = preview.document
            val sections = selected?.intersect(doc.sections) ?: doc.sections
            if (sections.isEmpty()) return@withHotspotPreferenceLock null
            val rules = context.getSharedPreferences(RouteConfigProvider.PREF_NAME, Context.MODE_PRIVATE)
            val scenarios = context.getSharedPreferences(ScenarioStore.PREFS, Context.MODE_PRIVATE)
            val server = context.getSharedPreferences(TestServerManager.PREF_NAME, Context.MODE_PRIVATE)
            val hotspotPrefs = context.getSharedPreferences(HotspotPolicyStore.PREF_NAME, Context.MODE_PRIVATE)
            RouteConfigProvider.getInternetBlockedRuleKeys(context)
            val snapshots = listOf(rules, scenarios, server, hotspotPrefs).associateWith { HashMap(it.all) }
            val next = snapshots.mapValues { HashMap(it.value) }
            var skipped = if (Section.ASSIGNMENTS in sections) doc.ignored else 0
            var count = 0
            if (Section.ASSIGNMENTS in sections) {
                val values = next.getValue(rules)
                values.keys.filter(RouteConfigProvider::isStoredRuleKey).forEach(values::remove)
                val blocked = mutableSetOf<String>()
                doc.assignments.forEach { (key, channel) ->
                    val uid = preview.targets[key] ?: -1
                    if (!RouteRuleBuilder.isValidUid(uid)) {
                        skipped++
                        return@forEach
                    }
                    val route = if (channel == com.multiroute.model.CHANNEL_BLOCK) {
                        blocked.add(key)
                        doc.routesUnderBlock[key]
                    } else channel
                    if (route != null) {
                        values[key] = route
                        values["uid_$uid"] = route
                    }
                    count++
                }
                values[RouteConfigProvider.KEY_INTERNET_BLOCKED] = blocked
            }
            if (Section.SCENARIOS in sections) {
                val values = next.getValue(scenarios)
                values["profiles"] = ScenarioStore.encodeProfiles(doc.profiles).toString()
                values["mode"] = doc.mode ?: "auto"; values["manual_ids"] = doc.manualIds; values.remove("manual_id")
                values["routing_paused"] = doc.routingPaused ?: false
            }
            var settings = 0
            doc.rulesSettings.filterKeys { it in sections }.forEach { (_, values) -> next.getValue(rules).putAll(values); settings += values.size }
            if (Section.DUAL_WIFI in sections) {
                val values = next.getValue(rules)
                if (preview.incompatibleScheme) { values[RouteConfigProvider.KEY_DUAL_WIFI_SCHEME] = "auto"; skipped++ }
                val oldSsid = values[RouteConfigProvider.KEY_DUAL_WIFI_LAST_SSID]
                val newSsid = doc.wifiNetwork?.get(RouteConfigProvider.KEY_DUAL_WIFI_LAST_SSID)
                if (oldSsid != newSsid || newSsid == null) values.remove(RouteConfigProvider.KEY_DUAL_WIFI_LAST_PASS)
                listOf(RouteConfigProvider.KEY_DUAL_WIFI_LAST_SSID, RouteConfigProvider.KEY_DUAL_WIFI_LAST_FREQ,
                    RouteConfigProvider.KEY_DUAL_WIFI_LAST_BSSID, RouteConfigProvider.KEY_DUAL_WIFI_LAST_CAPS).forEach(values::remove)
                doc.wifiNetwork?.let(values::putAll)
            }
            if (Section.TEST_SERVER in sections) next.getValue(server).putAll(doc.testServer)
            if (Section.HOTSPOT in sections) {
                val hpValues = next.getValue(hotspotPrefs)
                doc.hotspotSettings?.let {
                    hpValues[HotspotPolicyStore.KEY_SETTINGS_JSON] = HotspotPolicyStore.encodeSettingsJson(it)
                    settings++
                }
                doc.hotspotClientPolicies?.let {
                    hpValues[HotspotPolicyStore.KEY_POLICIES_JSON] = HotspotPolicyStore.encodeJson(it)
                    settings += it.size.coerceAtLeast(1)
                }
            }
            // Backup failure prevents replacement. Unique names avoid same-second overwrites.
            val backup = try {
                File.createTempFile("config-backup-${timestamp(now)}-", ".json", context.filesDir).also { it.writeText(buildJson(context, now)) }
            } catch (e: Exception) { throw ImportFailedException(e) }
            val oldRaw = Settings.Global.getString(context.contentResolver, HOTSPOT_KEY)
            val oldTarget = oldRaw ?: "default"
            val changesHotspot = Section.HOTSPOT in sections && doc.hotspot != oldTarget
            val oldPersist = if (changesHotspot) SuHelper.executeShellWithOutput("getprop persist.multiroute.hotspot_upstream").firstOrNull().orEmpty() else ""
            val transaction = PreferenceTransaction(next.mapValues { (sp, values) ->
                PreferenceTransaction.changesBetween(snapshots.getValue(sp), values)
            })
            var hotspotAttempted = false
            try {
                transaction.apply({ it.all }, ::writePreferences)
                if (changesHotspot) {
                    hotspotAttempted = true; check(SuHelper.setHotspotUpstream(doc.hotspot!!))
                }
            } catch (e: Exception) {
                val restored = transaction.rollback(::writePreferences)
                val hotspotRestored = !hotspotAttempted || restoreHotspot(oldRaw, oldPersist)
                if (!restored || !hotspotRestored) android.util.Log.e("MultiRoute-Config", "Configuration rollback incomplete")
                throw ImportFailedException(e)
            }
            if (Section.ROUTING in sections &&
                doc.rulesSettings[Section.ROUTING]?.containsKey(RouteConfigProvider.KEY_KEEP_SLAVE_WIFI_SCREEN_OFF) == true) {
                RouteConfigProvider.clearKeepSlaveWifiScreenOffBeforeDualWifi(context)
            }
            if (Section.ROUTING in sections) {
                SuHelper.syncMultiVpnConfig(context)
                SuHelper.syncVpnHideConfig(context)
                SuHelper.syncAllRouteRules(context)
            }
            val importedTargets = (if (Section.ASSIGNMENTS in sections) doc.assignments.values else emptyList()) +
                (if (Section.SCENARIOS in sections) doc.profiles.flatMap { it.overrides.values } else emptyList()) +
                (if (Section.HOTSPOT in sections) listOfNotNull(doc.hotspot) else emptyList())
            ImportResult(count, if (Section.SCENARIOS in sections) doc.profiles.size else 0, skipped, settings,
                backup.absolutePath, preview.unavailableChannels.filter { it in importedTargets })
          }
        }

    private fun restoreHotspot(raw: String?, persistent: String): Boolean {
        fun quote(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"
        val setting = if (raw == null) "settings delete global $HOTSPOT_KEY" else "settings put global $HOTSPOT_KEY ${quote(raw)}"
        return SuHelper.executeCommand("$setting && setprop persist.multiroute.hotspot_upstream ${quote(persistent)} && am broadcast -a com.multiroute.ACTION_UPDATE_HOTSPOT_UPSTREAM")
    }

    private fun writePreferences(sp: SharedPreferences, values: Map<String, *>): Boolean {
        val editor = sp.edit()
        values.forEach { (key, value) -> when (value) {
            null -> editor.remove(key)
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported preference type")
        } }
        return editor.commit()
    }
    private fun validateProfiles(array: JSONArray) {
        for (i in 0 until array.length()) {
            val p = array.get(i) as? JSONObject ?: error("Invalid scenario")
            require(p.string("id").isNotBlank()); p.string("name")
            if (p.has("enabled")) p.boolean("enabled")
            if (p.has("priority")) p.integer("priority")
            if (p.has("bypassBaseRules")) p.boolean("bypassBaseRules")
            if (p.has("vpnCondition")) {
                require(p.string("vpnCondition") in setOf("any", "connected", "disconnected"))
            }
            if (p.has("vpnFilterMode")) {
                require(p.string("vpnFilterMode") in setOf("all", "include", "exclude"))
            }
            if (p.has("vpnFilterPackages")) {
                require(p.stringArray("vpnFilterPackages").all(com.multiroute.hook.MultiVpnPolicy::isValidPackageName))
            }
            val trigger = p.obj("trigger")
            when (trigger.string("kind")) {
                "ssid" -> require(trigger.stringArray("ssids").all { it.isNotBlank() && it.length <= 32 })
                "wifi_links" -> { val min = trigger.integer("min"); require(min >= 0); if (trigger.has("max")) require(trigger.integer("max") >= min) }
                "always", "manual", "cellular_only" -> Unit
                else -> error("Unknown scenario trigger")
            }
            p.obj("overrides").strings().forEach { (key, channel) ->
                require(RouteConfigProvider.isValidRuleKey(key))
                require(channel == "default" || RouteConfigProvider.isValidChannelId(channel) ||
                    ScenarioEngine.symbolicSsidOf(channel)?.let { it.isNotBlank() && it.length <= 32 } == true)
            }
        }
    }
    private fun isSafeServerUrl(value: String): Boolean = runCatching {
        val uri = URI(value); uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)
    private fun JSONObject.obj(key: String) = get(key) as? JSONObject ?: error("$key must be an object")
    private fun JSONObject.string(key: String) = get(key) as? String ?: error("$key must be a string")
    private fun JSONObject.boolean(key: String) = get(key) as? Boolean ?: error("$key must be a boolean")
    private fun JSONObject.integer(key: String): Int {
        val n = get(key); require(n is Int || n is Long)
        return (n as Number).toLong().also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()
    }
    private fun JSONObject.strings(): Map<String, String> = keys().asSequence().associateWith { string(it) }
    private fun JSONObject.stringArray(key: String): List<String> {
        val array = get(key) as? JSONArray ?: error("$key must be an array")
        return (0 until array.length()).map { array.get(it) as? String ?: error("$key must contain strings") }
    }
}
