package com.multiroute.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiQrEncoderTest {

    @Test
    fun buildWifiPayloadEscapesAndFormatsSecurityTypes() {
        val wpa = SoftApConfig(
            ssid = "My;Home:AP\\1,2",
            passphrase = "p@ss;word:1\"2",
            securityType = SoftApConfig.SECURITY_WPA2_PSK,
            bands = listOf(SoftApConfig.BAND_2GHZ),
            hiddenSsid = true
        )
        assertEquals(
            "WIFI:T:WPA;S:My\\;Home\\:AP\\\\1\\,2;P:p@ss\\;word\\:1\\\"2;H:true;;",
            WifiQrEncoder.buildWifiPayload(wpa)
        )

        val open = wpa.copy(securityType = SoftApConfig.SECURITY_OPEN, passphrase = "", hiddenSsid = false)
        assertEquals(
            "WIFI:T:nopass;S:My\\;Home\\:AP\\\\1\\,2;H:false;;",
            WifiQrEncoder.buildWifiPayload(open)
        )

        val sae = wpa.copy(ssid = "PixelAP", passphrase = "password123", securityType = SoftApConfig.SECURITY_WPA3_SAE, hiddenSsid = false)
        assertEquals("WIFI:T:SAE;S:PixelAP;P:password123;H:false;;", WifiQrEncoder.buildWifiPayload(sae))
    }

    @Test
    fun encodeQrProducesValidMatrixAcrossVersions() {
        val payloads = listOf(
            "WIFI:T:WPA;S:Test;P:12345678;H:false;;", // Version 2/3
            "WIFI:T:WPA;S:中文热点测试_MultiRoute;P:Passphrase123456;H:false;;", // UTF-8
            "WIFI:T:SAE;S:${"A".repeat(32)};P:${"B".repeat(63)};H:true;;" // Version >= 7 (requires version info bits)
        )
        for (payload in payloads) {
            val qr = WifiQrEncoder.encodeQr(payload)
            assertEquals(qr.version * 4 + 17, qr.size)
            assertEquals(qr.size * qr.size, qr.modules.size)
            assertTrue("Expected finder corner dark at (0,0)", qr[0, 0])
            assertTrue("Expected finder center dark at (3,3)", qr[3, 3])
            assertFalse("Expected finder ring light at (1,1)", qr[1, 1])
            assertTrue("Expected top-right finder center dark", qr[qr.size - 4, 3])
            assertTrue("Expected bottom-left finder center dark", qr[3, qr.size - 4])
            assertTrue("Expected dark module", qr[8, 4 * qr.version + 9])
            assertTrue("Expected timing pattern dark at (8,6)", qr[8, 6])
            assertFalse("Expected timing pattern light at (9,6)", qr[9, 6])
        }
        assertTrue(WifiQrEncoder.encodeQr("WIFI:T:SAE;S:${"A".repeat(32)};P:${"B".repeat(63)};H:true;;").version >= 7)
    }

    @Test
    fun formatAndVersionBchBitsMatchIsoSpec() {
        // Mask 0, ECC M (00): 0b00000 -> BCH remainder 0 -> XOR 0x5412 = 0x5412
        assertEquals(0x5412, WifiQrEncoder.computeFormatBits(0))
        // Version 7 -> 0x07C94 per ISO/IEC 18004 Annex D
        assertEquals(0x07C94, WifiQrEncoder.computeVersionBits(7))
    }
}
