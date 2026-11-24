package app.suprsend.android

import android.content.Context
import android.util.Log
import androidx.annotation.WorkerThread
import app.suprsend.RefreshUserToken
import app.suprsend.SuprSend
import app.suprsend.model.ApiResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Fetches JWT user tokens from your token backend and identifies the user (Swift example's SuprSendTokenService). */
object SuprSendTokenService {

    @WorkerThread
    fun fetchToken(distinctId: String, tenantId: String?): String {
        var url = "${SuprSendConstants.tokenBaseUrl.trimEnd('/')}/authentication-token/${encode(distinctId)}"
        if (tenantId != null) url += "?tenant_id=${encode(tenantId)}"
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Token request failed: HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(body).getString("token")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * With [enableUserToken], fetches a token and identifies with it and a callback the SDK uses to refresh it. If the
     * token can't be fetched it falls back to the distinct id alone, like the Swift example. Identifying without a
     * callback clears any earlier one. Safe to call from the main thread.
     */
    suspend fun identify(context: Context, distinctId: String, tenantId: String?, enableUserToken: Boolean): ApiResponse {
        val suprSend = SuprSend.getInstance()
        if (!enableUserToken) {
            return suprSend.identify(distinctId, SuprSend.IdentifyOptions(tenantId = tenantId))
        }

        val refreshUserToken: RefreshUserToken = { _, _ ->
            try {
                // The tenant may have been switched since sign-in.
                withContext(Dispatchers.IO) { fetchToken(distinctId, ExampleStorage.tenantId(context) ?: tenantId) }
            } catch (e: Exception) {
                Log.e(SuprSendConstants.TAG, "Failed to refresh SuprSend user token", e)
                null
            }
        }

        val token = try {
            withContext(Dispatchers.IO) { fetchToken(distinctId, tenantId) }
        } catch (e: Exception) {
            Log.e(SuprSendConstants.TAG, "Failed to fetch SuprSend user token", e)
            return suprSend.identify(distinctId, SuprSend.IdentifyOptions(tenantId = tenantId))
        }
        return suprSend.identify(
            distinctId,
            SuprSend.IdentifyOptions(userToken = token, tenantId = tenantId, refreshUserToken = refreshUserToken)
        )
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
