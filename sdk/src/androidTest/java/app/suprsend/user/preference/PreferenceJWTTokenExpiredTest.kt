package app.suprsend.user.preference

import app.suprsend.Emitter
import app.suprsend.RefreshUserTokenCallback
import app.suprsend.SSInternal
import app.suprsend.SuprSend
import app.suprsend.base.AssetHelper
import app.suprsend.base.BaseTest
import app.suprsend.base.NetworkClient
import app.suprsend.base.TestConstants
import app.suprsend.base.TokenGenerator
import app.suprsend.base.assertIsSuccess
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Before
import org.junit.Test

class PreferenceJWTTokenExpiredTest : BaseTest() {

    private val networkClient: NetworkClient = mockk(relaxed = true)
    private val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
    private val host = "https://collector-staging.suprsend.workers.dev"
    private val expiredMessage = "Your token is expired, retried 3 times still it failed"
    var suprSend: SuprSend
    var preferences: Preferences

    init {
        UserPreferenceRemote.networkClient = networkClient
        SSInternal.networkClient = networkClient
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            host = host
        )
        SuprSend.setRefreshUserToken(refreshUserToken)

        suprSend = SuprSend.getInstance()
        preferences = suprSend.user.preferences
        every {
            networkClient.httpCall(
                url = "$host/v2/event",
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString("event_and_operator_response.json")
        )
        every {
            networkClient.httpCall(
                url = "$host/v1/user/U1/preference/?show_opt_out_channels=true",
                authorization = any(),
                requestMethod = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            ResponseStatus.SUCCESS,
            200,
            body = AssetHelper.readAssetFileToString("preference/full_preference_1.json")
        )
        every {
            networkClient.httpCall(
                url = "$host/v1/user/U1/preference/category/refund-promotion/?show_opt_out_channels=true",
                authorization = any(),
                requestMethod = "PATCH",
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString("preference/category_update_opt_in.json")
        )
    }

    @Before
    fun setUp() = runBlocking<Unit> {
        suprSend.reset(true)
        // Need correct token for identify to succeed
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken()

        val action = suprSend.identify("U1")
        action.assertIsSuccess()
    }

    private fun expireToken() {
        SSInternal.suprSendData.userToken = TokenGenerator.generateToken(System.currentTimeMillis() - 3000)
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken(System.currentTimeMillis() - 3000)
    }

    private fun restoreToken() {
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken()
    }

    @Test
    fun verifyTokenExpiredWhileGetPreferences() = runBlocking<Unit> {
        // Even though full preference would return 200, the call must fail since the token can't be refreshed
        expireToken()
        val failed = preferences.getPreferences()
        Assert.assertEquals(ResponseStatus.ERROR, failed.status)
        Assert.assertEquals(expiredMessage, failed.error?.message)

        // If correct token is sent then fetch preference success
        restoreToken()
        val response = preferences.getPreferences()
        Assert.assertTrue(response.isSuccess())
        Assert.assertEquals(5, response.body?.sections?.size)
        Assert.assertEquals(5, response.body?.channelPreferences?.size)
    }

    @Test
    fun verifyTokenExpiredWhileCategoryPreferenceUpdate() = runBlocking<Unit> {
        Assert.assertTrue(preferences.getPreferences().isSuccess())

        // Expiring token before update call: the change is applied locally, the send fails and is reported as an event
        expireToken()
        val error = awaitEvent(Emitter.Event.PREFERENCES_ERROR) {
            Assert.assertTrue(preferences.updateCategoryPreference(category = "refund-promotion", preference = PreferenceOptions.OPT_IN).isSuccess())
        }
        Assert.assertEquals(expiredMessage, error.error?.message)

        // With a correct token: refetch (drops the rejected local change), then update again
        restoreToken()
        Assert.assertTrue(preferences.getPreferences().isSuccess())
        val updated = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            preferences.updateCategoryPreference(category = "refund-promotion", preference = PreferenceOptions.OPT_IN)
        }
        Assert.assertEquals(PreferenceOptions.OPT_IN, updated.body.refundPromotion()?.preference)
    }

    @Test
    fun verifyTokenExpiredWhileChannelPreferenceUpdate() = runBlocking<Unit> {
        Assert.assertTrue(preferences.getPreferences().isSuccess())

        // Expiring token before update call
        expireToken()
        val error = awaitEvent(Emitter.Event.PREFERENCES_ERROR) {
            Assert.assertTrue(
                preferences.updateChannelPreferenceInCategory(channel = "whatsapp", preference = PreferenceOptions.OPT_IN, category = "refund-promotion").isSuccess()
            )
        }
        Assert.assertEquals(expiredMessage, error.error?.message)

        // With a correct token: refetch, then update again
        restoreToken()
        Assert.assertTrue(preferences.getPreferences().isSuccess())
        val updated = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            preferences.updateChannelPreferenceInCategory(channel = "whatsapp", preference = PreferenceOptions.OPT_IN, category = "refund-promotion")
        }
        Assert.assertEquals(PreferenceOptions.OPT_IN, updated.body.refundPromotion()?.channels?.last()?.preference)
    }
}
