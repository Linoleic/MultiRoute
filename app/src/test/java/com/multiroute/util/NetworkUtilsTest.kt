package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** Band and channel mapping for the Wi-Fi frequency shown in the channel details. */
class NetworkUtilsTest {

    @Test
    fun testWifiBandLabel() {
        assertEquals("2.4 GHz", NetworkUtils.wifiBandLabel(2412))
        assertEquals("2.4 GHz", NetworkUtils.wifiBandLabel(2437))
        assertEquals("5 GHz", NetworkUtils.wifiBandLabel(5180))
        assertEquals("5 GHz", NetworkUtils.wifiBandLabel(5745))
        assertEquals("5 GHz", NetworkUtils.wifiBandLabel(5895))
        assertEquals("6 GHz", NetworkUtils.wifiBandLabel(5955))
        // Unknown or unset frequencies must not be labelled as a band at all.
        assertEquals("", NetworkUtils.wifiBandLabel(0))
        assertEquals("", NetworkUtils.wifiBandLabel(600))
    }

    @Test
    fun testWifiChannelNumber() {
        assertEquals(1, NetworkUtils.wifiChannelNumber(2412))
        assertEquals(6, NetworkUtils.wifiChannelNumber(2437))
        assertEquals(13, NetworkUtils.wifiChannelNumber(2472))
        assertEquals(14, NetworkUtils.wifiChannelNumber(2484))
        assertEquals(36, NetworkUtils.wifiChannelNumber(5180))
        assertEquals(149, NetworkUtils.wifiChannelNumber(5745))
        assertEquals(1, NetworkUtils.wifiChannelNumber(5955))
        assertEquals(37, NetworkUtils.wifiChannelNumber(6135))
        assertEquals(0, NetworkUtils.wifiChannelNumber(0))
    }

    @Test
    fun testParseWifiStatusDetailsExtractsLinkSpeedsWithoutMaxPrefixCollision() {
        val sample = listOf(
            "==== ClientModeManager instance: ConcreteClientModeManager{id=1 iface=wlan0 role=ROLE_CLIENT_PRIMARY} ====",
            "Wifi is connected to \"F5G\"",
            "WifiInfo: SSID: \"F5G\", BSSID: 40:31:3c:04:90:2e, MAC: d6:8a:b7:c6:6b:bd, IP: /192.168.1.207, Security type: 2, Supplicant state: COMPLETED, Wi-Fi standard: 11ac, RSSI: -56, Link speed: 780Mbps, Max Supported Tx Link speed: 866Mbps, Tx Link speed: 780Mbps, Max Supported Rx Link speed: 866Mbps, Rx Link speed: 866Mbps, Frequency: 5280MHz, IsPrimary: 1",
            "==== ClientModeManager instance: ConcreteClientModeManager{id=2 iface=wlan1 role=ROLE_CLIENT_SECONDARY_LONG_LIVED} ====",
            "Wifi is connected to \"LegacyAP\"",
            "WifiInfo: SSID: \"LegacyAP\", BSSID: 12:34:56:78:9a:bc, RSSI: -68, Link speed: 144Mbps, Frequency: 2437MHz",
            "==== ClientModeManager instance: ConcreteClientModeManager{id=3 iface=wlan2 role=ROLE_CLIENT_LOCAL_ONLY} ====",
            "Wifi is connected to \"<unknown ssid>\"",
            "WifiInfo: SSID: \"<unknown ssid>\", BSSID: 02:00:00:00:00:00, Link speed: -1Mbps, Tx Link speed: -1Mbps, Rx Link speed: -1Mbps"
        )

        val parsed = NetworkUtils.parseWifiStatusDetails(sample)
        assertEquals(2, parsed.size)

        val wlan0 = parsed.getValue("wlan0")
        assertEquals("F5G", wlan0.ssid)
        assertEquals("40:31:3c:04:90:2e", wlan0.bssid)
        assertEquals(5280, wlan0.frequencyMhz)
        assertEquals(-56, wlan0.rssi)
        assertEquals("192.168.1.207", wlan0.ip)
        assertEquals(true, wlan0.isPrimary)
        assertEquals(866, wlan0.rxLinkSpeedMbps)
        assertEquals(780, wlan0.txLinkSpeedMbps)

        val wlan1 = parsed.getValue("wlan1")
        assertEquals("LegacyAP", wlan1.ssid)
        assertEquals(false, wlan1.isPrimary)
        assertEquals(144, wlan1.rxLinkSpeedMbps)
        assertEquals(144, wlan1.txLinkSpeedMbps)
    }

