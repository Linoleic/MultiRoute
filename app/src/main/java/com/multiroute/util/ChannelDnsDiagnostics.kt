package com.multiroute.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.provider.Settings
import com.multiroute.model.NetworkChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

enum class DnsFindingSeverity {
    OK,
    INFO,
    WARNING,
    ERROR
}

enum class DnsFindingCode {
    ALL_RESOLVERS_UNREACHABLE,
    IPV6_DNS_UNREACHABLE,
    IPV6_DNS_PROTECTED_L1,
    IPV6_DNS_FALLBACK_L2,
    IPV6_DNS_FALLBACK_L3,
    IPV6_LEAK_RISK_NO_FILTER,
    DNS_FOLLOW_OFF,
    PRIVATE_DNS_STRICT,
    FAKE_IP_DETECTED,
    EGRESS_ISOLATED,
    EGRESS_MATCHES_DEFAULT
}

data class DnsDiagnosticFinding(
    val severity: DnsFindingSeverity,
    val code: DnsFindingCode,
    val detail: String = ""
)

data class ResolverProbeResult(
    val serverIp: String,
    val isIpv6: Boolean,
    val reachable: Boolean,
    val rttMs: Long? = null,
    val rcode: Int? = null,
    val egressResolverIp: String? = null,
    val ecsPrefix: String? = null,
    val isFakeIp: Boolean = false,
    val error: String? = null
)

data class ChannelDnsDiagnosticResult(
    val channelId: String,
    val interfaceName: String,
    val probedAtMs: Long,
    val resolverResults: List<ResolverProbeResult>,
    val platformResolvedV4: Boolean = false,
    val platformResolvedV6: Boolean = false,
    val platformFakeIp: Boolean = false,
    val privateDnsMode: String = "",
    val privateDnsHostname: String = "",
    val findings: List<DnsDiagnosticFinding> = emptyList()
) {
    val primaryEgressIp: String?
        get() = resolverResults.firstNotNullOfOrNull { it.egressResolverIp }

    val overallSeverity: DnsFindingSeverity
        get() {
            if (resolverResults.isNotEmpty() && resolverResults.none { it.reachable }) {
                return DnsFindingSeverity.ERROR
            }
            return findings.maxByOrNull { it.severity.ordinal }?.severity ?: DnsFindingSeverity.OK
        }
}

/**
 * Pure RFC 1035 DNS wire-format encoder/decoder with bounds & compression-loop guards.
 */
object DnsWireCodec {
    const val TYPE_A = 1
    const val TYPE_TXT = 16
    const val TYPE_AAAA = 28
    const val CLASS_IN = 1

    private const val MAX_COMPRESSION_JUMPS = 16

    data class DnsResponse(
        val txId: Int,
        val rcode: Int,
        val aRecords: List<String>,
        val aaaaRecords: List<String>,
        val txtRecords: List<String>
    )

    data class WhoamiInfo(
        val resolverIp: String?,
        val ecsPrefix: String?
    )

