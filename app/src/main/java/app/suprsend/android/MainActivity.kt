package app.suprsend.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.suprsend.android.databinding.ActivityMainBinding

/**
 * Launcher and deep-link router (Swift example's RootView): no stored user → Login; otherwise Home (and Preferences
 * for suprsendandroidexample://preferences). It doesn't identify: [SuprSendSession] already started that in
 * Application.onCreate, and screens wait for it before their SDK calls.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ActivityMainBinding.inflate(layoutInflater).root)
        route()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        route()
    }

    private fun route() {
        if (ExampleStorage.distinctId(this) == null) {
            AppRouter.openLogin(this)
            return
        }
        AppRouter.open(this, AppRouter.screenFor(intent?.data) ?: Screen.HOME)
    }
}
