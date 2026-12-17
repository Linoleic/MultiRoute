package com.multiroute.util

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

data class LiveSocketConnection(
    val proto: String,
    val state: String,
    val localAddr: String,
    val localPort: Int,
    val peerAddr: String,
    val peerPort: Int,
    val rxBytes: Long,
    val txBytes: Long,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val isLoopbackListen: Boolean,
    val socketKey: String
)

data class LiveProcessTrafficEntry(
    val pid: Int,
    val uid: Int,
    val processName: String,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val openTcpRxBytes: Long,
    val openTcpTxBytes: Long,
    val tcpCount: Int,
    val udpCount: Int,
    val listenCount: Int,
    val hasExternalActivity: Boolean,
    val connections: List<LiveSocketConnection>,
    val lastActiveAtMs: Long = 0L
) {
    val combinedBytesPerSec: Long get() = rxBytesPerSec + txBytesPerSec
}

data class LiveProcessSnapshot(
    val processes: List<LiveProcessTrafficEntry> = emptyList(),
    val hasRootAccess: Boolean = true,
    val socketProbeAvailable: Boolean = true,
    val sampledAtMs: Long = 0L
)

internal data class RawLiveSocket(
    val pid: Int,
    val uid: Int,
    val processName: String,
    val proto: String,
    val state: String,
    val localAddr: String,
    val localPort: Int,
    val peerAddr: String,
    val peerPort: Int,
    val rxBytes: Long,
    val txBytes: Long,
    val isLoopbackListen: Boolean,
    val socketKey: String
)

internal data class PsProcessInfo(
    val uid: Int,
    val name: String
)

/**
 * Pure parser for `/system/bin/ps` and `/system/bin/ss -tunapei` socket-level traffic.
 */
object LiveProcessTrafficParser {
    private val PS_LINE_REGEX = Regex("""^\s*(-?\d+)\s+\S+\s+(\d+)\s+(.+?)\s*$""")
    private val SS_HEADER_REGEX = Regex("""^(tcp|udp)\s+(\S+)\s+\d+\s+\d+\s+(\S+)\s+(\S+)(.*)$""")
    private val SS_USER_PROC_REGEX = Regex("""users:\(\("([^"]+)",pid=(\d+)""")
    private val SS_UID_REGEX = Regex("""\buid:(-?\d+)\b""")
    private val SS_INO_REGEX = Regex("""\bino:(\d+)\b""")
    private val BYTES_RECEIVED_REGEX = Regex("""\bbytes_received:(\d+)\b""")
    private val BYTES_ACKED_REGEX = Regex("""\bbytes_acked:(\d+)\b""")
    private val BYTES_SENT_REGEX = Regex("""\bbytes_sent:(\d+)\b""")

    internal fun parsePsProcessMap(lines: List<String>): Map<Int, PsProcessInfo> {
        val infoByPid = HashMap<Int, PsProcessInfo>()
        for (rawLine in lines) {
            val match = PS_LINE_REGEX.matchEntire(rawLine) ?: continue
            val uid = match.groupValues[1].toIntOrNull() ?: continue
            val pid = match.groupValues[2].toIntOrNull() ?: continue
            val name = match.groupValues[3].trim()
            infoByPid[pid] = PsProcessInfo(uid = uid, name = name)
        }
        return infoByPid
    }

    fun parsePsUidMap(lines: List<String>): Map<Int, Int> {
        return parsePsProcessMap(lines).mapValues { (_, info) -> info.uid }
    }

