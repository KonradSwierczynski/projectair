package com.projectair.tv.diagnostics

import android.util.Log

/**
 * The app's log: every line goes to logcat as before and into a ring buffer
 * the diagnostics screen shows and saves. UxPlay's own lines arrive through
 * [uxplay]; they are already in logcat (native code prints them), so they
 * only go to the buffer.
 */
object EventLog {
    private const val TAG = "ProjectAIR"
    private const val CAPACITY = 1000

    private val buffer = LogBuffer(CAPACITY)

    fun i(message: String) {
        Log.i(TAG, message)
        add('I', LogSource.APP, message)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
        add('W', LogSource.APP, withError(message, error))
    }

    fun e(message: String, error: Throwable? = null) {
        Log.e(TAG, message, error)
        add('E', LogSource.APP, withError(message, error))
    }

    /** A line from UxPlay; [level] is its syslog-style level (3 = error … 7 = debug). */
    fun uxplay(level: Int, message: String) {
        val text = message.trim()
        if (text.isEmpty()) return
        val letter = when {
            level <= 3 -> 'E'
            level == 4 -> 'W'
            level <= 6 -> 'I'
            else -> 'D'
        }
        add(letter, LogSource.UXPLAY, text)
    }

    /** All buffered lines, oldest first. */
    fun entries(): List<LogEntry> = buffer.snapshot()

    private fun add(level: Char, source: LogSource, message: String) {
        buffer.add(LogEntry(System.currentTimeMillis(), level, source, message))
    }

    private fun withError(message: String, error: Throwable?): String =
        if (error == null) message else "$message: ${error.javaClass.simpleName}: ${error.message}"
}
