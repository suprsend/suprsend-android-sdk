package app.suprsend.base

import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseError
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/**
 * Reads the server's error reply, `{"error": {"type": "token_invalid", "message": "…"}}`, for the event and preferences
 * APIs alike, as the web SDK does. A missing `type` or `message` stays null.
 */
internal object ServerError {

    /** The `error` object of [reply], or null when there's none. */
    fun fromJson(reply: JSONObject?): ResponseError? {
        if (reply == null || reply.isNull("error")) return null
        val error = reply.opt("error") as? JSONObject ?: return null
        return ResponseError(
            type = error.stringOrNull("type")?.let { typeFromWire(it) },
            message = error.stringOrNull("message")
        )
    }

    /** Same as [fromJson] for a raw reply body; null when it isn't a JSON object. */
    fun fromBody(body: String?): ResponseError? {
        val text = body?.trim()
        if (text.isNullOrEmpty()) return null
        return try {
            fromJson(JSONObject(text))
        } catch (e: JSONException) {
            null
        }
    }

    private fun typeFromWire(raw: String): ErrorType = when (raw.toUpperCase(Locale.ROOT)) {
        "VALIDATION_ERROR" -> ErrorType.VALIDATION_ERROR
        "PERMISSION_DENIED" -> ErrorType.PERMISSION_DENIED
        "UNSUPPORTED_ACTION" -> ErrorType.UNSUPPORTED_ACTION
        "TOKEN_INVALID" -> ErrorType.TOKEN_INVALID
        "TOKEN_EXPIRED" -> ErrorType.TOKEN_EXPIRED
        "NOT_FOUND" -> ErrorType.NOT_FOUND
        // NETWORK_ERROR is only for requests that got no reply (it queues notification events for a retry), so a server
        // reply can't claim it.
        else -> ErrorType.UNKNOWN_ERROR
    }

    private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else opt(key)?.toString()
}
