package app.suprsend.base

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Debounced sends run in the SDK's scope: a failing send never crashes the app or stops later sends, only the latest
 * payload per key is sent, and cancelAll drops only this debouncer's pending sends.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class KeyedDebouncerTest {

    /** Runs [block] and returns what reached the default uncaught exception handler meanwhile (on a device: a crash). */
    private fun captureUncaught(block: () -> Unit): List<Throwable> {
        val uncaught = Collections.synchronizedList(mutableListOf<Throwable>())
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught.add(error) }
        try {
            block()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        return uncaught.toList()
    }

    @Test
    fun failedSendIsNotThrownToTheAppAndLaterSendsStillRun() {
        val failed = CountDownLatch(1)
        val sent = CountDownLatch(1)
        val debouncer = KeyedDebouncer<String>(DELAY_MILLIS) { payload ->
            if (payload == "bad") {
                failed.countDown()
                throw IllegalStateException("boom")
            }
            sent.countDown()
        }

        val uncaught = captureUncaught {
            debouncer.send("key", "bad")
            assertTrue("the failing send never ran", failed.await(WAIT_SECONDS, TimeUnit.SECONDS))
            Thread.sleep(100) // let the failure finish propagating
            debouncer.send("key", "good")
            assertTrue("a send after a failure didn't run", sent.await(WAIT_SECONDS, TimeUnit.SECONDS))
        }

        assertEquals(emptyList<Throwable>(), uncaught)
    }

    @Test
    fun onlyTheLatestPayloadPerKeyIsSent() {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(2)
        val debouncer = KeyedDebouncer<String>(DELAY_MILLIS) { payload ->
            sent.add(payload)
            done.countDown()
        }

        debouncer.send("a", "a1")
        debouncer.send("a", "a2")
        debouncer.send("b", "b1")

        assertTrue(done.await(WAIT_SECONDS, TimeUnit.SECONDS))
        Thread.sleep(DELAY_MILLIS * 3) // a replaced send would have run by now
        assertEquals(setOf("a2", "b1"), sent.toSet())
        assertEquals(2, sent.size)
    }

    @Test
    fun cancelAllDropsPendingSendsButOtherSdkWorkStillRuns() {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        val debouncer = KeyedDebouncer<String>(DELAY_MILLIS) { payload -> sent.add(payload) }
        val otherWork = CountDownLatch(1)

        debouncer.send("a", "a1")
        debouncer.cancelAll()
        launchOnSdk("other work") { otherWork.countDown() }

        assertTrue("SDK work after cancelAll didn't run", otherWork.await(WAIT_SECONDS, TimeUnit.SECONDS))
        Thread.sleep(DELAY_MILLIS * 3)
        assertEquals(emptyList<String>(), sent.toList())
    }

    private companion object {
        const val DELAY_MILLIS = 100L
        const val WAIT_SECONDS = 5L
    }
}
