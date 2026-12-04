package app.suprsend

import org.json.JSONObject

/**
 * Gets a new user token, like `refreshUserToken` in the web and Swift SDKs. Before a request, when the user token expires
 * within 30 s (or already has), the SDK calls it with that token and its decoded payload (`exp`, `sub`, tenant scope, …).
 * Return the new token, or null if there isn't one; a null, a blank token or an exception is logged and the request goes
 * out with the current token. Requests that need the token wait for it, and overlapping requests share one call.
 *
 * Pass it in [SuprSend.IdentifyOptions]. Java apps use [RefreshUserTokenCallback].
 */
typealias RefreshUserToken = suspend (oldUserToken: String, tokenPayload: JSONObject) -> String?
