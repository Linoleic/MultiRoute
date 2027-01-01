package com.multiroute.util

import android.net.Network
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import com.multiroute.util.NetworkUtils.InternetProbeResult
import com.multiroute.util.NetworkUtils.MIN_ATTEMPT_BUDGET_MS
import com.multiroute.util.NetworkUtils.PROBE_CONCURRENT_HARD_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.PROBE_CONNECT_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.PROBE_DNS_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.PROBE_PER_URL_CAP_MS
import com.multiroute.util.NetworkUtils.PROBE_READ_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.PROBE_RTT_HARD_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.PROBE_STABILIZE_CONNECT_TIMEOUT_MS
import com.multiroute.util.NetworkUtils.resolveProbeUrls

/** Bound-network reachability and RTT checks share a DNS executor and monotonic deadlines. */
internal object NetworkProbe {
    internal fun raceProbes(timeoutMs: Long, tasks: List<() -> Boolean>): Boolean {
        if (tasks.isEmpty()) return false
        val completion = ExecutorCompletionService<Boolean>(dnsExecutor)
        val futures = ArrayList<Future<Boolean>>(tasks.size)
        val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(1L) * 1_000_000L
        try {
            for (task in tasks) {
                futures.add(completion.submit(Callable { runCatching { task() }.getOrDefault(false) }))
            }
            repeat(futures.size) {
                val remainNs = (deadlineNs - System.nanoTime()).coerceAtLeast(0L)
                if (remainNs <= 0L) return false
                val done = runCatching { completion.poll(remainNs, TimeUnit.NANOSECONDS) }.getOrNull()
                    ?: return false
                if (runCatching { done.get() }.getOrDefault(false)) {
                    return true
                }
            }
            return false
        } finally {
            for (future in futures) {
                future.cancel(true)
            }
        }
    }

