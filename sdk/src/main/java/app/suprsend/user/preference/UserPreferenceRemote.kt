package app.suprsend.user.preference

import app.suprsend.SSInternal
import app.suprsend.base.NetworkClient
import app.suprsend.base.SSConstants
import app.suprsend.log.Logger
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import org.json.JSONObject
import java.net.URLEncoder

/** HTTP layer for `v1/user/{distinct_id}/preference/…`, the same routes the Swift and web SDKs use. */
internal object UserPreferenceRemote {

    @Volatile
    var networkClient = NetworkClient()

    /**
     * Performs one request for [distinctId]. The caller captures the id when the user acts, so a
     * request that fires after a logout can never be sent to the next user's account.
     */
    fun call(
        distinctId: String?,
        path: String?,
        query: List<Pair<String, String?>>,
        method: String = "GET",
        body: String? = null
    ): RemoteResult {
        if (distinctId.isNullOrBlank()) {
            return RemoteResult.failure(validationError("User isn't authenticated. Call identify method before performing any action"))
        }
        val tokenStatus = SSInternal.refreshTokenIfRequired(distinctId = distinctId)
        if (!tokenStatus.isSuccess()) {
            Logger.e(SSConstants.TAG_SUPRSEND, tokenStatus.message ?: "Token refresh failed", tokenStatus.exception)
            return RemoteResult.from(tokenStatus)
        }
        val response = networkClient.httpCall(
            url = buildUrl(SSInternal.suprSendData.host, distinctId, path, query),
            authorization = SSInternal.suprSendData.publicApiKey ?: "",
            requestMethod = method,
            requestJson = body,
            headers = SSInternal.addSSSignature()
        )
        return RemoteResult.from(response).also { result ->
            result.error?.let { Logger.e(SSConstants.TAG_SUPRSEND, "Preferences $method $path failed: ${result.statusCode} ${it.type} ${it.message}") }
        }
    }

    /** `host/v1/user/{id}/preference/[path/]?k=v&…`; null query values are skipped. Trailing slashes match the Swift SDK. */
    fun buildUrl(host: String, distinctId: String, path: String?, query: List<Pair<String, String?>>): String {
        val url = StringBuilder(host.trimEnd('/'))
            .append("/v1/user/").append(encode(distinctId)).append("/preference/")
        if (!path.isNullOrEmpty()) url.append(path).append('/')
        val queryString = query
            .filter { it.second != null }
            .joinToString("&") { (key, value) -> "${encode(key)}=${encode(value!!)}" }
        if (queryString.isNotEmpty()) url.append('?').append(queryString)
        return url.toString()
    }

    fun categoryPath(category: String) = "category/${encode(category)}"

    /** Percent-encodes one path segment or query component; spaces become `%20`, `+` becomes `%2B`. */
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/** Transport-level outcome of a preferences request: the HTTP code, the JSON body, or an error. */
internal class RemoteResult(
    val statusCode: Int?,
    val json: JSONObject?,
    val error: ResponseError?
) {
    companion object {
        fun failure(error: ResponseError, statusCode: Int? = null) = RemoteResult(statusCode, null, error)

        fun from(api: ApiResponse): RemoteResult {
            val code = api.statusCode
            val text = api.body?.trim()
            val json = if (text.isNullOrEmpty()) null else try {
                JSONObject(text)
            } catch (e: Exception) {
                null
            }

            if (api.isSuccess() && code != null && code in 200..299) {
                return if (!text.isNullOrEmpty() && json == null) {
                    failure(ResponseError(ErrorType.UNKNOWN_ERROR, "Invalid response body"), code)
                } else {
                    RemoteResult(code, json, null)
                }
            }

            // Callers check `error`, so a failed request must always carry one.
            val networkFailure = api.exception != null || code == null
            val serverError = UserPreferenceParser.parseError(json)
            val error = when {
                api.errorType != null -> ResponseError(api.errorType, api.message)
                serverError != null -> serverError
                networkFailure -> ResponseError(ErrorType.NETWORK_ERROR, api.exception?.message ?: api.message ?: "Network request failed")
                else -> ResponseError(ErrorType.UNKNOWN_ERROR, (json?.opt("message") as? String) ?: api.message ?: "HTTP $code")
            }
            val statusCode = if (code == null && error.type == ErrorType.NETWORK_ERROR) 500 else code
            return RemoteResult(statusCode, json, error)
        }
    }
}
