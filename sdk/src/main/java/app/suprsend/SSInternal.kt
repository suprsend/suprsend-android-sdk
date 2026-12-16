package app.suprsend

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import androidx.annotation.WorkerThread
import app.suprsend.base.DeviceInfo
import app.suprsend.base.LocalStorage
import app.suprsend.base.NetworkClient
import app.suprsend.base.NetworkInfo
import app.suprsend.base.SSConstants
import app.suprsend.base.UrlUtils
import app.suprsend.event.PayloadOfflineStore
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.user.LocationPermission
import app.suprsend.user.preference.Preferences
import app.suprsend.utils.filterSSReservedKeys
import app.suprsend.utils.isoUtc
import com.auth0.android.jwt.JWT
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@SuppressLint("StaticFieldLeak")
internal object SSInternal {

    lateinit var context: Context

    var loggerCallback: LoggerCallback? = null
    var suprSendData: SuprSendData = SuprSendData()
    var networkClient = NetworkClient()

    /**
     * Guards the session (user, user token, tenant, refresh callback) while identify, reset and a token refresh check and
     * change it, so each sees one consistent session. Held only briefly: never during a request or the app's refresh
     * callback.
     */
    private val sessionLock = Any()

    /** Counts new sessions and resets, so a failed identify resets only the session it started. Under [sessionLock]. */
    private var sessionGeneration = 0L

    /**
     * Held for a whole token refresh, so overlapping requests make one refresh, like the shared in-flight refresh in the
     * web and Swift SDKs: the others wait here, then find the new token. Taken before [sessionLock], never inside it.
     */
    private val refreshLock = Any()

    /**
     * Guards the push token "sending", "failed" and "synced" bookkeeping. Never held during the request itself: the
     * request can refresh the user token, which waits for any other refresh ([refreshLock]).
     */
    private val pushTokenLock = Any()

    private const val SIGNATURE_HEADER = "x-ss-signature"

    /**
     * Identifies the user, step for step like identify in the web and Swift SDKs:
     * - Another user is signed in: an error, and nothing changes.
     * - The signed-in user again: with a different token, only the token changes (no token clears it), and the refresh
     *   callback too when one is passed. With the same token, nothing changes. Nothing is sent either way.
     * - Otherwise a new session: the user, token and refresh callback are set first (no callback clears the last one),
     *   so calls made meanwhile go out for this user. A user this device identified before only gets the push token
     *   synced; anyone else gets `$identify`, and if that fails the session is reset so the app can call identify again.
     */
    @WorkerThread
    fun identify(distinctId: String, options: SuprSend.IdentifyOptions? = null): ApiResponse {
        if (distinctId.isBlank()) {
            return ApiResponse.error(ErrorType.VALIDATION_ERROR, "distinctId is missing")
        }
        // Checked before the session changes: the saved state read below needs the context from initialize.
        if (!::context.isInitialized) {
            return ApiResponse.error(ErrorType.VALIDATION_ERROR, "SuprSend isn't initialized. Call SuprSend.initialize before identify")
        }

        val generation = synchronized(sessionLock) {
            val current = suprSendData.distinctId
            if (!current.isNullOrBlank() && current != distinctId) {
                return ApiResponse.error(ErrorType.VALIDATION_ERROR, "User already loggedin, reset current user to login new user")
            }
            options?.tenantId?.let { suprSendData.tenantId = it }
            if (current == distinctId) {
                if (suprSendData.userToken != options?.userToken) {
                    suprSendData.userToken = options?.userToken
                    options?.refreshUserToken?.let { suprSendData.refreshUserToken = it }
                }
                return ApiResponse(status = ResponseStatus.SUCCESS)
            }
            suprSendData.distinctId = distinctId
            suprSendData.userToken = options?.userToken
            suprSendData.refreshUserToken = options?.refreshUserToken
            ++sessionGeneration
        }

        // Already known to the server: the last identified user (kept after logout, like the web SDK's ss_distinct_id)
        // or the saved signed-in user (installs from before that key existed). No $identify call, but the push token
        // is synced, as in the web and Swift SDKs.
        if (distinctId == SDKPref.lastIdentifiedDistinctId || distinctId == SDKPref.distinctId) {
            if (SDKPref.distinctId != distinctId) SDKPref.distinctId = distinctId
            if (SDKPref.lastIdentifiedDistinctId != distinctId) SDKPref.lastIdentifiedDistinctId = distinctId
            syncPushToken()
            return ApiResponse(status = ResponseStatus.SUCCESS)
        }
        val apiResponse = trackEvent(
            eventName = SSConstants.IDENTIFY,
            distinctId = distinctId,
            properties = JSONObject().apply {
                put(SSConstants.IDENTIFIED_ID, distinctId)
            },
            ignoreFilter = true
        )
        if (apiResponse.status == ResponseStatus.SUCCESS) {
            SDKPref.distinctId = distinctId
            SDKPref.lastIdentifiedDistinctId = distinctId
            syncPushToken()
        } else {
            // Like the web and Swift SDKs: reset, so the app can call identify again. Not when a logout or another
            // identify has replaced this session meanwhile.
            synchronized(sessionLock) {
                if (sessionGeneration == generation) reset(unSubscribeNotification = false)
            }
        }
        return apiResponse
    }