    @Test
    fun testEnsureHotspotChannelSynthesizesOnlyWhenEnabledAndMissing() {
        val wlan0 = com.multiroute.model.NetworkChannel(
            id = "wlan0", interfaceName = "wlan0", transportType = "WLAN", shortName = "wlan0", ipAddress = null
        )
        val synthetic = com.multiroute.model.NetworkChannel(
            id = "swlan0", interfaceName = "swlan0", transportType = "hotspot", shortName = "Hotspot", ipAddress = null, isHotspot = true
        )
        val enabled = com.multiroute.wifi.HotspotInfo(isEnabled = true, iface = "swlan0", frequencyMhz = 5180)
        val disabled = com.multiroute.wifi.HotspotInfo(isEnabled = false, iface = "swlan0", frequencyMhz = 5180)

        assertEquals(listOf(wlan0, synthetic), NetworkUtils.ensureHotspotChannel(listOf(wlan0), enabled) { synthetic })
        assertEquals(listOf(wlan0, synthetic), NetworkUtils.ensureHotspotChannel(listOf(wlan0, synthetic), enabled) { error("duplicate") })
        assertEquals(listOf(wlan0), NetworkUtils.ensureHotspotChannel(listOf(wlan0), disabled) { error("disabled") })
    }

    @Test
    fun testIsAuthoritativeWifiStatusOutputRecognizesDisconnectedAndDisabledStates() {
        val disabled = listOf("Wifi is disabled")
        val disconnected = listOf(
            "Wifi is enabled",
            "Wifi scanning is always available",
            "==== ClientModeManager instance: ConcreteClientModeManager{id=1 iface=wlan0 role=ROLE_CLIENT_PRIMARY} ====",
            "Wifi is not connected"
        )
        assertEquals(true, NetworkUtils.isAuthoritativeWifiStatusOutput(disabled))
        assertEquals(true, NetworkUtils.isAuthoritativeWifiStatusOutput(disconnected))
        assertEquals(emptyMap<String, NetworkUtils.WifiConnectionDetails>(), NetworkUtils.parseWifiStatusDetails(disabled))
        assertEquals(emptyMap<String, NetworkUtils.WifiConnectionDetails>(), NetworkUtils.parseWifiStatusDetails(disconnected))

        assertEquals(false, NetworkUtils.isAuthoritativeWifiStatusOutput(emptyList()))
        assertEquals(false, NetworkUtils.isAuthoritativeWifiStatusOutput(listOf("cmd: Can't find service: wifi")))
    }

    @Test
    fun testIsHotspotInterfaceUsesActiveHotspotInfoOnly() {
        val active = com.multiroute.wifi.HotspotInfo(
            isEnabled = true,
            iface = "ap_br_custom",
            ifaces = setOf("ap_br_custom", "wlan2", "custom_ap")
        )
        assertEquals(true, NetworkUtils.isHotspotInterface("ap_br_custom", active))
        assertEquals(true, NetworkUtils.isHotspotInterface("wlan2", active))
        assertEquals(true, NetworkUtils.isHotspotInterface("custom_ap", active))
        assertEquals(false, NetworkUtils.isHotspotInterface("wlan0", active))

        val inactive = com.multiroute.wifi.HotspotInfo(
            isEnabled = false,
            iface = "wlan2",
            ifaces = setOf("swlan0", "ap0", "wlan2")
        )
        assertEquals(false, NetworkUtils.isHotspotInterface("swlan0", inactive))
        assertEquals(false, NetworkUtils.isHotspotInterface("ap0", inactive))
        assertEquals(false, NetworkUtils.isHotspotInterface("wlan2", inactive))
        assertEquals(false, NetworkUtils.isHotspotInterface("swlan0", null))
    }

    @Test
    fun testHotspotDetectorParsesIwDevMultipleApInterfaces() {
        val iwOutput = listOf(
            "phy#0",
            "\tInterface custom_ap0",
            "\t\ttype AP",
            "\t\tchannel 149 (5745 MHz), width: 80 MHz, center1: 5775 MHz",
            "\tInterface custom_ap1",
            "\t\ttype AP",
            "\t\tchannel 6 (2437 MHz), width: 20 MHz",
            "\tInterface wlan0",
            "\t\ttype managed"
        )
        val info = com.multiroute.wifi.HotspotDetector.parseHotspotFromIwDev(iwOutput)
        assertEquals(true, info.isEnabled)
        assertEquals("custom_ap0", info.iface)
        assertEquals(5745, info.frequencyMhz)
        assertEquals(setOf("custom_ap0", "custom_ap1"), info.activeIfaces)
    }

