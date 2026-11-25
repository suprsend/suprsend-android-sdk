package app.suprsend.base

import app.suprsend.SSInternal
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.testing.LocalHttpServer
import app.suprsend.testing.LocalHttpServer.Reply
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** The real HTTP layer against a local server: encoding, error bodies, transport failures, logging. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NetworkClientTest {

    private lateinit var server: LocalHttpServer
    private val client = NetworkClient()

    @Before
    fun setUp() {
        SSInternal.context = RuntimeEnvironment.getApplication()
        server = LocalHttpServer()
    }

    @After
    fun tearDown() {
        server.close()
        Logger.logLevel = LogLevel.OFF
        SSInternal.loggerCallback = null
    }

    @Test
    fun nonAsciiBodyArrivesAsUtf8() {
        val json = """{"name":"नमस्ते 😀 é"}"""

        val response = client.httpCall(url = server.url(), requestJson = json)

        assertTrue(response.isSuccess())
        val request = server.requests.single()
        assertEquals(json, String(request.body, Charsets.UTF_8))
        assertEquals("application/json", request.headers["content-type"])
    }

    @Test
    fun utf8ResponseIsDecoded() {
        server.handler = { Reply(200, """{"name":"नमस्ते"}""") }

        val response = client.httpCall(url = server.url(), requestMethod = "GET")

        assertEquals("नमस्ते", JSONObject(response.body!!).getString("name"))
    }

    @Test
    fun errorStatusReturnsTheErrorBody() {
        server.handler = { Reply(400, """{"error":"bad"}""") }

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertEquals(ResponseStatus.ERROR, response.status)
        assertEquals(400, response.statusCode)
        assertEquals("bad", JSONObject(response.body!!).getString("error"))
        // `error` is a string here, not the server's {type, message} object: nothing to read, but a failed response
        // always has an error.
        assertNotNull(response.error)
        assertNull(response.error?.type)
        assertNull(response.error?.message)
        assertNull(response.exception)
    }

    @Test
    fun errorReplyCarriesTheServerTypeAndMessage() {
        server.handler = { Reply(401, """{"status":"error","error":{"message":"Token is invalid","type":"token_invalid"}}""") }

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertEquals(ResponseStatus.ERROR, response.status)
        assertEquals(401, response.statusCode)
        assertEquals(ErrorType.TOKEN_INVALID, response.error?.type)
        assertEquals("Token is invalid", response.error?.message)
        assertNull(response.exception)
    }

    @Test
    fun serverErrorTypesMapToErrorTypes() {
        val cases = linkedMapOf(
            "token_expired" to ErrorType.TOKEN_EXPIRED,
            "TOKEN_INVALID" to ErrorType.TOKEN_INVALID,
            "validation_error" to ErrorType.VALIDATION_ERROR,
            "permission_denied" to ErrorType.PERMISSION_DENIED,
            "not_found" to ErrorType.NOT_FOUND,
            "something_new" to ErrorType.UNKNOWN_ERROR,
            // NETWORK_ERROR means no HTTP reply arrived (it queues notification events for a retry); a server can't claim it.
            "network_error" to ErrorType.UNKNOWN_ERROR
        )
        cases.forEach { (wire, expected) ->
            server.handler = { Reply(400, """{"error":{"type":"$wire","message":"m"}}""") }

            val response = client.httpCall(url = server.url(), requestJson = "{}")

            assertEquals(wire, expected, response.error?.type)
            assertEquals(wire, "m", response.error?.message)
        }
    }

    @Test
    fun errorWithoutATypeKeepsTheMessage() {
        server.handler = { Reply(403, """{"error":{"message":"Forbidden"}}""") }

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertNull(response.error?.type)
        assertEquals("Forbidden", response.error?.message)
    }

    @Test
    fun nonJsonErrorReplyHasNoTypeOrMessage() {
        server.handler = { Reply(502, "<html>Bad gateway</html>") }

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertEquals(502, response.statusCode)
        assertNotNull(response.error)
        assertNull(response.error?.type)
        assertNull(response.error?.message)
        assertNull(response.exception)
    }

    @Test
    fun successReplyIsNotReadAsAnError() {
        server.handler = { Reply(202, """{"status":"success","error":{"type":"token_invalid","message":"x"}}""") }

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertEquals(ResponseStatus.SUCCESS, response.status)
        assertNull(response.error)
    }

    @Test
    fun unreachableHostIsANetworkError() {
        val closedPort = ServerSocket(0).use { it.localPort }

        val response = client.httpCall(url = "http://127.0.0.1:$closedPort/v2/event", requestJson = "{}")

        assertEquals(ResponseStatus.ERROR, response.status)
        assertEquals(ErrorType.NETWORK_ERROR, response.error?.type)
        assertNotNull(response.exception)
        assertNotNull(response.error?.message)
    }

    @Test
    fun stalledServerTimesOutAsANetworkError() {
        server.handler = { Reply(200, "{}".toByteArray(), delayMillis = 3000) }
        client.readTimeoutMillis = 200
        val started = System.currentTimeMillis()

        val response = client.httpCall(url = server.url(), requestJson = "{}")

        assertEquals(ErrorType.NETWORK_ERROR, response.error?.type)
        assertNotNull(response.exception)
        assertTrue("returned after the read timeout, not the server delay", System.currentTimeMillis() - started < 2000)
    }

    @Test
    fun verboseLogsTheRequestThenTheResponseLinkedByNumber() {
        server.handler = { Reply(200, """{"echo":"pong"}""") }
        val entries = recordLogs(LogLevel.VERBOSE)

        client.httpCall(url = server.url(), requestJson = """{"ping":1}""")

        assertEquals(entries.joinToString("\n"), 2, entries.size)
        val (sent, received) = entries
        val number = sent.message.substringBefore(' ')
        assertTrue(number, number.matches(Regex("#\\d+")))
        assertEquals("i", sent.level)
        assertEquals("$number POST ${server.url()} | request: {\"ping\":1}", sent.message)
        assertEquals("i", received.level)
        assertTrue(
            received.message,
            received.message.matches(Regex("${Regex.escape(number)} -> 200 in \\d+ ms \\| response: \\{\"echo\":\"pong\"}"))
        )
    }

    @Test
    fun requestAndResponseBodiesAreNotLoggedAtInfo() {
        server.handler = { Reply(200, """{"echo":"reply-secret"}""") }
        val entries = recordLogs(LogLevel.INFO)

        client.httpCall(url = server.url(), requestJson = """{"email":"secret@example.com"}""")

        assertEquals(entries.joinToString("\n"), 2, entries.size)
        assertTrue(entries[0].message, entries[0].message.matches(Regex("#\\d+ POST ${Regex.escape(server.url())}")))
        assertTrue(entries[1].message, entries[1].message.matches(Regex("#\\d+ -> 200 in \\d+ ms")))
        assertTrue(entries.none { it.message.contains("secret@example.com") || it.message.contains("reply-secret") })
    }

    @Test
    fun getRequestLogsNoRequestPart() {
        val entries = recordLogs(LogLevel.VERBOSE)

        client.httpCall(url = server.url(), requestMethod = "GET")

        assertTrue(entries[0].message, entries[0].message.matches(Regex("#\\d+ GET ${Regex.escape(server.url())}")))
    }

    @Test
    fun transportFailureLogsOneErrorWithTheException() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val entries = recordLogs(LogLevel.VERBOSE)

        client.httpCall(url = "http://127.0.0.1:$closedPort/v2/event", requestJson = "{}")

        assertEquals(entries.joinToString("\n"), 2, entries.size)
        val number = entries[0].message.substringBefore(' ')
        assertEquals("i", entries[0].level)
        assertEquals("e", entries[1].level)
        assertTrue(entries[1].message, entries[1].message.startsWith("$number -> failed in "))
        assertNotNull(entries[1].throwable)
    }

    @Test
    fun eachCallGetsItsOwnNumberAcrossClients() {
        val entries = recordLogs(LogLevel.INFO)

        client.httpCall(url = server.url(), requestJson = "{}")
        NetworkClient().httpCall(url = server.url(), requestJson = "{}")

        val numbers = entries.map { it.message.substringBefore(' ') }
        assertEquals(4, numbers.size)
        assertEquals(numbers[0], numbers[1])
        assertEquals(numbers[2], numbers[3])
        assertNotEquals(numbers[0], numbers[2])
    }

    private class Entry(val level: String, val message: String, val throwable: Throwable?) {
        override fun toString() = "$level: $message"
    }

    /** Sets the log level and collects what the SDK hands to the app's logger, with the level it used. */
    private fun recordLogs(level: LogLevel): MutableList<Entry> {
        val entries = CopyOnWriteArrayList<Entry>()
        Logger.logLevel = level
        SSInternal.loggerCallback = object : LoggerCallback {
            override fun v(tag: String, message: String) {
                entries.add(Entry("v", message, null))
            }

            override fun i(tag: String, message: String) {
                entries.add(Entry("i", message, null))
            }

            override fun e(tag: String, message: String, throwable: Throwable?) {
                entries.add(Entry("e", message, throwable))
            }
        }
        return entries
    }
}
