package app.suprsend.user.preference

import app.suprsend.Emitter
import app.suprsend.SuprSend
import org.junit.Assert
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs [action] and waits for the next [event] (updates are debounced 1s, then sent). Listeners run on the main
 * thread, which is free in instrumented tests, so the latch is released from there.
 */
internal fun awaitEvent(event: Emitter.Event, timeoutSeconds: Long = 5, action: () -> Unit): PreferenceAPIResponse {
    val emitter = SuprSend.getInstance().emitter
    val latch = CountDownLatch(1)
    val received = AtomicReference<PreferenceAPIResponse>()
    val listener = emitter.on(event) {
        received.set(it)
        latch.countDown()
    }
    try {
        action()
        Assert.assertTrue("No $event within ${timeoutSeconds}s", latch.await(timeoutSeconds, TimeUnit.SECONDS))
    } finally {
        emitter.off(listener)
    }
    return received.get()
}

internal fun PreferenceData?.refundPromotion(): Category? = this?.sections?.get(0)?.subcategories?.get(0)
