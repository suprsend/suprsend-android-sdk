package app.suprsend.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import java.util.Locale

enum class Screen(val key: String) {
    HOME("home"),
    PREFERENCES("preferences")
}

/** Deep links: suprsendandroidexample://home and suprsendandroidexample://preferences (Swift example's AppRouter). */
object AppRouter {

    fun screenFor(uri: Uri?): Screen? {
        uri ?: return null
        val key = (uri.host ?: uri.pathSegments.firstOrNull())?.toLowerCase(Locale.ROOT) ?: return null
        return Screen.values().firstOrNull { it.key == key }
    }

    /** Replaces the whole back stack with [screen] (Home, plus Preferences on top when asked for). */
    fun open(activity: Activity, screen: Screen) {
        val intents = mutableListOf(Intent(activity, HomeActivity::class.java))
        if (screen == Screen.PREFERENCES) intents += Intent(activity, PreferencesActivity::class.java)
        startAsNewTask(activity, intents)
    }

    fun openLogin(activity: Activity) = startAsNewTask(activity, listOf(Intent(activity, LoginActivity::class.java)))

    private fun startAsNewTask(activity: Activity, intents: List<Intent>) {
        intents.first().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivities(intents.toTypedArray())
        activity.finish()
    }
}
