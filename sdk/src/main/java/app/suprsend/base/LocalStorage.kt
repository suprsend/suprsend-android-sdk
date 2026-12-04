package app.suprsend.base

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import app.suprsend.SSInternal

internal object LocalStorage {
    private const val SUPRSEND_PREF = "suprsend_pref"

    private val prefs: SharedPreferences
        get() = SSInternal.context.getSharedPreferences(SUPRSEND_PREF, Context.MODE_PRIVATE)

    fun getValue(key: String): String? = prefs.getString(key, "")

    @SuppressLint("ApplySharedPref")
    fun setValue(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
    }

    @SuppressLint("ApplySharedPref")
    fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }
}
