package app.suprsend.user.preference

import app.suprsend.model.ErrorType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** org.json ⇄ preference models. A bad digest schedule option or property is skipped instead of failing the response. */
internal object UserPreferenceParser {

    fun parsePreferenceData(jo: JSONObject): PreferenceData = PreferenceData(
        sections = jo.optArray("sections")?.mapObjects { parseSection(it) },
        channelPreferences = jo.optArray("channel_preferences")?.mapObjects { parseChannelPreference(it) }
    )

    fun parseCategoriesData(jo: JSONObject): CategoriesData {
        val meta = jo.optObject("meta")?.let {
            CategoriesMeta(count = it.optIntOrNull("count"), limit = it.optIntOrNull("limit"), offset = it.optIntOrNull("offset"))
        }
        val results = jo.optArray("results") ?: throw JSONException("results missing")
        return CategoriesData(meta = meta, results = results.mapObjects { parseCategory(it) })
    }

    fun parseCategory(jo: JSONObject): Category = Category(
        name = jo.optStringOrNull("name") ?: "",
        category = jo.optStringOrNull("category") ?: "",
        description = jo.optStringOrNull("description"),
        preference = PreferenceOptions.fromWire(jo.optStringOrNull("preference")),
        isEditable = jo.optBooleanOrNull("is_editable") ?: false,
        channels = jo.optArray("channels")?.mapObjects { parseCategoryChannel(it) },
        // The options, not `digest_schedule`: that key carries plain values ("time": "01:00") and only the active one.
        digestScheduleOptions = jo.optObject("digest_schedule_options")?.optArray("options")
            ?.mapObjectsNotNull { lenient { parseDigestSchedule(it) } },
        // The server sends a list, one entry per property; a malformed entry is skipped so it can't hide the others.
        properties = jo.optArray("properties")?.mapObjectsNotNull { lenient { parseProperties(it) } }
    )

    /** A category returned by an update, or null if a required field is missing, so a bad reply never blanks local data. */
    fun parseCategoryReply(jo: JSONObject): Category? {
        val required = listOf("name", "category", "preference", "is_editable")
        if (required.any { jo.isNull(it) }) return null
        if (jo.optBooleanOrNull("is_editable") == null) return null
        return try {
            parseCategory(jo)
        } catch (e: Exception) {
            null
        }
    }

    /** Reads the `error` object of a server error reply, if any. */
    fun parseError(jo: JSONObject?): ResponseError? {
        val errorJo = jo?.optObject("error") ?: return null
        return ResponseError(
            type = errorJo.optStringOrNull("type")?.let { errorTypeFromWire(it) },
            message = errorJo.optStringOrNull("message")
        )
    }

    fun categoryPreferenceBody(preference: PreferenceOptions, optOutChannels: List<String>?): String =
        JSONObject().apply {
            put("preference", preference.wireValue)
            if (optOutChannels != null) put("opt_out_channels", JSONArray(optOutChannels))
        }.toString()

    fun digestScheduleBody(schedule: UpdateCategoryDigestSchedulePayload, preference: PreferenceOptions): String {
        val scheduleJo = JSONObject().apply {
            put("id", schedule.id)
            schedule.time?.let { put("time", it) }
            schedule.dtstart?.let { put("dtstart", it) }
            schedule.weekdays?.let { days -> put("weekdays", JSONArray(days.map { it.wireValue })) }
            schedule.monthdays?.let { days -> put("monthdays", JSONArray(days.map { monthDayJson(it) })) }
        }
        return JSONObject().apply {
            put("digest_schedule", scheduleJo)
            put("preference", preference.wireValue)
        }.toString()
    }

    fun propertiesBody(properties: List<UpdateCategoryPropertyPayload>, preference: PreferenceOptions): String =
        JSONObject().apply {
            put("properties", JSONArray(properties.map { JSONObject().put("key", it.key).put("value", propertyValueJson(it.value)) }))
            put("preference", preference.wireValue)
        }.toString()

