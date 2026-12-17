package com.multiroute.util

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class UidActiveSocketProcess(
    val pid: Int,
    val processName: String,
    val tcpCount: Int,
    val udpCount: Int,
    val listenCount: Int,
    val hasExternalActivity: Boolean,
    val tcpRxBytes: Long,
    val tcpTxBytes: Long,
    val samplePorts: List<Int>
)

data class UidRunningProcess(
    val pid: Int,
    val user: String,
    val name: String
)

data class PsParseResult(
    val uidByPid: Map<Int, Int>,
    val userProcesses: List<UidRunningProcess>,
    val kernelThreadCount: Int
)

data class UidProcessInspectionResult(
    val uid: Int,
    val activeSocketProcesses: List<UidActiveSocketProcess>,
    val otherRunningProcesses: List<UidRunningProcess>,
    val totalOtherRunningProcessCount: Int,
    val kernelThreadCount: Int,
    val associatedPackages: List<String>,
    val socketProbeAvailable: Boolean,
    val hasRootAccess: Boolean,
    val sampledAtMs: Long
)

/**
 * Inspects live processes and active network sockets belonging to a given Android UID.
 * Historical traffic is aggregated per-UID by the kernel, so this provides a rigorous
 * point-in-time snapshot of candidate processes rather than claiming historical PID attribution.
 */
object UidProcessInspector {
    private const val MARKER_SS_START = "__MR_SS_START__"
    private const val MARKER_SS_OK = "__MR_SS_OK__"
    private const val MARKER_SS_UNAVAILABLE = "__MR_SS_UNAVAILABLE__"

    private val PS_LINE_REGEX = Regex("""^\s*(-?\d+)\s+(\S+)\s+(\d+)\s+(.+?)\s*$""")
    private val SS_HEADER_REGEX = Regex("""^(tcp|udp)\s+(\S+)\s+\d+\s+\d+\s+(\S+)\s+(\S+)(.*)$""")
    private val SS_USER_PROC_REGEX = Regex("""users:\(\("([^"]+)",pid=(\d+)""")
    private val SS_UID_REGEX = Regex("""\buid:(-?\d+)\b""")
    private val BYTES_RECEIVED_REGEX = Regex("""\bbytes_received:(\d+)\b""")
    private val BYTES_ACKED_REGEX = Regex("""\bbytes_acked:(\d+)\b""")
    private val BYTES_SENT_REGEX = Regex("""\bbytes_sent:(\d+)\b""")

    private class SocketProcessAcc(
        val pid: Int,
        val processName: String
    ) {
        var tcpCount: Int = 0
        var udpCount: Int = 0
        var listenCount: Int = 0
        var hasExternalActivity: Boolean = false
        var tcpRxBytes: Long = 0L
        var tcpTxBytes: Long = 0L
        val ports = LinkedHashSet<Int>()
    }

    private data class ParsedSocketHeader(
        val proto: String,
        val state: String,
        val localAddr: String,
        val localPort: Int,
        val pid: Int,
        val processName: String,
        val resolvedUid: Int
    )

    fun parsePsOutput(lines: List<String>, targetUid: Int): PsParseResult {
        val uidByPid = HashMap<Int, Int>()
        val userProcesses = ArrayList<UidRunningProcess>()
        var kernelThreadCount = 0

        for (rawLine in lines) {
            val match = PS_LINE_REGEX.matchEntire(rawLine) ?: continue
            val uid = match.groupValues[1].toIntOrNull() ?: continue
            val user = match.groupValues[2]
            val pid = match.groupValues[3].toIntOrNull() ?: continue
            val name = match.groupValues[4].trim()
            if (name.isEmpty()) continue

            uidByPid[pid] = uid
            if (uid == targetUid) {
                if (name.startsWith("[") && name.endsWith("]")) {
                    kernelThreadCount++
                } else {
                    userProcesses.add(UidRunningProcess(pid = pid, user = user, name = name))
                }
            }
        }
        return PsParseResult(
            uidByPid = uidByPid,
            userProcesses = userProcesses,
            kernelThreadCount = kernelThreadCount
        )
    }