    private fun notIdentifiedResponse() =
        ApiResponse.error(ErrorType.VALIDATION_ERROR, "User isn't authenticated. Call identify method before performing any action")

    fun trackEvent(
        eventName: String,
        properties: JSONObject = JSONObject(),
        ignoreFilter: Boolean = false,
        // Passed only by identify; everything else uses the identified user.
        distinctId: String = suprSendData.distinctId ?: "",
        // This event only, like the web SDK's track options; the session tenant doesn't change.
        tenantId: String? = null
    ): ApiResponse {
        try {
            val isNotificationEvent = listOf(
                SSConstants.S_EVENT_NOTIFICATION_DELIVERED,
                SSConstants.S_EVENT_NOTIFICATION_CLICKED,
                SSConstants.S_EVENT_NOTIFICATION_DISMISS
            ).contains(eventName)
            if (!isNotificationEvent) {
                if (distinctId.isBlank()) return notIdentifiedResponse()
                refreshExpiringUserToken(distinctId)
            }

            // Notification events need no signed-in user (a push can wake the app before identify) and leave out
            // tenant_id: the server resolves both from the notification id, as with the web and Swift SDKs.
            val eventPayload = this.buildTrackEventPayload(
                distinctId, eventName, properties, ignoreFilter, includeTenant = !isNotificationEvent, tenantId = tenantId
            )

            // Notification events must not be dropped offline: EventFlushHandler sends them once connectivity returns.
            if (isNotificationEvent && !NetworkInfo.isConnected()) {
                return queueForLaterFlush(eventPayload, "Offline - queued $eventName for later flush")
            }

            val httpResponse = networkClient.httpCall(
                url = "${suprSendData.host}/v2/event",
                authorization = suprSendData.publicApiKey ?: "",
                requestJson = eventPayload.toString(),
                headers = requestHeaders()
            )
            // Connectivity can drop mid-call.
            if (!httpResponse.isSuccess() && isNotificationEvent && httpResponse.error?.type == ErrorType.NETWORK_ERROR) {
                return queueForLaterFlush(eventPayload, "Network error - queued $eventName for later flush")
            }
            return httpResponse
        } catch (e: Exception) {
            return ApiResponse.error(type = null, message = "Events api failed due to failure", exception = e)
        }
    }

    private fun queueForLaterFlush(eventPayload: JSONObject, logMessage: String): ApiResponse {
        PayloadOfflineStore.store(eventPayload)
        Logger.i(SSConstants.TAG_SUPRSEND, logMessage)
        return ApiResponse(status = ResponseStatus.SUCCESS)
    }

