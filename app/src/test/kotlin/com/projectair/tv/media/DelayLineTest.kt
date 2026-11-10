package com.projectair.tv.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DelayLineTest {
    private var now = 0L
    private val line = DelayLine<Int> { now }

    private fun drain(): List<Int> = generateSequence { line.pollDue() }.toList()

    @Test
    fun `without a delay items pass straight through`() {
        line.add(1)
        line.add(2)
        assertEquals(0, line.nanosUntilDue())
        assertEquals(listOf(1, 2), drain())
        assertEquals(Long.MAX_VALUE, line.nanosUntilDue())
    }

    @Test
    fun `items are held for the delay`() {
        line.delayNanos = 100
        line.add(1)
        now = 99
        assertNull(line.pollDue())
        assertEquals(1, line.nanosUntilDue())
        now = 100
        assertEquals(1, line.pollDue())
    }

    @Test
    fun `order is kept and nothing is dropped`() {
        line.delayNanos = 50
        for (i in 0 until 1000) {
            line.add(i)
            now += 1
        }
        now += 1000
        assertEquals((0 until 1000).toList(), drain())
    }

    @Test
    fun `a shorter delay releases waiting items sooner`() {
        line.delayNanos = 500
        line.add(1)
        now = 100
        line.add(2)
        now = 200
        assertNull(line.pollDue())
        line.delayNanos = 100
        // 1 arrived 200 ago, 2 arrived 100 ago: both are due now, in order
        assertEquals(listOf(1, 2), drain())
    }

    @Test
    fun `a longer delay holds waiting items longer`() {
        line.delayNanos = 100
        line.add(1)
        now = 50
        line.delayNanos = 300
        now = 150
        assertNull(line.pollDue())
        now = 300
        assertEquals(1, line.pollDue())
    }

    @Test
    fun `the arrival time can be given`() {
        line.delayNanos = 100
        now = 1000
        line.add(1, arrivalNanos = 950)
        assertEquals(50, line.nanosUntilDue())
    }

    @Test
    fun `clear empties it`() {
        line.delayNanos = 100
        line.add(1)
        line.add(2)
        line.clear()
        assertEquals(0, line.size)
        now = 1000
        assertNull(line.pollDue())
    }

    @Test
    fun `a negative delay counts as none`() {
        line.delayNanos = -5
        assertEquals(0, line.delayNanos)
    }
}
