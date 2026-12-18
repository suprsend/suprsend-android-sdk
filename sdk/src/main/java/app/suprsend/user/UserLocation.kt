package app.suprsend.user

/**
 * A user's location, sent with [User.setLocation].
 * From an Android `Location`: `UserLocation(loc.latitude, loc.longitude, loc.accuracy.toDouble(), loc.time)`.
 *
 * @property lat Latitude, from -90 to 90.
 * @property lng Longitude, from -180 to 180.
 * @property accuracyMeters Accuracy radius in meters, 0 or more. Locations less accurate than 500 m are accepted but
 * dropped by SuprSend.
 * @property recordedAt When the location was captured, in milliseconds since the epoch (like `Location.time`). When
 * null, the time of the [User.setLocation] call is sent.
 * @property permission The app's location permission state, if known.
 * @property precision The location precision the user granted, as the OS reports it, for example `fine` or `coarse`.
 * Sent as passed, with no checks.
 */
data class UserLocation @JvmOverloads constructor(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Double,
    val recordedAt: Long? = null,
    val permission: LocationPermission? = null,
    val precision: String? = null
)
