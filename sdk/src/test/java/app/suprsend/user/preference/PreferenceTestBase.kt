package app.suprsend.user.preference

import android.os.Looper
import app.suprsend.Emitter
import app.suprsend.SSInternal
import app.suprsend.SuprSendData
import app.suprsend.base.NetworkClient
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Records every request and answers through [handler]. Replaces HTTP for the preferences layer. */
internal class FakeNetworkClient : NetworkClient() {

    class Request(val method: String, val url: String, val body: String?) {
        /** Path after `/preference`, without the query: "/", "/category/marketing/", … */
        val endpoint: String get() = url.substringAfter("/preference").substringBefore("?")
        val query: String get() = url.substringAfter("?", "")
        val isFetch: Boolean get() = method == "GET" && endpoint == "/"
    }

    val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    var handler: (Request) -> ApiResponse = { ok("{}") }

    override fun httpCall(
        url: String,
        authorization: String,
        date: String,
        requestJson: String?,
        requestMethod: String,
        headers: Map<String, String>?
    ): ApiResponse {
        val request = Request(requestMethod, url, requestJson)
        requests.add(request)
        return handler(request)
    }

    fun patches() = requests.filter { it.method == "PATCH" }

    fun fetches() = requests.filter { it.isFetch }

    companion object {
        fun ok(body: String) = ApiResponse(ResponseStatus.SUCCESS, 200, body)

        fun status(code: Int, body: String) =
            ApiResponse(if (code >= 400) ResponseStatus.ERROR else ResponseStatus.SUCCESS, code, body)
    }
}

internal object Fixtures {
    const val EMAIL_OPT_IN = """[{"channel":"email","preference":"opt_in","is_editable":true}]"""

    fun categoryJson(slug: String, name: String, preference: String, channels: String = EMAIL_OPT_IN) =
        """{"name":"$name","category":"$slug","preference":"$preference","is_editable":true,"channels":$channels}"""

    fun seedWith(vararg categories: String) =
        """{"sections":[{"name":"s","subcategories":[${categories.joinToString(",")}]}],"channel_preferences":[{"channel":"email","is_restricted":false}]}"""

    val seedJson = seedWith(categoryJson("marketing", "Marketing", "opt_in"), categoryJson("newsletter", "Newsletter", "opt_in"))
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
abstract class PreferenceTestBase {

    internal lateinit var server: FakeNetworkClient
    internal lateinit var emitter: Emitter
    internal lateinit var preferences: Preferences
    internal val updates = CopyOnWriteArrayList<PreferenceAPIResponse>()
    internal val errors = CopyOnWriteArrayList<PreferenceAPIResponse>()

    @Before
    fun setUpBase() {
        SSInternal.context = RuntimeEnvironment.getApplication()
        SSInternal.suprSendData = SuprSendData(distinctId = "U1", host = "https://host.test", publicApiKey = "test-key")
        server = FakeNetworkClient()
        UserPreferenceRemote.networkClient = server
        respond { null }
        emitter = Emitter()
        preferences = Preferences(emitter)
        emitter.on(Emitter.Event.PREFERENCES_UPDATED) { updates.add(it) }
        emitter.on(Emitter.Event.PREFERENCES_ERROR) { errors.add(it) }
    }

    @After
    fun tearDownBase() {
        preferences.reset()
    }

    /** Answers with [handler]; when it returns null, full-preference fetches get [Fixtures.seedJson] and anything else `{}`. */
    internal fun respond(handler: (FakeNetworkClient.Request) -> ApiResponse?) {
        server.handler = { request ->
            handler(request) ?: if (request.isFetch) FakeNetworkClient.ok(Fixtures.seedJson) else FakeNetworkClient.ok("{}")
        }
    }

    internal fun loadSeed() {
        assertTrue(runBlocking { preferences.getPreferences() }.isSuccess())
    }

    /** Waits past the 1s debounce, then runs the main-thread event deliveries. */
    internal fun waitForDebounce() {
        Thread.sleep(1700)
        deliverEvents()
    }

    internal fun deliverEvents() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    internal fun category(slug: String, data: PreferenceData? = preferences.data): Category? = data?.findCategory(slug)

    internal fun strings(ja: JSONArray): List<String> = (0 until ja.length()).map { ja.getString(it) }

    internal fun body(request: FakeNetworkClient.Request) = JSONObject(request.body!!)
}