    internal fun parseSsSockets(
        lines: List<String>,
        uidByPid: Map<Int, Int>,
        nameByPid: Map<Int, String> = emptyMap()
    ): List<RawLiveSocket> {
        val sockets = ArrayList<RawLiveSocket>()
        var pending: RawLiveSocket? = null

        fun flushPending(rxBytes: Long = 0L, txBytes: Long = 0L) {
            val item = pending ?: return
            sockets.add(item.copy(rxBytes = rxBytes, txBytes = txBytes))
            pending = null
        }

        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            if (rawLine.startsWith(" ") || rawLine.startsWith("\t")) {
                if (pending != null) {
                    val rx = BYTES_RECEIVED_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val acked = BYTES_ACKED_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull()
                    val sent = BYTES_SENT_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    flushPending(rxBytes = rx, txBytes = acked ?: sent)
                }
                continue
            }

            flushPending()

            val headerMatch = SS_HEADER_REGEX.matchEntire(rawLine.trim()) ?: continue
            val proto = headerMatch.groupValues[1].lowercase()
            val state = headerMatch.groupValues[2]
            val localEndpoint = headerMatch.groupValues[3]
            val peerEndpoint = headerMatch.groupValues[4]
            val tail = headerMatch.groupValues[5]

            val userMatch = SS_USER_PROC_REGEX.find(tail)
            val uidMatch = SS_UID_REGEX.find(tail)
            // Ignore orphan kernel TIME-WAIT sockets with neither `users:` nor `uid:`.
            if (userMatch == null && uidMatch == null) continue

            val pid = userMatch?.groupValues?.get(2)?.toIntOrNull() ?: -1
            val ssProcName = userMatch?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
            val fullPsName = if (pid > 0) nameByPid[pid]?.takeIf { it.isNotBlank() } else null
            // Prefer full `ps` NAME over `ss` 15-byte truncated task comm (e.g. `om.follow.clash`).
            val processName = fullPsName ?: ssProcName ?: "kernel"
            val explicitUid = uidMatch?.groupValues?.get(1)?.toIntOrNull()

            val resolvedUid = when {
                explicitUid != null -> explicitUid
                pid > 0 && uidByPid.containsKey(pid) -> uidByPid.getValue(pid)
                pid > 0 -> 0
                else -> continue
            }

            val (localAddr, localPort) = splitHostPort(localEndpoint)
            val (peerAddr, peerPort) = splitHostPort(peerEndpoint)
            val ino = SS_INO_REGEX.find(tail)?.groupValues?.get(1)?.takeIf { it != "0" }
            val socketKey = if (ino != null) {
                "$proto:$pid:ino:$ino"
            } else {
                "$proto:$pid:$localEndpoint->$peerEndpoint"
            }
            val isLoopbackListen = state.equals("LISTEN", ignoreCase = true) && isLoopbackAddress(localAddr)

            pending = RawLiveSocket(
                pid = pid,
                uid = resolvedUid,
                processName = processName,
                proto = proto,
                state = state,
                localAddr = localAddr,
                localPort = localPort,
                peerAddr = peerAddr,
                peerPort = peerPort,
                rxBytes = 0L,
                txBytes = 0L,
                isLoopbackListen = isLoopbackListen,
                socketKey = socketKey
            )
        }
        flushPending()
        return sockets
    }

    private fun splitHostPort(endpoint: String): Pair<String, Int> {
        val lastColon = endpoint.lastIndexOf(':')
        if (lastColon <= 0 || lastColon == endpoint.length - 1) return endpoint to 0
        val host = endpoint.substring(0, lastColon).trim('[', ']')
        val port = endpoint.substring(lastColon + 1).toIntOrNull() ?: 0
        return host to port
    }

    private fun isLoopbackAddress(host: String): Boolean {
        return host == "127.0.0.1" || host == "::1" || host == "::ffff:127.0.0.1"
    }
}

/**
 * Stateful tracker computing instantaneous per-socket and per-process TCP rates across
 * consecutive `/system/bin/ss -tunapei` samples.
 */
