package app.suprsend.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import app.suprsend.SuprSend
import app.suprsend.android.databinding.ActivityHomeBinding
import app.suprsend.android.databinding.ViewButtonPairBinding
import app.suprsend.model.ApiResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Swift example's HomeScreen without the inbox: tenant switcher, Preferences, Track event, every user and channel
 * method as a test button, and Logout.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private val scope = MainScope()
    private val user get() = SuprSend.getInstance().user

    private class TestAction(val title: String, val call: () -> ApiResponse)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.distinctIdText.text = ExampleStorage.distinctId(this) ?: ""
        setUpTenantSwitcher()

        binding.preferencesButton.setOnClickListener {
            startActivity(Intent(this, PreferencesActivity::class.java))
        }
        binding.trackEventButton.setOnClickListener {
            runTest(TestAction("Track event") {
                SuprSend.getInstance().track("home_button_clicked", JSONObject().put("source", "home_screen"))
            })
        }
        addUserMethods(binding.userMethodsContainer)
        addChannelMethods(binding.channelMethodsContainer)
        binding.logoutButton.setOnClickListener { logout() }

        if (savedInstanceState == null) requestNotificationPermission()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // region tenant

    private fun currentTenant() = ExampleStorage.tenantId(this)

    private fun setUpTenantSwitcher() {
        binding.tenantInput.setText(currentTenant() ?: "")
        binding.tenantInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = renderTenant()
        })
        binding.switchTenantButton.setOnClickListener { switchTenant() }
        renderTenant()
    }

    private fun renderTenant() {
        val input = binding.tenantInput.text.toString().trim()
        val current = currentTenant()
        binding.switchTenantButton.isEnabled = input.isNotEmpty() && input != current
        binding.tenantStatusText.text =
            if (current == null) getString(R.string.home_no_tenant) else getString(R.string.home_current_tenant, current)
    }

    private fun switchTenant() {
        val tenant = binding.tenantInput.text.toString().trim()
        if (tenant.isEmpty() || tenant == currentTenant()) return
        // Later events and preference calls use this tenant. (The Android SDK switches it locally.)
        SuprSend.changeTenant(tenant)
        ExampleStorage.saveTenantId(this, tenant)
        renderTenant()
        showToast("Switched to tenant $tenant")
    }

    // endregion

    // region test buttons

    private fun addUserMethods(container: LinearLayout) {
        addPair(container, TestAction("set (k,v)") { user.set("plan", "pro") },
            TestAction("set {dict}") { user.set(JSONObject().put("plan", "pro").put("trial", false)) })
        addPair(container, TestAction("setOnce (k,v)") { user.setOnce("signup_source", "android_example") },
            TestAction("setOnce {dict}") { user.setOnce(JSONObject().put("signup_source", "android_example")) })
        addPair(container, TestAction("increment (k,v)") { user.increment("login_count", 1) },
            TestAction("increment {dict}") { user.increment(mapOf("login_count" to 1, "session_count" to 2)) })
        addPair(container, TestAction("append (k,v)") { user.append("tags", "android") },
            TestAction("append {dict}") { user.append(JSONObject().put("tags", "sdk-test")) })
        addPair(container, TestAction("remove (k,v)") { user.remove("tags", "android") },
            TestAction("remove {dict}") { user.remove(JSONObject().put("tags", "sdk-test")) })
        addPair(container, TestAction("unset (key)") { user.unset("plan") },
            TestAction("unset [keys]") { user.unset(listOf("plan", "trial")) })
    }

    private fun addChannelMethods(container: LinearLayout) {
        addPair(container, TestAction("add email") { user.addEmail(SAMPLE_EMAIL) },
            TestAction("remove email") { user.removeEmail(SAMPLE_EMAIL) })
        addPair(container, TestAction("add SMS") { user.addSms(SAMPLE_PHONE) },
            TestAction("remove SMS") { user.removeSms(SAMPLE_PHONE) })
        addPair(container, TestAction("add WhatsApp") { user.addWhatsapp(SAMPLE_PHONE) },
            TestAction("remove WhatsApp") { user.removeWhatsapp(SAMPLE_PHONE) })
        addPair(container, TestAction("add Slack") { user.addSlack(JSONObject().put("email", SAMPLE_EMAIL)) },
            TestAction("remove Slack") { user.removeSlack(JSONObject().put("email", SAMPLE_EMAIL)) })
        addPair(container, TestAction("add MS Teams") { user.addMSTeams(JSONObject().put("user_id", "ms-user-1")) },
            TestAction("remove MS Teams") { user.removeMSTeams(JSONObject().put("user_id", "ms-user-1")) })
        addPair(container, TestAction("add Android push") { user.addFcmPush(SAMPLE_PUSH_TOKEN) },
            TestAction("remove Android push") { user.removeFcmPush(SAMPLE_PUSH_TOKEN) })
        addPair(container, TestAction("set language (en)") { user.setPreferredLanguage("en") },
            TestAction("set timezone") { user.setTimezone("America/Los_Angeles") })
    }

    private fun addPair(container: LinearLayout, left: TestAction, right: TestAction) {
        val row = ViewButtonPairBinding.inflate(layoutInflater, container, false)
        row.leftButton.text = left.title
        row.leftButton.setOnClickListener { runTest(left) }
        row.rightButton.text = right.title
        row.rightButton.setOnClickListener { runTest(right) }
        container.addView(row.root)
    }

    /** SDK calls block on the network, so run them off the main thread, then toast "<title> ok/failed". */
    private fun runTest(action: TestAction) {
        scope.launch {
            val response = withContext(Dispatchers.IO) {
                try {
                    action.call()
                } catch (e: Exception) {
                    null
                }
            }
            showToast(if (response?.isSuccess() == true) "${action.title} ok" else "${action.title} failed")
        }
    }

    // endregion

    private fun logout() {
        if (!binding.logoutButton.isEnabled) return
        binding.logoutButton.isEnabled = false
        binding.logoutButton.text = ""
        binding.logoutProgress.showIf(true)
        scope.launch {
            // Also cancels queued preference updates, so none reach the next user.
            withContext(Dispatchers.IO) { SuprSend.getInstance().reset(unSubscribeNotification = true) }
            ExampleStorage.clear(applicationContext)
            AppRouter.openLogin(this@HomeActivity)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private companion object {
        const val SAMPLE_EMAIL = "user@example.com"
        const val SAMPLE_PHONE = "+15555550100"
        const val SAMPLE_PUSH_TOKEN = "sample-fcm-device-token"
    }
}
