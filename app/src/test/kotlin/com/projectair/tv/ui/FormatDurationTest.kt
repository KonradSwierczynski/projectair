package com.projectair.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatDurationTest {
    @Test
    fun `minutes and seconds`() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("0:09", formatDuration(9_999))
        assertEquals("3:45", formatDuration(225_000))
    }

    @Test
    fun `hours from an hour on`() {
        assertEquals("1:00:00", formatDuration(3_600_000))
        assertEquals("2:03:04", formatDuration((2 * 3600 + 3 * 60 + 4) * 1000L))
    }
}
