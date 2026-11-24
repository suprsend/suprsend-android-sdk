package app.suprsend.base

import app.suprsend.log.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs [block], starting on [startOn], and delivers its result (or [onFailure] on exception) to [callback] on the
 * main thread unless the returned [Cancellable] was cancelled first.
 */
internal fun <T> launchWithCallback(
    callback: ResponseCallback<T>,
    onFailure: (Exception) -> T,
    startOn: CoroutineDispatcher = MainThreadDispatcher,
    block: suspend () -> T
): Cancellable {
    val job = sdkCoroutineScope.launch(startOn) {
        val response = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(SSConstants.TAG_SUPRSEND, "Request failed", e)
            onFailure(e)
        }
        // Outside the try, so an exception thrown by the callback is not reported back to it.
        withContext(MainThreadDispatcher) {
            if (isActive) callback.onResponse(response)
        }
    }
    return object : Cancellable {
        override fun cancel() = job.cancel()
    }
}

/** Runs [block] on [sdkDispatcher] without reporting a result, for calls the SDK makes on its own (push events, FCM token). */
internal fun launchOnSdk(name: String, block: suspend () -> Unit) {
    sdkCoroutineScope.launch(sdkDispatcher) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(SSConstants.TAG_SUPRSEND, name, e)
        }
    }
}
