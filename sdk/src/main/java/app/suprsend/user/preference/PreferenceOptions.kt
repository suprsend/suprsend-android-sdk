package app.suprsend.user.preference

/**
 * Enums used by the preferences API.
 *
 * Every enum carries its exact server value in [wireValue]. Values are never derived from
 * `Enum.name`, because R8 in consumer apps may rename enum constants and
 * `Locale.getDefault()` lower-casing breaks in some locales (Turkish `I` → `ı`).
 */

/** Category or channel-in-category preference. */
enum class PreferenceOptions(val wireValue: String) {
    /** Option to opt in for a preference */
    OPT_IN("opt_in"),

    /** Option to opt out for a preference */
    OPT_OUT("opt_out");

    companion object {
        /** An unknown value must not fail the whole response, so it maps to [OPT_OUT] (Swift SDK parity). */
        @JvmStatic
        fun fromWire(value: String?): PreferenceOptions =
            values().firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: OPT_OUT

        @JvmStatic
        fun from(isSelected: Boolean): PreferenceOptions = if (isSelected) OPT_IN else OPT_OUT
    }
}

/** Overall (channel-level) preference. */
enum class ChannelLevelPreferenceOptions(val wireValue: String) {
    /** All channels are allowed */
    ALL("all"),

    /** Only required channels are allowed */
    REQUIRED("required")
}

enum class DigestFrequency(val wireValue: String) {
    INSTANTLY("instantly"),
    MINUTELY("minutely"),
    HOURLY("hourly"),
    DAILY("daily"),
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    WEEKLY_MONDAY_TO_FRIDAY("weekly_mo2fr");

    companion object {
        @JvmStatic
        fun fromWire(value: String?): DigestFrequency? = values().firstOrNull { it.wireValue == value }
    }
}

enum class WeekDay(val wireValue: String) {
    SUNDAY("su"),
    MONDAY("mo"),
    TUESDAY("tu"),
    WEDNESDAY("we"),
    THURSDAY("th"),
    FRIDAY("fr"),
    SATURDAY("sa");

    companion object {
        @JvmStatic
        fun fromWire(value: String?): WeekDay? = values().firstOrNull { it.wireValue == value }
    }
}

enum class EditPolicy(val wireValue: String) {
    LOCKED("locked"),
    EDITABLE("editable");

    companion object {
        @JvmStatic
        fun fromWire(value: String?): EditPolicy? = values().firstOrNull { it.wireValue == value }
    }
}

enum class PropertyValueType(val wireValue: String) {
    INTEGER("integer"),
    STRING("string"),
    STRING_CHOICE("string_choice"),
    LIST_CHOICE("list_choice"),
    STRING_DYNAMIC("string_dynamic"),
    LIST_DYNAMIC("list_dynamic");

    companion object {
        @JvmStatic
        fun fromWire(value: String?): PropertyValueType? = values().firstOrNull { it.wireValue == value }
    }
}

/**
 * Tags filter used when fetching/updating preferences.
 *
 * Mirrors the web/Swift SDK's `tags: string | Dictionary` shape: pass either a raw string or a
 * map that is serialised to JSON (keys sorted) when sent as a query parameter.
 */
sealed class PreferenceTags {
    data class StringValue(val value: String) : PreferenceTags()
    data class DictionaryValue(val value: Map<String, Any?>) : PreferenceTags()

    companion object {
        @JvmStatic
        fun of(value: String): PreferenceTags = StringValue(value)

        @JvmStatic
        fun of(value: Map<String, Any?>): PreferenceTags = DictionaryValue(value)
    }
}
