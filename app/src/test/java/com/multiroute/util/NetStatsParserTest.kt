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
}
