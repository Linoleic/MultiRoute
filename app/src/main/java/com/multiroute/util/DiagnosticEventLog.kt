package com.multiroute.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lightweight in-app rolling event ring buffer so key routing, failover, and probe events
 * remain visible in diagnostic reports and the interactive timeline even when system logcat wraps.
 */
object DiagnosticEventLog {
    const val DEFAULT_CAPACITY = 80
    private const val MAX_MESSAGE_LENGTH = 320

    enum class EventCategory {
        ALL,
        ROUTE_SYNC,
        FAILOVER,
        DUAL_SIM,
        OTHER
    }

    data class Entry(
        val timestampMs: Long,
        val level: String,
        val tag: String,
        val message: String
    )

    private val entries = ArrayDeque<Entry>(DEFAULT_CAPACITY)
    private val _entriesFlow = MutableStateFlow<List<Entry>>(emptyList())
    val entriesFlow: StateFlow<List<Entry>> = _entriesFlow.asStateFlow()

    fun categoryOf(tag: String): EventCategory = when (tag) {
        "RouteSync" -> EventCategory.ROUTE_SYNC
        "Failover", "FailoverProbe" -> EventCategory.FAILOVER
        "DualSim" -> EventCategory.DUAL_SIM
        else -> EventCategory.OTHER
    }

    fun filterEntries(entries: List<Entry>, category: EventCategory): List<Entry> {
        if (category == EventCategory.ALL) return entries
        return entries.filter { categoryOf(it.tag) == category }
    }

    fun record(
        tag: String,
        message: String,
        level: String = "I",
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val sanitizedMsg = message
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (sanitizedMsg.isEmpty()) return

        val boundedMsg = if (sanitizedMsg.length > MAX_MESSAGE_LENGTH) {
            sanitizedMsg.take(MAX_MESSAGE_LENGTH - 3) + "..."
        } else {
            sanitizedMsg
        }
        val cleanTag = tag.trim().ifEmpty { "MultiRoute" }
        val cleanLevel = level.trim().ifEmpty { "I" }.take(1).uppercase(Locale.US)

        synchronized(entries) {
            while (entries.size >= DEFAULT_CAPACITY) {
                entries.removeFirst()
            }
            entries.addLast(
                Entry(
                    timestampMs = timestampMs,
                    level = cleanLevel,
                    tag = cleanTag,
                    message = boundedMsg
                )
            )
            _entriesFlow.value = entries.toList()
        }
    }

    fun snapshot(maxEntries: Int = DEFAULT_CAPACITY): List<Entry> {
        if (maxEntries <= 0) return emptyList()
        synchronized(entries) {
            if (entries.isEmpty()) return emptyList()
            val fromIndex = (entries.size - maxEntries).coerceAtLeast(0)
            return entries.drop(fromIndex)
        }
    }

    fun formatRecent(
        maxEntries: Int = 60,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<String> {
        val list = snapshot(maxEntries)
        if (list.isEmpty()) return emptyList()
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).apply {
            this.timeZone = timeZone
        }
        return list.map { entry ->
            "${fmt.format(Date(entry.timestampMs))} ${entry.level}/${entry.tag}: ${entry.message}"
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            _entriesFlow.value = emptyList()
        }
    }
}