    fun parseSsOutput(
        lines: List<String>,
        targetUid: Int,
        uidByPid: Map<Int, Int> = emptyMap()
    ): List<UidActiveSocketProcess> {
        val accByPidName = LinkedHashMap<Pair<Int, String>, SocketProcessAcc>()
        var pendingHeader: ParsedSocketHeader? = null
        var pendingMatch = false

        fun flushPending(rxBytes: Long = 0L, txBytes: Long = 0L) {
            val h = pendingHeader ?: return
            if (pendingMatch && h.resolvedUid == targetUid) {
                val key = h.pid to h.processName
                val acc = accByPidName.getOrPut(key) { SocketProcessAcc(h.pid, h.processName) }
                when {
                    h.proto == "udp" -> acc.udpCount++
                    h.state.equals("LISTEN", ignoreCase = true) -> acc.listenCount++
                    else -> acc.tcpCount++
                }
                if (!(h.state.equals("LISTEN", ignoreCase = true) && isLoopbackAddress(h.localAddr))) {
                    acc.hasExternalActivity = true
                }
                if (h.localPort > 0) {
                    acc.ports.add(h.localPort)
                }
                acc.tcpRxBytes += rxBytes
                acc.tcpTxBytes += txBytes
            }
            pendingHeader = null
            pendingMatch = false
        }

        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            val isIndented = rawLine.startsWith(" ") || rawLine.startsWith("\t")
            if (isIndented) {
                if (pendingMatch && pendingHeader != null) {
                    val rx = BYTES_RECEIVED_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val acked = BYTES_ACKED_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull()
                    val sent = BYTES_SENT_REGEX.find(rawLine)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val tx = acked ?: sent
                    flushPending(rxBytes = rx, txBytes = tx)
                }
                continue
            }

            // New top-level socket line: flush any prior socket that had no tcp_info line.
            flushPending()

            val headerMatch = SS_HEADER_REGEX.matchEntire(rawLine.trim()) ?: continue
            val proto = headerMatch.groupValues[1].lowercase()
            val state = headerMatch.groupValues[2]
            val localEndpoint = headerMatch.groupValues[3]
            val tail = headerMatch.groupValues[5]

            val userMatch = SS_USER_PROC_REGEX.find(tail)
            val uidMatch = SS_UID_REGEX.find(tail)

            // Orphan kernel sockets (e.g. TIME-WAIT) have neither `users:` nor `uid:` -> ignore.
            if (userMatch == null && uidMatch == null) continue

            val processName = userMatch?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: "kernel"
            val pid = userMatch?.groupValues?.get(2)?.toIntOrNull() ?: -1
            val explicitUid = uidMatch?.groupValues?.get(1)?.toIntOrNull()

            val resolvedUid = when {
                explicitUid != null -> explicitUid
                pid > 0 && uidByPid.containsKey(pid) -> uidByPid.getValue(pid)
                pid > 0 -> 0 // iproute2 `ss` omits `uid:0` on root sockets
                else -> continue
            }

            val (localAddr, localPort) = splitHostPort(localEndpoint)
            pendingHeader = ParsedSocketHeader(
                proto = proto,
                state = state,
                localAddr = localAddr,
                localPort = localPort,
                pid = pid,
                processName = processName,
                resolvedUid = resolvedUid
            )
            pendingMatch = resolvedUid == targetUid
        }
        flushPending()

