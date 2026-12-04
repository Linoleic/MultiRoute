package com.multiroute.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotClientParserTest {

    @Test
    fun normalizeMacValidatesAndLowercases() {
        assertEquals("aa:bb:cc:dd:ee:ff", HotspotClientParser.normalizeMac("AA:BB:CC:DD:EE:FF"))
        assertNull(HotspotClientParser.normalizeMac("00:00:00:00:00:00"))
        assertNull(HotspotClientParser.normalizeMac("ff:ff:ff:ff:ff:ff"))
        assertNull(HotspotClientParser.normalizeMac("not-a-mac"))
        assertNull(HotspotClientParser.normalizeMac("aa:bb:cc:dd:ee:ff; id"))
    }

    @Test
    fun parseTetheredInterfacesSupportsXiaomiAndPixelFormats() {
        val dumpsys = listOf(
            "tetherableUsbRegexs: [usb\\d, rndis\\d]",
            "tetherableWifiRegexs: [wlan\\d, softap\\d, ap_br_wlan\\d, ap_br_softap\\d]",
            "tetherableNcmRegexs: [ncm\\d]",
            "ap_br_wlan2 - TetheredState",
            "rndis0 - TetheredState",
            "ncm0 - TetheredState"
        )
        val ipAddr = listOf(
            "24: ap_br_wlan2    inet 192.168.183.153/24 brd 192.168.183.255 scope global ap_br_wlan2",
            "25: rndis0    inet 192.168.42.129/24 brd 192.168.42.255 scope global rndis0"
        )

        val parsed = HotspotClientParser.parseTetheredInterfaces(dumpsys, ipAddr)
        assertEquals(3, parsed.size)
        assertEquals(TetherType.WIFI, parsed[0].type)
        assertEquals("ap_br_wlan2", parsed[0].iface)
        assertEquals("192.168.183.153", parsed[0].ipv4Gateway)
        assertEquals("192.168.183.0/24", parsed[0].ipv4Subnet)

        assertEquals(TetherType.USB, parsed[1].type)
        assertEquals("192.168.42.0/24", parsed[1].ipv4Subnet)

        assertEquals(TetherType.USB, parsed[2].type)
        assertEquals("ncm0", parsed[2].iface)
    }

    @Test
    fun parseBpfOffloadEnabledDetectsFlag() {
        assertTrue(HotspotClientParser.parseBpfOffloadEnabled(listOf("    mIsBpfEnabled: true")))
        assertFalse(HotspotClientParser.parseBpfOffloadEnabled(listOf("    mIsBpfEnabled: false")))
    }

    @Test
    fun parseDhcpLeasesSupportsBothAndroidAndDnsmasqFormats() {
        val lines = listOf(
            "1733156000 aa:bb:cc:dd:ee:01 192.168.43.10 MyLaptop *",
            "Lease{mac=AA:BB:CC:DD:EE:02, ip=/192.168.43.20, hostname=Pixel-7-Pro}",
            "{android.net.ip.IpServer@2522117={/10.200.35.78=downstream: 32 (c6:75:89:24:69:79), client: /10.200.35.78 (1e:9d:89:41:1b:ae)}, android.net.ip.IpServer@29c76c3={/10.55.250.224=downstream: 35 (0a:3d:fd:ca:93:da), client: /10.55.250.224 (1e:e0:c9:4a:1d:b2)}}"
        )
        val leases = HotspotClientParser.parseDhcpLeases(lines)
        assertEquals("192.168.43.10" to "MyLaptop", leases["aa:bb:cc:dd:ee:01"])
        assertEquals("192.168.43.20" to "Pixel-7-Pro", leases["aa:bb:cc:dd:ee:02"])
        assertEquals("10.200.35.78" to null, leases["1e:9d:89:41:1b:ae"])
        assertEquals("10.55.250.224" to null, leases["1e:e0:c9:4a:1d:b2"])
    }

    @Test
    fun parseNeighborsAndMergeClientsCombinesIpv4Ipv6StationAndLease() {
        val neighLines = listOf(
            "192.168.183.10 lladdr AA:BB:CC:DD:EE:01 REACHABLE",
            "fe80::1234 lladdr AA:BB:CC:DD:EE:01 REACHABLE",
            "240e:3b4:9244::10 lladdr AA:BB:CC:DD:EE:01 STALE",
            "192.168.183.99 lladdr AA:BB:CC:DD:EE:02 FAILED"
        )
        val neighbors = HotspotClientParser.parseNeighbors(neighLines, "ap_br_wlan2", TetherType.WIFI)
        assertEquals(1, neighbors.size)
        assertEquals("192.168.183.10", neighbors[0].ipv4)
        assertEquals(listOf("240e:3b4:9244::10"), neighbors[0].ipv6Addresses)
        assertTrue(neighbors[0].isOnline)

        val iwLines = listOf(
            "Station aa:bb:cc:dd:ee:01 (on ap_br_wlan2)",
            "\tsignal:\t-42 dBm",
            "\ttx bitrate:\t866.7 MBit/s",
            "\trx bitrate:\t650.0 MBit/s"
        )
        val stations = HotspotClientParser.parseIwStationDump(iwLines)
        val leases = mapOf("aa:bb:cc:dd:ee:01" to ("192.168.183.10" to "XiaomiPad"))

        val merged = HotspotClientParser.mergeClients(neighbors, leases, stations, "ap_br_wlan2", TetherType.WIFI)
        assertEquals(1, merged.size)
        val client = merged[0]
        assertEquals("XiaomiPad", client.hostname)
        assertEquals(-42, client.signalDbm)
        assertEquals(866.7f, client.txBitrateMbps)
        assertEquals(650.0f, client.rxBitrateMbps)
    }

    @Test
    fun softApConfigRoundTripAndValidation() {
        val original = SoftApConfig(
            ssid = "MultiRoute_AP",
            passphrase = "password123",
            securityType = SoftApConfig.SECURITY_WPA2_PSK,
            bands = listOf(SoftApConfig.BAND_2GHZ, SoftApConfig.BAND_5GHZ),
            hiddenSsid = true,
            autoShutdownEnabled = false,
            maxNumberOfClients = 5
        )
        assertNull(HotspotClientParser.validateSoftApConfig(original))
        val json = HotspotClientParser.encodeSoftApConfigJson(original)
        val decoded = HotspotClientParser.parseSoftApConfigJson(json)
        assertNotNull(decoded)
        assertEquals(original.ssid, decoded!!.ssid)
        assertEquals(original.passphrase, decoded.passphrase)
        assertEquals(original.bands, decoded.bands)
        assertEquals(original.hiddenSsid, decoded.hiddenSsid)
        assertEquals(original.autoShutdownEnabled, decoded.autoShutdownEnabled)
        assertEquals(original.shutdownTimeoutMillis, decoded.shutdownTimeoutMillis)
        assertEquals(original.maxNumberOfClients, decoded.maxNumberOfClients)

        val customTimeout = original.copy(shutdownTimeoutMillis = 300_000L)
        val decodedCustom = HotspotClientParser.parseSoftApConfigJson(
            HotspotClientParser.encodeSoftApConfigJson(customTimeout)
        )
        assertEquals(300_000L, decodedCustom?.shutdownTimeoutMillis)

        assertEquals("invalid_ssid_length", HotspotClientParser.validateSoftApConfig(original.copy(ssid = "")))
        assertEquals("invalid_passphrase_length", HotspotClientParser.validateSoftApConfig(original.copy(passphrase = "123")))
        assertNull(HotspotClientParser.validateSoftApConfig(original.copy(shutdownTimeoutMillis = -1L)))
        assertNull(HotspotClientParser.validateSoftApConfig(original.copy(shutdownTimeoutMillis = 0L)))
        assertNull(HotspotClientParser.validateSoftApConfig(original.copy(shutdownTimeoutMillis = 60_000L)))
        assertNull(HotspotClientParser.validateSoftApConfig(original.copy(shutdownTimeoutMillis = 86_400_000L)))
        assertEquals(
            "invalid_shutdown_timeout",
            HotspotClientParser.validateSoftApConfig(original.copy(shutdownTimeoutMillis = -2L))
        )
        assertEquals(
            "invalid_shutdown_timeout",
            HotspotClientParser.validateSoftApConfig(original.copy(autoShutdownEnabled = true, shutdownTimeoutMillis = 30_000L))
        )
        assertEquals(
            "invalid_shutdown_timeout",
            HotspotClientParser.validateSoftApConfig(original.copy(autoShutdownEnabled = true, shutdownTimeoutMillis = 1441L * 60_000L))
        )
        assertNull(
            HotspotClientParser.validateSoftApConfig(
                original.copy(securityType = SoftApConfig.SECURITY_OPEN, passphrase = "")
            )
        )
    }

    @Test
    fun parseSoftApCapabilitiesFlags() {
        val caps = HotspotClientParser.parseSoftApCapabilities(
            listOf(
                "wifi_softap_acs_supported",
                "wifi_softap_wpa3_sae_supported",
                "wifi_softap_bridged_ap_supported"
            )
        )
        assertTrue(caps.acsSupported)
        assertTrue(caps.wpa3Supported)
        assertTrue(caps.bridgedApSupported)
    }

    @Test
    fun softApConfigValidatesSsidByteLengthAndPassphrase() {
        assertTrue(SoftApConfig.isValidSsid("MultiRoute-5G"))
        assertFalse(SoftApConfig.isValidSsid(""))
        assertFalse(SoftApConfig.isValidSsid("   "))
        assertFalse(SoftApConfig.isValidSsid("a".repeat(33)))
        assertFalse(SoftApConfig.isValidSsid("一二三四五六七八九十十一")) // >32 UTF-8 bytes

        assertTrue(SoftApConfig.isValidPassphrase(SoftApConfig.SECURITY_OPEN, ""))
        assertFalse(SoftApConfig.isValidPassphrase(SoftApConfig.SECURITY_WPA2_PSK, "1234567"))
        assertTrue(SoftApConfig.isValidPassphrase(SoftApConfig.SECURITY_WPA2_PSK, "12345678"))
        assertTrue(SoftApConfig.isValidPassphrase(SoftApConfig.SECURITY_WPA3_SAE, "a".repeat(63)))
        assertFalse(SoftApConfig.isValidPassphrase(SoftApConfig.SECURITY_WPA3_SAE, "a".repeat(64)))
    }
}
