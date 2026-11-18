package app.suprsend.user.preference

import app.suprsend.SuprSend
import app.suprsend.base.AssetHelper
import app.suprsend.base.BaseTest
import app.suprsend.base.NetworkClient
import app.suprsend.base.TestConstants
import app.suprsend.base.assertIsSuccess
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Test

class PreferencesDefaultConfigTest : BaseTest() {

    private val networkClient: NetworkClient = mockk(relaxed = true)

    @Test
    fun verifyArgsAreSentAndRemembered() = runBlocking<Unit> {
        UserPreferenceRemote.networkClient = networkClient
        every {
            networkClient.httpCall(
                url = "https://collector-staging.suprsend.workers.dev/v1/user/U1/preference/?tenant_id=T1&show_opt_out_channels=false",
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
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            host = "https://collector-staging.suprsend.workers.dev"
        )
        val suprSend = SuprSend.getInstance()
        suprSend.reset(true)
        val action = suprSend.identify("U1")
        action.assertIsSuccess()
        val preferences = SuprSend.getInstance().user.preferences
        // Verifying for tenantId T1 and showOptOutChannels false
        val data = preferences.getPreferences(Preferences.Args(tenantId = "T1", showOptOutChannels = false)).body

        Assert.assertEquals(5, data?.sections?.size)
        Assert.assertEquals(5, data?.channelPreferences?.size)
        Assert.assertEquals("refund-promotion", data.refundPromotion()?.category)
        Assert.assertEquals(PreferenceOptions.OPT_OUT, data.refundPromotion()?.preference)
        Assert.assertEquals(true, data.refundPromotion()?.channels?.all { it.preference == PreferenceOptions.OPT_OUT })
        // Later updates without args reuse these.
        Assert.assertEquals("T1", preferences.preferenceArgs?.tenantId)
        Assert.assertEquals(false, preferences.preferenceArgs?.showOptOutChannels)
    }
}
