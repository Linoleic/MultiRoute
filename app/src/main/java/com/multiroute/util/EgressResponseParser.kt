package com.multiroute.util

import com.multiroute.util.NetworkUtils.ERR_EMPTY_BODY
import com.multiroute.util.NetworkUtils.ParsedEgressFields

/** Pure response parsing, independent of network selection and HTTP transport. */
internal object EgressResponseParser {
    fun parseStructuredEgressResponse(url: String, rawBody: String): ParsedEgressFields? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null

        // 1. myip.ipip.net
        if (trimmed.contains("当前 IP：")) {
            val ip = trimmed.substringAfter("当前 IP：", "").substringBefore(" ").trim()
            val loc = trimmed.substringAfter("来自于：", "").trim()
            if (ip.isNotEmpty()) return ParsedEgressFields(ip = ip, location = loc)
        }

        // 2. cip.cc
        if (trimmed.contains("IP\t:") || trimmed.contains("IP :") || trimmed.contains("IP:")) {
            val lines = trimmed.lines()
            val ip = lines.firstOrNull { it.contains("IP") }?.substringAfter(":")?.trim()
            val addr = lines.firstOrNull { it.contains("地址") }?.substringAfter(":")?.trim().orEmpty()
            val isp = lines.firstOrNull { it.contains("数据二") }?.substringAfter(":")?.trim().orEmpty()
            if (!ip.isNullOrEmpty()) {
                return ParsedEgressFields(ip = ip, location = addr, asnOrg = isp)
            }
        }

        // 3. JSON: ipwho.is / ip.sb / ipinfo.io / generic
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val ip = extractJsonString(trimmed, "ip", "origin", "query", "client_ip")
            if (ip != null) {
                val country = extractJsonString(trimmed, "country", "country_code").orEmpty()
                val city = extractJsonString(trimmed, "city")
                    ?.takeUnless { it.equals(country, ignoreCase = true) }.orEmpty()
                val loc = listOf(country, city).filter { it.isNotEmpty() }.joinToString(" · ")
                val org = extractJsonString(trimmed, "isp", "asn_organization", "organization", "org").orEmpty()
                return ParsedEgressFields(ip = ip, location = loc, asnOrg = org)
            }
        }

        // 4. Cloudflare cdn-cgi/trace
        if (trimmed.contains("ip=") && trimmed.contains("loc=")) {
            val traceFields = trimmed.lines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }.toMap()
            val ip = traceFields["ip"]?.takeIf { it.isNotEmpty() }
            if (ip != null) {
                val loc = traceFields["loc"]?.takeIf { it.isNotEmpty() && !it.equals("XX", ignoreCase = true) }.orEmpty()
                val colo = traceFields["colo"]?.takeIf { it.isNotEmpty() }?.let { "CF $it" }.orEmpty()
                return ParsedEgressFields(ip = ip, location = loc, asnOrg = colo)
            }
        }

        val ipRegex = Regex("""\b(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\b""")
        val ipv4Match = ipRegex.find(trimmed)
        if (ipv4Match != null) {
            return ParsedEgressFields(ip = ipv4Match.value)
        }

        val ipv6CandidateRegex = Regex("""(?<![0-9a-fA-F:])([0-9a-fA-F:]{2,39})(?![0-9a-fA-F:])""")
        val ipv6Match = ipv6CandidateRegex.findAll(trimmed)
            .map { it.groupValues[1] }
            .firstOrNull { isValidIpv6Literal(it) }
        if (ipv6Match != null) {
            return ParsedEgressFields(ip = ipv6Match)
        }
        return null
    }

    /**
     * Parses the response from public IP query servers (ipip, cip.cc, ipify, ifconfig, json, custom).
     */
    fun parseServerResponse(url: String, rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ERR_EMPTY_BODY
        val structured = parseStructuredEgressResponse(url, trimmed)
        if (structured != null) {
            val suffix = listOf(structured.location, structured.asnOrg)
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" · ")
            return if (suffix.isNotEmpty()) "${structured.ip} ($suffix)" else structured.ip
        }
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size == 1 && lines[0].length <= 80) {
            return lines[0]
        }
        return trimmed.take(80)
    }

    internal fun isValidIpv6Literal(candidate: String): Boolean {
        if (candidate.count { it == ':' } < 2) return false
        if (candidate.contains(":::")) return false
        if (candidate.startsWith(':') && !candidate.startsWith("::")) return false
        if (candidate.endsWith(':') && !candidate.endsWith("::")) return false

        val hextetRegex = Regex("""^[0-9a-fA-F]{1,4}$""")
        val doubleColonCount = Regex("::").findAll(candidate).count()
        if (doubleColonCount > 1) return false

        return if (doubleColonCount == 0) {
            val parts = candidate.split(':')
            parts.size == 8 && parts.all { hextetRegex.matches(it) }
        } else {
            val halves = candidate.split("::")
            val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
            val right = if (halves[1].isEmpty()) emptyList() else halves[1].split(':')
            val total = left.size + right.size
            total in 1..7 &&
                left.all { hextetRegex.matches(it) } &&
                right.all { hextetRegex.matches(it) }
        }
    }

    private fun extractJsonString(json: String, vararg keys: String): String? {
        for (key in keys) {
            val escapedKey = Regex.escape(key)
            val match = Regex(""""$escapedKey"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: continue
            val value = match.groupValues[1]
                .replace("\\/", "/")
                .replace("\\\"", "\"")
                .trim()
            if (value.isNotEmpty()) return value
        }
        return null
    }
}