class LiveProcessTrafficTracker(
    private val staleGapMs: Long = 15_000L
) {
    private data class PrevSocketReading(
        val rxBytes: Long,
        val txBytes: Long,
        val timestampMs: Long
    )

    private val prevBySocket = HashMap<String, PrevSocketReading>()
    private val lastActiveAtByProc = HashMap<Pair<Int, Int>, Long>()
    private var lastSampleAtMs: Long = Long.MIN_VALUE

    @Synchronized
    fun reset() {
        prevBySocket.clear()
        lastActiveAtByProc.clear()
        lastSampleAtMs = Long.MIN_VALUE
    }

    @Synchronized
    fun processSample(lines: List<String>, nowMs: Long): LiveProcessSnapshot {
        if (lastSampleAtMs != Long.MIN_VALUE && nowMs - lastSampleAtMs > staleGapMs) {
            prevBySocket.clear()
        }
        lastSampleAtMs = nowMs

        val ssMarkerIdx = lines.indexOfFirst { it.trim() == LiveProcessTrafficMonitor.MARKER_SS_START }
        val psLines = if (ssMarkerIdx >= 0) lines.subList(0, ssMarkerIdx) else lines
        val ssSection = if (ssMarkerIdx >= 0 && ssMarkerIdx + 1 < lines.size) {
            lines.subList(ssMarkerIdx + 1, lines.size)
        } else {
            emptyList()
        }
        val ssOkIdx = ssSection.indexOfFirst { it.trim() == LiveProcessTrafficMonitor.MARKER_SS_OK }
        val ssUnavailable = ssSection.any { it.trim() == LiveProcessTrafficMonitor.MARKER_SS_UNAVAILABLE }
        val socketProbeAvailable = ssOkIdx >= 0 && !ssUnavailable
        if (!socketProbeAvailable) {
            prevBySocket.clear()
            return LiveProcessSnapshot(
                processes = emptyList(),
                hasRootAccess = true,
                socketProbeAvailable = false,
                sampledAtMs = nowMs
            )
        }

        val ssLines = if (ssOkIdx + 1 < ssSection.size) ssSection.subList(ssOkIdx + 1, ssSection.size) else emptyList()
        val psInfoByPid = LiveProcessTrafficParser.parsePsProcessMap(psLines)
        val uidByPid = psInfoByPid.mapValues { (_, info) -> info.uid }
        val nameByPid = psInfoByPid.mapValues { (_, info) -> info.name }
        val rawSockets = LiveProcessTrafficParser.parseSsSockets(ssLines, uidByPid, nameByPid)

        val nextPrev = HashMap<String, PrevSocketReading>(rawSockets.size)
        val connsByProc = LinkedHashMap<Triple<Int, Int, String>, MutableList<LiveSocketConnection>>()

        for (raw in rawSockets) {
            val prev = prevBySocket[raw.socketKey]
            var rxSpeed = 0L
            var txSpeed = 0L
            if (prev != null) {
                val elapsedMs = nowMs - prev.timestampMs
                if (elapsedMs in 1..staleGapMs) {
                    val rxDelta = if (raw.rxBytes >= prev.rxBytes) raw.rxBytes - prev.rxBytes else 0L
                    val txDelta = if (raw.txBytes >= prev.txBytes) raw.txBytes - prev.txBytes else 0L
                    rxSpeed = ((rxDelta.toDouble() * 1000.0) / elapsedMs.toDouble()).roundToLong()
                    txSpeed = ((txDelta.toDouble() * 1000.0) / elapsedMs.toDouble()).roundToLong()
                }
            }
            nextPrev[raw.socketKey] = PrevSocketReading(raw.rxBytes, raw.txBytes, nowMs)

            val conn = LiveSocketConnection(
                proto = raw.proto,
                state = raw.state,
                localAddr = raw.localAddr,
                localPort = raw.localPort,
                peerAddr = raw.peerAddr,
                peerPort = raw.peerPort,
                rxBytes = raw.rxBytes,
                txBytes = raw.txBytes,
                rxBytesPerSec = rxSpeed,
                txBytesPerSec = txSpeed,
                isLoopbackListen = raw.isLoopbackListen,
                socketKey = raw.socketKey
            )
            connsByProc.getOrPut(Triple(raw.pid, raw.uid, raw.processName)) { ArrayList() }.add(conn)
        }

        prevBySocket.clear()
        prevBySocket.putAll(nextPrev)

        val entries = connsByProc.entries.map { (key, conns) ->
            val (pid, uid, procName) = key
            val sortedConns = conns.sortedWith(
                compareByDescending<LiveSocketConnection> { it.rxBytesPerSec + it.txBytesPerSec }
                    .thenBy { it.isLoopbackListen }
                    .thenByDescending { it.rxBytes + it.txBytes }
                    .thenBy { it.localPort }
            )
            var rxSec = 0L
            var txSec = 0L
            var openRx = 0L
            var openTx = 0L
            var tcpCount = 0
            var udpCount = 0
            var listenCount = 0
            var hasExternal = false
            for (c in sortedConns) {
                rxSec += c.rxBytesPerSec
                txSec += c.txBytesPerSec
                openRx += c.rxBytes
                openTx += c.txBytes
                when {
                    c.proto == "udp" -> udpCount++
                    c.state.equals("LISTEN", ignoreCase = true) -> listenCount++
                    else -> tcpCount++
                }
                if (!c.isLoopbackListen) hasExternal = true
            }
            if (rxSec + txSec > 0L) {
                lastActiveAtByProc[pid to uid] = nowMs
            }
            val lastActive = lastActiveAtByProc[pid to uid] ?: 0L
            LiveProcessTrafficEntry(
                pid = pid,
                uid = uid,
                processName = procName,
                rxBytesPerSec = rxSec,
                txBytesPerSec = txSec,
                openTcpRxBytes = openRx,
                openTcpTxBytes = openTx,
                tcpCount = tcpCount,
                udpCount = udpCount,
                listenCount = listenCount,
                hasExternalActivity = hasExternal,
                connections = sortedConns,
                lastActiveAtMs = lastActive
            )
        }.sortedWith(
            compareByDescending<LiveProcessTrafficEntry> { it.combinedBytesPerSec }
                .thenByDescending { it.lastActiveAtMs }
                .thenByDescending { it.hasExternalActivity }
                .thenByDescending { it.openTcpRxBytes + it.openTcpTxBytes }
                .thenByDescending { it.tcpCount + it.udpCount + it.listenCount }
                .thenBy { it.pid }
        )

        val liveProcKeys = connsByProc.keys.mapTo(HashSet(connsByProc.size)) { it.first to it.second }
        lastActiveAtByProc.keys.retainAll(liveProcKeys)

        return LiveProcessSnapshot(
            processes = entries,
            hasRootAccess = true,
            socketProbeAvailable = true,
            sampledAtMs = nowMs
        )
    }
}

