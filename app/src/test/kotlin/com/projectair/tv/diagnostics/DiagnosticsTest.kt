package com.projectair.tv.diagnostics

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private val utc = ZoneOffset.UTC

    private fun entry(i: Int) = LogEntry(i.toLong(), 'I', LogSource.APP, "line $i")

    @Test
    fun `the buffer keeps the most recent lines in order`() {
        val buffer = LogBuffer(3)
        for (i in 1..5) buffer.add(entry(i))
        assertEquals(listOf("line 3", "line 4", "line 5"), buffer.snapshot().map { it.message })
    }

    @Test
    fun `a very long line is cut`() {
        val buffer = LogBuffer(1)
        buffer.add(LogEntry(0, 'I', LogSource.UXPLAY, "x".repeat(10_000)))
        assertEquals(LogBuffer.MAX_MESSAGE_LENGTH + 1, buffer.snapshot().single().message.length)
    }

    @Test
    fun `the buffer can be written from several threads`() {
        val buffer = LogBuffer(10_000)
        val threads = List(4) { t -> Thread { repeat(1000) { buffer.add(entry(t * 1000 + it)) } } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(4000, buffer.snapshot().size)
    }

    @Test
    fun `a line is formatted like logcat`() {
        val line = LogEntry(3_723_120, 'W', LogSource.UXPLAY, "hello").format(utc)
        assertEquals("01:02:03.120 W uxplay: hello", line)
    }

    @Test
    fun `the report lists the facts and then the log`() {
        val report = DiagnosticsReport.build(
            title = "Diagnostics",
            facts = listOf("Model" to "XK10T", "Port" to "7000"),
            logTitle = "Log",
            log = listOf(entry(1000), entry(2000)),
            nowMs = 0,
            zone = utc,
        )
        val lines = report.lines()
        assertEquals("Diagnostics", lines[0])
        assertEquals("1970-01-01 00:00:00 +00:00", lines[1])
        assertEquals("Model  XK10T", lines[3])
        assertEquals("Port   7000", lines[4])
        assertTrue(report.contains("Log (2)\n00:00:01.000 I app: line 1000\n00:00:02.000 I app: line 2000\n"))
    }

    @Test
    fun `the report file name carries the time`() {
        assertEquals("projectair-report-20261110-214503.txt", DiagnosticsReport.fileName(1_794_347_103_000, utc))
    }
}
