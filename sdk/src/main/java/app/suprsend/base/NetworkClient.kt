package app.suprsend.base

import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.utils.urlEncode
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

// Numbers every request so its response line can be matched to it: calls run in parallel and their lines interleave.
// Shared by all clients (the SDK has one for events and one for preferences).
private val requestNumbers = AtomicInteger()

fun createSubUrl(keyValues: Map<String, String?>): String {
    var subUrl = ""
    keyValues.forEach { (key, value) ->
        if (value != null)
            subUrl = "$subUrl&$key=${urlEncode(value)}"
    }
    return subUrl
}

open class NetworkClient {

    // Without timeouts HttpURLConnection waits forever on a stalled connection. Vars so tests can shorten them.
    internal var connectTimeoutMillis = 15_000
    internal var readTimeoutMillis = 30_000

    open fun httpCall(
        url: String,
        authorization: String = "",
        date: String = "",
        requestJson: String? = null,
        requestMethod: String = "POST",
        headers: Map<String, String>? = null
    ): ApiResponse {
        // Two log entries per call: "#n POST <url>" when sent and "#n -> <status> in <ms>" when answered.
        // Bodies carry user data (email, phone, push token), so they're added only at VERBOSE.
        val number = "#${requestNumbers.incrementAndGet()}"
        val startedAt = System.nanoTime()
        val logBodies = Logger.isEnabled(LogLevel.VERBOSE)
        Logger.i(SSConstants.TAG_SUPRSEND, "$number $requestMethod $url" + if (logBodies && requestJson != null) " | request: $requestJson" else "")
        if (!NetworkInfo.isConnected()) {
            Logger.i(SSConstants.TAG_SUPRSEND, "$number -> not sent: no internet connection")
            return ApiResponse(
                status = ResponseStatus.ERROR,
                statusCode = 500,
                errorType = ErrorType.NETWORK_ERROR,
                message = "Internet connection is not available"
            )
        }
        var connection: HttpURLConnection? = null
        var statusCode = 500
        var responseReceived = false
        var failure: Exception? = null
        val response = StringBuilder()

        try {
            val url = URL(url)
            connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.requestMethod = requestMethod
            connection.setRequestProperty("Content-Type", "application/json")
            if (authorization.isNotBlank())
                connection.addRequestProperty("Authorization", authorization)
            if (date.isNotBlank())
                connection.addRequestProperty("Date", date)

            headers?.forEach { (key, value) ->
                connection.addRequestProperty(key, value)
            }

            connection.useCaches = false
            if (requestMethod.equals("POST", true) || requestJson != null)
                connection.doOutput = true
            connection.doInput = true

            //Send request. As UTF-8 bytes: DataOutputStream.writeBytes kept only the low byte of each char,
            //which corrupted every non-ASCII character.
            if (requestJson != null) {
                connection.outputStream.use { it.write(requestJson.toByteArray(Charsets.UTF_8)) }
            }

            //Get Response. Read the status first: for 4xx/5xx `inputStream` throws, and reading the
            //code after it used to report every error as 500.
            statusCode = connection.responseCode
            responseReceived = true
            val inputStream = if (statusCode >= 400) connection.errorStream else connection.inputStream
            inputStream?.let { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { bufferedReader ->
                    var line: String?
                    while (bufferedReader.readLine().also { line = it } != null) {
                        response.append(line)
                        response.append('\r')
                    }
                }
            }
        } catch (e: Exception) {
            failure = e
        } finally {
            connection?.disconnect()
        }
        val responseStr = response.toString()
        val elapsed = "${(System.nanoTime() - startedAt) / 1_000_000} ms"
        val error = failure
        if (error == null) {
            val responsePart = if (logBodies && responseStr.isNotBlank()) " | response: ${responseStr.trimEnd()}" else ""
            Logger.i(SSConstants.TAG_SUPRSEND, "$number -> $statusCode in $elapsed$responsePart")
        } else if (responseReceived) {
            Logger.e(SSConstants.TAG_SUPRSEND, "$number -> $statusCode in $elapsed, reading the response failed: ${describe(error)}", error)
        } else {
            Logger.e(SSConstants.TAG_SUPRSEND, "$number -> failed in $elapsed: ${describe(error)}", error)
        }

        // Set only when no HTTP response arrived (DNS, timeout, connection reset), so callers can tell a transport
        // failure from a real HTTP 500. NETWORK_ERROR also lets notification events be queued for a retry.
        val transportFailure = if (responseReceived) null else failure
        return ApiResponse(
            status = if (statusCode >= 400) ResponseStatus.ERROR else ResponseStatus.SUCCESS,
            statusCode = statusCode,
            body = responseStr,
            errorType = if (transportFailure != null) ErrorType.NETWORK_ERROR else null,
            exception = transportFailure,
            message = transportFailure?.let { it.message ?: it.javaClass.simpleName }
        )
    }

    private fun describe(e: Exception): String = "${e.javaClass.simpleName}: ${e.message}"
}
