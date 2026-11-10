package com.projectair.tv.media

/**
 * Holds items back until [delayNanos] after they arrived, and hands them out
 * in arrival order. Nothing is ever dropped here.
 *
 * The delay applies to the items already waiting too: making it shorter
 * releases them sooner, making it longer holds them longer. That is what lets
 * lip-sync be adjusted while a stream is running.
 *
 * Only [delayNanos] may be set from another thread; everything else belongs
 * to the one thread that consumes the items.
 */
class DelayLine<T>(private val clock: () -> Long = System::nanoTime) {
    private class Entry<T>(val item: T, val arrivalNanos: Long)

    private val entries = ArrayDeque<Entry<T>>()

    @Volatile
    var delayNanos = 0L
        set(value) {
            field = value.coerceAtLeast(0)
        }

    val size: Int
        get() = entries.size

    /** Adds [item], which arrived at [arrivalNanos] on the same clock. */
    fun add(item: T, arrivalNanos: Long = clock()) {
        entries.addLast(Entry(item, arrivalNanos))
    }

    /** The oldest item if its time has come, otherwise null. */
    fun pollDue(): T? {
        val head = entries.firstOrNull() ?: return null
        if (clock() - head.arrivalNanos < delayNanos) return null
        entries.removeFirst()
        return head.item
    }

    /** How long until the oldest item is due: 0 if it is, [Long.MAX_VALUE] if there is none. */
    fun nanosUntilDue(): Long {
        val head = entries.firstOrNull() ?: return Long.MAX_VALUE
        return (head.arrivalNanos + delayNanos - clock()).coerceAtLeast(0)
    }

    fun clear() {
        entries.clear()
    }
}
