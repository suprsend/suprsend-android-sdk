package app.suprsend.event

import androidx.annotation.AnyThread
import app.suprsend.base.LocalStorage
import app.suprsend.base.SSConstants
import app.suprsend.log.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A stored payload, as a request-ready JSON string, with the id the store gave it on insert. */
internal data class Payload(
    val id: String,
    val payloadJson: String
)

/**
 * Queues payloads (notification events) while the device is offline, in one SharedPreferences string under
 * [SSConstants.OFFLINE_NOTIFICATION_EVENTS]: `[{"id": "<uuid>", "payload": {…}}, …]`.
 *
 * Every operation runs under one lock and is committed before it returns. Many callers [store] (push delivered,
 * clicked, dismissed); [EventFlushHandler] alone drains with [peek] then [removeById]. Removal must be by id: a [store]
 * at capacity can evict the oldest entry while it is being sent, and removing by position would then delete a different,
 * unsent payload.
 */
internal object PayloadOfflineStore {

    private const val TAG = "payload_offline_store"

    private const val KEY_ID = "id"
    private const val KEY_PAYLOAD = "payload"

    private val lock = Any()

    /** Stores [payloadJson] under a new id and returns the id. At capacity, the oldest entries are evicted first. */
    @AnyThread
    fun store(payloadJson: JSONObject): String {
        val id = UUID.randomUUID().toString()
        val wrapper = JSONObject().apply {
            put(KEY_ID, id)
            put(KEY_PAYLOAD, payloadJson)
        }
        val newSize = synchronized(lock) {
            try {
                val current = readArray()
                while (current.length() >= SSConstants.OFFLINE_NOTIFICATION_EVENTS_MAX_COUNT) {
                    current.remove(0)
                }
                current.put(wrapper)
                writeArray(current)
                current.length()
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to store payload", e)
                -1
            }
        }
        if (newSize >= 0) {
            Logger.i(TAG, "Stored payload $id. Total queued : $newSize")
        }
        return id
    }

    /** The oldest well-formed entry, or null when there is none. Malformed entries are skipped. */
    @AnyThread
    fun peek(): Payload? {
        synchronized(lock) {
            val current = readArray()
            for (i in 0 until current.length()) {
                val parsed = parseEntry(current.optJSONObject(i)) ?: continue
                return parsed
            }
            return null
        }
    }

    /** Number of stored entries, malformed ones included. */
    @AnyThread
    fun size(): Int {
        synchronized(lock) {
            return readArray().length()
        }
    }

    /** Removes the entry with [id]. False when there is none, e.g. it was evicted after [peek]. */
    @AnyThread
    fun removeById(id: String): Boolean {
        if (id.isBlank()) return false
        synchronized(lock) {
            try {
                val current = readArray()
                for (i in 0 until current.length()) {
                    val entry = current.optJSONObject(i) ?: continue
                    if (entry.optString(KEY_ID) == id) {
                        current.remove(i)
                        if (current.length() == 0) {
                            LocalStorage.remove(SSConstants.OFFLINE_NOTIFICATION_EVENTS)
                        } else {
                            writeArray(current)
                        }
                        return true
                    }
                }
                return false
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to remove payload by id", e)
                return false
            }
        }
    }

    @AnyThread
    fun clear() {
        synchronized(lock) {
            LocalStorage.remove(SSConstants.OFFLINE_NOTIFICATION_EVENTS)
        }
    }

    private fun parseEntry(entry: JSONObject?): Payload? {
        entry ?: return null
        val id = entry.optString(KEY_ID)
        if (id.isNullOrBlank()) return null
        val payload = entry.optJSONObject(KEY_PAYLOAD) ?: return null
        return Payload(id, payload.toString())
    }

    private fun readArray(): JSONArray {
        val raw = LocalStorage.getValue(SSConstants.OFFLINE_NOTIFICATION_EVENTS)
        if (raw.isNullOrBlank()) return JSONArray()
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            Logger.e(TAG, "Corrupted offline payload store, resetting", e)
            LocalStorage.remove(SSConstants.OFFLINE_NOTIFICATION_EVENTS)
            JSONArray()
        }
    }

    private fun writeArray(array: JSONArray) {
        LocalStorage.setValue(SSConstants.OFFLINE_NOTIFICATION_EVENTS, array.toString())
    }
}
