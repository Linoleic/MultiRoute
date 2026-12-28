package com.multiroute.hotspot

/** Validates the app_process bridge's machine-readable command acknowledgement. */
internal object HotspotBridgeOutputParser {
    fun parse(args: Array<out String>, lines: List<String>): Result<List<String>> {
        val errorLine = lines.firstOrNull { it.trim().startsWith("ERR:") }
        if (errorLine != null) {
            return Result.failure(IllegalStateException(errorLine.trim().removePrefix("ERR:").trim()))
        }

        val command = args.firstOrNull()
        val needsAcknowledgement = command == "start-tethering" ||
            command == "stop-tethering" ||
            command == "set-config"
        if (needsAcknowledgement && lines.none { it.trim() == "OK" }) {
            return Result.failure(IllegalStateException("bridge_ack_missing"))
        }
        if (lines.isEmpty()) {
            return Result.failure(IllegalStateException("bridge_output_empty"))
        }
        return Result.success(lines)
    }
}
