package app.suprsend.base

import app.suprsend.log.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-key trailing debounce, like the Swift SDK's `KeyedDebouncer`.
 *
 * [send] returns immediately (it never blocks the caller). For each key only the latest payload
 * runs, [delayMillis] after its last [send]. Earlier payloads for that key are cancelled while
 * still waiting. Cancelling cannot interrupt an [action] that is already running (HTTP is
 * blocking), so actions check `isActive` after their request returns.
 */
internal class KeyedDebouncer<P>(
    private val delayMillis: Long,
    private val action: suspend CoroutineScope.(P) -> Unit
) {
    // Last resort: an unexpected exception in a background send must never crash the host app.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            Logger.e(SSConstants.TAG_SUPRSEND, "Debounced action failed", error)
        }
    )
    private val jobs = ConcurrentHashMap<String, Job>()
    private val lock = Any()

    fun send(key: String, payload: P) {
        synchronized(lock) {
            jobs[key]?.cancel()
            val job = scope.launch(start = CoroutineStart.LAZY) {
                delay(delayMillis)
                action(payload)
            }
            jobs[key] = job
            job.invokeOnCompletion { jobs.remove(key, job) }
            job.start()
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
        }
    }
}
