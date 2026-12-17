package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetStatsParserTest {

    @Test
    fun parsesAndroid14To16AndLegacyFormatsWithFgBgAndTagFiltering() {
        val lines = listOf(
            "Active interfaces:",
            "  iface=wlan0 ident=[{type=1, ratType=COMBINED, wifiNetworkKey=\"F5G\"wpa2-psk, metered=false, defaultNetwork=true, subId=-1}]",
            "  iface=rmnet_data4 ident=[{type=0, ratType=5G, subId=3, metered=true}]",
            "Dev stats:",
            "  ident=[{type=1, wifiNetworkKey=\"F5G\"wpa2-psk}] uid=-1 set=ALL tag=0x0",
            "    st=1797480000 rb=99999 rp=99 tb=99999 tp=99",
            "UID stats:",
            "  ident=[{type=1, ratType=COMBINED, wifiNetworkKey=\"F5G\"wpa2-psk, metered=false, defaultNetwork=true, subId=-1}] uid=10315 set=FOREGROUND tag=0x0",
            "      st=1797480000 rb=12000 rp=12 tb=3000 tp=8 op=0",
            "      st=1797483600 rb=0 rp=0 tb=0 tp=0 op=0",
            "  ident=[{type=1, ratType=COMBINED, wifiNetworkKey=\"F5G\"wpa2-psk, metered=false, defaultNetwork=true, subId=-1}] uid=10315 set=DEFAULT tag=0x0",
            "      st=1797480000 rb=4000 rp=4 tb=1000 tp=2 op=0",
            "  ident=[{type=WIFI, networkId=\"OfficeNet\", subId=-1}] uid=99910315 set=DEFAULT tag=0x0",
            "      st=1797480000 rb=2500 rp=3 tb=500 tp=1 op=0",
            "  ident=[{type=0, ratType=5G, subId=3}] uid=10500 set=FOREGROUND tag=0x0",
            "      st=1797483600 rb=8000 rp=9 tb=2000 tp=3 op=0",
            "  ident=[{type=1, wifiNetworkKey=\"F5G\"wpa2-psk}] uid=10315 set=FOREGROUND tag=0x407",
            "      st=1797480000 rb=77777 rp=77 tb=77777 tp=77 op=0",
            "UID tag stats:",
            "  ident=[{type=1, wifiNetworkKey=\"F5G\"wpa2-psk}] uid=10315 set=FOREGROUND tag=0x0",
            "      st=1797480000 rb=88888 rp=88 tb=88888 tp=88 op=0"
        )

        val result = NetStatsParser.parse(lines)
        assertEquals("wlan0", result.activeInterfaceByIdentityKey["wifi:F5G"])
        assertEquals("rmnet_data4", result.activeInterfaceByIdentityKey["mobile:3"])

        // Only 4 non-zero tag=0x0 buckets inside UID stats should be parsed
        assertEquals(4, result.buckets.size)

        val fgWifi = result.buckets[0]
        assertEquals(10315, fgWifi.uid)
        assertTrue(fgWifi.isForeground)
        assertEquals(NetStatsTransport.WIFI, fgWifi.identity.transport)
        assertEquals("F5G", fgWifi.identity.wifiSsid)
        assertEquals("wlan0", fgWifi.identity.activeInterface)
        assertEquals(12000L, fgWifi.rxBytes)
        assertEquals(3000L, fgWifi.txBytes)

        val bgWifi = result.buckets[1]
        assertEquals(10315, bgWifi.uid)
        assertEquals(false, bgWifi.isForeground)
        assertEquals(4000L, bgWifi.rxBytes)

        val cloneLegacy = result.buckets[2]
        assertEquals(99910315, cloneLegacy.uid)
        assertEquals("OfficeNet", cloneLegacy.identity.wifiSsid)

        val mobile = result.buckets[3]
        assertEquals(10500, mobile.uid)
        assertEquals(NetStatsTransport.MOBILE, mobile.identity.transport)
        assertEquals(3, mobile.identity.subId)
        assertEquals("rmnet_data4", mobile.identity.activeInterface)
    }

    @Test
    fun emptyInputReturnsEmptyResult() {
        val result = NetStatsParser.parse(emptyList())
        assertTrue(result.buckets.isEmpty())
        assertTrue(result.activeInterfaceByIdentityKey.isEmpty())
    }

    @Test
    fun parsesVpnType17_negativeTypeTransports_andRetainsPrimaryDataInterfaceOverVtData() {
        val lines = listOf(
            "Active interfaces:",
            "  iface=rmnet_data3 ident=[{type=0, subId=2, transports={0}}]",
            "  iface=vt_data02 ident=[{type=0, subId=2, transports={}}]",
            "  iface=tun0 ident=[{type=17, subId=-1, transports={0, 4}}]",
            "UID stats:",
            "  ident=[{type=17, ratType=COMBINED, subId=-1, transports={0, 4}}] uid=10327 set=FOREGROUND tag=0x0",
            "    st=1797328800 rb=2000 rp=2 tb=500 tp=1",
            "  ident=[{type=17, ratType=COMBINED, subId=-1, transports={4}}] uid=10327 set=DEFAULT tag=0x0",
            "    st=1797328800 rb=300 rp=1 tb=100 tp=1",
            "  ident=[{type=-1, ratType=COMBINED, subId=-1, transports={1}}] uid=10327 set=FOREGROUND tag=0x0",
            "    st=1797328800 rb=800 rp=3 tb=200 tp=2",
            "  ident=[{type=0, subId=2, transports={0}}] uid=10327 set=FOREGROUND tag=0x0",
            "    st=1797328800 rb=4000 rp=5 tb=1000 tp=3"
        )
        val result = NetStatsParser.parse(lines)
        assertEquals("rmnet_data3", result.activeInterfaceByIdentityKey["mobile:2"])
        assertEquals(4, result.buckets.size)
        assertEquals(NetStatsTransport.VPN, result.buckets[0].identity.transport)
        assertEquals("vpn", result.buckets[0].identity.identityKey())
        assertEquals(NetStatsTransport.VPN, result.buckets[1].identity.transport)
        assertEquals(NetStatsTransport.WIFI, result.buckets[2].identity.transport)
        assertEquals(NetStatsTransport.MOBILE, result.buckets[3].identity.transport)
        assertEquals("rmnet_data3", result.buckets[3].identity.activeInterface)
    }

    @Test
    fun parsesLegacyTextTypes() {
        assertEquals(NetStatsTransport.MOBILE, NetStatsParser.parseIdentity("type=MOBILE, subId=1", null).transport)
        assertEquals(NetStatsTransport.WIFI, NetStatsParser.parseIdentity("type=WIFI, networkId=\"Home\"", null).transport)
        assertEquals(NetStatsTransport.VPN, NetStatsParser.parseIdentity("type=VPN", null).transport)
    }

    @Test
    fun parsesTetheringAndRemovedPseudoUids_whileSkippingUidAll() {
        val lines = listOf(
            "UID stats:",
            "  ident=[{type=0, subId=2, transports={0}}] uid=-1 set=ALL tag=0x0",
            "    st=1797264000 rb=99999 rp=99 tb=99999 tp=99",
            "  ident=[{type=0, subId=2, transports={0}}] uid=-5 set=DEFAULT tag=0x0",
            "    st=1797264000 rb=5000 rp=5 tb=1500 tp=2",
            "  ident=[{type=0, subId=2, transports={0}}] uid=-4 set=DEFAULT tag=0x0",
            "    st=1797264000 rb=3000 rp=3 tb=500 tp=1"
        )
        val result = NetStatsParser.parse(lines)
        assertEquals(2, result.buckets.size)
        assertEquals(NetStatsParser.UID_TETHERING, result.buckets[0].uid)
        assertEquals(5000L, result.buckets[0].rxBytes)
        assertEquals(NetStatsParser.UID_REMOVED, result.buckets[1].uid)
        assertEquals(3000L, result.buckets[1].rxBytes)
    }
}
