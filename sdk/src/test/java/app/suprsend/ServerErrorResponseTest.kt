package app.suprsend

import app.suprsend.base.NetworkClient
import app.suprsend.base.SSConstants
import app.suprsend.model.ErrorType
import app.suprsend.testing.LocalHttpServer
import app.suprsend.testing.LocalHttpServer.Reply
import app.suprsend.user.preference.Preferences
import app.suprsend.user.preference.UserPreferenceRemote
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Server error replies through the public API and the real HTTP client: what the app gets back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServerErrorResponseTest {

    private lateinit var server: LocalHttpServer
    private val suprSend get() = SuprSend.getInstance()

    @Before
    fun setUp() {
        server = LocalHttpServer()
        SSInternal.context = RuntimeEnvironment.getApplication()
        SSInternal.suprSendData = SuprSendData(distinctId = "U1", host = "http://127.0.0.1:${server.port}", publicApiKey = "test-key")
        SSInternal.networkClient = NetworkClient()
        UserPreferenceRemote.networkClient = NetworkClient()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun trackRejectedByTheServerCarriesItsTypeAndMessage() = runBlocking<Unit> {
        server.handler = { Reply(401, errorBody("token_invalid", "Token provided doesn't belong to the user")) }

        val response = suprSend.track("viewed_home")

        assertFalse(response.isSuccess())
        assertEquals(401, response.statusCode)
        assertEquals(ErrorType.TOKEN_INVALID, response.error?.type)
        assertEquals("Token provided doesn't belong to the user", response.error?.message)
    }

    @Test
    fun userMethodRejectedByTheServerCarriesItsTypeAndMessage() = runBlocking<Unit> {
        server.handler = { Reply(401, errorBody("token_expired", "Token is expired")) }

        val response = suprSend.user.set("plan", "pro")

        assertEquals(ErrorType.TOKEN_EXPIRED, response.error?.type)
        assertEquals("Token is expired", response.error?.message)
    }

    @Test
    fun identifyRejectedByTheServerCarriesItsTypeAndMessageAndResets() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = null
        server.handler = { Reply(401, errorBody("token_invalid", "Token is invalid")) }

        val response = suprSend.identify("server-error-user")

        assertEquals(ErrorType.TOKEN_INVALID, response.error?.type)
        assertEquals("Token is invalid", response.error?.message)
        assertFalse(suprSend.isIdentified())
    }

    @Test
    fun preferenceErrorsAreUnchanged() = runBlocking<Unit> {
        val preferences = Preferences(Emitter())
        try {
            server.handler = { Reply(401, errorBody("token_invalid", "Token provided doesn't belong to this user")) }
            val unauthorized = preferences.getPreferences()
            assertEquals(401, unauthorized.statusCode)
            assertEquals(ErrorType.TOKEN_INVALID, unauthorized.error?.type)
            assertEquals("Token provided doesn't belong to this user", unauthorized.error?.message)

            // The preferences 404 has no `error` object: its top-level message is still used.
            server.handler = { Reply(404, """{"code":404,"message":"tenant 'asdf' not found"}""") }
            val notFound = preferences.getPreferences(Preferences.Args(tenantId = "asdf"))
            assertEquals(404, notFound.statusCode)
            assertEquals(ErrorType.UNKNOWN_ERROR, notFound.error?.type)
            assertEquals("tenant 'asdf' not found", notFound.error?.message)
        } finally {
            preferences.reset()
        }
    }

    @Test
    fun notificationEventRejectedByTheServerIsNotQueuedAsOffline() {
        server.handler = { Reply(500, errorBody("network_error", "upstream failed")) }

        val response = SSInternal.trackEvent(SSConstants.S_EVENT_NOTIFICATION_DELIVERED, JSONObject().put("id", "n1"))

        // Queued events report success; a server error is returned as is.
        assertFalse(response.isSuccess())
        assertEquals(500, response.statusCode)
        assertEquals(ErrorType.UNKNOWN_ERROR, response.error?.type)
    }

    private fun errorBody(type: String, message: String) =
        JSONObject().put("status", "error").put("error", JSONObject().put("type", type).put("message", message)).toString()
}