    fun trackOperator(
        operator: String,
        properties: JSONObject? = null,
        propertiesJA: JSONArray? = null,
        ignoreFilter: Boolean = false
    ): ApiResponse {
        try {
            // Like the web SDK: reserved keys are dropped from the app's data, and if nothing is left the call is
            // rejected instead of sending an empty operator. The SDK's own calls (channels, push token) pass ignoreFilter.
            val data = if (ignoreFilter) properties else properties?.filterSSReservedKeys()
            val dataJA = if (ignoreFilter) propertiesJA else propertiesJA?.filterSSReservedKeys()
            if (!ignoreFilter && (data?.length() ?: dataJA?.length() ?: 0) == 0) {
                Logger.i(SSConstants.TAG_SUPRSEND, "$operator: data provided is empty")
                return ApiResponse.error(ErrorType.VALIDATION_ERROR, "data provided is empty")
            }
            val distinctId = suprSendData.distinctId
            if (distinctId.isNullOrBlank()) return notIdentifiedResponse()
            refreshExpiringUserToken(distinctId)

            val eventPayload = buildOperatorPayload(
                distinctId = distinctId,
                operator = operator,
                properties = data,
                propertiesJA = dataJA
            )

            return networkClient.httpCall(
                url = "${suprSendData.host}/v2/event",
                authorization = suprSendData.publicApiKey ?: "",
                requestJson = eventPayload.toString(),
                headers = requestHeaders()
            )
        } catch (e: Exception) {
            return ApiResponse.error(type = null, message = "Operator api call failed - $operator for $properties $propertiesJA", exception = e)
        }
    }

    /**
     * Sends [payload] (from [buildLocationPayload]) to `v1/user/{id}/location`, like setLocation in the web and Swift
     * SDKs. The active tenant goes in the `tenant_id` query parameter; with no tenant the parameter is left out. Not
     * queued when offline.
     */
    @WorkerThread
    fun sendLocation(payload: JSONObject): ApiResponse {
        val distinctId = suprSendData.distinctId
        if (distinctId.isNullOrBlank()) return notIdentifiedResponse()
        val tenantId = suprSendData.tenantId?.ifBlank { null }
        refreshExpiringUserToken(distinctId)
        val query = tenantId?.let { "?${SSConstants.TENANT_ID}=${UrlUtils.encodeComponent(it)}" } ?: ""
        val path = "v1/user/${UrlUtils.encodeComponent(distinctId)}/location$query"
        return networkClient.httpCall(
            url = "${suprSendData.host.trimEnd('/')}/$path",
            authorization = suprSendData.publicApiKey ?: "",
            requestJson = payload.toString(),
            headers = requestHeaders()
        )
    }

