package com.multiroute.util

/**
 * Pure-Kotlin redactor that masks sensitive user identifiers (Wi-Fi SSIDs, MAC addresses,
 * private DNS hostnames, custom probe URLs, and public IPv4/IPv6 addresses) while preserving
 * private/CGNAT/link-local addresses, well-known public DNS resolvers, and timestamps.
 */
object DiagnosticLogRedactor {

    data class RedactionContext(
        val ssids: Collection<String> = emptyList(),
        val privateDnsHostname: String? = null,
        val customProbeUrl: String? = null
    )

    private val MAC_REGEX = Regex("(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f:])")
    private val IPV4_REGEX = Regex("(?<![0-9.])(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?![0-9.])")
    // A candidate may start at the colon in a compact field such as src:2001:db8::1.
    private val IPV6_CANDIDATE_REGEX = Regex(
        """(?:(?<![\w:])|(?<=\w)(?=:))[0-9A-Fa-f]*+:[0-9A-Fa-f:]*+(?:\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}(?![0-9]))?"""
    )

    private val PUBLIC_DNS_IPV4 = setOf(
        "8.8.8.8",
        "8.8.4.4",
        "1.1.1.1",
        "1.0.0.1",
        "9.9.9.9",
        "223.5.5.5",
        "223.6.6.6",
        "119.29.29.29",
        "114.114.114.114",
        "180.76.76.76"
    )

    private val PUBLIC_DNS_IPV6 = setOf(
        "2001:4860:4860::8888",
        "2001:4860:4860::8844",
        "2606:4700:4700::1111",
        "2606:4700:4700::1001",
        "2400:3200::1",
        "2400:3200:baba::1"
    )

    fun redact(raw: String, ctx: RedactionContext = RedactionContext()): String {
        if (raw.isEmpty()) return raw
        var out = raw

        // Match literals against the original text so a hostname or SSID cannot split
        // a full probe URL before it is redacted, and placeholders remain untouched.
        val literalReplacements = linkedMapOf<String, String>()
        ctx.customProbeUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
            literalReplacements[url] = "<custom-probe-url>"
        }
        ctx.privateDnsHostname?.trim()?.takeIf { it.isNotEmpty() }?.let { host ->
            literalReplacements.putIfAbsent(host, "<private-dns-host>")
        }
        val distinctSsids = ctx.ssids
            .map { it.trim() }
            .filter { it.length >= 2 && it != "<unknown ssid>" }
            .distinct()
            .sortedByDescending { it.length }

        distinctSsids.forEachIndexed { index, ssid ->
            literalReplacements.putIfAbsent(ssid, "<SSID#${index + 1}>")
        }
        if (literalReplacements.isNotEmpty()) {
            val literals = literalReplacements.keys.sortedByDescending { it.length }
                .joinToString("|") { Regex.escape(it) }
            out = Regex(literals).replace(out) { match -> literalReplacements.getValue(match.value) }
        }

        // MAC addresses (before IPv6 so colon-hex patterns aren't misparsed).
        out = MAC_REGEX.replace(out, "xx:xx:xx:xx:xx:xx")

        // Public IPv6 addresses, including those with a dotted IPv4 tail.
        out = IPV6_CANDIDATE_REGEX.replace(out) { redactIpv6Candidate(it.value) }

        // Public IPv4 addresses.
        return IPV4_REGEX.replace(out) { match ->
            val a = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val b = match.groupValues[2].toIntOrNull() ?: return@replace match.value
            val c = match.groupValues[3].toIntOrNull() ?: return@replace match.value
            val d = match.groupValues[4].toIntOrNull() ?: return@replace match.value
            if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) {
                return@replace match.value
            }
            val full = "$a.$b.$c.$d"
            if (isPreservedIpv4(a, b, full)) full else "$a.$b.x.x"
        }
    }

    private fun isPreservedIpv4(a: Int, b: Int, full: String): Boolean {
        if (full in PUBLIC_DNS_IPV4) return true
        return when {
            a == 0 -> true
            a == 10 -> true
            a == 127 -> true
            a == 169 && b == 254 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            a == 100 && b in 64..127 -> true // CGNAT / Tailscale
            a >= 224 -> true // multicast / reserved / netmasks
            else -> false
        }
    }

    private fun redactIpv6Candidate(candidate: String): String {
        // Try the whole literal first so valid leading or trailing `::` stays part of the address.
        redactIpv6(candidate)?.let { return it }
        if (candidate.startsWith(':')) {
            redactIpv6(candidate.drop(1))?.let { return ":$it" }
        }
        if (candidate.endsWith(':')) {
            val withoutTrailingColon = candidate.dropLast(1)
            redactIpv6(withoutTrailingColon)?.let { return "$it:" }
            if (withoutTrailingColon.startsWith(':')) {
                redactIpv6(withoutTrailingColon.drop(1))?.let { return ":$it:" }
            }
        }
        return candidate
    }

    private fun redactIpv6(addr: String): String? {
        if (':' !in addr) return null
        val hexAddress = if ('.' in addr) {
            val tailStart = addr.lastIndexOf(':') + 1
            val octets = addr.substring(tailStart).split('.')
            if (octets.size != 4 || octets.any { it.length !in 1..3 || (it.toIntOrNull() ?: -1) !in 0..255 }) {
                return null
            }
            // The dotted tail occupies two groups, both outside the retained prefix.
            addr.substring(0, tailStart) + "0:0"
        } else addr
        val halves = hexAddress.split("::", limit = 3)
        if (halves.size > 2) return null

        val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val right = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
        val explicitCount = left.size + right.size
        if (halves.size == 1 && explicitCount != 8) return null
        if (halves.size == 2 && explicitCount >= 8) return null
        if (left.any { it.length !in 1..4 } || right.any { it.length !in 1..4 }) return null
        if (isPreservedIpv6(addr)) return addr

        // Keep the first 32 bits; compressed zero groups still occupy their original positions.
        return "${left.getOrElse(0) { "0" }}:${left.getOrElse(1) { "0" }}::xxxx"
    }

    private fun isPreservedIpv6(addr: String): Boolean {
        val lower = addr.lowercase()
        if (lower == "::" || lower == "::1") return true
        if (lower in PUBLIC_DNS_IPV6) return true
        if (lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd") || lower.startsWith("ff")) {
            return true
        }
        return false
    }
}
