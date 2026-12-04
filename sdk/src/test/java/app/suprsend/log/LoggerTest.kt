package app.suprsend.log

import app.suprsend.SSInternal
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** The app's LoggerCallback gets exactly what logcat gets at the chosen level. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LoggerTest {

    private val messages = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        SSInternal.loggerCallback = object : LoggerCallback {
            override fun v(tag: String, message: String) {
                messages.add("v:$message")
            }

            override fun i(tag: String, message: String) {
                messages.add("i:$message")
            }

            override fun e(tag: String, message: String, throwable: Throwable?) {
                messages.add("e:$message")
            }
        }
    }

    @After
    fun tearDown() {
        Logger.logLevel = LogLevel.OFF
        SSInternal.loggerCallback = null
    }

    @Test
    fun callbackGetsNothingWhenLoggingIsOff() {
        Logger.logLevel = LogLevel.OFF
        logOneOfEach()
        assertEquals(emptyList<String>(), messages)
    }

    @Test
    fun callbackGetsOnlyMessagesAtOrAboveTheLevel() {
        Logger.logLevel = LogLevel.INFO
        logOneOfEach()
        assertEquals(listOf("i:info", "e:error"), messages)
    }

    @Test
    fun callbackGetsEverythingAtVerbose() {
        Logger.logLevel = LogLevel.VERBOSE
        logOneOfEach()
        assertEquals(listOf("v:verbose", "i:info", "e:error"), messages)
    }

    private fun logOneOfEach() {
        Logger.v("t", "verbose")
        Logger.i("t", "info")
        Logger.e("t", "error")
    }
}
