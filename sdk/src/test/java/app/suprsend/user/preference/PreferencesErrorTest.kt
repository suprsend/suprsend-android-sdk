package app.suprsend.user.preference

import app.suprsend.RefreshUserToken
import app.suprsend.SSInternal
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ResponseStatus
import app.suprsend.testing.FakeNetworkClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Token problems and failures never throw into the app; unreadable data is an error, not an empty success. */
class PreferencesErrorTest : PreferenceTestBase() {

    private val refreshes = AtomicInteger()

    @Test
    fun malformedTokenIsSentWithoutARefresh() = runBlocking<Unit> {
        useToken("not-a-jwt") { refreshes.incrementAndGet(); "new-token" }

        val response = preferences.getPreferences()

        assertTrue(response.isSuccess())
        assertEquals(0, refreshes.get())
        assertEquals("not-a-jwt", server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun throwingRefreshDoesNotThrowAndTheRequestStillGoesOut() = runBlocking<Unit> {
        val expired = expiredJwt()
        useToken(expired) {
            refreshes.incrementAndGet()
            throw IllegalStateException("backend down")
        }

        val response = preferences.getPreferences()

        assertTrue(response.isSuccess())
        assertEquals(1, refreshes.get())
        assertEquals(expired, server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun failureLogNamesThePreferencePath() = runBlocking<Unit> {
        val logged = CopyOnWriteArrayList<String>()
        Logger.logLevel = LogLevel.ERROR
        SSInternal.loggerCallback = object : LoggerCallback {
            override fun v(tag: String, message: String) {}
            override fun i(tag: String, message: String) {}
            override fun e(tag: String, message: String, throwable: Throwable?) {
                logged.add(message)
            }
        }
        try {
            server.handler = { FakeNetworkClient.status(404, """{"code":404,"message":"tenant 'asdf' not found"}""") }

            preferences.getPreferences()
            preferences.getCategory("marketing")

            assertEquals(
                listOf("Preferences GET preference/ failed", "Preferences GET preference/category/marketing/ failed"),
                logged.map { it.substringBefore(":") }
            )
        } finally {
            Logger.logLevel = LogLevel.OFF
            SSInternal.loggerCallback = null
        }
    }

    @Test
    fun unexpectedExceptionBecomesAnErrorResponse() = runBlocking<Unit> {
        server.handler = { throw IllegalStateException("boom") }

        val response = preferences.getPreferences()

        assertEquals(ResponseStatus.ERROR, response.status)
    }

    @Test
    fun debouncedUpdateWithMalformedTokenIsSent() {
        loadSeed()
        useToken("not-a-jwt") { "new-token" }

        assertTrue(preferences.updateCategoryPreference("marketing", PreferenceOptions.OPT_OUT).isSuccess())
        waitForDebounce()

        assertTrue(errors.isEmpty())
        assertEquals("not-a-jwt", server.patches().single().headers["x-ss-signature"])
    }

    @Test
    fun categoriesWithAnUnexpectedShapeAreAnError() = runBlocking<Unit> {
        respond { request -> if (request.endpoint == "/category/") FakeNetworkClient.ok("""{"meta":{"count":0}}""") else null }

        val response = preferences.getCategories()

        assertEquals(ResponseStatus.ERROR, response.status)
        assertNull(response.body)
    }

    /** Turns JWT on with [token] stored; [refresh] answers the SDK's requests for a new one. */
    private fun useToken(token: String, refresh: () -> String) {
        SSInternal.suprSendData.userToken = token
        val callback: RefreshUserToken = { _, _ -> refresh() }
        SSInternal.suprSendData.refreshUserToken = callback
    }

    private fun expiredJwt(): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun encode(json: String) = encoder.encodeToString(json.toByteArray())
        val exp = System.currentTimeMillis() / 1000 - 60
        return "${encode("""{"alg":"HS256","typ":"JWT"}""")}.${encode("""{"exp":$exp}""")}.sig"
    }
}