    fun buildQuery(domain: String, qtype: Int, txId: Int): ByteArray {
        val clean = domain.trim().trimEnd('.')
        require(clean.isNotEmpty()) { "Domain must not be blank" }
        val labels = clean.split('.')
        require(labels.all { it.isNotEmpty() && it.toByteArray(Charsets.UTF_8).size <= 63 }) {
            "Invalid DNS label in $domain"
        }

        val out = ByteArrayOutputStream(64)
        // Header: ID, Flags (RD=1 -> 0x0100), QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
        out.write((txId ushr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x01)
        repeat(6) { out.write(0x00) }

        for (label in labels) {
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0x00)
        out.write((qtype ushr 8) and 0xFF)
        out.write(qtype and 0xFF)
        out.write((CLASS_IN ushr 8) and 0xFF)
        out.write(CLASS_IN and 0xFF)
        return out.toByteArray()
    }

    fun parseResponse(
        packet: ByteArray,
        length: Int = packet.size,
        expectedTxId: Int? = null
    ): DnsResponse? {
        if (length < 12 || length > packet.size) return null
        val txId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
        if (expectedTxId != null && txId != (expectedTxId and 0xFFFF)) return null

        val flagsHi = packet[2].toInt() and 0xFF
        val flagsLo = packet[3].toInt() and 0xFF
        val isResponse = (flagsHi and 0x80) != 0
        if (!isResponse) return null
        val rcode = flagsLo and 0x0F

        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)

        var offset = 12
        repeat(qdCount) {
            offset = skipName(packet, offset, length) ?: return null
            if (offset + 4 > length) return null
            offset += 4
        }

        val aRecords = mutableListOf<String>()
        val aaaaRecords = mutableListOf<String>()
        val txtRecords = mutableListOf<String>()

        repeat(anCount) {
            if (offset >= length) return@repeat
            offset = skipName(packet, offset, length) ?: return null
            if (offset + 10 > length) return null

            val type = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
            val rdLength = ((packet[offset + 8].toInt() and 0xFF) shl 8) or (packet[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLength > length) return null

            when (type) {
                TYPE_A -> {
                    if (rdLength == 4) {
                        val ip = (0 until 4).joinToString(".") { idx ->
                            (packet[offset + idx].toInt() and 0xFF).toString()
                        }
                        aRecords.add(ip)
                    }
                }
                TYPE_AAAA -> {
                    if (rdLength == 16) {
                        val ipv6 = (0 until 8).joinToString(":") { idx ->
                            val hi = packet[offset + idx * 2].toInt() and 0xFF
                            val lo = packet[offset + idx * 2 + 1].toInt() and 0xFF
                            Integer.toHexString((hi shl 8) or lo)
                        }
                        aaaaRecords.add(ipv6)
                    }
                }
                TYPE_TXT -> {
                    var pos = offset
                    val end = offset + rdLength
                    val chunks = mutableListOf<String>()
                    while (pos < end) {
                        val strLen = packet[pos].toInt() and 0xFF
                        pos++
                        if (pos + strLen > end) break
                        if (strLen > 0) {
                            chunks.add(String(packet, pos, strLen, Charsets.UTF_8))
                        }
                        pos += strLen
                    }
                    if (chunks.isNotEmpty()) {
                        txtRecords.add(chunks.joinToString(" "))
                    }
                }
            }
            offset += rdLength
        }

        return DnsResponse(
            txId = txId,
            rcode = rcode,
            aRecords = aRecords,
            aaaaRecords = aaaaRecords,
            txtRecords = txtRecords
        )
    }

    private fun skipName(packet: ByteArray, startOffset: Int, length: Int): Int? {
        var pos = startOffset
        var jumps = 0
        while (pos < length) {
            val len = packet[pos].toInt() and 0xFF
            if (len == 0) return pos + 1
            if ((len and 0xC0) == 0xC0) {
                if (pos + 1 >= length) return null
                // Compression pointer terminates the name at this offset (we don't need to decode the name)
                return pos + 2
            }
            if ((len and 0xC0) != 0) return null
            pos += 1 + len
            jumps++
            if (pos > length || jumps > 128) return null
        }
        return null
    }

    fun parseWhoamiTxtRecords(txtRecords: List<String>): WhoamiInfo {
        var resolverIp: String? = null
        var ecsPrefix: String? = null

        val ipv4Regex = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})\b""")
        val cidrRegex = Regex("""\b([0-9a-fA-F:.]+/\d{1,3})\b""")
        val bareIpv6Regex = Regex("""\b([0-9a-fA-F]{1,4}:[0-9a-fA-F:]{2,})\b""")

        for (raw in txtRecords) {
            val line = raw.trim().replace("\"", "")
            if (line.isEmpty()) continue
            val lower = line.lowercase()

            when {
                lower.startsWith("ecs ") || lower.startsWith("edns0-client-subnet") -> {
                    val cidr = cidrRegex.find(line)?.groupValues?.get(1)
                    val ip = cidr ?: ipv4Regex.find(line)?.groupValues?.get(1)
                    if (ecsPrefix == null && ip != null) ecsPrefix = ip
                }
                lower.startsWith("ns ") || lower.startsWith("ip ") -> {
                    val candidate = ipv4Regex.find(line)?.groupValues?.get(1)
                        ?: bareIpv6Regex.find(line)?.groupValues?.get(1)
                    if (resolverIp == null && candidate != null) resolverIp = candidate
                }
                else -> {
                    if (resolverIp == null) {
                        val candidate = ipv4Regex.find(line)?.groupValues?.get(1)
                            ?: bareIpv6Regex.find(line)?.groupValues?.get(1)
                        if (candidate != null && !line.contains('/')) {
                            resolverIp = candidate
                        }
                    }
                }
            }
        }
        return WhoamiInfo(resolverIp = resolverIp, ecsPrefix = ecsPrefix)
    }

    /**
     * Returns true if [ip] falls in RFC 2544 benchmark range `198.18.0.0/15` commonly used by Fake-IP proxies.
     */
    fun isFakeIpV4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return octets[0] == 198 && (octets[1] == 18 || octets[1] == 19)
    }
}

/**
 * Pure risk and leak analyzer evaluating per-channel DNS probe outcomes against kernel IPv6 capabilities.
 */
object ChannelDnsAnalyzer {

    fun assess(
        isDefaultChannel: Boolean,
        isVpnChannel: Boolean,
        resolverResults: List<ResolverProbeResult>,
        platformFakeIp: Boolean,
        isDnsFollowsChannel: Boolean,
        ipv6Capabilities: Ipv6KernelCapabilities,
        privateDnsMode: String,
        privateDnsHostname: String,
        defaultChannelHasIpv6Dns: Boolean,
        defaultChannelEgressIp: String?
    ): List<DnsDiagnosticFinding> {
        val findings = mutableListOf<DnsDiagnosticFinding>()

        val hasV4 = resolverResults.any { !it.isIpv6 }
        val hasV6 = resolverResults.any { it.isIpv6 }
        val reachableV4 = resolverResults.any { !it.isIpv6 && it.reachable }
        val reachableV6 = resolverResults.any { it.isIpv6 && it.reachable }
        val allUnreachable = resolverResults.isNotEmpty() && resolverResults.none { it.reachable }

        if (allUnreachable) {
            findings += DnsDiagnosticFinding(
                severity = DnsFindingSeverity.ERROR,
                code = DnsFindingCode.ALL_RESOLVERS_UNREACHABLE
            )
        } else if (hasV6 && !reachableV6 && hasV4 && reachableV4) {
            findings += DnsDiagnosticFinding(
                severity = DnsFindingSeverity.WARNING,
                code = DnsFindingCode.IPV6_DNS_UNREACHABLE
            )
        }

        if (!isDefaultChannel && !allUnreachable) {
            if (!isDnsFollowsChannel) {
                findings += DnsDiagnosticFinding(
                    severity = DnsFindingSeverity.WARNING,
                    code = DnsFindingCode.DNS_FOLLOW_OFF
                )
            } else {
                when {
                    reachableV6 && ipv6Capabilities.canIpv6DnsDnat -> {
                        findings += DnsDiagnosticFinding(
                            severity = DnsFindingSeverity.OK,
                            code = DnsFindingCode.IPV6_DNS_PROTECTED_L1
                        )
                    }
                    reachableV4 && ipv6Capabilities.bestFallbackDnsMode == Ipv6DnsMode.FILTER_REJECT_L2 -> {
                        findings += DnsDiagnosticFinding(
                            severity = DnsFindingSeverity.INFO,
                            code = DnsFindingCode.IPV6_DNS_FALLBACK_L2
                        )
                    }
                    reachableV4 && ipv6Capabilities.bestFallbackDnsMode == Ipv6DnsMode.RULE_UNREACHABLE_L3 -> {
                        findings += DnsDiagnosticFinding(
                            severity = DnsFindingSeverity.INFO,
                            code = DnsFindingCode.IPV6_DNS_FALLBACK_L3
                        )
                    }
                    ipv6Capabilities.probed &&
                        ipv6Capabilities.primaryDnsMode == Ipv6DnsMode.UNAVAILABLE &&
                        defaultChannelHasIpv6Dns -> {
                        findings += DnsDiagnosticFinding(
                            severity = DnsFindingSeverity.WARNING,
                            code = DnsFindingCode.IPV6_LEAK_RISK_NO_FILTER
                        )
                    }
                }
            }
        }

        if (privateDnsMode.equals("hostname", ignoreCase = true) && privateDnsHostname.isNotBlank()) {
            findings += DnsDiagnosticFinding(
                severity = DnsFindingSeverity.INFO,
                code = DnsFindingCode.PRIVATE_DNS_STRICT,
                detail = privateDnsHostname
            )
        }

        if (platformFakeIp || resolverResults.any { it.isFakeIp }) {
            findings += DnsDiagnosticFinding(
                severity = DnsFindingSeverity.INFO,
                code = DnsFindingCode.FAKE_IP_DETECTED
            )
        }

        val thisEgress = resolverResults.firstNotNullOfOrNull { it.egressResolverIp }
        if (!isDefaultChannel && thisEgress != null && !defaultChannelEgressIp.isNullOrBlank()) {
            if (thisEgress.equals(defaultChannelEgressIp, ignoreCase = true) && !isVpnChannel) {
                findings += DnsDiagnosticFinding(
                    severity = DnsFindingSeverity.WARNING,
                    code = DnsFindingCode.EGRESS_MATCHES_DEFAULT,
                    detail = thisEgress
                )
            } else if (!thisEgress.equals(defaultChannelEgressIp, ignoreCase = true)) {
                findings += DnsDiagnosticFinding(
                    severity = DnsFindingSeverity.OK,
                    code = DnsFindingCode.EGRESS_ISOLATED,
                    detail = thisEgress
                )
            }
        }

        return findings
    }

    fun refreshCrossChannelFindings(
        result: ChannelDnsDiagnosticResult,
        isDefaultChannel: Boolean,
        isVpnChannel: Boolean,
        isDnsFollowsChannel: Boolean,
        ipv6Capabilities: Ipv6KernelCapabilities,
        defaultChannelHasIpv6Dns: Boolean,
        defaultChannelEgressIp: String?
    ): ChannelDnsDiagnosticResult = result.copy(
        findings = assess(
            isDefaultChannel = isDefaultChannel,
            isVpnChannel = isVpnChannel,
            resolverResults = result.resolverResults,
            platformFakeIp = result.platformFakeIp,
            isDnsFollowsChannel = isDnsFollowsChannel,
            ipv6Capabilities = ipv6Capabilities,
            privateDnsMode = result.privateDnsMode,
            privateDnsHostname = result.privateDnsHostname,
            defaultChannelHasIpv6Dns = defaultChannelHasIpv6Dns,
            defaultChannelEgressIp = defaultChannelEgressIp
        )
    )
}

/**
 * Sends raw DNS queries bound directly to a channel's [Network] (`network.bindSocket`)
 * to measure resolver RTT, detect recursive egress IP / Fake-IP, and evaluate leak risk.
 */
object ChannelDnsProber {
    private val txCounter = AtomicInteger(0x3100)
    private const val WHOAMI_AKAMAI = "whoami.ds.akahelp.net"
    private const val WHOAMI_GOOGLE = "o-o.myaddr.l.google.com"
    private const val DOMESTIC_PROBE_HOST = "dns.alidns.com"
    private const val OVERSEAS_PROBE_HOST = "cloudflare.com"

    @Suppress("DEPRECATION")
    suspend fun probeChannel(
        context: Context,
        channel: NetworkChannel,
        defaultChannel: NetworkChannel?,
        defaultChannelEgressIp: String?,
        isDnsFollowsChannel: Boolean,
        ipv6Capabilities: Ipv6KernelCapabilities
    ): ChannelDnsDiagnosticResult = withContext(Dispatchers.IO) {
        val privateDnsMode = runCatching {
            Settings.Global.getString(context.contentResolver, "private_dns_mode").orEmpty()
        }.getOrDefault("")
        val privateDnsHostname = runCatching {
            Settings.Global.getString(context.contentResolver, "private_dns_specifier").orEmpty()
        }.getOrDefault("")

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.allNetworks?.firstOrNull { net ->
            cm.getLinkProperties(net)?.interfaceName == channel.interfaceName
        }

        val resolvers = buildList {
            if (network != null) {
                cm.getLinkProperties(network)?.dnsServers?.mapNotNull { it.hostAddress }?.forEach { addr ->
                    val clean = addr.trim().removePrefix("/").substringBefore('%')
                    if (clean.isNotEmpty() && clean !in this) add(clean)
                }
            }
            channel.dnsServers.forEach { addr ->
                val clean = addr.trim().removePrefix("/").substringBefore('%')
                if (clean.isNotEmpty() && clean !in this) add(clean)
            }
        }.take(4)

        val defaultHasV6Dns = defaultChannel?.dnsServers?.any { ':' in it } == true

        if (network == null) {
            val offlineResults = resolvers.map {
                ResolverProbeResult(
                    serverIp = it,
                    isIpv6 = ':' in it,
                    reachable = false,
                    error = "Interface offline"
                )
            }
            return@withContext ChannelDnsDiagnosticResult(
                channelId = channel.id,
                interfaceName = channel.interfaceName,
                probedAtMs = System.currentTimeMillis(),
                resolverResults = offlineResults,
                privateDnsMode = privateDnsMode,
                privateDnsHostname = privateDnsHostname,
                findings = ChannelDnsAnalyzer.assess(
                    isDefaultChannel = channel.isDefault,
                    isVpnChannel = channel.isVpn,
                    resolverResults = offlineResults,
                    platformFakeIp = false,
                    isDnsFollowsChannel = isDnsFollowsChannel,
                    ipv6Capabilities = ipv6Capabilities,
                    privateDnsMode = privateDnsMode,
                    privateDnsHostname = privateDnsHostname,
                    defaultChannelHasIpv6Dns = defaultHasV6Dns,
                    defaultChannelEgressIp = defaultChannelEgressIp
                )
            )
        }

        val probeHost = if (channel.isVpn) OVERSEAS_PROBE_HOST else DOMESTIC_PROBE_HOST
        val (resolverResults, platformOutcome) = coroutineScope {
            val resolverDeferreds = resolvers.map { serverIp ->
                async { probeSingleResolver(network, serverIp, probeHost) }
            }
            val platformDeferred = async {
                probePlatformResolution(network, probeHost)
            }
            resolverDeferreds.awaitAll() to platformDeferred.await()
        }

        val (platformV4, platformV6, platformFakeIp) = platformOutcome
        val findings = ChannelDnsAnalyzer.assess(
            isDefaultChannel = channel.isDefault,
            isVpnChannel = channel.isVpn,
            resolverResults = resolverResults,
            platformFakeIp = platformFakeIp,
            isDnsFollowsChannel = isDnsFollowsChannel,
            ipv6Capabilities = ipv6Capabilities,
            privateDnsMode = privateDnsMode,
            privateDnsHostname = privateDnsHostname,
            defaultChannelHasIpv6Dns = defaultHasV6Dns,
            defaultChannelEgressIp = defaultChannelEgressIp
        )

        ChannelDnsDiagnosticResult(
            channelId = channel.id,
            interfaceName = channel.interfaceName,
            probedAtMs = System.currentTimeMillis(),
            resolverResults = resolverResults,
            platformResolvedV4 = platformV4,
            platformResolvedV6 = platformV6,
            platformFakeIp = platformFakeIp,
            privateDnsMode = privateDnsMode,
            privateDnsHostname = privateDnsHostname,
            findings = findings
        )
    }

    private fun probeSingleResolver(
        network: Network,
        serverIp: String,
        fallbackAHost: String
    ): ResolverProbeResult {
        val isIpv6 = ':' in serverIp
        val targetAddr = runCatching { InetAddress.getByName(serverIp) }.getOrNull()
            ?: return ResolverProbeResult(
                serverIp = serverIp,
                isIpv6 = isIpv6,
                reachable = false,
                error = "Invalid IP"
            )

        // 1) Try Akamai whoami TXT (fast, works globally)
        val akamai = sendDnsUdpQuery(network, targetAddr, WHOAMI_AKAMAI, DnsWireCodec.TYPE_TXT, timeoutMs = 2000)
        if (akamai.response != null) {
            val whoami = DnsWireCodec.parseWhoamiTxtRecords(akamai.response.txtRecords)
            if (whoami.resolverIp != null) {
                return ResolverProbeResult(
                    serverIp = serverIp,
                    isIpv6 = isIpv6,
                    reachable = true,
                    rttMs = akamai.rttMs,
                    rcode = akamai.response.rcode,
                    egressResolverIp = whoami.resolverIp,
                    ecsPrefix = whoami.ecsPrefix
                )
            }
        }

        // 2) Try Google whoami TXT as secondary egress probe if Akamai had no whoami IP
        val google = sendDnsUdpQuery(network, targetAddr, WHOAMI_GOOGLE, DnsWireCodec.TYPE_TXT, timeoutMs = 1800)
        if (google.response != null) {
            val whoami = DnsWireCodec.parseWhoamiTxtRecords(google.response.txtRecords)
            if (whoami.resolverIp != null) {
                return ResolverProbeResult(
                    serverIp = serverIp,
                    isIpv6 = isIpv6,
                    reachable = true,
                    rttMs = google.rttMs,
                    rcode = google.response.rcode,
                    egressResolverIp = whoami.resolverIp,
                    ecsPrefix = whoami.ecsPrefix
                )
            }
        }

        // 3) Fall back to standard A query (handles local Fake-IP resolvers such as Clash 198.18.0.2)
        val aProbe = sendDnsUdpQuery(network, targetAddr, fallbackAHost, DnsWireCodec.TYPE_A, timeoutMs = 2000)
        if (aProbe.response != null) {
            val hasFakeIp = aProbe.response.aRecords.any(DnsWireCodec::isFakeIpV4)
            return ResolverProbeResult(
                serverIp = serverIp,
                isIpv6 = isIpv6,
                reachable = true,
                rttMs = aProbe.rttMs,
                rcode = aProbe.response.rcode,
                isFakeIp = hasFakeIp
            )
        }

        // If one of the TXT probes actually reached the resolver (even with NXDOMAIN/no TXT), still report reachable
        val bestReachable = listOf(akamai, google).firstOrNull { it.response != null }
        if (bestReachable?.response != null) {
            return ResolverProbeResult(
                serverIp = serverIp,
                isIpv6 = isIpv6,
                reachable = true,
                rttMs = bestReachable.rttMs,
                rcode = bestReachable.response.rcode
            )
        }

        val errMsg = aProbe.error ?: akamai.error ?: google.error ?: "Timeout"
        return ResolverProbeResult(
            serverIp = serverIp,
            isIpv6 = isIpv6,
            reachable = false,
            error = errMsg
        )
    }

    private data class UdpQueryOutcome(
        val response: DnsWireCodec.DnsResponse? = null,
        val rttMs: Long? = null,
        val error: String? = null
    )

    private fun sendDnsUdpQuery(
        network: Network,
        serverAddr: InetAddress,
        domain: String,
        qtype: Int,
        timeoutMs: Int
    ): UdpQueryOutcome {
        val txId = txCounter.incrementAndGet() and 0xFFFF
        val query = DnsWireCodec.buildQuery(domain, qtype, txId)
        val recvBuf = ByteArray(1500)
        return try {
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(serverAddr, 53))
                val startedNs = System.nanoTime()
                socket.send(DatagramPacket(query, query.size))
                val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(recvPacket)
                val rttMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                val parsed = DnsWireCodec.parseResponse(recvBuf, recvPacket.length, expectedTxId = txId)
                if (parsed != null) {
                    UdpQueryOutcome(response = parsed, rttMs = rttMs)
                } else {
                    UdpQueryOutcome(error = "Malformed DNS response")
                }
            }
        } catch (e: Exception) {
            UdpQueryOutcome(error = e.localizedMessage ?: e.javaClass.simpleName)
        }
    }

    private suspend fun probePlatformResolution(
        network: Network,
        host: String
    ): Triple<Boolean, Boolean, Boolean> = withTimeoutOrNull(2200L) {
        runCatching {
            val addrs = network.getAllByName(host)
            val v4 = addrs.any { it is Inet4Address }
            val v6 = addrs.any { it is Inet6Address }
            val fakeIp = addrs.filterIsInstance<Inet4Address>().any {
                val ip = it.hostAddress ?: ""
                DnsWireCodec.isFakeIpV4(ip)
            }
            Triple(v4, v6, fakeIp)
        }.getOrDefault(Triple(false, false, false))
    } ?: Triple(false, false, false)
}
