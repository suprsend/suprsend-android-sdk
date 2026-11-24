package app.suprsend

import app.suprsend.base.LocalStorage
import app.suprsend.base.SSConstants
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** SDK values saved across launches, in the app-private SharedPreferences file `suprsend_pref` (see [LocalStorage]). */
internal object SDKPref {
    /** The signed-in user, cleared on logout. Not restored on launch (only identify sets the user). */
    var distinctId: String? by pref(SSConstants.CONFIG_DISTINCT_ID)
    /** The last user identified on the server. Kept after logout. */
    var lastIdentifiedDistinctId: String? by pref(SSConstants.CONFIG_IDENTIFIED_DISTINCT_ID)
    var publicKey: String? by pref(SSConstants.CONFIG_PUBLIC_KEY)
    var host: String? by pref(SSConstants.CONFIG_HOST)
    var fcmToken: String? by pref(SSConstants.CONFIG_FCM_PUSH_TOKEN)
    /** Token, user and tenant of the last push token sent successfully. Written only after the server accepts it. */
    var fcmTokenSyncedKey: String? by pref(SSConstants.CONFIG_FCM_TOKEN_SYNCED_KEY)
}

private fun pref(key: String): ReadWriteProperty<Any?, String?> = object : ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): String? = LocalStorage.getValue(key)

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String?) {
            if (value == null) {
                LocalStorage.remove(key)
            } else {
                LocalStorage.setValue(key, value)
            }
        }
    }