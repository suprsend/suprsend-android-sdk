package app.suprsend.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import app.suprsend.log.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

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

internal fun Context.runOnUIThread(task: () -> Unit) {
    Handler(Looper.getMainLooper()).post {
        task.invoke()
    }
}

internal inline fun <reified T : Enum<T>> String?.mapToEnum(defaultValue: T): T {
    return mapToEnum<T>() ?: defaultValue
}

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


internal fun JSONObject.addUpdateJsoObject(updateJsonObject: JSONObject?): JSONObject {
    updateJsonObject ?: return this
    val main = this
    updateJsonObject.keys().forEach { key ->
        main.put(key, updateJsonObject.get(key))
    }
    return this
}

internal fun JSONObject?.size(): Int {
    this ?: return 0
    var count = 0
    keys().forEach { _ ->
        count++
    }
    return count
}

internal fun JSONObject.safeJsonArray(key: String): JSONArray? {
    return if (!isNull(key))
        getJSONArray(key)
    else null
}

internal fun JSONObject.safeJSONObject(key: String): JSONObject? {
    return if (!isNull(key))
        getJSONObject(key)
    else null
}

internal fun JSONObject.safeString(key: String): String? {
    return if (!isNull(key))
        getString(key)
    else null
}

internal fun JSONObject.safeStringDefault(key: String, default: String = ""): String {
    return safeString(key) ?: default
}

internal fun JSONObject.safeBoolean(key: String): Boolean? {
    return if (!isNull(key))
        getBoolean(key)
    else null
}

internal fun JSONObject.safeBooleanDefault(key: String, default: Boolean = false): Boolean {
    return safeBoolean(key) ?: default
}


internal fun JSONObject.safeLong(key: String): Long? {
    return if (!isNull(key))
        getLong(key)
    else null
}

internal fun JSONObject.safeDouble(key: String): Double? {
    return if (!isNull(key))
        getDouble(key)
    else null
}

internal fun getRandomString(length: Int): String {
    val allowedChars = ('A'..'Z') + ('a'..'z') + ('0'..'9')
    return (1..length)
        .map { allowedChars.random() }
        .joinToString("")
}

internal fun JSONArray.forEach(call: (jo: JSONObject) -> Boolean?) {
    for (i in 0 until length()) {
        val jo = getJSONObject(i)
        val shouldBreak = call(jo) ?: false
        if (shouldBreak) {
            break
        }
    }
}

internal fun JSONArray.forEachIndexed(call: (index: Int, jo: JSONObject) -> Boolean?) {
    for (i in 0 until length()) {
        val jo = getJSONObject(i)
        val shouldBreak = call(i, jo) ?: false
        if (shouldBreak) {
            break
        }
    }
}

internal fun <T> JSONArray.map(mapper: (jo: JSONObject) -> T): List<T> {
    val list = arrayListOf<T>()
    for (i in 0 until length()) {
        val jo = getJSONObject(i)
        list.add(mapper(jo))
    }
    return list
}

internal fun urlEncode(value: String): String {
    return URLEncoder.encode(value, "utf-8")
}

internal fun <T> JSONArray.toMutableList(): MutableList<T> {
    val items = mutableListOf<T>()
    for (i in 0 until length()) {
        items.add(get(i) as T)
    }
    return items
}

internal fun Parcel.safeString(): String {
    return readString() ?: ""
}