    @Test
    fun testHotspotDetectorParsesDumpsysWifiRealAndArbitraryNames() {
        val xiaomiOutput = listOf(
            "mApInterfaceName: wlan2",
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 4, frequency= 5745,bssid=0a:3d:fd:ca:93:da, wifiStandard= 6, mApInstanceIdentifier= wlan2}}",
            "mApInterfaceName: null",
            "mCurrentSoftApInfoMap {}"
        )
        val xiaomiInfo = com.multiroute.wifi.HotspotDetector.parseHotspotFromDumpsysWifi(xiaomiOutput)
        assertEquals(true, xiaomiInfo.isEnabled)
        assertEquals("wlan2", xiaomiInfo.iface)
        assertEquals(5745, xiaomiInfo.frequencyMhz)
        assertEquals(setOf("wlan2"), xiaomiInfo.activeIfaces)

        val customInfo = com.multiroute.wifi.HotspotDetector.parseHotspotFromDumpsysWifi(
            listOf("SoftApInfo on custom_softap0, frequency=5180")
        )
        assertEquals(true, customInfo.isEnabled)
        assertEquals("custom_softap0", customInfo.iface)
        assertEquals(5180, customInfo.frequencyMhz)
    }

    @Test
    fun testHotspotDetectorParsesDumpsysTetheringUsingPlatformWifiRegexes() {
        val tetheringLines = listOf(
            "tetherableWifiRegexs: [wlan\\d, softap\\d, ap_br_wlan\\d, ap_br_softap\\d]",
            "    ap_br_wlan2 - TetheredState - lastError = 0",
            "    wlan2 - TetheredState - lastError = 0",
            "    rndis0 - TetheredState - lastError = 0"
        )
        val resolved = com.multiroute.wifi.HotspotDetector.parseHotspotFromDumpsysTethering(tetheringLines)
        assertEquals(setOf("ap_br_wlan2", "wlan2"), resolved)
    }

    @Test
    fun testParseVpnDetailsFromDumpsysHandlesConcurrentVpnsAndEdgeCases() {
        val sample = """
              NetworkAgentInfo{network{104}  handle{450082295821}  ni{WIFI CONNECTED extra: } lp{{InterfaceName: wlan1 LinkAddresses: [ 192.168.1.240/24 ]}}  nc{[ Transports: WIFI Capabilities: INTERNET OwnerUid: 1000 AdminUids: [1000] UnderlyingNetworks: Null]}  factorySerialNumber=7}
              NetworkAgentInfo{network{105}  handle{454377263117}  ni{VPN CONNECTED extra: VPN:com.follow.clash} lp{{InterfaceName: tun0 LinkAddresses: [ 198.18.0.1/30 ]}}  nc{[ Transports: WIFI|VPN Capabilities: INTERNET OwnerUid: 10294 AdminUids: [10294] UnderlyingNetworks: [104, 100]]}  factorySerialNumber=13}
              NetworkAgentInfo{network{106}  handle{454377263118}  ni{VPN CONNECTED extra: VPN:com.github.metacubex.clash.meta} lp{{InterfaceName: tun1 LinkAddresses: [ 172.19.0.1/30 ]}}  nc{[ Transports: WIFI|VPN Capabilities: INTERNET OwnerUid: 10348 AdminUids: [10348] UnderlyingNetworks: Null]}  factorySerialNumber=14}
              NetworkAgentInfo{network{107}  handle{454377263119}  ni{VPN CONNECTED extra: [Legacy VPN]} lp{{InterfaceName: ipsec0 LinkAddresses: [ 10.0.0.2/32 ]}}  nc{[ Transports: VPN Capabilities: INTERNET AdminUids: [10187] UnderlyingNetworks: [104]]}  factorySerialNumber=15}
        """.trimIndent()

        val parsed = NetworkUtils.parseVpnDetailsFromDumpsys(sample)
        assertEquals(3, parsed.size)

        val tun0 = parsed.getValue("tun0")
        assertEquals(10294, tun0.ownerUid)
        assertEquals("wlan1", tun0.underlyingIface)
        assertEquals("com.follow.clash", tun0.ownerPackage)

        val tun1 = parsed.getValue("tun1")
        assertEquals(10348, tun1.ownerUid)
        assertEquals(null, tun1.underlyingIface)
        assertEquals("com.github.metacubex.clash.meta", tun1.ownerPackage)

        val ipsec0 = parsed.getValue("ipsec0")
        assertEquals(10187, ipsec0.ownerUid)
        assertEquals("wlan1", ipsec0.underlyingIface)
        assertEquals(null, ipsec0.ownerPackage)
    }

    @Test
    fun testParseWifiStatusDetailsRespectsAuthoritativePrimaryRoleWhenWlan1IsPrimary() {
        val sample = listOf(
            "==== ClientModeManager instance: ConcreteClientModeManager{id=1 iface=wlan1 role=ROLE_CLIENT_PRIMARY} ====",
            "Wifi is connected to \"F5G\"",
            "WifiInfo: SSID: \"F5G\", BSSID: 40:31:3c:04:90:2e, Frequency: 5745MHz, IsPrimary: 1",
            "==== ClientModeManager instance: ConcreteClientModeManager{id=2 iface=wlan0 role=ROLE_CLIENT_SECONDARY_LONG_LIVED} ====",
            "Wifi is connected to \"R3G\"",
            "WifiInfo: SSID: \"R3G\", BSSID: 40:31:3c:04:90:2d, Frequency: 2462MHz, IsPrimary: 0",
            "==== ClientModeManager instance: ConcreteClientModeManager{id=3 iface=wlan2 role=ROLE_CLIENT_LOCAL_ONLY} ====",
            "Wifi is connected to \"DIRECT-XY\"",
            "WifiInfo: SSID: \"DIRECT-XY\", BSSID: 12:34:56:78:9a:bc, IsPrimary: 0"
        )
        val parsed = NetworkUtils.parseWifiStatusDetails(sample)
        assertEquals(2, parsed.size)
        assertEquals(true, parsed.getValue("wlan1").isPrimary)
        assertEquals(false, parsed.getValue("wlan0").isPrimary)
        assertEquals(false, parsed.containsKey("wlan2"))

        // Legacy output without role= or IsPrimary: still falls back to wlan0 as primary.
        val legacy = listOf(
            "==== ClientModeManager instance: ConcreteClientModeManager{id=1 iface=wlan0} ====",
            "Wifi is connected to \"LegacyHome\"",
            "WifiInfo: SSID: \"LegacyHome\", Frequency: 2412MHz"
        )
        assertEquals(true, NetworkUtils.parseWifiStatusDetails(legacy).getValue("wlan0").isPrimary)
    }

    @Test
    fun testSortChannelsOrdersDefaultDataSimAndSlotAboveInterfaceName() {
        val secondarySim = com.multiroute.model.NetworkChannel(
            id = "sim_2",
            interfaceName = "rmnet_data1",
            transportType = "cellular",
            shortName = "rmnet_data1",
            ipAddress = "10.0.0.2",
            cellularSlot = 2,
            isDefaultDataSim = false
        )
        val defaultDataSim = com.multiroute.model.NetworkChannel(
            id = "sim_1",
            interfaceName = "rmnet_data3",
            transportType = "cellular",
            shortName = "rmnet_data3",
            ipAddress = "10.0.0.1",
            cellularSlot = 1,
            isDefaultDataSim = true
        )
        val wifiDefault = com.multiroute.model.NetworkChannel(
            id = "wlan0",
            interfaceName = "wlan0",
            transportType = "WLAN",
            shortName = "wlan0",
            ipAddress = "192.168.1.2",
            isDefault = true
        )
        val vpn = com.multiroute.model.NetworkChannel(
            id = "vpn:com.tailscale.ipn",
            interfaceName = "tun0",
            transportType = "vpn",
            shortName = "tun0",
            ipAddress = "100.64.0.1",
            isVpn = true
        )

        val sorted = NetworkUtils.sortChannels(listOf(vpn, secondarySim, defaultDataSim, wifiDefault))
        assertEquals(
            listOf("wlan0", "rmnet_data3", "rmnet_data1", "tun0"),
            sorted.map { it.interfaceName }
        )

        val slot1 = defaultDataSim.copy(isDefaultDataSim = false, cellularSlot = 1)
        val slot2 = secondarySim.copy(isDefaultDataSim = false, cellularSlot = 2)
        assertEquals(
            listOf("rmnet_data3", "rmnet_data1"),
            NetworkUtils.sortChannels(listOf(slot2, slot1)).map { it.interfaceName }
        )
    }
}
