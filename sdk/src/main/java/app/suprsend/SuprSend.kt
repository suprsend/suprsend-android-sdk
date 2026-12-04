package app.suprsend

import android.content.Context
import app.suprsend.base.Cancellable
import app.suprsend.base.ResponseCallback
import app.suprsend.base.SSConstants
import app.suprsend.base.launchOnSdk
import app.suprsend.base.sdkCall
import app.suprsend.base.sdkCallWithCallback
import app.suprsend.event.EventFlushHandler
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.notification.NotificationActionType
import app.suprsend.notification.NotificationActionVo
import app.suprsend.user.User
import app.suprsend.user.preference.Preferences
import app.suprsend.utils.ClientUserAgentBuilder
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

class SuprSend private constructor() {

    /** Preference events (`PREFERENCES_UPDATED`, `PREFERENCES_ERROR`). Listeners run on the main thread. */
    val emitter = Emitter()

    val user = User(emitter)

    /**
     * Optional arguments for [identify], like the web and Swift SDKs' `userToken` and `AuthenticateOptions`.
     * [refreshUserToken] gets a new token when [userToken] is about to expire; Java apps pass a
     * [RefreshUserTokenCallback] with the second constructor instead.
     */
    data class IdentifyOptions @JvmOverloads constructor(
        val userToken: String? = null,
        val tenantId: String? = null,
        val refreshUserToken: RefreshUserToken? = null
    ) {
        /** For Java: [refreshUserTokenCallback] gets a new token when [userToken] is about to expire. */
        constructor(userToken: String?, tenantId: String?, refreshUserTokenCallback: RefreshUserTokenCallback) :
            this(userToken, tenantId, refreshUserTokenCallback.asRefreshUserToken())
    }

    /**
     * Identifies the user, like identify in the web and Swift SDKs. Safe to call from the main thread; the request runs
     * on a background thread. The user is set before `$identify` is sent, so calls made meanwhile go out for this user;
     * if `$identify` fails, the session is reset and the app calls identify again.
     *
     * Identifying the signed-in user again sends nothing: a different [IdentifyOptions.userToken] replaces the token
     * (leaving it out clears it), and a passed [IdentifyOptions.refreshUserToken] replaces the callback. A new session
     * always replaces the callback, so a later user never gets the last one. Another user needs [reset] first.
     *
     * Call [initialize] first: before it, identify returns a `VALIDATION_ERROR` and changes nothing.
     */
    @JvmSynthetic
    suspend fun identify(distinctId: String, options: IdentifyOptions? = null): ApiResponse = sdkCall {
        SSInternal.identify(distinctId, options)
    }

