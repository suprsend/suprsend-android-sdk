package app.suprsend.utils

import app.suprsend.log.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun JSONObject.filterSSReservedKeys(): JSONObject {
    val filteredJson = JSONObject()
    keys().forEach { key ->
        if (key.isInValidKey()) {
            Logger.e("validation", "Key can't start with \$ or ss_: $key")
        } else {
            filteredJson.put(key, get(key))
        }
    }
    return filteredJson
}

/** The keys in this array (`$unset`) without reserved ones, like the web SDK; blank and non-text entries are dropped too. */
internal fun JSONArray.filterSSReservedKeys(): JSONArray {
    val filtered = JSONArray()
    for (i in 0 until length()) {
        val key = opt(i) as? String
        when {
            key.isNullOrBlank() -> Logger.e("validation", "Key is missing")
            key.isInValidKey() -> Logger.e("validation", "Key can't start with \$ or ss_: $key")
            else -> filtered.put(key)
        }
    }
    return filtered
}

/**
 * Lists, sets, maps and arrays (and the values inside them) become a JSONArray or JSONObject; every other value is
 * returned as it is. Put into a JSONObject unconverted, Android's org.json writes them as their toString(), e.g. "[a, b]".
 * If a map can't be converted (non-String keys), it is returned as it is, so it's sent as before instead of dropped.
 */
internal fun toJsonValue(value: Any): Any =
    if (value is Collection<*> || value is Map<*, *> || value.javaClass.isArray) JSONObject.wrap(value) ?: value else value

/** Reserved for SuprSend, like the web and Swift SDKs: keys starting with `$` or `ss_` (any case). */
internal fun String.isInValidKey(): Boolean {
    return startsWith("$") || startsWith("ss_", ignoreCase = true)
}

// The same checks as the web and Swift SDKs (user.ts, Utils.swift): searched in the value, like JavaScript's test().
private val EMAIL_REGEX = Regex("\\S+@\\S+\\.\\S+")
private val MOBILE_REGEX = Regex("^\\+[1-9]\\d{1,14}$") // E.164

internal fun isValidEmail(email: String): Boolean = EMAIL_REGEX.containsMatchIn(email)

internal fun isValidMobile(mobile: String): Boolean = MOBILE_REGEX.containsMatchIn(mobile)

internal inline fun <reified T : Enum<T>> String?.mapToEnum(ignoreCase: Boolean = false): T? {
    this ?: return null
    return enumValues<T>().find { value -> value.name.equals(this, ignoreCase) }
}

internal fun String?.toKotlinJsonObject(): JSONObject {
    return try {
        if (isNullOrBlank())
            return JSONObject()
        return JSONObject(this ?: "")
    } catch (e: Exception) {
        JSONObject()
    }
}

internal fun JSONObject.safeJsonArray(key: String): JSONArray? {
    return if (!isNull(key))
        getJSONArray(key)
    else null
}

internal fun JSONObject.safeString(key: String): String? {
    return if (!isNull(key))
        getString(key)
    else null
}

internal fun JSONObject.safeBoolean(key: String): Boolean? {
    return if (!isNull(key))
        getBoolean(key)
    else null
}

internal fun JSONObject.safeLong(key: String): Long? {
    return if (!isNull(key))
        getLong(key)
    else null
}

/**
 * [epochMs] as an ISO 8601 UTC string with milliseconds, like JS `Date.toISOString()`: `2023-11-14T22:13:20.000Z`.
 * A new formatter each call, as SimpleDateFormat isn't thread-safe (java.time needs API 26).
 */
internal fun isoUtc(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(epochMs))