    /**
     * Runs before each request, like `refreshExpiringUserToken` in the web and Swift SDKs. When the user token expires
     * within 30 s (or already has), asks the app's [RefreshUserToken] for a new one, passing the old token and its
     * payload. As in Swift, the new token is applied only if the user and token haven't changed meanwhile (for example
     * a logout), through [identify]'s "same user, new token" step, which sends nothing. If the app has no new token, the
     * request still goes out with the current one and the server decides. Nothing happens without a callback, without a
     * token, or for a token that can't be decoded or has no expiry. Overlapping calls make one refresh: they wait on
     * [refreshLock] and re-check. Token values are never logged.
     */
    @WorkerThread
    fun refreshExpiringUserToken(distinctId: String) {
        if (suprSendData.refreshUserToken == null || !isUserTokenExpiring(getToken())) return
        synchronized(refreshLock) {
            val oldToken: String
            val refreshUserToken: RefreshUserToken
            synchronized(sessionLock) {
                // Another call may have refreshed the token while this one waited, or the user may have changed.
                if (suprSendData.distinctId != distinctId) return
                oldToken = suprSendData.userToken ?: return
                refreshUserToken = suprSendData.refreshUserToken ?: return
            }
            if (!isUserTokenExpiring(oldToken)) return
            val payload = decodeTokenPayload(oldToken) ?: return
            val newToken: String? = try {
                runBlocking { refreshUserToken(oldToken, payload) }
            } catch (e: Exception) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Couldn't fetch a new user token; using the current one", e)
                return
            }
            if (newToken.isNullOrBlank()) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Couldn't fetch a new user token; using the current one")
                return
            }
            synchronized(sessionLock) {
                if (suprSendData.distinctId != distinctId || suprSendData.userToken != oldToken) {
                    Logger.i(SSConstants.TAG_SUPRSEND, "The session changed while refreshing the user token; the new token isn't used")
                    return
                }
                identify(distinctId, SuprSend.IdentifyOptions(userToken = newToken, refreshUserToken = refreshUserToken))
            }
            Logger.v(SSConstants.TAG_SUPRSEND, "Got a new user token for $distinctId")
        }
    }

    /** The token's payload (its middle part, base64url-encoded JSON), or null when it isn't a readable JWT. */
    private fun decodeTokenPayload(userToken: String): JSONObject? = try {
        val parts = userToken.split('.')
        if (parts.size != 3) null
        else JSONObject(String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    /** True when the token's `exp` is within 30 s or has passed. Blank, undecodable and no-`exp` tokens are never refreshed. */
    private fun isUserTokenExpiring(userToken: String?): Boolean {
        if (userToken.isNullOrBlank()) return false
        val expiresAt = try {
            JWT(userToken).expiresAt?.time
        } catch (e: Exception) {
            return false
        } ?: return false
        return expiresAt - SSConstants.USER_TOKEN_REFRESH_BEFORE_MS <= System.currentTimeMillis()
    }

    internal fun buildTrackEventPayload(
        distinctId: String,
        eventName: String,
        properties: JSONObject,
        ignoreFilter: Boolean = false,
        includeTenant: Boolean = true,
        tenantId: String? = null
    ): JSONObject {
        val eventPayload = JSONObject()
        eventPayload.put(SSConstants.EVENT, eventName)
        eventPayload.put(SSConstants.DISTINCT_ID, distinctId)
        eventPayload.put(SSConstants.INSERT_ID, UUID.randomUUID().toString())
        eventPayload.put(SSConstants.TIME, System.currentTimeMillis())
        // Like the web SDK: the event's own tenant, else the session tenant.
        if (includeTenant) eventPayload.put(SSConstants.TENANT_ID, tenantId?.ifBlank { null } ?: suprSendData.tenantId ?: JSONObject.NULL)

        val filteredProperties = if (ignoreFilter) properties else properties.filterSSReservedKeys()
        eventPayload.put(SSConstants.PROPERTIES, filteredProperties)

        return eventPayload
    }

    /** [properties] and [propertiesJA] go out as given: [trackOperator] has already dropped reserved keys. */
    internal fun buildOperatorPayload(
        distinctId: String,
        operator: String,
        properties: JSONObject? = null,
        propertiesJA: JSONArray? = null
    ): JSONObject {
        val eventPayload = JSONObject()
        eventPayload.put(SSConstants.DISTINCT_ID, distinctId)
        eventPayload.put(SSConstants.INSERT_ID, UUID.randomUUID().toString())
        eventPayload.put(SSConstants.TIME, System.currentTimeMillis())
        eventPayload.put(SSConstants.TENANT_ID, suprSendData.tenantId ?: JSONObject.NULL)
        if (properties != null) {
            eventPayload.put(operator, properties)
        }

        if (propertiesJA != null) {
            if (propertiesJA.length() == 0) {
                Logger.i(SSConstants.TAG_SUPRSEND, "In $operator properties are empty")
            }
            eventPayload.put(operator, propertiesJA)
        }
        return eventPayload
    }

    /** The body of a location request. Keys as in the web SDK: `device_id` without `$`, and `permission` only when given. */
    internal fun buildLocationPayload(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        permission: LocationPermission?
    ): JSONObject = JSONObject().apply {
        put("lat", lat)
        put("lng", lng)
        put("accuracy_m", accuracyMeters)
        put("recorded_at", isoUtc(recordedAt))
        put("device_id", DeviceInfo.getDeviceId())
        put(SSConstants.INSERT_ID, UUID.randomUUID().toString())
        put(SSConstants.TIME, System.currentTimeMillis())
        if (permission != null) put("permission", permission.wireValue)
    }

    /** Headers for every request, like the web SDK's ApiClient.getHeaders(): the two user-agent headers and the user token. */
    fun requestHeaders(): Map<String, String>? {
        val headers = hashMapOf<String, String>()
        suprSendData.userAgent
            ?.takeIf { it.isNotBlank() }
            ?.let { headers["X-Suprsend-User-Agent"] = it }
        suprSendData.clientUserAgentJson
            ?.takeIf { it.isNotBlank() }
            ?.let { headers["X-Suprsend-Client-User-Agent"] = it }

        // Whenever there's a user token, with or without a refresh callback, as in the web and Swift SDKs.
        getToken()?.takeIf { it.isNotBlank() }?.let { headers[SIGNATURE_HEADER] = it }

        return headers.ifEmpty { null }
    }

    fun reset(unSubscribeNotification: Boolean) {
        if (unSubscribeNotification) {
            removeNotificationToken()
            // Like the web SDK: once unsubscribed, the next identify sends the token again.
            SDKPref.fcmTokenSyncedKey = null
        }
        // Logging in again is a fresh attempt, even if a token send failed earlier in this launch.
        suprSendData.pushTokenFailedKey = null
        // Before clearing distinctId: cancels queued preference updates so none reach the next user.
        SuprSend.shared.user.preferences.reset()
        Preferences.clearLegacyStore(context)
        // Under the lock, so a refresh in progress sees the change and doesn't apply its token. Like the web and Swift
        // SDKs, the refresh callback stays until the next new session replaces it; it isn't called without a user.
        synchronized(sessionLock) {
            suprSendData.distinctId = null
            suprSendData.userToken = null
            suprSendData.tenantId = null
            sessionGeneration++
        }
        SDKPref.distinctId = null
    }

    fun getToken(): String? {
        return suprSendData.userToken
    }

    fun getFcmPushProperties(token: String): JSONObject {
        return JSONObject().apply {
            put(SSConstants.PUSH_BUNDLE_ID, context.packageName)
            put(SSConstants.PUSH_ANDROID_TOKEN, token)
            put(SSConstants.ID_PROVIDER, SSConstants.PUSH_VENDOR_FCM)
            put(SSConstants.DEVICE_ID, DeviceInfo.getDeviceId())
        }
    }

    /** "<token>::<distinctId>::<tenantId>": which token was sent for which user and tenant. */
    private fun pushTokenKey(token: String, distinctId: String? = suprSendData.distinctId, tenantId: String? = suprSendData.tenantId) =
        "$token::$distinctId::${tenantId ?: ""}"

    /**
     * Switches the tenant and handles this device's push token as [action] asks, like changeTenant in the web and Swift
     * SDKs. MOVE removes the token under the current tenant first and stops if that fails. A failed attach restores the
     * previous tenant (MOVE re-attaches the token to it, best effort) and returns the error.
     */
    @WorkerThread
    fun changeTenant(tenantId: String?, action: PushTokenAction): ApiResponse {
        val newTenant = tenantId?.ifBlank { null }
        val oldTenant = suprSendData.tenantId
        val identified = !suprSendData.distinctId.isNullOrBlank()
        if (!identified) {
            Logger.i(SSConstants.TAG_SUPRSEND, "changeTenant called before identify; the tenant applies once a user is identified")
        }
        val token = SDKPref.fcmToken?.takeIf { it.isNotBlank() }
        val attach = action != PushTokenAction.NONE && identified && newTenant != oldTenant
        if (attach && token != null && action == PushTokenAction.MOVE) {
            val removed = trackOperator(operator = SSConstants.REMOVE, properties = getFcmPushProperties(token), ignoreFilter = true)
            if (!removed.isSuccess()) return removed
            // Like the web SDK clearing its hash: the token is no longer attached anywhere it was sent.
            SDKPref.fcmTokenSyncedKey = null
        }
        suprSendData.tenantId = newTenant
        if (attach && token != null) {
            // An explicit switch tries again, even if this token failed for this tenant earlier in this launch.
            synchronized(pushTokenLock) {
                if (suprSendData.pushTokenFailedKey == pushTokenKey(token)) suprSendData.pushTokenFailedKey = null
            }
            val added = syncPushToken(token)
            if (added?.isSuccess() != true) {
                suprSendData.tenantId = oldTenant
                if (action == PushTokenAction.MOVE) syncPushToken(token)
                return added ?: ApiResponse.error(type = null, message = "Couldn't attach the push token to tenant $newTenant")
            }
        }
        return ApiResponse(status = ResponseStatus.SUCCESS)
    }

    /**
     * This device's FCM token as saved by [registerDeviceFcmToken], for [SuprSend.getFcmToken]. Null before initialize
     * (reading the saved value needs the context) and when none is saved (the store returns "" then).
     */
    fun deviceFcmToken(): String? =
        if (::context.isInitialized) SDKPref.fcmToken?.ifBlank { null } else null

    /**
     * Registers this device's FCM token, from the SDK's own token fetch (initialize) and FCM's onNewToken: saves it as
     * the device's token (read with [deviceFcmToken]), which identify, changeTenant and reset(true) use, then syncs it
     * for the signed-in user (see [syncPushToken]). Returns null for a blank token or when nobody is signed in; identify
     * sends it later. The public addFcmPush and removeFcmPush only send requests and never change this token.
     */
    @WorkerThread
    fun registerDeviceFcmToken(token: String): ApiResponse? {
        if (token.isBlank()) return null
        if (SDKPref.fcmToken != token) SDKPref.fcmToken = token
        return syncPushToken(token)
    }

    /**
     * Sends the FCM token ($append) for the signed-in user, unless this token was already sent for this user and tenant.
     * As in the web SDK, the "already sent" key is saved only after a successful send, so a failure is retried the next
     * time this runs (on identify or a token fetch), at most once per launch, with no timers. Returns null when there's
     * no token or nobody is signed in; the token stays saved and identify sends it.
     */
    @WorkerThread
    fun syncPushToken(token: String? = SDKPref.fcmToken): ApiResponse? {
        if (token.isNullOrBlank()) return null
        val distinctId = suprSendData.distinctId
        if (distinctId.isNullOrBlank()) return null
        val key = pushTokenKey(token, distinctId)
        synchronized(pushTokenLock) {
            if (SDKPref.fcmTokenSyncedKey == key) {
                return ApiResponse(status = ResponseStatus.SUCCESS, statusCode = 200) // already synced
            }
            if (suprSendData.pushTokenSendingKey == key) {
                return ApiResponse(status = ResponseStatus.SUCCESS) // being synced by another call
            }
            if (suprSendData.pushTokenFailedKey == key) {
                return ApiResponse.error(type = null, message = "FCM token sync failed earlier in this launch; it's retried on the next launch")
            }
            suprSendData.pushTokenSendingKey = key
        }
        var response: ApiResponse? = null
        try {
            response = trackOperator(
                operator = SSConstants.APPEND,
                properties = getFcmPushProperties(token),
                ignoreFilter = true
            )
        } finally {
            synchronized(pushTokenLock) {
                if (suprSendData.pushTokenSendingKey == key) suprSendData.pushTokenSendingKey = null
                if (response?.isSuccess() == true) SDKPref.fcmTokenSyncedKey = key else suprSendData.pushTokenFailedKey = key
            }
        }
        return response
    }

    @WorkerThread
    private fun removeNotificationToken(): ApiResponse? {
        val fcmToken = SDKPref.fcmToken
        if (!fcmToken.isNullOrBlank()) {
            return trackOperator(
                properties = getFcmPushProperties(fcmToken),
                operator = SSConstants.REMOVE,
                ignoreFilter = true
            )
        }
        return null
    }

    fun isSuprSendDataInitialized(): Boolean {
        return !suprSendData.publicApiKey.isNullOrBlank()
    }

}