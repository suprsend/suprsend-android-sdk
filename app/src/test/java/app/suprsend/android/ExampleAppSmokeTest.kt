package app.suprsend.android

import android.app.Application
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import app.suprsend.user.preference.Category
import app.suprsend.user.preference.CategoryChannel
import app.suprsend.user.preference.ChannelPreference
import app.suprsend.user.preference.PreferenceData
import app.suprsend.user.preference.PreferenceOptions.OPT_IN
import app.suprsend.user.preference.PreferenceOptions.OPT_OUT
import app.suprsend.user.preference.PreferenceTags
import app.suprsend.user.preference.Preferences
import app.suprsend.user.preference.Section
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Launches each screen and binds the preference list, so layout, theme and binding errors fail here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ExampleAppSmokeTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearUser() {
        ExampleStorage.clear(app)
    }

    @Test
    fun launcherWithoutUserOpensLogin() {
        Robolectric.buildActivity(MainActivity::class.java).setup()

        assertEquals(LoginActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test
    fun deepLinksMapToScreens() {
        assertEquals(Screen.PREFERENCES, AppRouter.screenFor(Uri.parse("suprsendandroidexample://preferences")))
        assertEquals(Screen.HOME, AppRouter.screenFor(Uri.parse("suprsendandroidexample://HOME")))
        assertNull(AppRouter.screenFor(Uri.parse("suprsendandroidexample://inbox")))
    }

    @Test
    fun loginContinueNeedsADistinctId() {
        val activity = Robolectric.buildActivity(LoginActivity::class.java).setup().get()
        val input = activity.findViewById<EditText>(R.id.distinctIdInput)
        val continueButton = activity.findViewById<View>(R.id.continueButton)

        assertFalse(continueButton.isEnabled)
        input.setText("   ")
        assertFalse(continueButton.isEnabled)
        input.setText("user@example.com")
        assertTrue(continueButton.isEnabled)
    }

    @Test
    fun homeShowsUserTenantAndEveryTestButton() {
        ExampleStorage.saveUser(app, "user-1", "acme", enableUserToken = false)
        val activity = Robolectric.buildActivity(HomeActivity::class.java).setup().get()

        assertEquals("user-1", activity.findViewById<TextView>(R.id.distinctIdText).text.toString())
        assertEquals("Current: acme", activity.findViewById<TextView>(R.id.tenantStatusText).text.toString())
        assertEquals(6, activity.findViewById<LinearLayout>(R.id.userMethodsContainer).childCount)
        assertEquals(8, activity.findViewById<LinearLayout>(R.id.channelMethodsContainer).childCount)

        val switchButton = activity.findViewById<View>(R.id.switchTenantButton)
        assertFalse("same tenant", switchButton.isEnabled)
        activity.findViewById<EditText>(R.id.tenantInput).setText("globex")
        assertTrue(switchButton.isEnabled)
        switchButton.performClick()
        assertFalse("disabled while the switch runs", switchButton.isEnabled)
        // The switch runs changeTenant(…, MOVE) in the background; the label and saved tenant update when it finishes.
        val tenantStatus = activity.findViewById<TextView>(R.id.tenantStatusText)
        waitUntil { tenantStatus.text.toString() == "Current: globex" }
        assertEquals("Current: globex", tenantStatus.text.toString())
        assertEquals("globex", ExampleStorage.tenantId(app))

        // An empty field switches back to the default tenant.
        activity.findViewById<EditText>(R.id.tenantInput).setText("  ")
        assertTrue("empty switches to the default tenant", switchButton.isEnabled)
        switchButton.performClick()
        waitUntil { tenantStatus.text.toString() == "No tenant set" }
        assertEquals("No tenant set", tenantStatus.text.toString())
        assertNull(ExampleStorage.tenantId(app))
        assertFalse("already on the default tenant", switchButton.isEnabled)
    }

    @Test
    fun homeWithoutAStoredUserOpensLogin() {
        // E.g. Home recreated after a logout finished during a rotation.
        Robolectric.buildActivity(HomeActivity::class.java).setup()

        assertEquals(LoginActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test
    fun loginWithAStoredUserOpensHome() {
        // E.g. Login recreated after a login finished during a rotation.
        ExampleStorage.saveUser(app, "user-1", null, enableUserToken = false)
        Robolectric.buildActivity(LoginActivity::class.java).setup()

        assertEquals(HomeActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test
    fun logoutClearsTheUserAndOpensLogin() {
        ExampleStorage.saveUser(app, "user-1", "acme", enableUserToken = false)
        val activity = Robolectric.buildActivity(HomeActivity::class.java).setup().get()

        activity.findViewById<View>(R.id.logoutButton).performClick()
        assertTrue("runs in SuprSendSession, so a rotation can't cancel it", SuprSendSession.logoutInProgress != null)
        waitUntil { SuprSendSession.logoutInProgress == null }

        assertNull(ExampleStorage.distinctId(app))
        assertEquals(LoginActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test
    fun logoutClearsPreferenceOptions() {
        ExampleStorage.saveUser(app, "user-1", "acme", enableUserToken = false)
        ExampleStorage.savePreferenceOptions(app, PreferenceRequestOptions("acme", false, "news", "fr"))
        val activity = Robolectric.buildActivity(HomeActivity::class.java).setup().get()

        activity.findViewById<View>(R.id.logoutButton).performClick()
        waitUntil { SuprSendSession.logoutInProgress == null }

        assertEquals(PreferenceRequestOptions(), ExampleStorage.preferenceOptions(app))
    }

    @Test
    fun defaultPreferenceOptionsSendNoArguments() {
        val options = ExampleStorage.preferenceOptions(app)

        assertEquals(PreferenceRequestOptions(), options)
        assertEquals(Preferences.Args(tenantId = null, showOptOutChannels = true, tags = null, locale = null), options.toArgs())
    }

    @Test
    fun preferenceTagsParse() {
        assertNull(PreferenceRequestOptions.parseTags(null))
        assertNull(PreferenceRequestOptions.parseTags("   "))
        assertEquals(PreferenceTags.StringValue("news"), PreferenceRequestOptions.parseTags(" news "))
        assertEquals(
            PreferenceTags.DictionaryValue(mapOf("or" to listOf("a", "b"), "nested" to mapOf("on" to true, "none" to null))),
            PreferenceRequestOptions.parseTags("""{"or": ["a", "b"], "nested": {"on": true, "none": null}}""")
        )
        assertThrows(JSONException::class.java) { PreferenceRequestOptions.parseTags("{bad") }
    }

    @Test
    fun preferenceOptionsSubmitSavesAndPrefills() {
        val controller = Robolectric.buildActivity(PreferenceOptionsActivity::class.java).setup()
        val activity = controller.get()
        assertTrue("defaults to on", activity.findViewById<SwitchCompat>(R.id.showOptOutSwitch).isChecked)

        activity.findViewById<EditText>(R.id.tenantIdInput).setText(" acme ")
        activity.findViewById<SwitchCompat>(R.id.showOptOutSwitch).isChecked = false
        activity.findViewById<EditText>(R.id.tagsInput).setText("""{"or": ["a"]}""")
        activity.findViewById<EditText>(R.id.localeInput).setText("fr")
        activity.findViewById<View>(R.id.submitButton).performClick()

        val saved = PreferenceRequestOptions("acme", false, """{"or": ["a"]}""", "fr")
        assertEquals(saved, ExampleStorage.preferenceOptions(app))
        assertTrue(activity.isFinishing)

        val reopened = Robolectric.buildActivity(PreferenceOptionsActivity::class.java).setup().get()
        assertEquals("acme", reopened.findViewById<EditText>(R.id.tenantIdInput).text.toString())
        assertFalse(reopened.findViewById<SwitchCompat>(R.id.showOptOutSwitch).isChecked)
        assertEquals("""{"or": ["a"]}""", reopened.findViewById<EditText>(R.id.tagsInput).text.toString())
        assertEquals("fr", reopened.findViewById<EditText>(R.id.localeInput).text.toString())
    }

    @Test
    fun preferenceOptionsRejectInvalidTagsJson() {
        val activity = Robolectric.buildActivity(PreferenceOptionsActivity::class.java).setup().get()
        activity.findViewById<EditText>(R.id.localeInput).setText("fr")
        activity.findViewById<EditText>(R.id.tagsInput).setText("{bad")
        activity.findViewById<View>(R.id.submitButton).performClick()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tagsErrorText).visibility)
        assertFalse(activity.isFinishing)
        assertEquals("nothing saved", PreferenceRequestOptions(), ExampleStorage.preferenceOptions(app))

        activity.findViewById<EditText>(R.id.tagsInput).setText("{}")
        assertEquals("hidden once edited", View.GONE, activity.findViewById<View>(R.id.tagsErrorText).visibility)
    }

    @Test
    fun preferencesGearOpensOptions() {
        val activity = Robolectric.buildActivity(PreferencesActivity::class.java).setup().get()
        val gear = activity.findViewById<View>(R.id.actionButton)

        assertEquals(View.VISIBLE, gear.visibility)
        gear.performClick()
        assertEquals(PreferenceOptionsActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test
    fun preferencesReloadOnlyWhenOptionsChange() {
        // Nobody signed in, so every load ends in the failed text.
        val controller = Robolectric.buildActivity(PreferencesActivity::class.java).setup()
        val failedText = controller.get().findViewById<View>(R.id.failedText)
        waitUntil { failedText.visibility == View.VISIBLE }
        assertEquals("first start loads", View.VISIBLE, failedText.visibility)

        // Hidden by hand: only another load shows it again.
        failedText.showIf(false)
        controller.pause().stop().restart().start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("same options: no reload", View.GONE, failedText.visibility)

        ExampleStorage.savePreferenceOptions(app, PreferenceRequestOptions(locale = "fr"))
        controller.pause().stop().restart().start().resume()
        waitUntil { failedText.visibility == View.VISIBLE }
        assertEquals("new options: reloads", View.VISIBLE, failedText.visibility)
    }

    @Test
    fun sdkCallsNeedASignedInUser() {
        val ready = runBlocking { SuprSendSession.ready() }

        assertFalse(ready.isSuccess())
        assertEquals("Not signed in", ready.error?.message)
    }

    /** Runs the main looper until [done] or the timeout; background work posts its results there. */
    private fun waitUntil(timeoutMillis: Long = 3000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!done() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun preferenceListBindsAndForwardsTaps() {
        val activity = Robolectric.buildActivity(PreferencesActivity::class.java).setup().get()
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val channelTaps = mutableListOf<String>()
        val selections = mutableListOf<Boolean>()
        val adapter = PreferenceAdapter(
            onCategoryToggle = { category, on -> toggles += category.category to on },
            onChannelTap = { _, channel -> channelTaps += channel.channel },
            onChannelExpand = {},
            onChannelLevelSelect = { _, restricted -> selections += restricted }
        )
        val list = activity.findViewById<RecyclerView>(R.id.preferenceList)
        list.adapter = adapter
        list.showIf(true)

        val data = PreferenceData(
            sections = listOf(
                Section(
                    name = "Marketing",
                    description = "Promotions",
                    subcategories = listOf(
                        Category(
                            name = "Newsletter",
                            category = "newsletter",
                            description = "Weekly digest",
                            preference = OPT_IN,
                            isEditable = true,
                            channels = listOf(CategoryChannel("email", OPT_IN, true), CategoryChannel("sms", OPT_OUT, false))
                        )
                    )
                )
            ),
            channelPreferences = listOf(ChannelPreference("email", isRestricted = true))
        )
        adapter.submitList(PreferenceRow.from(data, expandedChannels = setOf("email")))
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY))
        list.layout(0, 0, 1080, 4000)

        val texts = textsIn(list)
        listOf(
            "Notification Preferences", "Marketing", "Promotions", "Newsletter", "Weekly digest", "email", "sms",
            "What notifications to allow for channel?", "Allow required notifications only", "email Preferences", "All", "Required"
        ).forEach { assertTrue("missing \"$it\" in $texts", it in texts) }

        val switch = findAll(list).filterIsInstance<SwitchCompat>().single()
        assertTrue(switch.isChecked)
        switch.performClick()
        assertEquals(listOf("newsletter" to false), toggles)

        val smsPill = findAll(list).first { it is LinearLayout && textsIn(it) == listOf("sms") }
        assertFalse("locked channel", smsPill.isEnabled)
        findAll(list).first { it is LinearLayout && textsIn(it) == listOf("email") }.performClick()
        assertEquals(listOf("email"), channelTaps)

        findAll(list).first { it is LinearLayout && textsIn(it).firstOrNull() == "All" }.performClick()
        assertEquals(listOf(false), selections)
    }

    private fun findAll(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { findAll(view.getChildAt(it)) } else emptyList()

    private fun textsIn(view: View): List<String> =
        findAll(view).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE && it !is SwitchCompat }.map { it.text.toString() }
}
