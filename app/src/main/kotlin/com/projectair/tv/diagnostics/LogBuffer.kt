package com.projectair.tv.diagnostics

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where a log line came from. */
enum class LogSource(val label: String) {
    APP("app"),
    UXPLAY("uxplay"),
}

/** One line of the log. [level] is one of 'E', 'W', 'I', 'D', as in logcat. */
data class LogEntry(
    val timeMs: Long,
    val level: Char,
    val source: LogSource,
    val message: String,
) {
    /** "21:45:03.120 I app: message", in [zone]. */
    fun format(zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(timeMs).atZone(zone)) + " $level ${source.label}: $message"

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}

/**
 * The most recent [capacity] log lines; older ones are forgotten. Safe to use
 * from any thread: UxPlay writes to it from its own threads.
 */
class LogBuffer(private val capacity: Int) {
    private val entries = ArrayDeque<LogEntry>(capacity)

    fun add(entry: LogEntry) {
        val trimmed = if (entry.message.length > MAX_MESSAGE_LENGTH) {
            entry.copy(message = entry.message.take(MAX_MESSAGE_LENGTH) + "…")
        } else {
            entry
        }
        synchronized(entries) {
            if (entries.size >= capacity) entries.removeFirst()
            entries.addLast(trimmed)
        }
    }

    /** All lines, oldest first. */
    fun snapshot(): List<LogEntry> = synchronized(entries) { entries.toList() }

    companion object {
        /** Long enough for a parameter-set dump, short enough to keep the buffer small. */
        const val MAX_MESSAGE_LENGTH = 2000
    }
}
