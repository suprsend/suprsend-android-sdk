package app.suprsend.log

import android.util.Log
import app.suprsend.SSInternal

/** Logs to logcat and to the app's [LoggerCallback], both only at or above [logLevel] (OFF by default). */
internal object Logger {

    var logLevel = LogLevel.OFF

    fun i(tag: String, message: String) {
        if (!isLogAllowed(LogLevel.INFO.num)) return
        SSInternal.loggerCallback?.i(tag, message)
        Log.i(tag, message)
    }

    fun v(tag: String, message: String) {
        if (!isLogAllowed(LogLevel.VERBOSE.num)) return
        SSInternal.loggerCallback?.v(tag, message)
        Log.v(tag, message)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (!isLogAllowed(LogLevel.ERROR.num)) return
        SSInternal.loggerCallback?.e(tag, message, throwable)
        Log.e(tag, message, throwable)
    }

    fun e(tag: String, throwable: Throwable? = null) {
        if (!isLogAllowed(LogLevel.ERROR.num)) return
        SSInternal.loggerCallback?.e(tag, "", throwable)
        Log.e(tag, "", throwable)
    }

    /** Whether messages at [level] are logged, e.g. to add details only at VERBOSE. */
    fun isEnabled(level: LogLevel): Boolean = isLogAllowed(level.num)

    private fun isLogAllowed(level: Int): Boolean {
        return logLevel.num <= level
    }

}
