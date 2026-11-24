package app.suprsend

import android.os.Looper
import android.provider.Settings
import app.suprsend.base.ResponseCallback
import app.suprsend.base.SSConstants
import app.suprsend.model.ApiResponse
import app.suprsend.testing.FakeNetworkClient
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicReference

/** changeTenant with a PushTokenAction: what happens to the push token, and rollback when attaching fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChangeTenantTest {

    private lateinit var server: FakeNetworkClient
    private val suprSend get() = SuprSend.getInstance()
    private val tenant get() = SSInternal.suprSendData.tenantId

    @Before
    fun setUp() {
        SSInternal.context = RuntimeEnvironment.getApplication()
        SSInternal.suprSendData = SuprSendData(host = "https://host.test", publicApiKey = "test-key")
        server = FakeNetworkClient()
        SSInternal.networkClient = server
        Settings.Secure.putString(RuntimeEnvironment.getApplication().contentResolver, Settings.Secure.ANDROID_ID, "test-device")
    }

    @Test
    fun noneOnlySwitchesTheTenant() = runBlocking<Unit> {
        signedInWithToken()

        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.NONE).isSuccess())

        assertEquals("T2", tenant)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun copyAttachesTheTokenToTheNewTenant() = runBlocking<Unit> {
        signedInWithToken()

        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.COPY).isSuccess())

        assertEquals("T2", tenant)
        assertEquals(listOf("append:T2"), operations())
    }

    @Test
    fun moveDetachesFromTheOldTenantThenAttachesToTheNew() = runBlocking<Unit> {
        signedInWithToken()

        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.MOVE).isSuccess())

        assertEquals("T2", tenant)
        assertEquals(listOf("remove:T1", "append:T2"), operations())
    }

    @Test
    fun dummyTokenDoesNotReplaceTheDeviceToken() = runBlocking<Unit> {
        signedInWithToken()
        assertTrue(suprSend.user.addFcmPush("sample").isSuccess())
        assertTrue(suprSend.user.removeFcmPush("sample").isSuccess())
        server.requests.clear()

        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.MOVE).isSuccess())

        assertEquals(listOf("remove:T1", "append:T2"), operations())
        val tokens = server.requests.map { request ->
            val body = JSONObject(request.body!!)
            (body.optJSONObject(SSConstants.REMOVE) ?: body.getJSONObject(SSConstants.APPEND)).getString(SSConstants.PUSH_ANDROID_TOKEN)
        }
        assertEquals("the device token moves, not the sample", listOf("tok1", "tok1"), tokens)
    }

    @Test
    fun moveKeepsTheOldTenantWhenTheRemoveFails() = runBlocking<Unit> {
        signedInWithToken()
        server.handler = { if (operation(it) == "remove:T1") FakeNetworkClient.status(500, "{}") else FakeNetworkClient.ok("{}") }

        assertFalse(SuprSend.changeTenant("T2", PushTokenAction.MOVE).isSuccess())

        assertEquals("T1", tenant)
        assertEquals(listOf("remove:T1"), operations())
    }

    @Test
    fun copyRestoresTheOldTenantWhenTheAttachFails() = runBlocking<Unit> {
        signedInWithToken()
        server.handler = { if (operation(it) == "append:T2") FakeNetworkClient.status(500, "{}") else FakeNetworkClient.ok("{}") }

        assertFalse(SuprSend.changeTenant("T2", PushTokenAction.COPY).isSuccess())

        assertEquals("T1", tenant)
        assertEquals(listOf("append:T2"), operations())
    }

    @Test
    fun moveReattachesToTheOldTenantWhenTheAttachFails() = runBlocking<Unit> {
        signedInWithToken()
        server.handler = { if (operation(it) == "append:T2") FakeNetworkClient.status(500, "{}") else FakeNetworkClient.ok("{}") }

        assertFalse(SuprSend.changeTenant("T2", PushTokenAction.MOVE).isSuccess())

        assertEquals("T1", tenant)
        assertEquals(listOf("remove:T1", "append:T2", "append:T1"), operations())
    }

    @Test
    fun retryAfterAFailedCopyInTheSameLaunchSendsAgain() = runBlocking<Unit> {
        signedInWithToken()
        server.handler = { if (operation(it) == "append:T2") FakeNetworkClient.status(500, "{}") else FakeNetworkClient.ok("{}") }
        assertFalse(SuprSend.changeTenant("T2", PushTokenAction.COPY).isSuccess())

        server.handler = { FakeNetworkClient.ok("{}") }
        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.COPY).isSuccess())

        assertEquals(listOf("append:T2", "append:T2"), operations())
    }

    @Test
    fun beforeIdentifyTheTenantSwitchesWithoutRequests() = runBlocking<Unit> {
        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.MOVE).isSuccess())

        assertEquals("T2", tenant)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun sameTenantSendsNothing() = runBlocking<Unit> {
        signedInWithToken()

        assertTrue(SuprSend.changeTenant("T1", PushTokenAction.MOVE).isSuccess())

        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun withoutAPushTokenOnlyTheTenantSwitches() = runBlocking<Unit> {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        server.requests.clear()

        assertTrue(SuprSend.changeTenant("T2", PushTokenAction.COPY).isSuccess())

        assertEquals("T2", tenant)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun blankTenantClearsIt() = runBlocking<Unit> {
        signedInWithToken()

        assertTrue(SuprSend.changeTenant("  ", PushTokenAction.NONE).isSuccess())

        assertNull(tenant)
    }

    @Test
    fun callbackFormAnswersOnTheMainThread() {
        signedInWithToken()
        val result = AtomicReference<Pair<ApiResponse, Boolean>>()

        SuprSend.changeTenant("T2", PushTokenAction.COPY, ResponseCallback { response ->
            result.set(response to (Looper.myLooper() == Looper.getMainLooper()))
        })
        val deadline = System.currentTimeMillis() + 3000
        while (result.get() == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }

        assertTrue(result.get().first.isSuccess())
        assertTrue("answered on the main thread", result.get().second)
        assertEquals(listOf("append:T2"), operations())
    }

    /** Signed in as U1 on tenant T1, with token tok1 already sent. */
    private fun signedInWithToken() = runBlocking {
        suprSend.identify("U1", SuprSend.IdentifyOptions(tenantId = "T1"))
        SSInternal.registerDeviceFcmToken("tok1")
        server.requests.clear()
    }

    /** Push token requests as "append:<tenant>" or "remove:<tenant>"; null for anything else. */
    private fun operation(request: FakeNetworkClient.Request): String? {
        val body = JSONObject(request.body ?: return null)
        val tenantId = if (body.isNull(SSConstants.TENANT_ID)) "null" else body.getString(SSConstants.TENANT_ID)
        return when {
            body.has(SSConstants.APPEND) -> "append:$tenantId"
            body.has(SSConstants.REMOVE) -> "remove:$tenantId"
            else -> null
        }
    }

    private fun operations() = server.requests.mapNotNull { operation(it) }
}
