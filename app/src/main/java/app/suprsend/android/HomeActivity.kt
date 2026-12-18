package app.suprsend.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import app.suprsend.SuprSend
import app.suprsend.android.databinding.ActivityHomeBinding
import app.suprsend.android.databinding.ViewButtonPairBinding
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseError
import app.suprsend.model.ResponseStatus
import app.suprsend.user.UserLocation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Home screen: tenant switcher, Preferences, Track event, every user and channel
 * method as a test button, and Logout.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private val user get() = SuprSend.shared.user

    private class TestAction(val title: String, val call: suspend () -> ApiResponse)

    /** The open location permission request's answer: true when fine or coarse location was granted. */
    private var locationPermissionResult: CompletableDeferred<Boolean>? = null
    private val locationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            locationPermissionResult?.complete(grants.values.any { it })
            locationPermissionResult = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Logged out while this screen was being recreated (e.g. rotated during logout).
        if (ExampleStorage.distinctId(this) == null) {
            AppRouter.openLogin(this)
            return
        }
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.distinctIdText.text = ExampleStorage.distinctId(this) ?: ""
        setUpTenantSwitcher()

        binding.preferencesButton.setOnClickListener {
            startActivity(Intent(this, PreferencesActivity::class.java))
        }
        binding.trackEventButton.setOnClickListener {
            runTest(TestAction("Track event") {
                SuprSend.shared.track("home_button_clicked", JSONObject().put("source", "home_screen"))
            })
        }
        addUserMethods(binding.userMethodsContainer)
        addChannelMethods(binding.channelMethodsContainer)
        binding.logoutButton.setOnClickListener { logout() }
        // Started before this screen was recreated (e.g. rotation): they kept running in SuprSendSession.
        SuprSendSession.logoutInProgress?.let { awaitLogout(it) }
        SuprSendSession.tenantSwitchInProgress?.let { awaitTenantSwitch(it) }

        if (savedInstanceState == null) requestNotificationPermission()
    }

    // region tenant

    private fun currentTenant() = ExampleStorage.tenantId(this)

    private fun setUpTenantSwitcher() {
        binding.tenantInput.setText(currentTenant() ?: "")
        binding.tenantInput.afterTextChanged { renderTenant() }
        binding.switchTenantButton.setOnClickListener { switchTenant() }
        renderTenant()
    }

    /** The tenant typed in the field; empty means the default tenant (no tenant). */
    private fun typedTenant() = binding.tenantInput.text.toString().trim().ifEmpty { null }

    private fun renderTenant() {
        val current = currentTenant()
        // Disabled while a switch runs, so a double tap can't start a second one.
        binding.switchTenantButton.isEnabled = SuprSendSession.tenantSwitchInProgress == null && typedTenant() != current
        binding.tenantStatusText.text =
            if (current == null) getString(R.string.home_no_tenant) else getString(R.string.home_current_tenant, current)
    }

    /** An empty field switches back to the default tenant. See [SuprSendSession.switchTenant]. */
    private fun switchTenant() {
        val tenant = typedTenant()
        if (tenant == currentTenant()) return
        awaitTenantSwitch(SuprSendSession.switchTenant(tenant))
    }

    private fun awaitTenantSwitch(switch: Deferred<ApiResponse>) {
        binding.switchTenantButton.isEnabled = false
        lifecycleScope.launch {
            val response = switch.await()
            renderTenant()
            if (!response.isSuccess()) {
                showToast(response.error?.message ?: "Couldn't switch tenant")
                return@launch
            }
            val tenant = currentTenant()
            showToast(if (tenant == null) "Switched to the default tenant" else "Switched to tenant $tenant")
        }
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
        addSingle(container, TestAction("set location") { sendDeviceLocation() })
    }

    /** Sends this device's location, asking for location permission first. */
    private suspend fun sendDeviceLocation(): ApiResponse {
        if (!ensureLocationPermission()) return localError("location permission denied")
        val location = DeviceLocation.current(this) ?: return localError("no location available, turn on location")
        return user.setLocation(
            UserLocation(
                lat = location.latitude,
                lng = location.longitude,
                accuracyMeters = location.accuracy.toDouble(),
                recordedAt = location.time,
                permission = DeviceLocation.permission(this),
                precision = DeviceLocation.precision(this)
            )
        )
    }

    /** Asks for location permission unless it's already granted; true once fine or coarse location is granted. */
    private suspend fun ensureLocationPermission(): Boolean {
        if (DeviceLocation.hasPermission(this)) return true
        locationPermissionResult?.cancel() // a request from an earlier tap
        val result = CompletableDeferred<Boolean>()
        locationPermissionResult = result
        locationPermissionRequest.launch(DeviceLocation.PERMISSIONS)
        return result.await()
    }

    /** A failure found by the example itself, shown like an SDK error. */
    private fun localError(message: String) = ApiResponse(ResponseStatus.ERROR, error = ResponseError(message = message))

    /** One button in a pair row, so it's as wide as the others. */
    private fun addSingle(container: LinearLayout, action: TestAction) {
        val row = ViewButtonPairBinding.inflate(layoutInflater, container, false)
        row.leftButton.text = action.title
        row.leftButton.setOnClickListener { runTest(action) }
        row.rightButton.visibility = View.INVISIBLE
        container.addView(row.root)
    }

    private fun addPair(container: LinearLayout, left: TestAction, right: TestAction) {
        val row = ViewButtonPairBinding.inflate(layoutInflater, container, false)
        row.leftButton.text = left.title
        row.leftButton.setOnClickListener { runTest(left) }
        row.rightButton.text = right.title
        row.rightButton.setOnClickListener { runTest(right) }
        container.addView(row.root)
    }

    /**
     * Waits for this launch's identify first (after a restart it may still be running; if it failed, it's retried),
     * then makes the call. SDK suspend calls are main-safe (the request runs on the SDK's thread). Toasts the result,
     * with the reason on failure (e.g. "Token is expired" from the server, or a validation message from the SDK).
     */
    private fun runTest(action: TestAction) {
        lifecycleScope.launch {
            val ready = SuprSendSession.ready()
            if (!ready.isSuccess()) {
                showToast("${action.title} failed: ${ready.error?.message ?: "not signed in"}")
                return@launch
            }
            val response = action.call()
            val reason = response.error?.message?.let { ": $it" } ?: ""
            showToast(if (response.isSuccess()) "${action.title} ok" else "${action.title} failed$reason")
        }
    }

    // endregion

    private fun logout() {
        if (!binding.logoutButton.isEnabled) return
        awaitLogout(SuprSendSession.logout())
    }

    /** Shows progress until [logout] finishes, then opens Login. */
    private fun awaitLogout(logout: Deferred<Unit>) {
        binding.logoutButton.isEnabled = false
        binding.logoutButton.text = ""
        binding.logoutProgress.showIf(true)
        lifecycleScope.launch {
            logout.await()
            AppRouter.openLogin(this@HomeActivity)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private companion object {
        const val SAMPLE_EMAIL = "user@example.com"
        const val SAMPLE_PHONE = "+15555550100"
        const val SAMPLE_PUSH_TOKEN = "sample-fcm-device-token"
    }
}
