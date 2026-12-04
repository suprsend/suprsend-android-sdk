package app.suprsend.base

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-key trailing debounce: only the latest payload per key runs; a running [action] must check `isActive` itself.
 * Sends run in the SDK's scope (see [launchOnSdk]), which logs an unexpected exception instead of crashing the app.
 */
internal class KeyedDebouncer<P>(
    private val delayMillis: Long,
    private val action: suspend CoroutineScope.(P) -> Unit
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val lock = Any()

    fun send(key: String, payload: P) {
        synchronized(lock) {
            jobs[key]?.cancel()
            val job = launchOnSdk("Debounced action failed", CoroutineStart.LAZY) {
                delay(delayMillis)
                action(payload)
            }
            jobs[key] = job
            job.invokeOnCompletion { jobs.remove(key, job) }
            job.start()
        }
    }

    /** Cancels this debouncer's pending sends only; other SDK work keeps running. */
    fun cancelAll() {
        synchronized(lock) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
        }
    }
}
