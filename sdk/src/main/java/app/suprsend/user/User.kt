package app.suprsend.user

import app.suprsend.Emitter
import app.suprsend.SSInternal
import app.suprsend.base.Cancellable
import app.suprsend.base.ResponseCallback
import app.suprsend.base.SSConstants
import app.suprsend.base.sdkCall
import app.suprsend.base.sdkCallWithCallback
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.user.preference.Preferences
import app.suprsend.utils.isValidEmail
import app.suprsend.utils.isValidMobile
import app.suprsend.utils.toJsonValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Updates the user's properties and channels.
 *
 * Every method comes in two forms:
 * - `suspend` (Kotlin): safe to call from the main thread; the request runs on a background thread.
 * - The same parameters plus a trailing [ResponseCallback] (Java and Kotlin): the callback runs on the main thread,
 *   and the returned [Cancellable] skips it.
 *
 * Calls run in parallel, so two calls made one after the other can reach the server in either order. To keep an
 * order (for example `set` then `unset` of one key), wait for the first call to finish. With `key, value` methods, always pass the value:
 * inside a coroutine `set("plan") { … }` passes the lambda as the value rather than as a callback.
 */
class User internal constructor(emitter: Emitter) {

    /** The user's notification preferences. Java: `getPreferences()`. */
    val preferences = Preferences(emitter)

    // region properties

    @JvmSynthetic
    suspend fun setPreferredLanguage(language: String): ApiResponse = sdkCall {
        SSInternal.trackOperator(
            operator = SSConstants.SET,
            properties = JSONObject().put(SSConstants.PREFERRED_LANGUAGE, language),
            ignoreFilter = true
        )
    }

    fun setPreferredLanguage(language: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { setPreferredLanguage(language) }

    @JvmSynthetic
    suspend fun setTimezone(timezone: String): ApiResponse = sdkCall {
        SSInternal.trackOperator(
            operator = SSConstants.SET,
            properties = JSONObject().put(SSConstants.TIME_ZONE, timezone),
            ignoreFilter = true
        )
    }

    fun setTimezone(timezone: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { setTimezone(timezone) }

    @JvmSynthetic
    suspend fun set(key: String, value: Any): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.SET, properties = JSONObject().put(key, toJsonValue(value)))
    }

