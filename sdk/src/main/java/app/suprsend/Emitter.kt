package app.suprsend

import android.os.Handler
import android.os.Looper
import app.suprsend.user.preference.PreferenceAPIResponse

/**
 * Preference events, mirroring the Swift SDK's `Emitter`.
 *
 * Listeners are always called on the **main thread**, so they can update views directly.
 * Don't make blocking SDK calls (e.g. `getPreferences()`) inside a listener; start them in a
 * background coroutine instead.
 */
class Emitter internal constructor() {

    enum class Event {
        /** Local preference data changed after a successful update. `body` is the full, current data. */
        PREFERENCES_UPDATED,

        /** A preference update failed on the server or network. `error` describes why. */
        PREFERENCES_ERROR
    }

    /** Handle returned by [on]. Pass it to [off] to stop receiving that event. */
    class Listener internal constructor(val event: Event)

    private val lock = Any()
    private val listeners = LinkedHashMap<Listener, (PreferenceAPIResponse) -> Unit>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Registers [callback] for [event]. It stays active until [off] is called.
     * Called on the main thread; do not make blocking SDK calls here.
     */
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
        // Copy first, so a listener calling off() during delivery can't break the loop.
        val targets = synchronized(lock) { listeners.filterKeys { it.event == event }.toList() }
        if (targets.isEmpty()) return
        mainHandler.post {
            targets.forEach { (listener, callback) ->
                // Skip a listener removed after this event was queued (e.g. off() in onPause),
                // so callbacks never reach a screen that has already gone away.
                val stillRegistered = synchronized(lock) { listeners.containsKey(listener) }
                if (stillRegistered) callback(data)
            }
        }
    }
}