    /** Callback form of [identify]; the callback runs on the main thread. */
    @JvmOverloads
    fun identify(distinctId: String, options: IdentifyOptions? = null, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { identify(distinctId, options) }

    fun isIdentified(checkUserToken: Boolean? = null): Boolean {
        return if (checkUserToken == true) {
            !SSInternal.suprSendData.distinctId.isNullOrBlank() && !SSInternal.getToken().isNullOrBlank()
        } else {
            !SSInternal.suprSendData.distinctId.isNullOrBlank()
        }
    }

    fun getDistinctId(): String? {
        return SSInternal.suprSendData.distinctId
    }

    /**
     * This device's FCM token as the SDK saved it: fetched on [initialize] and updated by `SSFirebaseMessagingService`
     * when FCM rotates it. It's the token identify, [changeTenant] and `reset(true)` add and remove for the user.
     *
     * Null before [initialize], before Firebase returns the first token on a fresh install, and without Firebase. It
     * doesn't depend on who is signed in, is kept after logout, and doesn't tell whether the token is attached to the
     * current user or tenant. With your own `FirebaseMessagingService` instead of `SSFirebaseMessagingService`, a
     * rotated token is saved here only on the next [initialize]. Reads the saved value and sends nothing; safe on the
     * main thread.
     */
    fun getFcmToken(): String? = SSInternal.deviceFcmToken()

    /**
     * Optional arguments for [track], like the web SDK's track options. [tenantId] attributes this one event to a
     * tenant; the active tenant (from identify or changeTenant) doesn't change.
     */
    data class TrackOptions @JvmOverloads constructor(
        val tenantId: String? = null
    )

    /**
     * Tracks an event. Safe to call from the main thread; the request runs on a background thread. A blank [eventName]
     * returns a validation error and sends nothing, like the web SDK.
     */
    @JvmSynthetic
    suspend fun track(eventName: String, properties: JSONObject? = null, options: TrackOptions? = null): ApiResponse = sdkCall {
        if (eventName.isBlank()) {
            return@sdkCall ApiResponse.error(ErrorType.VALIDATION_ERROR, "event name is missing")
        }
        SSInternal.trackEvent(eventName = eventName, properties = properties ?: JSONObject(), tenantId = options?.tenantId)
    }

    // Callback forms of track; the callback runs on the main thread. Explicit overloads (not @JvmOverloads) so existing
    // calls with the callback as the second or third argument keep compiling in Kotlin and Java.
    fun track(eventName: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        track(eventName, null, null, callback)

    fun track(eventName: String, properties: JSONObject?, callback: ResponseCallback<ApiResponse>): Cancellable =
        track(eventName, properties, null, callback)

    fun track(eventName: String, properties: JSONObject?, options: TrackOptions?, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { track(eventName, properties, options) }

    /**
     * Logs the user out: optionally removes this device's push token from the user, then clears the user, token,
     * tenant, preferences and queued preference updates. Always succeeds once local state is cleared.
     * Calls already running are not waited for, so wait for this to finish before identifying the next user.
     */
    @JvmSynthetic
    suspend fun reset(unSubscribeNotification: Boolean): ApiResponse = sdkCall {
        SSInternal.reset(unSubscribeNotification)
        ApiResponse(status = ResponseStatus.SUCCESS)
    }

    /** Callback form of [reset]; the callback runs on the main thread. */
    fun reset(unSubscribeNotification: Boolean, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { reset(unSubscribeNotification) }

    /**
     * Switches the tenant used by later events and preference calls, and handles this device's push token as
     * [pushTokenAction] asks, like the web and Swift SDKs: NONE leaves it on the current tenant, COPY also attaches it to
     * the new tenant, MOVE detaches it from the current tenant and attaches it to the new one. If attaching fails, the
     * previous tenant is restored (MOVE re-attaches the token to it) and the error is returned. Null or blank clears the
     * tenant.
     */
    @JvmSynthetic
    suspend fun changeTenant(tenantId: String?, pushTokenAction: PushTokenAction): ApiResponse = sdkCall {
        SSInternal.changeTenant(tenantId, pushTokenAction)
    }

    /** Callback form of [changeTenant]; the callback runs on the main thread. */
    fun changeTenant(tenantId: String?, pushTokenAction: PushTokenAction, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { changeTenant(tenantId, pushTokenAction) }

    fun notificationClicked(notificationActionVo: NotificationActionVo, data: Map<String, String> = emptyMap()) {
        SSInternal.suprSendData.notificationCallbackListener?.onNotificationClicked(notificationActionVo, data)
        val properties = JSONObject().apply {
            put("id", notificationActionVo.notificationId)
            if (notificationActionVo.notificationActionType == NotificationActionType.BUTTON) {
                put("label_id", notificationActionVo.id)
            }
        }
        launchOnSdk("notificationClicked") { track(SSConstants.S_EVENT_NOTIFICATION_CLICKED, properties) }
    }

    companion object {
        /** The SDK's single instance, created on first use. Java: `SuprSend.getShared()`. */
        @JvmStatic
        val shared: SuprSend by lazy { SuprSend() }

        /**
         * Restores configuration from the last launch (public key, host). The user is not restored: as in the web and
         * Swift SDKs, only [identify] sets the user, so apps call it on every launch.
         */
        internal fun initCache() {
            SSInternal.suprSendData.publicApiKey = SDKPref.publicKey
            initHostFromCache()
        }

        private fun initHostFromCache() {
            SSInternal.suprSendData.host = (SDKPref.host?.ifBlank { null }) ?: SSConstants.DEFAULT_BASE_API_URL
        }

        /**
         * Light setup from saved state only (context, saved public key and host, FCM token), with no API key. Used by the
         * full [initialize] and by the push path, so a process woken by a push can send the delivered event.
         */
        internal fun initialize(context: Context, host: String? = null) {
            SSInternal.context = context.applicationContext
            Preferences.clearLegacyStore(SSInternal.context)
            initCache()
            if (host != null) {
                SDKPref.host = host
                SSInternal.suprSendData.host = host
            }
            registerFCMToken()
        }

        private fun registerFCMToken() {
            launchOnSdk("fetchFCMToken") {
                if (FirebaseApp.getApps(SSInternal.context).isEmpty()) return@launchOnSdk
                // Waits for Firebase in this coroutine; no thread is held meanwhile.
                val task = suspendCancellableCoroutine<Task<String>> { continuation ->
                    FirebaseMessaging.getInstance().token.addOnCompleteListener { continuation.resume(it) }
                }
                if (!task.isSuccessful) {
                    Logger.i(SSConstants.TAG_SUPRSEND, "Fetching FCM registration token failed")
                    return@launchOnSdk
                }
                val token = task.result
                if (!token.isNullOrBlank()) SSInternal.registerDeviceFcmToken(token)
            }
        }

        /**
         * Sets up the SDK. Apps pass [appInfo]; [clientInfo] is for SuprSend's own wrapper SDKs, and when it's set
         * [appInfo] is ignored.
         */
        fun initialize(
            context: Context,
            publicApiKey: String,
            appInfo: AppInfo? = null,
            clientInfo: ClientInfo? = null,
            host: String? = null
        ) {
            try {
                initialize(context, host)
                if (host == null) {
                    SDKPref.host = null
                    initHostFromCache()
                }
                SSInternal.suprSendData.publicApiKey = publicApiKey
                SDKPref.publicKey = publicApiKey
                SSInternal.suprSendData.clientInfo = clientInfo ?: ClientInfo(appInfo = appInfo)
                calculateUserAgentInfo()
                EventFlushHandler.start()
            } catch (e: Exception) {
                Logger.e(SSConstants.TAG_SUPRSEND, "initialize", e)
            }
        }

        private fun calculateUserAgentInfo() {
            val info = SSInternal.suprSendData.clientInfo ?: return
            SSInternal.suprSendData.userAgent = ClientUserAgentBuilder.toUserAgentString(info)
            SSInternal.suprSendData.clientUserAgentJson = ClientUserAgentBuilder.toJson(info).toString()
        }

        /** Which SDK messages are logged, to logcat and to the [setLogger] callback. OFF by default. */
        fun setLogLevel(level: LogLevel) {
            Logger.logLevel = level
        }

        fun setLogger(loggerCallback: LoggerCallback) {
            SSInternal.loggerCallback = loggerCallback
        }

        fun setNotificationCallback(notificationCallbackListener: NotificationCallbackListener) {
            SSInternal.suprSendData.notificationCallbackListener = notificationCallbackListener
        }
    }
}