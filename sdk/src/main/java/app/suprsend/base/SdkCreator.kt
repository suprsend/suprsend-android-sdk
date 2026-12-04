package app.suprsend.base

import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import app.suprsend.log.Logger
import app.suprsend.model.ApiResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

/** Renders pushes one at a time, off the caller's thread. A var so tests can run tasks inline. */
@VisibleForTesting
internal var notificationExecutor: Executor = Executors.newFixedThreadPool(1)

// No exception handler on purpose: SDK errors become responses, so anything escaping comes from app callbacks.
internal val sdkCoroutineScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob()) }

/**
 * Where identify, track, reset and user calls run. They run in parallel with no ordering between them, so a call made
 * after another can finish first. `SSInternal` keeps token refresh to one at a time. A var so tests can swap it.
 */
@VisibleForTesting
internal var sdkDispatcher: CoroutineDispatcher = Dispatchers.IO

/**
 * Runs blocking SDK work on [sdkDispatcher], so the calling suspend function is safe to call from the main thread.
 * An unexpected exception becomes an error response instead of reaching the app.
 */
internal suspend fun sdkCall(block: () -> ApiResponse): ApiResponse = withContext(sdkDispatcher) {
    try {
        block()
    } catch (e: Exception) {
        Logger.e(SSConstants.TAG_SUPRSEND, "SDK call failed", e)
        ApiResponse.failure(e)
    }
}

/**
 * [sdkCall] for other response types: an unexpected exception becomes [onFailure]'s error response instead of
 * reaching the app. Cancellation still propagates, so a cancelled caller stops.
 */
internal suspend fun <T> sdkCall(onFailure: (Exception) -> T, block: suspend () -> T): T = withContext(sdkDispatcher) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e(SSConstants.TAG_SUPRSEND, "SDK call failed", e)
        onFailure(e)
    }
}

/** Callback form of an [sdkCall]: runs on [sdkDispatcher] and answers on the main thread. */
internal fun sdkCallWithCallback(callback: ResponseCallback<ApiResponse>, block: suspend () -> ApiResponse): Cancellable =
    launchWithCallback(callback, { ApiResponse.failure(it) }, sdkDispatcher, block)

// Handler-based instead of Dispatchers.Main to avoid depending on kotlinx-coroutines-android; always posts.
internal object MainThreadDispatcher : CoroutineDispatcher() {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        handler.post(block)
    }
}
