package app.suprsend.android

import android.content.Context
import android.content.SharedPreferences

/** Values from app/secrets.properties (see secrets.example.properties). Empty values use the SDK's defaults. */
object SuprSendConstants {
    const val TAG = "SuprSendExample"

    val publicKey: String = BuildConfig.SS_PUBLIC_KEY
    val host: String? = BuildConfig.SS_HOST.takeIf { it.isNotBlank() }
    val tokenBaseUrl: String = BuildConfig.SS_TOKEN_BASE_URL
}

/** The signed-in user as saved by [ExampleStorage]. */
data class StoredUser(val distinctId: String, val tenantId: String?, val enableUserToken: Boolean)

/** The signed-in user, kept across launches (Swift example's @AppStorage / StorageKeys). */
object ExampleStorage {
    private const val FILE = "suprsend_example"
    private const val DISTINCT_ID = "suprsend_example_distinct_id"
    private const val TENANT_ID = "suprsend_example_tenant_id"
    private const val ENABLE_USER_TOKEN = "suprsend_example_enable_user_token"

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

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
