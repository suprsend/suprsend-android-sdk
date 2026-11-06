package app.suprsend.user.preference

import app.suprsend.Emitter
import app.suprsend.SSInternal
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
import org.junit.Assert
import org.junit.Before
import org.junit.Test

class PreferencesTest : BaseTest() {

    private val networkClient: NetworkClient = mockk(relaxed = true)

    private val host = "https://collector-staging.suprsend.workers.dev"
    private val preferenceUrl = "$host/v1/user/U1/preference/"

    @Before
    fun setup() {
        UserPreferenceRemote.networkClient = networkClient
        SSInternal.networkClient = networkClient

        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            host = host
        )

        val suprSend = SuprSend.getInstance()
        suprSend.reset(true)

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
        val action = suprSend.identify("U1")

        every {
            networkClient.httpCall(
                url = "$preferenceUrl?show_opt_out_channels=true",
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

        action.assertIsSuccess()
    }

    @Test
    fun verifyGetPreferences() {
        val preferences = SuprSend.getInstance().user.preferences
        val response = preferences.getPreferences()

        Assert.assertTrue(response.isSuccess())
        val data = response.body
        Assert.assertEquals(5, data?.sections?.size)
        Assert.assertEquals(5, data?.channelPreferences?.size)
        Assert.assertEquals("refund-promotion", data.refundPromotion()?.category)
        Assert.assertEquals(PreferenceOptions.OPT_OUT, data.refundPromotion()?.preference)
        Assert.assertEquals(true, data.refundPromotion()?.channels?.all { it.preference == PreferenceOptions.OPT_OUT })
        Assert.assertEquals(data, preferences.data)
    }

    /**
     * Covers below cases. Each update changes local data at once; the request goes out 1s later and the
     * server's reply is merged into the local data before PREFERENCES_UPDATED fires.
     *  Category
     *      - OPT_IN and Verify
     *      - OPT_OUT and Verify
     *  Category Channel
     *      - OPT_IN and Verify
     *      - OPT_OUT and Verify
     */
    @Test
    fun verifyUpdateCategoryAndChannelPreference() {
        val preferences = SuprSend.getInstance().user.preferences
        preferences.getPreferences().let { Assert.assertTrue(it.isSuccess()) }
        Assert.assertEquals(PreferenceOptions.OPT_OUT, preferences.data.refundPromotion()?.preference)

        //Update Category - OPT_IN and Verify
        stubCategoryPatch("""{"preference":"opt_in"}""", "preference/category_update_opt_in.json")
        var event = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            val response = preferences.updateCategoryPreference(category = "refund-promotion", preference = PreferenceOptions.OPT_IN)
            Assert.assertTrue(response.isSuccess())
            Assert.assertEquals(PreferenceOptions.OPT_IN, response.body.refundPromotion()?.preference)
        }
        Assert.assertEquals(PreferenceOptions.OPT_IN, event.body.refundPromotion()?.preference)
        Assert.assertEquals(PreferenceOptions.OPT_IN, event.body.refundPromotion()?.channels?.last()?.preference)

        //Update Channel - whatsapp preference opt_out and Verify
        stubCategoryPatch(
            """{"preference":"opt_in","opt_out_channels":["androidpush","email","webpush","whatsapp"]}""",
            "preference/category_channel_whatsapp_update_opt_out.json"
        )
        event = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            preferences.updateChannelPreferenceInCategory(channel = "whatsapp", preference = PreferenceOptions.OPT_OUT, category = "refund-promotion")
        }
        var channel = event.body.refundPromotion()?.channels?.last()
        Assert.assertEquals(PreferenceOptions.OPT_IN, event.body.refundPromotion()?.preference)
        Assert.assertEquals("whatsapp", channel?.channel)
        Assert.assertEquals(PreferenceOptions.OPT_OUT, channel?.preference)

        //Update Channel - whatsapp preference opt_in and Verify
        stubCategoryPatch(
            """{"preference":"opt_in","opt_out_channels":["androidpush","email","webpush"]}""",
            "preference/category_channel_whatsapp_update_opt_in.json"
        )
        event = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            preferences.updateChannelPreferenceInCategory(channel = "whatsapp", preference = PreferenceOptions.OPT_IN, category = "refund-promotion")
        }
        channel = event.body.refundPromotion()?.channels?.last()
        Assert.assertEquals("whatsapp", channel?.channel)
        Assert.assertEquals(PreferenceOptions.OPT_IN, channel?.preference)

        //Update - OPT_OUT and Verify
        stubCategoryPatch(
            """{"preference":"opt_out","opt_out_channels":["androidpush","email","webpush"]}""",
            "preference/category_update_opt_out.json"
        )
        event = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            preferences.updateCategoryPreference(category = "refund-promotion", preference = PreferenceOptions.OPT_OUT)
        }
        Assert.assertEquals(PreferenceOptions.OPT_OUT, event.body.refundPromotion()?.preference)
        Assert.assertEquals(event.body, preferences.data)
    }

    /**
     * Covers below cases
     * ALL (unchanged, nothing sent) and verify
     * REQUIRED and verify
     */
    @Test
    fun verifyChannelPreferenceRestricted() {
        val preferences = SuprSend.getInstance().user.preferences
        preferences.getPreferences().let { Assert.assertTrue(it.isSuccess()) }

        var channel = preferences.data?.channelPreferences?.get(0)
        Assert.assertEquals("androidpush", channel?.channel)
        Assert.assertEquals(false, channel?.isRestricted)

        //Update - ALL: already unrestricted, so it succeeds without a request
        val unchanged = preferences.updateOverallChannelPreference("androidpush", ChannelLevelPreferenceOptions.ALL)
        Assert.assertTrue(unchanged.isSuccess())
        Assert.assertEquals(false, unchanged.body?.channelPreferences?.get(0)?.isRestricted)

        //Update - REQUIRED and Verify. After the PATCH the SDK refetches full preferences.
        every {
            networkClient.httpCall(
                url = "${preferenceUrl}channel_preference/",
                authorization = any(),
                requestMethod = "PATCH",
                requestJson = """{"channel_preferences":[{"channel":"androidpush","is_restricted":true}]}""",
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString("preference/channel_preference_is_restricted_true.json")
        )
        every {
            networkClient.httpCall(
                url = "$preferenceUrl?show_opt_out_channels=true",
                authorization = any(),
                requestMethod = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString("preference/channel_preference_is_restricted_true.json")
        )
        val event = awaitEvent(Emitter.Event.PREFERENCES_UPDATED) {
            val response = preferences.updateOverallChannelPreference("androidpush", ChannelLevelPreferenceOptions.REQUIRED)
            Assert.assertEquals(true, response.body?.channelPreferences?.get(0)?.isRestricted)
        }
        channel = event.body?.channelPreferences?.get(0)
        Assert.assertEquals("androidpush", channel?.channel)
        Assert.assertEquals(true, channel?.isRestricted)
    }

    private fun stubCategoryPatch(requestJson: String, replyAsset: String) {
        every {
            networkClient.httpCall(
                url = "${preferenceUrl}category/refund-promotion/?show_opt_out_channels=true",
                authorization = any(),
                requestMethod = "PATCH",
                requestJson = requestJson,
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString(replyAsset)
        )
    }
}