    fun set(key: String, value: Any, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { set(key, value) }

    @JvmSynthetic
    suspend fun set(properties: JSONObject): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.SET, properties = properties)
    }

    fun set(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { set(properties) }

    @JvmSynthetic
    suspend fun unset(key: String): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.UNSET, propertiesJA = JSONArray().put(key))
    }

    fun unset(key: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { unset(key) }

    @JvmSynthetic
    suspend fun unset(keys: List<String>): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.UNSET, propertiesJA = JSONArray(keys))
    }

    fun unset(keys: List<String>, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { unset(keys) }

    @JvmSynthetic
    suspend fun setOnce(key: String, value: Any): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.SET_ONCE, properties = JSONObject().put(key, toJsonValue(value)))
    }

    fun setOnce(key: String, value: Any, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { setOnce(key, value) }

    @JvmSynthetic
    suspend fun setOnce(properties: JSONObject): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.SET_ONCE, properties = properties)
    }

    fun setOnce(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { setOnce(properties) }

    /** Increments a number property; use a negative [value] to decrement. Keys starting with `$` or `ss_` are dropped. */
    @JvmSynthetic
    suspend fun increment(key: String, value: Number): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.ADD, properties = JSONObject().put(key, value))
    }

    fun increment(key: String, value: Number, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { increment(key, value) }

    /** Increments number properties; use negative values to decrement. Keys starting with `$` or `ss_` are dropped. */
    @JvmSynthetic
    suspend fun increment(properties: Map<String, Number>): ApiResponse = sdkCall {
        val json = JSONObject()
        properties.forEach { (key, value) -> json.put(key, value) }
        SSInternal.trackOperator(operator = SSConstants.ADD, properties = json)
    }

    fun increment(properties: Map<String, Number>, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { increment(properties) }

    @JvmSynthetic
    suspend fun append(key: String, value: Any): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.APPEND, properties = JSONObject().put(key, toJsonValue(value)))
    }

    fun append(key: String, value: Any, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { append(key, value) }

    @JvmSynthetic
    suspend fun append(properties: JSONObject): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.APPEND, properties = properties)
    }

    fun append(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { append(properties) }

    @JvmSynthetic
    suspend fun remove(key: String, value: Any): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.REMOVE, properties = JSONObject().put(key, toJsonValue(value)))
    }

    fun remove(key: String, value: Any, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { remove(key, value) }

    @JvmSynthetic
    suspend fun remove(properties: JSONObject): ApiResponse = sdkCall {
        SSInternal.trackOperator(operator = SSConstants.REMOVE, properties = properties)
    }

    fun remove(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { remove(properties) }

    // endregion

    // region channels

    @JvmSynthetic
    suspend fun addEmail(email: String): ApiResponse = sdkCall {
        if (!isValidEmail(email)) return@sdkCall invalid(INVALID_EMAIL)
        channelOperation(SSConstants.APPEND, SSConstants.EMAIL, email)
    }

    fun addEmail(email: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addEmail(email) }

    @JvmSynthetic
    suspend fun removeEmail(email: String): ApiResponse = sdkCall {
        if (!isValidEmail(email)) return@sdkCall invalid(INVALID_EMAIL)
        channelOperation(SSConstants.REMOVE, SSConstants.EMAIL, email)
    }

    fun removeEmail(email: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeEmail(email) }

    /** [mobile] must be in E.164 format, e.g. `+15555550100`. */
    @JvmSynthetic
    suspend fun addSms(mobile: String): ApiResponse = sdkCall {
        if (!isValidMobile(mobile)) return@sdkCall invalid(INVALID_MOBILE)
        channelOperation(SSConstants.APPEND, SSConstants.SMS, mobile)
    }

    fun addSms(mobile: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addSms(mobile) }

    @JvmSynthetic
    suspend fun removeSms(mobile: String): ApiResponse = sdkCall {
        if (!isValidMobile(mobile)) return@sdkCall invalid(INVALID_MOBILE)
        channelOperation(SSConstants.REMOVE, SSConstants.SMS, mobile)
    }

    fun removeSms(mobile: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeSms(mobile) }

    /** [mobile] must be in E.164 format, e.g. `+15555550100`. */
    @JvmSynthetic
    suspend fun addWhatsapp(mobile: String): ApiResponse = sdkCall {
        if (!isValidMobile(mobile)) return@sdkCall invalid(INVALID_MOBILE)
        channelOperation(SSConstants.APPEND, SSConstants.WHATS_APP, mobile)
    }

    fun addWhatsapp(mobile: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addWhatsapp(mobile) }

    @JvmSynthetic
    suspend fun removeWhatsapp(mobile: String): ApiResponse = sdkCall {
        if (!isValidMobile(mobile)) return@sdkCall invalid(INVALID_MOBILE)
        channelOperation(SSConstants.REMOVE, SSConstants.WHATS_APP, mobile)
    }

    fun removeWhatsapp(mobile: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeWhatsapp(mobile) }

    @JvmSynthetic
    suspend fun addSlack(properties: JSONObject): ApiResponse = sdkCall {
        channelOperation(SSConstants.APPEND, SSConstants.SLACK, properties)
    }

    fun addSlack(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addSlack(properties) }

    @JvmSynthetic
    suspend fun removeSlack(properties: JSONObject): ApiResponse = sdkCall {
        channelOperation(SSConstants.REMOVE, SSConstants.SLACK, properties)
    }

    fun removeSlack(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeSlack(properties) }

    @JvmSynthetic
    suspend fun addMSTeams(properties: JSONObject): ApiResponse = sdkCall {
        channelOperation(SSConstants.APPEND, SSConstants.MS_TEAMS, properties)
    }

    fun addMSTeams(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addMSTeams(properties) }

    @JvmSynthetic
    suspend fun removeMSTeams(properties: JSONObject): ApiResponse = sdkCall {
        channelOperation(SSConstants.REMOVE, SSConstants.MS_TEAMS, properties)
    }

    fun removeMSTeams(properties: JSONObject, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeMSTeams(properties) }

    /**
     * Adds an FCM token to the signed-in user's Android push channel (`$append`). Only sends the request, every time
     * it's called. This device's own token is registered by the SDK itself (on initialize and FCM's onNewToken), and
     * that's the token identify, changeTenant and logout use; this method doesn't change it.
     */
    @JvmSynthetic
    suspend fun addFcmPush(token: String): ApiResponse = sdkCall {
        if (token.isBlank()) {
            return@sdkCall ApiResponse.error(ErrorType.VALIDATION_ERROR, "FCM token is missing")
        }
        SSInternal.trackOperator(
            operator = SSConstants.APPEND,
            properties = SSInternal.getFcmPushProperties(token),
            ignoreFilter = true
        )
    }

    fun addFcmPush(token: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { addFcmPush(token) }

    /**
     * Removes an FCM token from the signed-in user's Android push channel (`$remove`). Only sends the request: the
     * device token the SDK registered stays as it is. To unsubscribe this device on logout, use `reset(true)`.
     */
    @JvmSynthetic
    suspend fun removeFcmPush(token: String): ApiResponse = sdkCall {
        SSInternal.trackOperator(
            operator = SSConstants.REMOVE,
            properties = SSInternal.getFcmPushProperties(token),
            ignoreFilter = true
        )
    }

    fun removeFcmPush(token: String, callback: ResponseCallback<ApiResponse>): Cancellable =
        sdkCallWithCallback(callback) { removeFcmPush(token) }

    // endregion

    // region location

    /**
     * Sends the user's location for the active tenant (the one set in identify or changeTenant), or for the `default`
     * tenant if none is set. With a user token, the active tenant must match the token's `scope.tenant_id`.
     * From an Android `Location`:
     * `setLocation(loc.latitude, loc.longitude, loc.accuracy.toDouble(), loc.time, permission, precision)`.
     *
     * @param lat Latitude, from -90 to 90.
     * @param lng Longitude, from -180 to 180.
     * @param accuracyMeters Accuracy radius in meters, 0 or more. Locations less accurate than 500 m are accepted but
     * dropped by SuprSend.
     * @param recordedAt When the location was captured, in milliseconds since the epoch (like `Location.time`). Defaults
     * to now.
     * @param permission The app's location permission state, if known.
     * @param precision The location precision the user granted, as the OS reports it, for example `fine` or `coarse`.
     * Sent as passed; must not be blank.
     * @return The server's response, or a validation error (nothing sent) if a value is out of range.
     */
    @JvmSynthetic
    suspend fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long = System.currentTimeMillis(),
        permission: LocationPermission? = null,
        precision: String? = null
    ): ApiResponse = sdkCall {
        locationError(lat, lng, accuracyMeters, precision)?.let { return@sdkCall invalid(it) }
        SSInternal.sendLocation(SSInternal.buildLocationPayload(lat, lng, accuracyMeters, recordedAt, permission, precision))
    }

    // Callback forms of setLocation; the callback runs on the main thread. Explicit overloads (not @JvmOverloads, which
    // only drops trailing defaults) so Java can pass any mix of recordedAt, permission and precision without null.
    fun setLocation(lat: Double, lng: Double, accuracyMeters: Double, callback: ResponseCallback<ApiResponse>): Cancellable =
        setLocation(lat, lng, accuracyMeters, System.currentTimeMillis(), null, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = setLocation(lat, lng, accuracyMeters, recordedAt, null, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        permission: LocationPermission?,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = setLocation(lat, lng, accuracyMeters, System.currentTimeMillis(), permission, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        permission: LocationPermission?,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = locationCallback(lat, lng, accuracyMeters, recordedAt, permission, null, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        precision: String,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = locationCallback(lat, lng, accuracyMeters, System.currentTimeMillis(), null, precision, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        precision: String,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = locationCallback(lat, lng, accuracyMeters, recordedAt, null, precision, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        permission: LocationPermission?,
        precision: String,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = locationCallback(lat, lng, accuracyMeters, System.currentTimeMillis(), permission, precision, callback)

    fun setLocation(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        permission: LocationPermission?,
        precision: String,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = locationCallback(lat, lng, accuracyMeters, recordedAt, permission, precision, callback)

    private fun locationCallback(
        lat: Double,
        lng: Double,
        accuracyMeters: Double,
        recordedAt: Long,
        permission: LocationPermission?,
        precision: String?,
        callback: ResponseCallback<ApiResponse>
    ): Cancellable = sdkCallWithCallback(callback) { setLocation(lat, lng, accuracyMeters, recordedAt, permission, precision) }

    // endregion

    /**
     * The first invalid value, checked in the order lat, lng, accuracy, precision; NaN and infinity are invalid, and so
     * is a blank precision.
     */
    private fun locationError(lat: Double, lng: Double, accuracyMeters: Double, precision: String?): String? = when {
        !lat.isFinite() || lat < -90 || lat > 90 -> INVALID_LAT
        !lng.isFinite() || lng < -180 || lng > 180 -> INVALID_LNG
        !accuracyMeters.isFinite() || accuracyMeters < 0 -> INVALID_ACCURACY
        precision != null && precision.isBlank() -> INVALID_PRECISION
        else -> null
    }

    private fun channelOperation(operator: String, channel: String, value: Any): ApiResponse =
        SSInternal.trackOperator(operator = operator, properties = JSONObject().put(channel, value), ignoreFilter = true)

    private fun invalid(message: String) = ApiResponse.error(ErrorType.VALIDATION_ERROR, message)

    private companion object {
        // Validation messages; the value itself isn't repeated.
        const val INVALID_EMAIL = "provided email is invalid"
        const val INVALID_MOBILE = "provided mobile number is invalid, must be as per E.164 standard"
        const val INVALID_LAT = "lat must be a number between -90 and 90"
        const val INVALID_LNG = "lng must be a number between -180 and 180"
        const val INVALID_ACCURACY = "accuracyMeters must be a number greater than or equal to 0"
        const val INVALID_PRECISION = "precision must be a non-empty string"
    }
}
