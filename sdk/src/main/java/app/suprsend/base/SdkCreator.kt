package app.suprsend.base

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

internal val sdkExecutorService: ExecutorService by lazy { Executors.newFixedThreadPool(1) }
internal val inboxExecutorService: ExecutorService by lazy { Executors.newFixedThreadPool(1) }
internal val appExecutorService: ExecutorService by lazy { Executors.newFixedThreadPool(1) }

// No exception handler on purpose: SDK errors become responses, so anything escaping comes from app callbacks.
internal val sdkCoroutineScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob()) }

// Handler-based instead of Dispatchers.Main to avoid depending on kotlinx-coroutines-android; always posts.
internal object MainThreadDispatcher : CoroutineDispatcher() {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        handler.post(block)
    }
}
