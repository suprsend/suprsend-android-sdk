package app.suprsend

import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Java form of [RefreshUserToken]: get a new token for the user, on any thread, then call [Completion.complete] with it,
 * or with null if there isn't one. Always call it: until then, requests that need the token wait, as in the web and
 * Swift SDKs. Only the first call counts. Pass it with the `IdentifyOptions(userToken, tenantId, refreshUserTokenCallback)`
 * constructor.
 */
interface RefreshUserTokenCallback {

    fun refresh(oldUserToken: String, tokenPayload: JSONObject, completion: Completion)

    interface Completion {
        fun complete(userToken: String?)
    }
}

internal fun RefreshUserTokenCallback.asRefreshUserToken(): RefreshUserToken = { oldUserToken, tokenPayload ->
    suspendCancellableCoroutine { continuation ->
        val completed = AtomicBoolean(false)
        refresh(oldUserToken, tokenPayload, object : RefreshUserTokenCallback.Completion {
            override fun complete(userToken: String?) {
                if (completed.compareAndSet(false, true)) continuation.resume(userToken)
            }
        })
    }
}