    fun channelPreferenceBody(channel: String, isRestricted: Boolean): String =
        JSONObject().put(
            "channel_preferences",
            JSONArray().put(JSONObject().put("channel", channel).put("is_restricted", isRestricted))
        ).toString()

    /** Strings pass through; maps become JSON with sorted keys; unsupported values (incl. NaN/Infinity) give null. */
    fun encodeTags(tags: PreferenceTags?): String? = when (tags) {
        null -> null
        is PreferenceTags.StringValue -> tags.value
        is PreferenceTags.DictionaryValue -> try {
            buildString { appendJson(this, tags.value) }
        } catch (e: Exception) {
            null
        }
    }

    private fun parseSection(jo: JSONObject) = Section(
        name = jo.optStringOrNull("name"),
        description = jo.optStringOrNull("description"),
        subcategories = jo.optArray("subcategories")?.mapObjects { parseCategory(it) }
    )

    private fun parseCategoryChannel(jo: JSONObject) = CategoryChannel(
        channel = jo.optStringOrNull("channel") ?: "",
        preference = PreferenceOptions.fromWire(jo.optStringOrNull("preference")),
        isEditable = jo.optBooleanOrNull("is_editable") ?: false
    )

    private fun parseChannelPreference(jo: JSONObject) = ChannelPreference(
        channel = jo.optStringOrNull("channel") ?: "",
        isRestricted = jo.optBooleanOrNull("is_restricted") ?: false
    )

    private fun parseDigestSchedule(jo: JSONObject) = CategoryDigestSchedule(
        id = jo.getString("id"),
        label = jo.getString("label"),
        frequency = DigestFrequency.fromWire(jo.getString("frequency")) ?: throw JSONException("unknown frequency"),
        interval = jo.optIntOrNull("interval"), // the "instantly" schedule has none
        weekdays = jo.optObject("weekdays")?.let { field -> parseField(field) { weekDays(it as JSONArray) } },
        monthdays = jo.optObject("monthdays")?.let { field -> parseField(field) { monthDays(it as JSONArray) } },
        time = jo.optObject("time")?.let { field -> parseField(field) { it as String } },
        dtstart = jo.optObject("dtstart")?.let { field -> parseField(field) { it as String } },
        isDefault = jo.getBoolean("is_default"),
        isUserSelected = jo.getBoolean("is_user_selected")
    )

    private fun <T> parseField(jo: JSONObject, read: (Any) -> T): DigestScheduleField<T> = DigestScheduleField(
        editPolicy = EditPolicy.fromWire(jo.optStringOrNull("edit_policy")),
        defaultValue = read(jo.get("default_value")),
        // The server sends "" for a value the user hasn't set.
        value = if (jo.isNull("value") || jo.opt("value") == "") null else read(jo.get("value"))
    )

    private fun weekDays(ja: JSONArray): List<WeekDay> =
        (0 until ja.length()).map { WeekDay.fromWire(ja.getString(it)) ?: throw JSONException("unknown weekday") }

    private fun monthDays(ja: JSONArray): List<MonthDay> = (0 until ja.length()).map { index ->
        val jo = ja.getJSONObject(index)
        MonthDay(pos = jo.getInt("pos"), day = jo.optArray("day")?.let { weekDays(it) })
    }

    private fun parseProperties(jo: JSONObject) = CategoryProperties(
        key = jo.getString("key"),
        value = if (jo.isNull("value")) null else parsePropertyValue(jo.get("value")),
        label = jo.getString("label"),
        editPolicy = EditPolicy.fromWire(jo.getString("edit_policy")) ?: throw JSONException("unknown edit_policy"),
        isOptional = jo.getBoolean("is_optional"),
        isOverridden = jo.getBoolean("is_overridden"),
        valueType = PropertyValueType.fromWire(jo.getString("value_type")) ?: throw JSONException("unknown value_type"),
        dynamicChoicesKey = jo.optStringOrNull("dynamic_choices_key"),
        defaultValue = parsePropertyValue(jo.get("default_value")),
        choices = jo.optArray("choices")?.mapObjects { ChoiceItem(label = it.getString("label"), value = parsePropertyValue(it.get("value"))) }
    )