object LiveProcessTrafficMonitor {
    internal const val MARKER_SS_START = "__MR_SS_START__"
    internal const val MARKER_SS_OK = "__MR_SS_OK__"
    internal const val MARKER_SS_UNAVAILABLE = "__MR_SS_UNAVAILABLE__"

    suspend fun sampleLiveProcesses(tracker: LiveProcessTrafficTracker): LiveProcessSnapshot =
        withContext(Dispatchers.IO) {
            if (!SuHelper.isRootAvailable()) {
                tracker.reset()
                return@withContext LiveProcessSnapshot(
                    processes = emptyList(),
                    hasRootAccess = false,
                    socketProbeAvailable = false,
                    sampledAtMs = SystemClock.elapsedRealtime()
                )
            }
            val cmd = "/system/bin/ps -A -o UID,USER,PID,NAME 2>/dev/null; " +
                "echo $MARKER_SS_START; " +
                "if [ -x /system/bin/ss ]; then echo $MARKER_SS_OK; /system/bin/ss -tunapei 2>/dev/null; " +
                "else echo $MARKER_SS_UNAVAILABLE; fi"
            val lines = runCatching { SuHelper.executeShellWithOutput(cmd, timeoutSeconds = 4) }
                .getOrDefault(emptyList())
            tracker.processSample(lines, SystemClock.elapsedRealtime())
        }
}
