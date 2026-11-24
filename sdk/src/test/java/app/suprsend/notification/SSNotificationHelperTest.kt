package app.suprsend.notification

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import app.suprsend.SSInternal
import app.suprsend.SuprSendData
import app.suprsend.base.notificationExecutor
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.testing.FakeNetworkClient
import com.google.firebase.messaging.RemoteMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

/** Push rendering: bad SuprSend payloads never crash the app, other pushes are ignored, PendingIntents stay apart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SSNotificationHelperTest {

    private lateinit var context: Application
    private lateinit var defaultExecutor: Executor

    /** What escaped a push task. On the real executor thread this would kill the app. */
    private val escaped = AtomicReference<Throwable>()

    private val posted
        get() = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        SSInternal.context = context
        SSInternal.suprSendData = SuprSendData(host = "https://host.test", publicApiKey = "test-key")
        SSInternal.networkClient = FakeNetworkClient()
        defaultExecutor = notificationExecutor
        // Inline, but like a real thread: anything escaping the task is recorded, not handed back to the caller.
        notificationExecutor = Executor { task ->
            try {
                task.run()
            } catch (t: Throwable) {
                escaped.set(t)
            }
        }
    }

    @After
    fun tearDown() {
        notificationExecutor = defaultExecutor
        Logger.logLevel = LogLevel.OFF
        SSInternal.loggerCallback = null
    }

    @Test
    fun malformedPayloadsDoNotEscapeTheBackgroundTask() {
        listOf(
            """{"id":"n1","actions":"x"}""",
            """{"id":"n2","actions":[1]}""",
            """{"id":"n3","timeoutAfter":"abc"}""",
            """{"id":"n4","silentPush":"maybe"}"""
        ).forEach { payload ->
            SSNotificationHelper.showSSNotification(context, payload)
            assertNull("escaped for $payload", escaped.get())
        }
        assertTrue(posted.isEmpty())
    }

    @Test
    fun validPayloadPostsOneNotification() {
        SSNotificationHelper.showSSNotification(context, """{"id":"n1","notificationTitle":"Hello","shortDescription":"Body"}""")

        assertNull(escaped.get())
        assertEquals(1, posted.size)
    }

    @Test
    fun nonSuprSendPushIsIgnored() {
        val message = RemoteMessage.Builder("app@fcm.googleapis.com").addData("title", "Not from SuprSend").build()

        SSNotificationHelper.showFCMNotification(context, message)

        assertNull(escaped.get())
        assertTrue(posted.isEmpty())
    }

    @Test
    fun throwingLoggerCallbackDoesNotEscape() {
        Logger.logLevel = LogLevel.VERBOSE
        SSInternal.loggerCallback = object : LoggerCallback {
            override fun v(tag: String, message: String) {
                throw IllegalStateException("logger broke")
            }

            override fun i(tag: String, message: String) {
                throw IllegalStateException("logger broke")
            }

            override fun e(tag: String, message: String, throwable: Throwable?) {
                throw IllegalStateException("logger broke")
            }
        }

        SSNotificationHelper.showSSNotification(context, """{"id":"n1","actions":"x"}""")

        assertNull(escaped.get())
    }

    @Test
    fun everyPendingIntentGetsItsOwnRequestCode() {
        SSNotificationHelper.showSSNotification(
            context,
            """{"id":"n1","notificationTitle":"Hello","actions":[""" +
                """{"id":"a1","title":"One","link":"https://example.com/1"},""" +
                """{"id":"a2","title":"Two","link":"https://example.com/2"}]}"""
        )

        val notification = posted.single()
        val intents = listOf(notification.contentIntent, notification.deleteIntent) + notification.actions.map { it.actionIntent }
        assertEquals(4, intents.size)
        assertEquals(4, intents.map { shadowOf(it).requestCode }.toSet().size)
    }
}