        return accByPidName.values
            .map { acc ->
                UidActiveSocketProcess(
                    pid = acc.pid,
                    processName = acc.processName,
                    tcpCount = acc.tcpCount,
                    udpCount = acc.udpCount,
                    listenCount = acc.listenCount,
                    hasExternalActivity = acc.hasExternalActivity,
                    tcpRxBytes = acc.tcpRxBytes,
                    tcpTxBytes = acc.tcpTxBytes,
                    samplePorts = acc.ports.sorted().take(4)
                )
            }
            .sortedWith(
                compareByDescending<UidActiveSocketProcess> { it.hasExternalActivity }
                    .thenByDescending { it.tcpRxBytes + it.tcpTxBytes }
                    .thenByDescending { it.tcpCount + it.udpCount + it.listenCount }
                    .thenBy { it.pid }
            )
    }

    fun parseCombinedShellOutput(
        lines: List<String>,
        targetUid: Int,
        associatedPackages: List<String> = emptyList(),
        sampledAtMs: Long = System.currentTimeMillis()
    ): UidProcessInspectionResult {
        val ssMarkerIdx = lines.indexOfFirst { it.trim() == MARKER_SS_START }
        val psLines = if (ssMarkerIdx >= 0) lines.subList(0, ssMarkerIdx) else lines
        val ssSection = if (ssMarkerIdx >= 0 && ssMarkerIdx + 1 < lines.size) {
            lines.subList(ssMarkerIdx + 1, lines.size)
        } else {
            emptyList()
        }

        val ssOkIdx = ssSection.indexOfFirst { it.trim() == MARKER_SS_OK }
        val ssUnavailable = ssSection.any { it.trim() == MARKER_SS_UNAVAILABLE }
        val socketProbeAvailable = ssOkIdx >= 0 && !ssUnavailable
        val ssLines = if (ssOkIdx >= 0 && ssOkIdx + 1 < ssSection.size) {
            ssSection.subList(ssOkIdx + 1, ssSection.size)
        } else {
            emptyList()
        }

        val psResult = parsePsOutput(psLines, targetUid)
        val activeSockets = if (socketProbeAvailable) {
            parseSsOutput(ssLines, targetUid, psResult.uidByPid)
        } else {
            emptyList()
        }

        val activePids = activeSockets.asSequence().map { it.pid }.filter { it > 0 }.toSet()
        val remaining = psResult.userProcesses.filter { it.pid !in activePids }

        return UidProcessInspectionResult(
            uid = targetUid,
            activeSocketProcesses = activeSockets,
            otherRunningProcesses = remaining,
            totalOtherRunningProcessCount = remaining.size,
            kernelThreadCount = psResult.kernelThreadCount,
            associatedPackages = associatedPackages,
            socketProbeAvailable = socketProbeAvailable,
            hasRootAccess = true,
            sampledAtMs = sampledAtMs
        )
    }

    suspend fun inspect(context: Context, uid: Int): UidProcessInspectionResult = withContext(Dispatchers.IO) {
        val packages = resolvePackagesForUid(context, uid)
        if (!SuHelper.isRootAvailable()) {
            return@withContext UidProcessInspectionResult(
                uid = uid,
                activeSocketProcesses = emptyList(),
                otherRunningProcesses = emptyList(),
                totalOtherRunningProcessCount = 0,
                kernelThreadCount = 0,
                associatedPackages = packages,
                socketProbeAvailable = false,
                hasRootAccess = false,
                sampledAtMs = System.currentTimeMillis()
            )
        }

        val cmd = "/system/bin/ps -A -o UID,USER,PID,NAME 2>/dev/null; " +
            "echo $MARKER_SS_START; " +
            "if [ -x /system/bin/ss ]; then echo $MARKER_SS_OK; /system/bin/ss -tunapei 2>/dev/null; " +
            "else echo $MARKER_SS_UNAVAILABLE; fi"
        val lines = runCatching { SuHelper.executeShellWithOutput(cmd, timeoutSeconds = 4) }
            .getOrDefault(emptyList())

        parseCombinedShellOutput(
            lines = lines,
            targetUid = uid,
            associatedPackages = packages,
            sampledAtMs = System.currentTimeMillis()
        )
    }

    internal fun resolvePackagesForUid(context: Context, uid: Int): List<String> {
        if (uid < 0) return emptyList()
        val pm = context.packageManager
        val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())
        return pkgs.distinct().map { pkg ->
            val label = runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() && it != pkg }
            if (label != null) "$label ($pkg)" else pkg
        }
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