    private fun parsePropertyValue(raw: Any): PropertyValue = when (raw) {
        is String -> PropertyValue.StringValue(raw)
        is Number -> PropertyValue.NumberValue(raw.toDouble())
        is JSONArray -> PropertyValue.ListValue((0 until raw.length()).map { raw.get(it) as? String ?: throw JSONException("list values must be strings") })
        else -> throw JSONException("Expected a string, number or list of strings")
    }

    private fun propertyValueJson(value: PropertyValue): Any = when (value) {
        is PropertyValue.StringValue -> value.value
        is PropertyValue.NumberValue -> value.value
        is PropertyValue.ListValue -> JSONArray(value.value)
    }

    private fun monthDayJson(monthDay: MonthDay): JSONObject = JSONObject().apply {
        put("pos", monthDay.pos)
        monthDay.day?.let { days -> put("day", JSONArray(days.map { it.wireValue })) }
    }

    private fun errorTypeFromWire(raw: String): ErrorType = when (raw.toUpperCase(Locale.ROOT)) {
        "VALIDATION_ERROR" -> ErrorType.VALIDATION_ERROR
        "NETWORK_ERROR" -> ErrorType.NETWORK_ERROR
        "PERMISSION_DENIED" -> ErrorType.PERMISSION_DENIED
        "UNSUPPORTED_ACTION" -> ErrorType.UNSUPPORTED_ACTION
        "TOKEN_INVALID" -> ErrorType.TOKEN_INVALID
        "TOKEN_EXPIRED" -> ErrorType.TOKEN_EXPIRED
        "NOT_FOUND" -> ErrorType.NOT_FOUND
        else -> ErrorType.UNKNOWN_ERROR
    }

    /** Minimal JSON writer with sorted keys at every level (org.json key order is not guaranteed). */
    private fun appendJson(sb: StringBuilder, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> sb.append("null")
            is String -> sb.append(JSONObject.quote(value))
            is Boolean -> sb.append(value.toString())
            is Number -> sb.append(JSONObject.numberToString(value))
            is Map<*, *> -> {
                sb.append('{')
                value.entries
                    .map { (k, v) -> (k as? String ?: throw IllegalArgumentException("non-string key")) to v }
                    .sortedBy { it.first }
                    .forEachIndexed { index, (k, v) ->
                        if (index > 0) sb.append(',')
                        sb.append(JSONObject.quote(k)).append(':')
                        appendJson(sb, v)
                    }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) sb.append(',')
                    appendJson(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> appendJson(sb, value.asList())
            else -> throw IllegalArgumentException("Unsupported tag value: ${value.javaClass.name}")
        }
    }

    private inline fun <T> lenient(block: () -> T?): T? = try {
        block()
    } catch (e: JSONException) {
        null
    } catch (e: ClassCastException) {
        null
    }
}

private fun JSONObject.optArray(key: String): JSONArray? = if (isNull(key)) null else opt(key) as? JSONArray

private fun JSONObject.optObject(key: String): JSONObject? = if (isNull(key)) null else opt(key) as? JSONObject

private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else opt(key)?.toString()

private fun JSONObject.optBooleanOrNull(key: String): Boolean? = when (val raw = if (isNull(key)) null else opt(key)) {
    is Boolean -> raw
    is String -> when {
        raw.equals("true", ignoreCase = true) -> true
        raw.equals("false", ignoreCase = true) -> false
        else -> null
    }
    else -> null
}

private fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key)) null else (opt(key) as? Number)?.toInt()

private fun <T : Any> JSONArray.mapObjects(mapper: (JSONObject) -> T): List<T> = mapObjectsNotNull(mapper)

/** Maps the array's objects, skipping non-objects and items [mapper] returns null for. */
private fun <T : Any> JSONArray.mapObjectsNotNull(mapper: (JSONObject) -> T?): List<T> =
    (0 until length()).mapNotNull { index -> (opt(index) as? JSONObject)?.let(mapper) }
