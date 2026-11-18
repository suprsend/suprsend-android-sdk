package app.suprsend

import android.os.Handler
import android.os.Looper
import app.suprsend.user.preference.PreferenceAPIResponse

/** Preference events. Listeners are called on the main thread. */
class Emitter internal constructor() {

    enum class Event {
        /** An update succeeded; `body` is the full, current data. */
        PREFERENCES_UPDATED,

        /** An update failed; `error` describes why. */
        PREFERENCES_ERROR
    }

    /** Handle returned by [on]; pass it to [off] to stop listening. */
    class Listener internal constructor(val event: Event)

    private val lock = Any()
    private val listeners = LinkedHashMap<Listener, (PreferenceAPIResponse) -> Unit>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Registers [callback] for [event] until [off] is called. */
    fun on(event: Event, callback: (PreferenceAPIResponse) -> Unit): Listener {
        val listener = Listener(event)
        synchronized(lock) { listeners[listener] = callback }
        return listener
    }

    /** Removes one listener. */
    fun off(listener: Listener) {
        synchronized(lock) { listeners.remove(listener) }
    }

    /** Removes every listener registered for [event]. */
    fun off(event: Event) {
        synchronized(lock) { listeners.keys.removeAll { it.event == event } }
    }

    internal fun emit(event: Event, data: PreferenceAPIResponse) {
        // Copy first, so off() during delivery can't break the loop.
        val targets = synchronized(lock) { listeners.filterKeys { it.event == event }.toList() }
        if (targets.isEmpty()) return
        mainHandler.post {
            targets.forEach { (listener, callback) ->
                // Skip listeners removed after this event was queued, so callbacks never reach a closed screen.
                val stillRegistered = synchronized(lock) { listeners.containsKey(listener) }
                if (stillRegistered) callback(data)
            }
        }
    }
}
