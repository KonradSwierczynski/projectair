package com.projectair.tv.diagnostics

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The text of a saved diagnostics report: the facts shown on screen, then the whole log. */
object DiagnosticsReport {

    fun build(
        title: String,
        facts: List<Pair<String, String>>,
        logTitle: String,
        log: List<LogEntry>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        appendLine(title)
        appendLine(STAMP.format(Instant.ofEpochMilli(nowMs).atZone(zone)))
        appendLine()
        val width = facts.maxOfOrNull { it.first.length } ?: 0
        for ((label, value) in facts) {
            appendLine("${label.padEnd(width)}  $value")
        }
        appendLine()
        appendLine("$logTitle (${log.size})")
        for (entry in log) {
            appendLine(entry.format(zone))
        }
    }

    /** "projectair-report-20261110-214503.txt" */
    fun fileName(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "projectair-report-" + FILE_STAMP.format(Instant.ofEpochMilli(nowMs).atZone(zone)) + ".txt"

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")
    private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
}
