package com.projectair.tv.service

/**
 * Turns a running total (frames, bytes) into a rate per second, from the
 * change between two readings. Not thread-safe.
 */
class RateMeter {
    private var lastCount = 0L
    private var lastTimeMs = -1L

    /**
     * Records [count] at [nowMs] and returns the rate per second since the
     * previous reading; 0 for the first one. A total that went down was
     * restarted, so it counts from zero.
     */
    fun update(count: Long, nowMs: Long): Double {
        val previousCount = if (count < lastCount) 0L else lastCount
        val previousTime = lastTimeMs
        lastCount = count
        lastTimeMs = nowMs
        if (previousTime < 0 || nowMs <= previousTime) return 0.0
        return (count - previousCount) * 1000.0 / (nowMs - previousTime)
    }

    /** Forgets the previous reading, e.g. when a new session starts. */
    fun reset() {
        lastCount = 0
        lastTimeMs = -1
    }
}
