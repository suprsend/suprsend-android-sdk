package app.suprsend

import android.os.Looper
import android.provider.Settings
import app.suprsend.base.Cancellable
import app.suprsend.base.LocalStorage
import app.suprsend.base.ResponseCallback
import app.suprsend.base.SSConstants
import app.suprsend.base.sdkCall
import app.suprsend.event.PayloadOfflineStore
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseError
import app.suprsend.model.ResponseStatus
import app.suprsend.testing.FakeNetworkClient
import app.suprsend.user.LocationPermission
import app.suprsend.user.UserLocation
import app.suprsend.utils.isoUtc
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** identify, track, reset and user methods: suspend and callback forms, threading, parallelism, token refresh, cancellation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SuprSendUserTest {

    private lateinit var server: FakeNetworkClient
    private val suprSend get() = SuprSend.shared
    private val user get() = suprSend.user

    private class Delivery(val response: ApiResponse, val onMainThread: Boolean)

    @Before
    fun setUp() {
        SSInternal.context = RuntimeEnvironment.getApplication()
        SSInternal.suprSendData = SuprSendData(host = "https://host.test", publicApiKey = "test-key")
        server = FakeNetworkClient()
        SSInternal.networkClient = server
        // Robolectric has no ANDROID_ID; push token requests include it as $device_id.
        Settings.Secure.putString(RuntimeEnvironment.getApplication().contentResolver, Settings.Secure.ANDROID_ID, "test-device")
    }

    @After
    fun resetLogging() {
        Logger.logLevel = LogLevel.OFF
        SSInternal.loggerCallback = null
    }

    @Test
    fun identifyBeforeInitializeFailsWithoutSettingTheUser() = runBlocking<Unit> {
        val contextField = SSInternal::class.java.getDeclaredField("context").apply { isAccessible = true }
        val context = contextField.get(null)
        contextField.set(null, null) // as before SuprSend.initialize
        val early = try {
            suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        } finally {
            contextField.set(null, context)
        }

        assertEquals(ResponseStatus.ERROR, early.status)
        assertEquals(ErrorType.VALIDATION_ERROR, early.error?.type)
        assertEquals("SuprSend isn't initialized. Call SuprSend.initialize before identify", early.error?.message)
        assertFalse("the user isn't set", suprSend.isIdentified())
        assertNull("nor the tenant", SSInternal.suprSendData.tenantId)
        assertTrue(server.requests.isEmpty())

        // Once initialized, identify works normally instead of finding a half-set session.
        assertTrue(suprSend.identify("U1").isSuccess())
        assertEquals(1, identifies().size)
    }

    @Test
    fun identifyingTheSameUserAfterARestartSucceeds() = runBlocking<Unit> {
        assertTrue(suprSend.identify("U1").isSuccess())
        // After a restart the id comes back from storage: equal to the app's string, but a different instance.
        SSInternal.suprSendData.distinctId = String("U1".toCharArray())
        server.requests.clear()

        val response = suprSend.identify(String("U1".toCharArray()))

        assertTrue(response.error?.message, response.isSuccess())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun trackOptionsTenantAppliesToThatEventOnly() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        server.requests.clear()

        assertTrue(suprSend.track("viewed", null, SuprSend.TrackOptions(tenantId = "T2")).isSuccess())
        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(listOf("T2", "T1"), server.requests.map { body(it).getString(SSConstants.TENANT_ID) })
        assertEquals("the session tenant doesn't change", "T1", SSInternal.suprSendData.tenantId)
    }

    @Test
    fun failedIdentifyIsNotRetriedByLaterCalls() = runBlocking<Unit> {
        server.handler = { FakeNetworkClient.status(500, "{}") }
        assertFalse(suprSend.identify("U1").isSuccess())
        server.handler = { FakeNetworkClient.ok("{}") }

        val response = suprSend.track("viewed")

        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertEquals("only the failed \$identify", 1, server.requests.size)
    }

    @Test
    fun emailAndPhoneAreValidated() = runBlocking<Unit> {
        suprSend.identify("U1")

        assertTrue(user.addEmail("a@b.c").isSuccess())
        assertEquals("provided email is invalid", user.addEmail("nope").error?.message)
        assertTrue(user.addSms("+14155552671").isSuccess())
        assertTrue("E.164 format only, no per-country check", user.addSms("+10000000000").isSuccess())
        assertEquals("provided mobile number is invalid, must be as per E.164 standard", user.addSms("123").error?.message)
        assertFalse(user.addSms("+0123").isSuccess())
        assertFalse(user.addWhatsapp("123").isSuccess())
    }

    @Test
    fun tokenExpiringWithin30SecondsIsRefreshedBeforeTheRequest() = runBlocking<Unit> {
        val refreshes = AtomicInteger()
        useJwt(jwt(System.currentTimeMillis() / 1000 + 20, 0)) { refreshes.incrementAndGet(); freshJwt(it) }

        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(1, refreshes.get())
        assertEquals(freshJwt(1), server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun expiredTokenGetsOneRefreshAttemptThenTheRequestGoesOut() = runBlocking<Unit> {
        val expired = expiredJwt()
        val refreshes = AtomicInteger()
        useJwt(expired) { refreshes.incrementAndGet(); "" }

        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(1, refreshes.get())
        assertEquals(expired, server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun throwingRefreshStillSendsTheRequestWithTheCurrentToken() = runBlocking<Unit> {
        val expired = expiredJwt()
        useJwt(expired) { throw IllegalStateException("backend down") }

        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(expired, server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun malformedOrNoExpiryTokenIsSentWithoutARefresh() = runBlocking<Unit> {
        listOf("not-a-jwt", jwtWithoutExpiry()).forEach { token ->
            server.requests.clear()
            val refreshes = AtomicInteger()
            useJwt(token) { refreshes.incrementAndGet(); freshJwt(it) }

            assertTrue(token, suprSend.track("viewed").isSuccess())

            assertEquals(token, 0, refreshes.get())
            assertEquals(token, server.requests.single().headers["x-ss-signature"])
        }
    }

    @Test
    fun tokenInvalidReplyDoesNotTriggerARefresh() = runBlocking<Unit> {
        val token = freshJwt(0)
        val refreshes = AtomicInteger()
        useJwt(token) { refreshes.incrementAndGet(); freshJwt(it) }
        server.handler = { FakeNetworkClient.status(401, """{"error":{"type":"token_invalid"}}""") }

        assertFalse(suprSend.track("viewed").isSuccess())

        assertEquals(0, refreshes.get())
        assertEquals(token, SSInternal.suprSendData.userToken)
    }

    @Test
    fun userTokenWithoutARefreshCallbackIsSent() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1)))

        assertEquals(freshJwt(1), server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun tokenValuesNeverAppearInLogs() {
        val messages = recordLogs(LogLevel.VERBOSE)
        val expired = expiredJwt()
        val fresh = freshJwt(1)
        useJwt(expired) { fresh }

        val delivery = awaitCallback { suprSend.track("viewed", callback = it) }

        assertTrue(delivery.response.isSuccess())
        assertTrue(messages.isNotEmpty())
        assertTrue(messages.joinToString("\n"), messages.none { it.contains(expired) || it.contains(fresh) })
    }

    @Test
    fun notificationEventIsQueuedWhenTheRequestFailsWithANetworkError() {
        SSInternal.suprSendData.distinctId = "U1"
        server.handler = { ApiResponse(ResponseStatus.ERROR, 500, "", error = ResponseError(ErrorType.NETWORK_ERROR)) }

        val response = SSInternal.trackEvent(SSConstants.S_EVENT_NOTIFICATION_DELIVERED, JSONObject().put("id", "n1"))

        assertTrue(response.isSuccess())
        assertEquals(1, PayloadOfflineStore.size())
    }

    @Test
    fun relaunchDoesNotRestoreTheUserUntilIdentify() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        relaunch()

        assertNull(suprSend.getDistinctId())
        assertFalse(suprSend.isIdentified())
        assertFalse(suprSend.track("viewed").isSuccess())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun relaunchWithATenantDoesNotResendTheToken() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        SSInternal.registerDeviceFcmToken("tok1")
        server.requests.clear()

        relaunch()
        SSInternal.registerDeviceFcmToken("tok1") // the launch-time FCM fetch, before the app's identify
        assertTrue(suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1")).isSuccess())

        assertEquals(server.requests.map { it.body }.toString(), 0, server.requests.size)
    }

    @Test
    fun notificationEventsNeedNoUserAndCarryNoTenant() {
        // A push woke the app: nobody is identified yet.
        SSInternal.trackEvent(SSConstants.S_EVENT_NOTIFICATION_DELIVERED, JSONObject().put("id", "n1"))
        val before = body(server.requests.single())
        assertEquals("", before.getString(SSConstants.DISTINCT_ID))
        assertFalse(before.has(SSConstants.TENANT_ID))

        runBlocking { suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1")) }
        server.requests.clear()
        SSInternal.trackEvent(SSConstants.S_EVENT_NOTIFICATION_CLICKED, JSONObject().put("id", "n1"))
        val after = body(server.requests.single())
        assertEquals("U1", after.getString(SSConstants.DISTINCT_ID))
        assertFalse(after.has(SSConstants.TENANT_ID))
    }

    @Test
    fun pushTokenIsSentOnceForTheSameUser() = runBlocking<Unit> {
        suprSend.identify("U1")

        val first = SSInternal.registerDeviceFcmToken("tok1")
        assertTrue("$first ${server.requests.map { it.body }}", first?.isSuccess() == true)
        assertTrue(SSInternal.registerDeviceFcmToken("tok1")?.isSuccess() == true)

        assertEquals(1, appends().size)
    }

    @Test
    fun reopenWithTheTokenAlreadySentSendsNothing() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("tok1")
        server.requests.clear()

        relaunch()
        assertTrue(suprSend.identify("U1").isSuccess())
        assertTrue(SSInternal.registerDeviceFcmToken("tok1")?.isSuccess() == true) // the token fetch in initialize

        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun failedTokenSendIsRetriedOnceOnTheNextLaunch() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.handler = { if (isAppend(it)) FakeNetworkClient.status(500, "{}") else FakeNetworkClient.ok("{}") }

        assertFalse(SSInternal.registerDeviceFcmToken("tok1")?.isSuccess() == true)
        assertFalse("not retried in the same launch", SSInternal.registerDeviceFcmToken("tok1")?.isSuccess() == true)
        assertEquals(1, appends().size)

        server.handler = { FakeNetworkClient.ok("{}") }
        relaunch()
        assertTrue(suprSend.identify("U1").isSuccess()) // reopening syncs the token
        assertEquals(2, appends().size)
        assertTrue(SSInternal.registerDeviceFcmToken("tok1")?.isSuccess() == true)
        assertEquals(2, appends().size)
    }

    @Test
    fun newTokenWhileSignedInIsSentAtOnce() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("tok1")

        assertTrue(SSInternal.registerDeviceFcmToken("tok2")?.isSuccess() == true)

        assertEquals(2, appends().size)
        assertEquals("tok2", body(appends().last()).getJSONObject(SSConstants.APPEND).getString(SSConstants.PUSH_ANDROID_TOKEN))
    }

    @Test
    fun sameUserAfterLogoutIsIdentifiedAgainAndGetsTheToken() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.reset(true)
        server.requests.clear()

        assertTrue(suprSend.identify("U1").isSuccess())

        assertEquals("the sign-in goes to the server, which checks the user token", 1, identifies().size)
        assertEquals(1, appends().size)
        assertEquals("U1", suprSend.getDistinctId())
    }

    @Test
    fun sameUserAfterLogoutWithARejectedTokenIsNotSignedIn() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1)))
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.reset(true)
        server.requests.clear()
        server.handler = { FakeNetworkClient.status(401, """{"error":{"type":"token_invalid","message":"Token is invalid"}}""") }

        val rejected = suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = expiredJwt()))

        assertFalse(rejected.isSuccess())
        assertEquals(401, rejected.statusCode)
        assertFalse(suprSend.isIdentified())
        assertEquals("only the rejected \$identify: no push token for a user who isn't signed in", 1, server.requests.size)
        assertEquals(1, identifies().size)

        server.handler = { FakeNetworkClient.ok("{}") }
        assertTrue(suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(2))).isSuccess())
        assertEquals(2, identifies().size)
        assertEquals(1, appends().size)
    }

    @Test
    fun sameUserAfterLogoutWithoutATokenIsCheckedByTheServer() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1)))
        suprSend.reset(true)
        server.requests.clear()
        server.handler = { FakeNetworkClient.status(401, """{"error":{"type":"token_invalid","message":"Token is invalid"}}""") }

        assertFalse(suprSend.identify("U1").isSuccess())

        assertEquals(1, identifies().size)
        assertFalse(suprSend.isIdentified())
    }

    @Test
    fun userRememberedBy300AfterLogoutIsIdentifiedAgain() = runBlocking<Unit> {
        // 3.0.0 kept the last identified user after logout and skipped $identify for them.
        LocalStorage.setValue(SSConstants.CONFIG_IDENTIFIED_DISTINCT_ID, "U1")

        assertTrue(suprSend.identify("U1").isSuccess())
        assertEquals(1, identifies().size)

        suprSend.reset(true)
        assertTrue("logout removes what 3.0.0 saved", LocalStorage.getValue(SSConstants.CONFIG_IDENTIFIED_DISTINCT_ID).isNullOrEmpty())
    }

    @Test
    fun differentUserAfterLogoutIsIdentifiedAndGetsTheToken() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.reset(true)
        server.requests.clear()

        assertTrue(suprSend.identify("U2").isSuccess())

        assertEquals(1, identifies().size)
        assertEquals("U2", body(appends().single()).getString(SSConstants.DISTINCT_ID))
    }

    @Test
    fun getFcmTokenReturnsTheSavedDeviceToken() = runBlocking<Unit> {
        assertNull("nothing saved yet: null, not \"\"", suprSend.getFcmToken())

        SSInternal.registerDeviceFcmToken("tok1") // the FCM fetch in initialize, before anyone signs in
        assertEquals("tok1", suprSend.getFcmToken())

        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        assertEquals("tok1", suprSend.getFcmToken())

        suprSend.reset(true)
        assertEquals("kept after logout", "tok1", suprSend.getFcmToken())

        SSInternal.registerDeviceFcmToken("tok2") // FCM rotated it
        relaunch()
        val sent = server.requests.size
        assertEquals("tok2", suprSend.getFcmToken())
        assertEquals("reading it sends nothing", sent, server.requests.size)
    }

    @Test
    fun getFcmTokenBeforeInitializeIsNull() {
        SSInternal.registerDeviceFcmToken("tok1")
        val contextField = SSInternal::class.java.getDeclaredField("context").apply { isAccessible = true }
        val context = contextField.get(null)
        contextField.set(null, null) // as before SuprSend.initialize
        try {
            assertNull(suprSend.getFcmToken())
        } finally {
            contextField.set(null, context)
        }
        assertEquals("tok1", suprSend.getFcmToken())
    }

    @Test
    fun identifyingTheSignedInUserAgainSendsNothing() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.changeTenant("T2", PushTokenAction.NONE) // the token isn't on T2 yet
        server.requests.clear()

        assertTrue(suprSend.identify("U1").isSuccess())

        assertEquals("no \$identify and no push token", 0, server.requests.size)
    }

    @Test
    fun changedTenantGetsTheTokenOnTheNextLaunch() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.changeTenant("T2", PushTokenAction.NONE)

        relaunch()
        assertTrue(suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T2")).isSuccess())

        assertEquals(2, appends().size)
        assertEquals("T2", body(appends().last()).getString(SSConstants.TENANT_ID))
    }

    @Test
    fun concurrentTokenSyncsSendOneRequest() {
        runBlocking { suprSend.identify("U1") }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.handler = { request ->
            if (isAppend(request)) {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            FakeNetworkClient.ok("{}")
        }

        val first = thread { SSInternal.registerDeviceFcmToken("tok1") }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = SSInternal.registerDeviceFcmToken("tok1")
        release.countDown()
        first.join(5000)

        assertTrue(second?.isSuccess() == true)
        assertEquals(1, appends().size)
    }

    @Test
    fun tokenWhileSignedOutIsSavedAndSentAfterIdentify() = runBlocking<Unit> {
        assertNull(SSInternal.registerDeviceFcmToken("tok1"))
        assertTrue(server.requests.isEmpty())

        assertTrue(suprSend.identify("U1").isSuccess())

        assertEquals(1, identifies().size)
        assertEquals(1, appends().size)
    }

    @Test
    fun blankTokenIsRejected() = runBlocking<Unit> {
        suprSend.identify("U1")

        val response = user.addFcmPush("")

        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertTrue(appends().isEmpty())
    }

    @Test
    fun addFcmPushOnlySendsTheRequest() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("device")
        server.requests.clear()

        assertTrue(user.addFcmPush("other").isSuccess())
        assertTrue("sent again: no dedupe", user.addFcmPush("other").isSuccess())

        assertEquals(listOf("other", "other"), appends().map { pushToken(it, SSConstants.APPEND) })
        assertEquals("the device token is unchanged", "device", SDKPref.fcmToken)
    }

    @Test
    fun addFcmPushBeforeIdentifyIsNotKept() = runBlocking<Unit> {
        val response = user.addFcmPush("tok1")

        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertTrue(server.requests.isEmpty())
        assertTrue("not saved", SDKPref.fcmToken.isNullOrEmpty())

        assertTrue(suprSend.identify("U1").isSuccess())
        assertTrue("not sent after identify", appends().isEmpty())
    }

    @Test
    fun removeFcmPushOnlySendsTheRequest() = runBlocking<Unit> {
        suprSend.identify("U1")
        SSInternal.registerDeviceFcmToken("device")
        val syncedKey = SDKPref.fcmTokenSyncedKey
        server.requests.clear()

        assertTrue(user.removeFcmPush("device").isSuccess())

        assertEquals("device", pushToken(server.requests.single(), SSConstants.REMOVE))
        assertEquals("the device token stays saved", "device", SDKPref.fcmToken)
        assertEquals("and stays synced", syncedKey, SDKPref.fcmTokenSyncedKey)
    }

    @Test
    fun suspendFormsReturnTheServerResponse() = runBlocking<Unit> {
        assertTrue(suprSend.identify("U1").isSuccess())
        assertTrue(suprSend.track("viewed").isSuccess())
        assertTrue(user.set("plan", "pro").isSuccess())

        assertEquals(listOf(SSConstants.IDENTIFY, "viewed"), server.requests.take(2).map { body(it).getString(SSConstants.EVENT) })
        assertEquals("pro", body(server.requests[2]).getJSONObject(SSConstants.SET).getString("plan"))
    }

    @Test
    fun identifySendsTheUserAsIdentifiedIdAndAnonId() = runBlocking<Unit> {
        assertTrue(suprSend.identify("U1").isSuccess())

        val properties = body(identifies().single()).getJSONObject(SSConstants.PROPERTIES)
        assertEquals("U1", properties.getString(SSConstants.IDENTIFIED_ID))
        assertEquals("U1", properties.getString(SSConstants.ANON_ID))
    }

    // Android's org.json writes a List or Map put into a JSONObject as its toString() ("[a, b]"); these must arrive as JSON.
    @Test
    fun keyValueMethodsSendListsMapsAndArraysAsJson() = runBlocking<Unit> {
        assertTrue(suprSend.identify("U1").isSuccess())
        server.requests.clear()

        assertTrue(user.set("tags", listOf("a", listOf(1, 2), mapOf("k" to "v"))).isSuccess())
        assertTrue(user.setOnce("address", mapOf("city" to "Pune", "pin" to 411001)).isSuccess())
        assertTrue(user.append("ids", arrayOf("x", "y")).isSuccess())
        assertTrue(user.remove("scores", intArrayOf(1, 2)).isSuccess())
        assertTrue(user.set("empty", emptyList<String>()).isSuccess())

        val sent = server.requests.map { body(it) }
        val tags = sent[0].getJSONObject(SSConstants.SET).get("tags")
        assertTrue("a List is sent as a JSON array, not \"$tags\"", tags is JSONArray)
        assertEquals("""["a",[1,2],{"k":"v"}]""", tags.toString())
        val address = sent[1].getJSONObject(SSConstants.SET_ONCE).get("address")
        assertTrue(address is JSONObject)
        assertEquals("Pune", (address as JSONObject).getString("city"))
        assertEquals(411001, address.getInt("pin"))
        assertEquals("""["x","y"]""", sent[2].getJSONObject(SSConstants.APPEND).getJSONArray("ids").toString())
        assertEquals("[1,2]", sent[3].getJSONObject(SSConstants.REMOVE).getJSONArray("scores").toString())
        assertEquals(0, sent[4].getJSONObject(SSConstants.SET).getJSONArray("empty").length())
    }

    @Test
    fun keyValueMethodsSendOtherValuesAsBefore() = runBlocking<Unit> {
        assertTrue(suprSend.identify("U1").isSuccess())
        server.requests.clear()

        val values = listOf<Any>(
            "pro", 3, 4L, 9.5, true, BigDecimal("12.5"), Tier.GOLD, JSONObject().put("k", "v"), JSONArray().put(1), mapOf(1 to "a")
        )
        values.forEachIndexed { i, value -> assertTrue(user.set("p$i", value).isSuccess()) }

        val sent = server.requests.map { body(it).getJSONObject(SSConstants.SET) }
        assertEquals("pro", sent[0].get("p0"))
        assertEquals(3, sent[1].get("p1"))
        assertEquals(4, sent[2].getLong("p2").toInt())
        assertEquals(9.5, sent[3].getDouble("p3"), 0.0)
        assertEquals(true, sent[4].get("p4"))
        assertTrue("BigDecimal stays a number", sent[5].get("p5") is Number)
        assertEquals("an enum is sent as its name", "GOLD", sent[6].get("p6"))
        assertEquals("v", sent[7].getJSONObject("p7").getString("k"))
        assertEquals(1, sent[8].getJSONArray("p8").getInt(0))
        assertEquals("a map JSON can't hold (non-String keys) is sent as before, not dropped", "{1=a}", sent[9].get("p9"))
    }

    @Test
    fun trackWithoutPropertiesSendsEmptyProperties() = runBlocking<Unit> {
        suprSend.identify("U1")
        suprSend.track("viewed")
        assertEquals(0, body(server.requests.last()).getJSONObject(SSConstants.PROPERTIES).length())
    }

    @Test
    fun trackWithABlankNameIsRejected() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        for (name in listOf("", "  ")) {
            val response = suprSend.track(name)
            assertEquals(name, ErrorType.VALIDATION_ERROR, response.error?.type)
            assertEquals("event name is missing", response.error?.message)
        }
        assertTrue("nothing sent", server.requests.isEmpty())
    }

    @Test
    fun identifyOptionsAreStoredBeforeIdentifying() = runBlocking<Unit> {
        val response = suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = "token", tenantId = "T1"))

        assertTrue(response.isSuccess())
        assertEquals("token", SSInternal.suprSendData.userToken)
        assertEquals("T1", SSInternal.suprSendData.tenantId)
        assertEquals("T1", body(server.requests.single()).getString(SSConstants.TENANT_ID))
    }

    @Test
    fun sameUserWithANewTokenOnlyReplacesIt() = runBlocking<Unit> {
        val refresh: RefreshUserToken = { _, _ -> null }
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1), tenantId = "T1", refreshUserToken = refresh))
        SSInternal.registerDeviceFcmToken("tok1")
        suprSend.changeTenant("T2", PushTokenAction.NONE) // the token isn't on T2 yet
        server.requests.clear()

        assertTrue(suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(2))).isSuccess())

        assertEquals(freshJwt(2), SSInternal.suprSendData.userToken)
        assertTrue("no callback passed: the current one stays", SSInternal.suprSendData.refreshUserToken === refresh)
        assertEquals("nothing is sent", 0, server.requests.size)
    }

    @Test
    fun sameUserWithANewCallbackReplacesIt() = runBlocking<Unit> {
        val first: RefreshUserToken = { _, _ -> null }
        val second: RefreshUserToken = { _, _ -> "" }
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1), refreshUserToken = first))

        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(2), refreshUserToken = second))

        assertTrue(SSInternal.suprSendData.refreshUserToken === second)
    }

    @Test
    fun sameUserWithoutATokenClearsIt() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1)))

        assertTrue(suprSend.identify("U1").isSuccess())

        assertNull("token cleared", SSInternal.suprSendData.userToken)
    }

    @Test
    fun anotherUserIsRejectedAndTheSessionIsUntouched() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1), tenantId = "T1"))
        server.requests.clear()

        val response = suprSend.identify("U2", SuprSend.IdentifyOptions(userToken = freshJwt(2), tenantId = "T2"))

        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertEquals("U1", suprSend.getDistinctId())
        assertEquals(freshJwt(1), SSInternal.suprSendData.userToken)
        assertEquals("T1", SSInternal.suprSendData.tenantId)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aNewSessionReplacesTheRefreshCallback() = runBlocking<Unit> {
        val refresh: RefreshUserToken = { _, _ -> null }
        suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1), refreshUserToken = refresh))
        suprSend.reset(false)

        suprSend.identify("U2", SuprSend.IdentifyOptions(userToken = freshJwt(2)))

        assertNull("the last user's callback is gone", SSInternal.suprSendData.refreshUserToken)
    }

    @Test
    fun failedIdentifyResetsTheSession() = runBlocking<Unit> {
        server.handler = { FakeNetworkClient.status(500, "{}") }

        val response = suprSend.identify("U1", SuprSend.IdentifyOptions(userToken = freshJwt(1), tenantId = "T1"))

        assertFalse(response.isSuccess())
        assertFalse(suprSend.isIdentified())
        assertNull(SSInternal.suprSendData.userToken)
        assertNull(SSInternal.suprSendData.tenantId)
    }

    @Test
    fun callsDuringTheFirstIdentifyDontWaitForIt() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.handler = { request ->
            if (body(request).optString(SSConstants.EVENT) == SSConstants.IDENTIFY) {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            FakeNetworkClient.ok("{}")
        }

        val first = thread { runBlocking { suprSend.identify("U1") } }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = runBlocking { suprSend.identify("U1") }
        val tracked = runBlocking { suprSend.track("viewed") }
        release.countDown()
        first.join(5000)

        assertTrue(second?.isSuccess() == true)
        assertTrue(tracked.isSuccess())
        assertEquals("one \$identify", 1, identifies().size)
        assertEquals("U1", body(server.requests.last()).getString(SSConstants.DISTINCT_ID))
    }

    @Test
    fun refreshGetsTheOldTokenAndItsPayload() = runBlocking<Unit> {
        val exp = System.currentTimeMillis() / 1000 + 20
        val old = jwt(exp, 7)
        val seen = AtomicReference<Pair<String, JSONObject>>()
        val refresh: RefreshUserToken = { token, payload -> seen.set(token to payload); freshJwt(1) }
        SSInternal.suprSendData.distinctId = "U1"
        SSInternal.suprSendData.userToken = old
        SSInternal.suprSendData.refreshUserToken = refresh

        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(old, seen.get().first)
        assertEquals(exp, seen.get().second.getLong("exp"))
        assertEquals(7, seen.get().second.getInt("n"))
        assertEquals(freshJwt(1), server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun refreshSendsNoPushTokenEvenAfterATenantSwitch() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        SSInternal.registerDeviceFcmToken("tok1")
        assertTrue(suprSend.changeTenant("T2", PushTokenAction.NONE).isSuccess())
        useJwt(expiredJwt()) { freshJwt(it) }
        server.requests.clear()

        assertTrue(suprSend.track("viewed").isSuccess())

        assertTrue(appends().isEmpty())
        assertEquals(freshJwt(1), server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun logoutDuringARefreshDropsTheNewTokenWithoutWaiting() {
        val inCallback = CountDownLatch(1)
        val release = CountDownLatch(1)
        useJwt(expiredJwt()) {
            inCallback.countDown()
            release.await(5, TimeUnit.SECONDS)
            freshJwt(it)
        }

        val request = thread { runBlocking { suprSend.track("viewed") } }
        assertTrue(inCallback.await(5, TimeUnit.SECONDS))
        val logout = thread { runBlocking { suprSend.reset(false) } }
        logout.join(2000)
        val loggedOutWhileRefreshing = !logout.isAlive
        release.countDown()
        request.join(5000)
        logout.join(5000)

        assertTrue("logout doesn't wait for the app's callback", loggedOutWhileRefreshing)
        assertNull("the refreshed token isn't applied after logout", SSInternal.suprSendData.userToken)
        assertNull(suprSend.getDistinctId())
    }

    @Test
    fun refreshThatReturnsAnExpiringTokenRunsOnce() = runBlocking<Unit> {
        val refreshes = AtomicInteger()
        val stillExpiring = jwt(System.currentTimeMillis() / 1000 + 10, 1)
        useJwt(expiredJwt()) { refreshes.incrementAndGet(); stillExpiring }

        assertTrue(suprSend.track("viewed").isSuccess())

        assertEquals(1, refreshes.get())
        assertEquals(stillExpiring, server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun validationErrorsSendNoRequest() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        assertEquals("provided email is invalid", user.addEmail("nope").error?.message)
        assertEquals("provided mobile number is invalid, must be as per E.164 standard", user.addSms("123").error?.message)
        assertEquals("data provided is empty", user.set(JSONObject()).error?.message)
        assertTrue(server.requests.isEmpty())
    }

    // Reserved keys ($…, ss_…) are dropped, and a call left with nothing to send is rejected.
    @Test
    fun unsetDropsReservedKeysAndRejectsAnEmptyList() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        val rejected = listOf(user.unset("\$email"), user.unset("ss_device_id"), user.unset(emptyList()), user.unset(listOf("\$sms", " ")))
        rejected.forEachIndexed { i, response ->
            assertEquals("call $i", ErrorType.VALIDATION_ERROR, response.error?.type)
            assertEquals("call $i", "data provided is empty", response.error?.message)
        }
        assertTrue("nothing sent", server.requests.isEmpty())

        assertTrue(user.unset(listOf("plan", "\$email", "SS_flag", "", "trial")).isSuccess())
        assertEquals("""["plan","trial"]""", body(server.requests.single()).getJSONArray(SSConstants.UNSET).toString())
    }

    @Test
    fun operatorsLeftWithOnlyReservedKeysSendNothing() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        val responses = listOf(
            user.set("\$plan", "pro"),
            user.set(JSONObject().put("ss_flag", true)),
            user.set(JSONObject()),
            user.setOnce("\$signup", "x"),
            user.setOnce(JSONObject()),
            user.increment("\$count", 1),
            user.increment(emptyMap()),
            user.append("\$email", "a@b.co"),
            user.append(JSONObject()),
            user.remove("SS_tags", "x"),
            user.remove(JSONObject())
        )
        responses.forEachIndexed { i, response ->
            assertEquals("call $i", ErrorType.VALIDATION_ERROR, response.error?.type)
            assertEquals("call $i", "data provided is empty", response.error?.message)
        }
        assertTrue("nothing sent", server.requests.isEmpty())
    }

    @Test
    fun onlyKeysStartingWithDollarOrSsAreReserved() = runBlocking<Unit> {
        suprSend.identify("U1")
        server.requests.clear()

        val properties = JSONObject().put("price_in_\$", 5).put("a\$b", 1).put("\$plan", "x").put("Ss_flag", true).put("class_ss_", 2)
        assertTrue(user.set(properties).isSuccess())
        assertTrue(suprSend.track("viewed", JSONObject().put("cost_\$", 3).put("\$source", "push")).isSuccess())

        val set = body(server.requests[0]).getJSONObject(SSConstants.SET)
        assertEquals(setOf("price_in_\$", "a\$b", "class_ss_"), set.keys().asSequence().toSet())
        val tracked = body(server.requests[1]).getJSONObject(SSConstants.PROPERTIES)
        assertEquals(setOf("cost_\$"), tracked.keys().asSequence().toSet())
    }

    @Test
    fun callbacksRunOnTheMainThread() {
        val identified = awaitCallback { suprSend.identify("U1", callback = it) }
        val tracked = awaitCallback { suprSend.track("viewed", JSONObject().put("k", "v"), it) }
        val set = awaitCallback { user.set("plan", "pro", it) }

        listOf(identified, tracked, set).forEach {
            assertTrue(it.response.isSuccess())
            assertTrue(it.onMainThread)
        }
    }

    @Test
    fun callsRunInParallel() {
        runBlocking { suprSend.identify("U1") }
        val release = CountDownLatch(1)
        server.handler = { request ->
            if (body(request).optString(SSConstants.EVENT) == "slow") release.await(5, TimeUnit.SECONDS)
            FakeNetworkClient.ok("{}")
        }
        val slowDone = AtomicBoolean(false)
        val fastDone = AtomicBoolean(false)

        suprSend.track("slow", callback = ResponseCallback { slowDone.set(true) })
        suprSend.track("fast", callback = ResponseCallback { fastDone.set(true) })
        pumpMainLooperUntil { fastDone.get() }

        assertTrue("the second call finished while the first was still running", fastDone.get())
        assertFalse(slowDone.get())
        release.countDown()
        pumpMainLooperUntil { slowDone.get() }
        assertTrue(slowDone.get())
    }

    @Test
    fun parallelCallsWithAnExpiredTokenRefreshItOnce() {
        val refreshes = AtomicInteger()
        useJwt(expiredJwt()) {
            refreshes.incrementAndGet()
            Thread.sleep(200) // keep the other calls waiting while this refresh runs
            freshJwt(it)
        }

        val done = CountDownLatch(5)
        repeat(5) { suprSend.track("e$it", callback = ResponseCallback { done.countDown() }) }
        pumpMainLooperUntil { done.count == 0L }

        assertEquals(0L, done.count)
        assertEquals(1, refreshes.get())
        assertEquals(5, server.requests.size)
    }

    @Test
    fun cancelSkipsTheCallbackButTheRequestStillCompletes() {
        runBlocking { suprSend.identify("U1") }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.handler = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            FakeNetworkClient.ok("{}")
        }
        val called = AtomicBoolean(false)

        val request = user.set("plan", "pro", ResponseCallback { called.set(true) })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        request.cancel()
        request.cancel() // safe to call twice
        release.countDown()
        pumpMainLooperUntil(timeoutMillis = 500) { false }

        assertFalse(called.get())
        assertEquals(2, server.requests.size)
    }

    @Test
    fun networkExceptionBecomesErrorResponse() {
        runBlocking { suprSend.identify("U1") }
        server.handler = { throw IllegalStateException("boom") }

        val delivery = awaitCallback { user.set("plan", "pro", it) }

        assertFalse(delivery.response.isSuccess())
        assertEquals("boom", delivery.response.exception?.message)
    }

    @Test
    fun unexpectedExceptionBecomesErrorResponse() = runBlocking<Unit> {
        val response = sdkCall { throw IllegalStateException("boom") }

        assertEquals(ResponseStatus.ERROR, response.status)
        assertEquals(ErrorType.UNKNOWN_ERROR, response.error?.type)
        assertEquals("boom", response.error?.message)
    }

    @Test
    fun resetCallbackFiresAndClearsTheUser() {
        runBlocking { suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1")) }

        val delivery = awaitCallback { suprSend.reset(false, it) }

        assertTrue(delivery.response.isSuccess())
        assertTrue(delivery.onMainThread)
        assertNull(suprSend.getDistinctId())
        assertNull(SSInternal.suprSendData.tenantId)
    }

    @Test
    fun callbackIsNotCalledSynchronously() {
        val called = AtomicBoolean(false)
        user.addEmail("nope", ResponseCallback { called.set(true) })
        assertFalse(called.get())
        pumpMainLooperUntil { called.get() }
        assertTrue(called.get())
    }

    // region setLocation

    @Test
    fun setLocationPostsToTheActiveTenant() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "team/ada"
        SSInternal.suprSendData.tenantId = "tenant a"

        val response = user.setLocation(UserLocation(12.9716, 77.5946, 25.0, 1_700_000_000_000L, LocationPermission.WHILE_USING, "fine"))

        assertTrue(response.isSuccess())
        val request = server.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://host.test/v1/user/team%2Fada/location?tenant_id=tenant%20a", request.url)
        val body = body(request)
        assertEquals(
            setOf(
                "lat", "lng", "accuracy_m", "recorded_at", "permission", "precision", "device_id",
                SSConstants.INSERT_ID, SSConstants.TIME
            ),
            body.keys().asSequence().toSet()
        )
        assertEquals(12.9716, body.getDouble("lat"), 0.0)
        assertEquals(77.5946, body.getDouble("lng"), 0.0)
        assertEquals(25.0, body.getDouble("accuracy_m"), 0.0)
        assertEquals("2023-11-14T22:13:20.000Z", body.getString("recorded_at"))
        assertEquals("while_using", body.getString("permission"))
        assertEquals("fine", body.getString("precision"))
        assertEquals("test-device", body.getString("device_id"))
        assertTrue(body.getString(SSConstants.INSERT_ID).isNotBlank())
        assertTrue(body.getLong(SSConstants.TIME) > 0)
    }

    @Test
    fun setLocationWithoutTenantOrOptionalValuesUsesTheDefaults() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "ada"
        val before = System.currentTimeMillis()

        assertTrue(user.setLocation(UserLocation(0.0, 0.0, 0.0)).isSuccess())

        val after = System.currentTimeMillis()
        val request = server.requests.single()
        // No tenant: tenant_id is left out.
        assertEquals("https://host.test/v1/user/ada/location", request.url)
        val body = body(request)
        assertFalse("permission is left out when not given", body.has("permission"))
        assertFalse("precision is left out when not given", body.has("precision"))
        val recordedAt = isoFormat().parse(body.getString("recorded_at"))!!.time
        assertTrue("recorded_at defaults to now", recordedAt in before..after)
    }

    @Test
    fun setLocationWithABlankTenantSendsNoTenant() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"
        SSInternal.suprSendData.tenantId = ""

        user.setLocation(UserLocation(1.0, 2.0, 3.0))

        assertEquals("https://host.test/v1/user/U1/location", server.requests.single().url)
    }

    @Test
    fun setLocationFollowsChangeTenant() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"
        SSInternal.suprSendData.tenantId = "T1"
        assertTrue(suprSend.changeTenant("T2", PushTokenAction.NONE).isSuccess())

        user.setLocation(UserLocation(1.0, 2.0, 3.0))

        assertEquals("https://host.test/v1/user/U1/location?tenant_id=T2", server.requests.single { it.url.contains("/location") }.url)
    }

    @Test
    fun setLocationRejectsOutOfRangeValuesWithoutSending() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"
        val lat = "lat must be a number between -90 and 90"
        val lng = "lng must be a number between -180 and 180"
        val accuracy = "accuracyMeters must be a number greater than or equal to 0"
        val cases = listOf(
            listOf(91.0, 0.0, 10.0) to lat,
            listOf(-90.5, 0.0, 10.0) to lat,
            listOf(Double.NaN, 0.0, 10.0) to lat,
            listOf(Double.POSITIVE_INFINITY, 0.0, 10.0) to lat,
            listOf(0.0, 181.0, 10.0) to lng,
            listOf(0.0, -180.5, 10.0) to lng,
            listOf(0.0, Double.NaN, 10.0) to lng,
            listOf(0.0, 0.0, -1.0) to accuracy,
            listOf(0.0, 0.0, Double.NaN) to accuracy,
            listOf(0.0, 0.0, Double.POSITIVE_INFINITY) to accuracy,
            // The first invalid value is reported: lat, then lng, then accuracy.
            listOf(91.0, 181.0, -1.0) to lat
        )

        for ((values, message) in cases) {
            val response = user.setLocation(UserLocation(values[0], values[1], values[2]))
            assertEquals("$values", ErrorType.VALIDATION_ERROR, response.error?.type)
            assertEquals("$values", message, response.error?.message)
        }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun setLocationSendsGrantedAndPrecisionAsPassed() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"

        assertTrue(user.setLocation(UserLocation(1.0, 2.0, 3.0, permission = LocationPermission.GRANTED, precision = "reducedAccuracy")).isSuccess())

        val body = body(server.requests.single())
        assertEquals("granted", body.getString("permission"))
        assertEquals("reducedAccuracy", body.getString("precision"))
    }

    @Test
    fun setLocationSendsABlankPrecisionAsItIs() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"

        assertTrue(user.setLocation(UserLocation(1.0, 2.0, 3.0, precision = "")).isSuccess())
        assertTrue(user.setLocation(UserLocation(1.0, 2.0, 3.0, precision = "  ")).isSuccess())

        assertEquals(listOf("", "  "), server.requests.map { body(it).getString("precision") })
    }

    @Test
    fun setLocationAcceptsTheRangeLimits() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"

        assertTrue(user.setLocation(UserLocation(90.0, 180.0, 0.0)).isSuccess())
        assertTrue(user.setLocation(UserLocation(-90.0, -180.0, 0.0)).isSuccess())

        assertEquals(2, server.requests.size)
    }

    @Test
    fun setLocationBeforeIdentifyFailsWithoutSending() = runBlocking<Unit> {
        val response = user.setLocation(UserLocation(1.0, 2.0, 3.0))

        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertEquals("User isn't authenticated. Call identify method before performing any action", response.error?.message)
        // Values are checked before the identify check.
        assertEquals("lat must be a number between -90 and 90", user.setLocation(UserLocation(91.0, 2.0, 3.0)).error?.message)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun setLocationReturnsTheServerReplyAsItIs() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "U1"
        val reply = ApiResponse.error(ErrorType.TOKEN_INVALID, "Token is invalid", statusCode = 401)
        server.handler = { reply }

        assertEquals(reply, user.setLocation(UserLocation(1.0, 2.0, 3.0)))
    }

    @Test
    fun setLocationRefreshesAnExpiringTokenAndSendsIt() = runBlocking<Unit> {
        val refreshes = AtomicInteger()
        useJwt(jwt(System.currentTimeMillis() / 1000 + 20, 0)) { refreshes.incrementAndGet(); freshJwt(it) }

        assertTrue(user.setLocation(UserLocation(1.0, 2.0, 3.0)).isSuccess())

        assertEquals(1, refreshes.get())
        assertEquals(freshJwt(1), server.requests.single().headers["x-ss-signature"])
    }

    @Test
    fun setLocationCallbackFormDeliversOnTheMainThread() {
        SSInternal.suprSendData.distinctId = "U1"
        val recordedAt = 1_700_000_000_000L

        val deliveries = listOf(
            awaitCallback { user.setLocation(UserLocation(1.0, 2.0, 3.0), it) },
            awaitCallback { user.setLocation(UserLocation(1.0, 2.0, 3.0, recordedAt, LocationPermission.DENIED, "coarse"), it) }
        )

        deliveries.forEach {
            assertTrue(it.response.isSuccess())
            assertTrue(it.onMainThread)
        }
        val bodies = server.requests.map { body(it) }
        assertFalse(bodies[0].has("permission"))
        assertFalse(bodies[0].has("precision"))
        assertEquals("denied", bodies[1].getString("permission"))
        assertEquals("coarse", bodies[1].getString("precision"))
        assertEquals("2023-11-14T22:13:20.000Z", bodies[1].getString("recorded_at"))
    }

    @Test
    fun recordedAtIsUtcWhateverTheDeviceTimeZoneAndLocale() {
        val zone = TimeZone.getDefault()
        val locale = Locale.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
            Locale.setDefault(Locale("ar", "EG")) // Arabic-Indic digits if the locale were used
            assertEquals("1970-01-01T00:00:00.000Z", isoUtc(0))
            assertEquals("2023-11-14T22:13:20.123Z", isoUtc(1_700_000_000_123L))
        } finally {
            TimeZone.setDefault(zone)
            Locale.setDefault(locale)
        }
    }

    private fun isoFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    // endregion

    private fun body(request: FakeNetworkClient.Request) = JSONObject(request.body!!)

    private fun isAppend(request: FakeNetworkClient.Request) = request.body?.let { JSONObject(it).has(SSConstants.APPEND) } == true

    private fun appends() = server.requests.filter { isAppend(it) }

    /** The push token in a `$append` / `$remove` request ([operator]). */
    private fun pushToken(request: FakeNetworkClient.Request, operator: String) =
        body(request).getJSONObject(operator).getString(SSConstants.PUSH_ANDROID_TOKEN)

    private fun identifies() = server.requests.filter { body(it).optString(SSConstants.EVENT) == SSConstants.IDENTIFY }

    /** Like killing and reopening the app: in-memory state starts fresh, saved prefs stay, initialize restores the session. */
    private fun relaunch() {
        SSInternal.suprSendData = SuprSendData(host = "https://host.test", publicApiKey = "test-key")
        SuprSend.initCache()
    }

    /** Sets the log level and collects every message the SDK hands to the app's logger. */
    private fun recordLogs(level: LogLevel): MutableList<String> {
        val messages = CopyOnWriteArrayList<String>()
        Logger.logLevel = level
        SSInternal.loggerCallback = object : LoggerCallback {
            override fun v(tag: String, message: String) {
                messages.add(message)
            }

            override fun i(tag: String, message: String) {
                messages.add(message)
            }

            override fun e(tag: String, message: String, throwable: Throwable?) {
                messages.add(message)
            }
        }
        return messages
    }

    /** Identifies U1 with JWT on: [token] is stored and [refresh] answers the SDK's requests for a new one. */
    private fun useJwt(token: String, refresh: (Int) -> String?) {
        SSInternal.suprSendData.distinctId = "U1"
        SSInternal.suprSendData.userToken = token
        val calls = AtomicInteger()
        val callback: RefreshUserToken = { _, _ -> refresh(calls.incrementAndGet()) }
        SSInternal.suprSendData.refreshUserToken = callback
    }

    /** A JWT valid for an hour; [n] makes each one distinct. */
    private fun freshJwt(n: Int) = jwt(System.currentTimeMillis() / 1000 + 3600, n)

    private fun expiredJwt() = jwt(System.currentTimeMillis() / 1000 - 60, 0)

    private fun jwt(expiresAtSeconds: Long, n: Int): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun encode(json: String) = encoder.encodeToString(json.toByteArray())
        return "${encode("""{"alg":"HS256","typ":"JWT"}""")}.${encode("""{"exp":$expiresAtSeconds,"n":$n}""")}.sig"
    }

    private fun jwtWithoutExpiry(): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun encode(json: String) = encoder.encodeToString(json.toByteArray())
        return "${encode("""{"alg":"HS256","typ":"JWT"}""")}.${encode("""{"sub":"U1"}""")}.sig"
    }

    /** Starts a callback call, then runs the main looper until the callback fires (the request runs in the background). */
    private fun awaitCallback(start: (ResponseCallback<ApiResponse>) -> Cancellable): Delivery {
        val delivery = AtomicReference<Delivery>()
        start(ResponseCallback { response -> delivery.set(Delivery(response, Looper.myLooper() == Looper.getMainLooper())) })
        pumpMainLooperUntil { delivery.get() != null }
        val result = delivery.get()
        assertNotNull("callback was not called", result)
        return result
    }

    private fun pumpMainLooperUntil(timeoutMillis: Long = 3000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!done() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }
}

private enum class Tier { GOLD }
