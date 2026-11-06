package app.suprsend.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.suprsend.android.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Launcher and deep-link router (Swift example's RootView): no stored user → Login; otherwise show a spinner while
 * the stored user is identified, then open Home (and Preferences for suprsendandroidexample://preferences).
 */
class MainActivity : AppCompatActivity() {

    private val scope = MainScope()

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

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun route() {
        val screen = AppRouter.screenFor(intent?.data) ?: Screen.HOME
        val distinctId = ExampleStorage.distinctId(this)
        if (distinctId == null) {
            AppRouter.openLogin(this)
            return
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                SuprSendTokenService.identify(
                    context = applicationContext,
                    distinctId = distinctId,
                    tenantId = ExampleStorage.tenantId(applicationContext),
                    enableUserToken = ExampleStorage.enableUserToken(applicationContext)
                )
            }
            AppRouter.open(this@MainActivity, screen)
        }
    }
}
