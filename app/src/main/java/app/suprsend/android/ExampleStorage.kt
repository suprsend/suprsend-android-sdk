package app.suprsend.android

import android.content.Context
import android.content.SharedPreferences

/** The signed-in user as saved by [ExampleStorage]. */
data class StoredUser(val distinctId: String, val tenantId: String?, val enableUserToken: Boolean)

/**
 * The signed-in user and their preference options, kept across launches (Swift example's @AppStorage / StorageKeys).
 * [clear] (on logout) removes both.
 */
object ExampleStorage {
    private const val FILE = "suprsend_example"
    private const val DISTINCT_ID = "suprsend_example_distinct_id"
    private const val TENANT_ID = "suprsend_example_tenant_id"
    private const val ENABLE_USER_TOKEN = "suprsend_example_enable_user_token"
    private const val PREF_TENANT_ID = "suprsend_example_pref_tenant_id"
    private const val PREF_SHOW_OPT_OUT_CHANNELS = "suprsend_example_pref_show_opt_out_channels"
    private const val PREF_TAGS = "suprsend_example_pref_tags"
    private const val PREF_LOCALE = "suprsend_example_pref_locale"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun distinctId(context: Context): String? = prefs(context).getString(DISTINCT_ID, null)?.takeIf { it.isNotEmpty() }

    fun tenantId(context: Context): String? = prefs(context).getString(TENANT_ID, null)?.takeIf { it.isNotEmpty() }

    fun enableUserToken(context: Context): Boolean = prefs(context).getBoolean(ENABLE_USER_TOKEN, true)

    fun user(context: Context): StoredUser? =
        distinctId(context)?.let { StoredUser(it, tenantId(context), enableUserToken(context)) }

    fun saveUser(context: Context, distinctId: String, tenantId: String?, enableUserToken: Boolean) {
        prefs(context).edit()
            .putString(DISTINCT_ID, distinctId)
            .putString(TENANT_ID, tenantId ?: "")
            .putBoolean(ENABLE_USER_TOKEN, enableUserToken)
            .apply()
    }

    fun saveTenantId(context: Context, tenantId: String?) {
        prefs(context).edit().putString(TENANT_ID, tenantId ?: "").apply()
    }

    /** The options set on the Preference options screen; the defaults if none were saved. */
    fun preferenceOptions(context: Context): PreferenceRequestOptions {
        val prefs = prefs(context)
        return PreferenceRequestOptions(
            tenantId = prefs.getString(PREF_TENANT_ID, null)?.takeIf { it.isNotEmpty() },
            showOptOutChannels = prefs.getBoolean(PREF_SHOW_OPT_OUT_CHANNELS, true),
            tags = prefs.getString(PREF_TAGS, null)?.takeIf { it.isNotEmpty() },
            locale = prefs.getString(PREF_LOCALE, null)?.takeIf { it.isNotEmpty() }
        )
    }

    fun savePreferenceOptions(context: Context, options: PreferenceRequestOptions) {
        prefs(context).edit()
            .putString(PREF_TENANT_ID, options.tenantId ?: "")
            .putBoolean(PREF_SHOW_OPT_OUT_CHANNELS, options.showOptOutChannels)
            .putString(PREF_TAGS, options.tags ?: "")
            .putString(PREF_LOCALE, options.locale ?: "")
            .apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
