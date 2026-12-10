package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogRedactorTest {

    @Test
    fun `replaces overlapping configured literals without rewriting placeholders`() {
        val host = "probe.example.test"
        val url = "https://$host/status?mode=example"
        val ctx = DiagnosticLogRedactor.RedactionContext(
            ssids = listOf("custom", "example"),
            privateDnsHostname = host,
            customProbeUrl = url
        )
        val out = DiagnosticLogRedactor.redact("probe=$url dns=$host wifi=custom", ctx)

        assertEquals("probe=<custom-probe-url> dns=<private-dns-host> wifi=<SSID#2>", out)
    }

    @Test
    fun `redacts overlapping SSIDs longest-first with stable placeholders`() {
        val raw = "wlan0 -> HomeWifi_5G (primary), wlan1 -> HomeWifi (secondary)"
        val out = DiagnosticLogRedactor.redact(
            raw,
            DiagnosticLogRedactor.RedactionContext(ssids = listOf("HomeWifi", "HomeWifi_5G"))
        )
        assertFalse(out.contains("HomeWifi"))
        assertEquals("wlan0 -> <SSID#1> (primary), wlan1 -> <SSID#2> (secondary)", out)
    }

    @Test
    fun `redacts private dns hostname, custom probe url, and mac addresses`() {
        val raw = "DoT: dns.example.org | probe=https://probe.secret.test/204?k=1 | mac=aa:bb:cc:dd:ee:ff"
        val out = DiagnosticLogRedactor.redact(
            raw,
            DiagnosticLogRedactor.RedactionContext(
                privateDnsHostname = "dns.example.org",
                customProbeUrl = "https://probe.secret.test/204?k=1"
            )
        )
        assertEquals("DoT: <private-dns-host> | probe=<custom-probe-url> | mac=xx:xx:xx:xx:xx:xx", out)
    }

    @Test
    fun `redacts public ipv4 while preserving private, cgnat, loopback, netmask, and public dns`() {
        val raw = listOf(
            "pub=123.45.67.89",
            "rfc1918=10.0.0.1,172.16.5.2,192.168.1.1",
            "cgnat=100.85.13.5",
            "local=127.0.0.1,169.254.1.1,255.255.255.0",
            "dns=8.8.8.8,1.1.1.1,223.5.5.5"
        ).joinToString(" ")
        val out = DiagnosticLogRedactor.redact(raw)
        assertTrue(out.contains("pub=123.45.x.x"))
        assertTrue(out.contains("rfc1918=10.0.0.1,172.16.5.2,192.168.1.1"))
        assertTrue(out.contains("cgnat=100.85.13.5"))
        assertTrue(out.contains("local=127.0.0.1,169.254.1.1,255.255.255.0"))
        assertTrue(out.contains("dns=8.8.8.8,1.1.1.1,223.5.5.5"))
    }

    @Test
    fun `redacts global ipv6 while preserving link-local, ula, public dns, and timestamps`() {
        val raw = "time=2026-12-09 20:03:50 12-09 20:03:50.123 " +
            "global=240e:390:1234:5678::1/64 ll=fe80::1/64 ula=fd00::1 lo=::1 dns=2001:4860:4860::8888"
        val out = DiagnosticLogRedactor.redact(raw)
        assertTrue(out.contains("time=2026-12-09 20:03:50 12-09 20:03:50.123"))
        assertTrue(out.contains("global=240e:390::xxxx/64"))
        assertTrue(out.contains("ll=fe80::1/64"))
        assertTrue(out.contains("ula=fd00::1"))
        assertTrue(out.contains("lo=::1"))
        assertTrue(out.contains("dns=2001:4860:4860::8888"))
    }

    @Test
    fun `masks the suffix when compression starts inside the retained prefix`() {
        val raw = "compressed=2001::beef/128 expanded=2001:0:0:0:0:0:0:beef/128"
        val out = DiagnosticLogRedactor.redact(raw)
        assertEquals("compressed=2001:0::xxxx/128 expanded=2001:0::xxxx/128", out)
    }

    @Test
    fun `masks valid ipv6 with a trailing compressed zero group`() {
        val raw = "global=2001:db8:a:b:c:d:e::/64"
        assertEquals("global=2001:db8::xxxx/64", DiagnosticLogRedactor.redact(raw))
    }

    @Test
    fun `masks the complete dotted tail in expanded and compressed ipv6`() {
        val raw = "expanded=2001:db8:1234:5678:abcd:ef01:192.0.2.45/128 " +
            "compressed=[2001:db8:1234:5678::192.0.2.45]:443 mapped=::ffff:192.0.2.45."

        assertEquals(
            "expanded=2001:db8::xxxx/128 compressed=[2001:db8::xxxx]:443 mapped=0:0::xxxx.",
            DiagnosticLogRedactor.redact(raw)
        )
    }

    @Test
    fun `preserves adjacent colon delimiters while masking ipv6`() {
        val raw = "dst:2001:db8:1234::beef/128 src:2001:db8::beef: " +
            "addr:2001:db8:a:b:c:d:e::: left:::beef right=2001:db8::beef%wlan0"

        assertEquals(
            "dst:2001:db8::xxxx/128 src:2001:db8::xxxx: " +
                "addr:2001:db8::xxxx: left:0:0::xxxx right=2001:db8::xxxx%wlan0",
            DiagnosticLogRedactor.redact(raw)
        )
    }

    @Test
    fun `preserves allowlisted ipv6 after a field delimiter and standalone ipv4 rules`() {
        val raw = "loopback:::1 dns:2001:4860:4860::8888 ll:fe80::1%wlan0 " +
            "dns=8.8.8.8 public=192.0.2.45"
        assertEquals(
            "loopback:::1 dns:2001:4860:4860::8888 ll:fe80::1%wlan0 " +
                "dns=8.8.8.8 public=192.0.x.x",
            DiagnosticLogRedactor.redact(raw)
        )
    }
}
