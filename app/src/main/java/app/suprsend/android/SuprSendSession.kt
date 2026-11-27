package app.suprsend.android

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import app.suprsend.PushTokenAction
import app.suprsend.SuprSend
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseError
import app.suprsend.model.ResponseStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async

/**
 * The only place the example app identifies and resets the SuprSend user.
 *
 * Like the web and Swift SDKs, the SDK doesn't restore the user on launch, so every process identifies the stored user:
 * [start] (from Application.onCreate) begins it without blocking any screen, and screens call [ready] before their first
 * SDK call. Application.onCreate runs for every process, including one Android recreates to restore a screen after
 * killing the app in the background, so restored screens are identified too.
 *
 * Login, logout and tenant switches run in this app-wide scope, so a screen that rotates or closes can't cancel them
 * halfway. A recreated screen picks up the one in progress ([loginInProgress], [logoutInProgress],
 * [tenantSwitchInProgress]). Main thread only.
 */
@MainThread
object SuprSendSession {

    private val scope = MainScope()
    private lateinit var app: Context

    /** This process's identify of the signed-in user; null when nobody is signed in. */
    private var identified: Deferred<ApiResponse>? = null

    var loginInProgress: Deferred<ApiResponse>? = null
        private set
    var logoutInProgress: Deferred<Unit>? = null
        private set
    var tenantSwitchInProgress: Deferred<ApiResponse>? = null
        private set

    /** From Application.onCreate, after SuprSend.initialize: starts identifying the stored user and returns at once. */
    fun start(application: Application) {
        app = application
        identified = ExampleStorage.user(app)?.let { user -> scope.async { identify(user) } }
    }

    /** Signs [user] in: identifies, and saves the user only if that succeeds. */
    fun login(user: StoredUser): Deferred<ApiResponse> = loginInProgress ?: scope.async {
        try {
            val response = identify(user)
            if (response.isSuccess()) {
                ExampleStorage.saveUser(app, user.distinctId, user.tenantId, user.enableUserToken)
                identified = CompletableDeferred(response)
            }
            response
        } finally {
            loginInProgress = null
        }
    }.also { loginInProgress = it }

    /**
     * Before an SDK call: waits for this process's identify. If it failed (e.g. offline at launch), identifies the
     * stored user again, once for all callers waiting at that moment. An error when nobody is signed in.
     */
    suspend fun ready(): ApiResponse {
        val current = identified ?: return notSignedIn()
        val response = current.await()
        if (response.isSuccess()) return response
        // Logged out, logged in again or already retrying meanwhile: use that instead.
        if (identified !== current) return identified?.await() ?: notSignedIn()
        val user = ExampleStorage.user(app) ?: return response
        val retry = scope.async { identify(user) }
        identified = retry
        return retry.await()
    }

    /** Logs out: removes this device's push token from the user and resets the SDK, then forgets the stored user. */
    fun logout(): Deferred<Unit> = logoutInProgress ?: scope.async {
        try {
            settleIdentify() // so it can't set the user again after the reset
            // Also cancels queued preference updates, so none reach the next user.
            SuprSend.shared.reset(unSubscribeNotification = true)
            ExampleStorage.clear(app)
            identified = null
        } finally {
            logoutInProgress = null
        }
    }.also { logoutInProgress = it }

    /**
     * Switches the tenant with MOVE, like the Swift example: this device's push token leaves the current tenant and
     * joins the new one; later events and preference calls use the new tenant. Null is the default tenant. Saved only
     * if the switch succeeds.
     */
    fun switchTenant(tenantId: String?): Deferred<ApiResponse> = tenantSwitchInProgress ?: scope.async {
        try {
            settleIdentify() // so a launch identify still running can't put the saved tenant back afterwards
            val response = SuprSend.shared.changeTenant(tenantId, PushTokenAction.MOVE)
            if (response.isSuccess()) ExampleStorage.saveTenantId(app, tenantId)
            response
        } finally {
            tenantSwitchInProgress = null
        }
    }.also { tenantSwitchInProgress = it }

    /** Waits for an identify still running, whatever its outcome. */
    private suspend fun settleIdentify() {
        identified?.await()
    }

    private suspend fun identify(user: StoredUser): ApiResponse = try {
        SuprSendTokenService.identify(app, user.distinctId, user.tenantId, user.enableUserToken)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(SuprSendConstants.TAG, "identify failed", e)
        ApiResponse(status = ResponseStatus.ERROR, error = ResponseError(message = e.message ?: "identify failed"), exception = e)
    }

    private fun notSignedIn() =
        ApiResponse(status = ResponseStatus.ERROR, error = ResponseError(ErrorType.VALIDATION_ERROR, "Not signed in"))
}
