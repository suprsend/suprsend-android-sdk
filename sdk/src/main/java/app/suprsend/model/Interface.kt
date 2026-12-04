package app.suprsend.model

/**
 * The result of identify, track, reset, changeTenant and the user methods. Like the preference responses and the web
 * and Swift SDKs, a failure carries [error], with its type and message.
 */
data class ApiResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    /** The server's reply, as received. */
    val body: String? = null,
    /** Set whenever [status] is ERROR. Its type and message are null when the server gave no reason. */
    val error: ResponseError? = null,
    /** The cause of a network failure or an unexpected exception. */
    val exception: Exception? = null
) {
    fun isSuccess(): Boolean {
        return status == ResponseStatus.SUCCESS
    }

    companion object {
        internal fun error(type: ErrorType?, message: String?, statusCode: Int? = null, exception: Exception? = null) =
            ApiResponse(status = ResponseStatus.ERROR, statusCode = statusCode, error = ResponseError(type, message), exception = exception)

        /** An unexpected exception, reported as an error response instead of being thrown. */
        internal fun failure(e: Exception) = error(ErrorType.UNKNOWN_ERROR, e.message ?: e.javaClass.simpleName, exception = e)
    }
}

/** Why a request failed, in [ApiResponse] and the preference responses. */
data class ResponseError(
    /** Error type, e.g. validation, network or an invalid user token. */
    val type: ErrorType? = null,
    /** Error message. */
    val message: String? = null
)

enum class ResponseStatus {
    SUCCESS, ERROR
}

enum class ErrorType {
    VALIDATION_ERROR,
    NETWORK_ERROR,
    UNKNOWN_ERROR,
    PERMISSION_DENIED,
    UNSUPPORTED_ACTION,
    NOT_FOUND,
    TOKEN_INVALID,
    TOKEN_EXPIRED,
}
