package app.suprsend.user

/**
 * The app's location permission state, sent with [User.setLocation]. [wireValue] is the exact server value.
 */
enum class LocationPermission(val wireValue: String) {
    /** Location at any time: background location granted, or any location permission before Android 10. */
    ALWAYS("always"),

    /** Location only while the app is in use: fine or coarse location granted, without background location. */
    WHILE_USING("while_using"),

    /** Location access is granted, without saying whether it covers the background. */
    GRANTED("granted"),

    /** The user denied location access. */
    DENIED("denied"),

    /** Location access is restricted, for example by a device policy. */
    RESTRICTED("restricted"),

    /** The user hasn't been asked yet. */
    PROMPT("prompt"),

    /** The permission state isn't known. */
    UNKNOWN("unknown")
}
