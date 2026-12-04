package app.suprsend.user.preference

// wireValue is the exact server value; Enum.name isn't used as R8 may rename it and lower-casing breaks in Turkish locale.

/** Category or channel-in-category preference. */
enum class PreferenceOptions(val wireValue: String) {
    /** Opted in. */
    OPT_IN("opt_in"),

    /** Opted out. */
    OPT_OUT("opt_out");

    companion object {
        /** Unknown values map to [OPT_OUT] so they don't fail the whole response. */
        @JvmStatic
        fun fromWire(value: String?): PreferenceOptions =
            values().firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: OPT_OUT

        @JvmStatic
        fun from(isSelected: Boolean): PreferenceOptions = if (isSelected) OPT_IN else OPT_OUT
    }
}

/** Overall (channel-level) preference. */
enum class ChannelLevelPreferenceOptions(val wireValue: String) {
    /** All notifications. */
    ALL("all"),

    /** Only required notifications. */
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

/** Tags filter: a raw string, or a map sent as JSON with sorted keys. */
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