    private val dnsExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "multiroute-dns").apply { isDaemon = true }
    }

    internal fun remainingBudgetMs(deadlineNs: Long, nowNs: Long = System.nanoTime()): Long =
        ((deadlineNs - nowNs) / 1_000_000L).coerceAtLeast(0L)

    internal fun boundedStepTimeoutMs(
        deadlineNs: Long,
        maxStepMs: Int,
        nowNs: Long = System.nanoTime()
    ): Int = remainingBudgetMs(deadlineNs, nowNs)
        .coerceAtMost(maxStepMs.toLong())
        .toInt()
        .coerceAtLeast(0)

    internal fun selectRepresentativeRtt(firstRttMs: Long, secondRttMs: Long?): Long {
        val first = firstRttMs.coerceAtLeast(1L)
        return if (secondRttMs != null && secondRttMs > 0L) {
            minOf(first, secondRttMs)
        } else {
            first
        }
    }

    internal fun resolveHostWithTimeout(
        network: Network,
        host: String,
        timeoutMs: Long
    ): InetAddress? {
        if (timeoutMs <= 0L) return null
        val future = dnsExecutor.submit<InetAddress> { network.getByName(host) }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    internal fun parseHttpStatusCode(statusLine: String?): Int? {
        val trimmed = statusLine?.trim()?.takeIf { it.startsWith("HTTP/") } ?: return null
        val parts = trimmed.split(Regex("\\s+"))
        return parts.getOrNull(1)?.toIntOrNull()
    }

    /**
     * Rapidly probes whether [network] has working public Internet access via lightweight HTTP 204
     * and measures the pure TCP handshake 1-RTT in milliseconds (excluding DNS resolution and HTTP
     * body round-trips) for HTTP endpoints. When [stabilizeRtt] is true, performs an immediate second
     * TCP handshake to the resolved IP and picks the minimum to filter radio wake-up spikes.
     */
    fun probeNetworkRtt(
        network: Network,
        customUrl: String? = null,
        stabilizeRtt: Boolean = true
    ): InternetProbeResult {
        val probeUrls = resolveProbeUrls(customUrl)
        val totalDeadlineNs = System.nanoTime() + PROBE_RTT_HARD_TIMEOUT_MS * 1_000_000L

        for (probeUrl in probeUrls) {
            if (remainingBudgetMs(totalDeadlineNs) < MIN_ATTEMPT_BUDGET_MS) break
            val attemptDeadlineNs = if (probeUrls.size > 1) {
                minOf(totalDeadlineNs, System.nanoTime() + PROBE_PER_URL_CAP_MS * 1_000_000L)
            } else {
                totalDeadlineNs
            }
            val (result, hardRouteFail) = probeSingleUrl(network, probeUrl, attemptDeadlineNs, stabilizeRtt)
            if (result.reachable) return result
            if (hardRouteFail) break
        }
        return InternetProbeResult(reachable = false, rttMs = null)
    }

    private fun probeSingleUrl(
        network: Network,
        probeUrl: String,
        deadlineNs: Long,
        stabilizeRtt: Boolean
    ): Pair<InternetProbeResult, Boolean> {
        val url = runCatching { URL(probeUrl) }.getOrNull()
            ?: return InternetProbeResult(false, null) to false
        if (url.protocol.equals("http", ignoreCase = true)) {
            var socket: Socket? = null
            try {
                val host = url.host
                val port = if (url.port > 0) url.port else 80
                val dnsTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_DNS_TIMEOUT_MS.toInt()).toLong()
                val addr = resolveHostWithTimeout(network, host, dnsTimeout)
                    ?: return InternetProbeResult(false, null) to false
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_READ_TIMEOUT_MS)
                if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) {
                    return InternetProbeResult(false, null) to false
                }

                socket = network.socketFactory.createSocket()
                socket.soTimeout = readTimeout
                val startedNs = System.nanoTime()
                socket.connect(InetSocketAddress(addr, port), connectTimeout)
                val firstRttMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)

                val path = buildString {
                    append(url.path.ifEmpty { "/" })
                    url.query?.let { append('?').append(it) }
                }
                val hostHeader = if (url.port > 0 && url.port != 80) "$host:${url.port}" else host
                val request = "GET $path HTTP/1.1\r\n" +
                    "Host: $hostHeader\r\n" +
                    "User-Agent: Mozilla/5.0 (Android; Mobile)\r\n" +
                    "Connection: close\r\n\r\n"
                val out = socket.getOutputStream()
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()

                val statusLine = socket.getInputStream().bufferedReader().readLine()
                val code = parseHttpStatusCode(statusLine)
                if (InternetProbePolicy.isSuccessStatus(code)) {
                    try { socket.close() } catch (_: Exception) {}
                    socket = null

                    val secondRttMs = if (stabilizeRtt && remainingBudgetMs(deadlineNs) >= 500L) {
                        runCatching {
                            val stepTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_STABILIZE_CONNECT_TIMEOUT_MS)
                            if (stepTimeout < MIN_ATTEMPT_BUDGET_MS) return@runCatching null
                            network.socketFactory.createSocket().use { s2 ->
                                val t0 = System.nanoTime()
                                s2.connect(InetSocketAddress(addr, port), stepTimeout)
                                ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                            }
                        }.getOrNull()
                    } else null

                    return InternetProbeResult(
                        reachable = true,
                        rttMs = selectRepresentativeRtt(firstRttMs, secondRttMs)
                    ) to false
                }
            } catch (_: NoRouteToHostException) {
                return InternetProbeResult(false, null) to true
            } catch (_: BindException) {
                return InternetProbeResult(false, null) to true
            } catch (_: Exception) {
                // Try fallback probe URL
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        } else {
            var conn: HttpURLConnection? = null
            try {
                val dnsTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_DNS_TIMEOUT_MS.toInt()).toLong()
                resolveHostWithTimeout(network, url.host, dnsTimeout)
                    ?: return InternetProbeResult(false, null) to false
                val connectTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_CONNECT_TIMEOUT_MS)
                val readTimeout = boundedStepTimeoutMs(deadlineNs, PROBE_READ_TIMEOUT_MS)
                if (connectTimeout < MIN_ATTEMPT_BUDGET_MS || readTimeout < MIN_ATTEMPT_BUDGET_MS) {
                    return InternetProbeResult(false, null) to false
                }

                val startedNs = System.nanoTime()
                conn = network.openConnection(url) as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeout
                conn.readTimeout = readTimeout
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                val code = conn.responseCode
                if (InternetProbePolicy.isSuccessStatus(code)) {
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    return InternetProbeResult(reachable = true, rttMs = elapsedMs) to false
                }
            } catch (_: NoRouteToHostException) {
                return InternetProbeResult(false, null) to true
            } catch (_: BindException) {
                return InternetProbeResult(false, null) to true
            } catch (_: Exception) {
                // Try fallback probe URL
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        return InternetProbeResult(reachable = false, rttMs = null) to false
    }

    /**
     * Rapidly probes whether [network] has working public Internet access via lightweight HTTP 204.
     * Races all built-in endpoints concurrently (or probes [customUrl] with one quick retry) to
     * prevent single-endpoint timeouts or cellular wake-up hiccups from causing false offline reports.
     */
    fun checkNetworkInternet(network: Network, customUrl: String? = null): Boolean {
        val urls = resolveProbeUrls(customUrl)
        val deadlineNs = System.nanoTime() + PROBE_CONCURRENT_HARD_TIMEOUT_MS * 1_000_000L
        if (urls.size == 1) {
            val (first, hardFail) = probeSingleUrl(network, urls[0], deadlineNs, stabilizeRtt = false)
            if (first.reachable) return true
            if (hardFail || remainingBudgetMs(deadlineNs) < 700L) return false
            runCatching { Thread.sleep(200L) }
            return probeSingleUrl(network, urls[0], deadlineNs, stabilizeRtt = false).first.reachable
        }
        return raceProbes(
            timeoutMs = PROBE_CONCURRENT_HARD_TIMEOUT_MS,
            tasks = urls.map { url ->
                { probeSingleUrl(network, url, deadlineNs, stabilizeRtt = false).first.reachable }
            }
        )
    }
}
