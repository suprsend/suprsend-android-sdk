package app.suprsend.android

import app.suprsend.user.preference.PreferenceTags
import app.suprsend.user.preference.Preferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The `getPreferences` arguments set on the Preference options screen, saved by [ExampleStorage]. Null fields aren't
 * sent, so the defaults give the same request as `getPreferences()` with no arguments.
 */
data class PreferenceRequestOptions(
    /** Null: the active tenant (the one set at login or by Home's tenant switch). */
    val tenantId: String? = null,
    val showOptOutChannels: Boolean = true,
    /** As typed: plain text, or a JSON object. See [parseTags]. */
    val tags: String? = null,
    val locale: String? = null
) {
    /** Throws [JSONException] if [tags] starts with `{` but isn't a valid JSON object; the options screen checks first. */
    fun toArgs() = Preferences.Args(
        tenantId = tenantId,
        showOptOutChannels = showOptOutChannels,
        tags = parseTags(tags),
        locale = locale
    )

    companion object {
        /**
         * Blank: no tags. Text starting with `{`: a JSON object, sent as a map (throws [JSONException] if invalid).
         * Anything else: sent as is.
         */
        fun parseTags(text: String?): PreferenceTags? {
            val trimmed = text?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (!trimmed.startsWith("{")) return PreferenceTags.of(trimmed)
            return PreferenceTags.of(JSONObject(trimmed).toMap())
        }

        // The SDK's tag encoder takes Maps and Lists, not JSONObject/JSONArray (it would drop the tags).
        private fun JSONObject.toMap(): Map<String, Any?> =
            keys().asSequence().associateWith { plain(get(it)) }

        private fun JSONArray.toList(): List<Any?> = (0 until length()).map { plain(get(it)) }

        private fun plain(value: Any?): Any? = when (value) {
            JSONObject.NULL -> null
            is JSONObject -> value.toMap()
            is JSONArray -> value.toList()
            else -> value
        }
    }
}
