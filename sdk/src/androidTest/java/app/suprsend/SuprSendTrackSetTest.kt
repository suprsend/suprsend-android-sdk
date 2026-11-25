package app.suprsend

import app.suprsend.base.AssetHelper
import app.suprsend.base.BaseTest
import app.suprsend.base.NetworkClient
import app.suprsend.base.SSConstants
import app.suprsend.base.TestConstants
import app.suprsend.base.TokenGenerator
import app.suprsend.base.assertMessageId
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import io.mockk.every
import io.mockk.mockk
import org.json.JSONObject
import org.junit.Assert
import org.junit.Test
import kotlinx.coroutines.runBlocking

class SuprSendTrackSetTest : BaseTest() {
    private val networkClient = mockk<NetworkClient>()

    @Test
    fun verifyTrackFailureDueToDistinctIdMissing() = runBlocking<Unit> {
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.ERROR)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.track("Home Viewed")
        Assert.assertEquals(false, actionStatus.isSuccess())
        Assert.assertEquals(ErrorType.VALIDATION_ERROR, actionStatus.error?.type)
        Assert.assertEquals("Distinct id is missing - trackEvent Home Viewed", actionStatus.message)

        //With properties
        actionStatus = suprsend.track("Home Viewed", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        Assert.assertEquals(false, actionStatus.isSuccess())
        Assert.assertEquals(ErrorType.VALIDATION_ERROR, actionStatus.error?.type)
        Assert.assertEquals("Distinct id is missing - trackEvent Home Viewed", actionStatus.message)
    }

    @Test
    fun verifyTrackFailure() = runBlocking<Unit> {
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.SUCCESS) andThen ApiResponse(ResponseStatus.ERROR)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SSInternal.networkClient = networkClient
        SuprSend.setRefreshUserToken(null)
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        actionStatus = suprsend.track("Home Viewed")
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event failure

        actionStatus = suprsend.track("Home Viewed", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event with properties failure
    }

    @Test
    fun verifyTrackFailureDueToTokenExpired() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken() andThen TokenGenerator.generateToken(System.currentTimeMillis() - 3000)
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.SUCCESS) andThen ApiResponse(ResponseStatus.ERROR)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev",
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        //Lets store expire token
        SSInternal.storeToken(TokenGenerator.generateToken(System.currentTimeMillis() - 3000))

        actionStatus = suprsend.track("Home Viewed")
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event failure
        Assert.assertEquals("Your token is expired, retried 3 times still it failed", actionStatus.message)

        actionStatus = suprsend.track("Home Viewed", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event with properties failure
        Assert.assertEquals("Your token is expired, retried 3 times still it failed", actionStatus.message)
    }

    @Test
    fun verifyTrackEventByPassNotification() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        // Even for expired token trackEvent method for notification events should succeed as it is bypassed from backend
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken() andThen TokenGenerator.generateToken(System.currentTimeMillis() - 3000)
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.SUCCESS)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev",
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        SSInternal.storeToken(TokenGenerator.generateToken(System.currentTimeMillis() - 3000))
        actionStatus = suprsend.track(eventName = SSConstants.S_EVENT_NOTIFICATION_DELIVERED,
            properties = JSONObject().apply {
                put("id", "M1")
            })
        Assert.assertEquals(true, actionStatus.isSuccess())

        actionStatus = suprsend.track(eventName = SSConstants.S_EVENT_NOTIFICATION_CLICKED,
            properties = JSONObject().apply {
                put("id", "M1")
            })
        Assert.assertEquals(true, actionStatus.isSuccess())

        actionStatus = suprsend.track(eventName = SSConstants.S_EVENT_NOTIFICATION_DISMISS,
            properties = JSONObject().apply {
                put("id", "M1")
            })
        Assert.assertEquals(true, actionStatus.isSuccess())

    }

    @Test
    fun verifyTrackSuccess() = runBlocking<Unit> {
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            status = ResponseStatus.SUCCESS,
            statusCode = 200,
            body = AssetHelper.readAssetFileToString("event_and_operator_response.json")
        )
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        actionStatus = suprsend.track("Home Viewed")
        Assert.assertEquals(true, actionStatus.isSuccess())

        actionStatus = suprsend.track("Home Viewed", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        actionStatus.assertMessageId()
    }

    @Test
    fun verifySetOperatorFailure() = runBlocking<Unit> {
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.SUCCESS) andThen ApiResponse(ResponseStatus.ERROR)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        actionStatus = suprsend.user.set("S1", "V1")
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event failure

        actionStatus = suprsend.user.set("S2", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event with properties failure
    }

    @Test
    fun verifySetOperatorFailureDueToTokenExpired() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken() andThen TokenGenerator.generateToken(System.currentTimeMillis() - 3000)
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(ResponseStatus.SUCCESS) andThen ApiResponse(ResponseStatus.ERROR)
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        //Lets store expire token
        SSInternal.storeToken(TokenGenerator.generateToken(System.currentTimeMillis() - 3000))

        actionStatus = suprsend.user.set("S1", "V1")
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event failure
        Assert.assertEquals("Your token is expired, retried 3 times still it failed", actionStatus.message)

        actionStatus = suprsend.user.set("S2", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        Assert.assertEquals(false, actionStatus.isSuccess()) // Track event with properties failure
        Assert.assertEquals("Your token is expired, retried 3 times still it failed", actionStatus.message)
    }

    @Test
    fun verifySetOperatorSuccess() = runBlocking<Unit> {
        every {
            networkClient.httpCall(
                url = any(),
                authorization = any(),
                requestJson = any(),
                headers = any()
            )
        } returns ApiResponse(
            ResponseStatus.SUCCESS,
            200,
            body = AssetHelper.readAssetFileToString("event_and_operator_response.json")
        )
        SuprSend.initialize(
            context = context,
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            
            host = "https://collector-staging.suprsend.workers.dev"
        )
        SSInternal.networkClient = networkClient
        SuprSend.setRefreshUserToken(null)
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess()) // Identity success

        actionStatus = suprsend.user.set("S1", "V1")
        Assert.assertEquals(true, actionStatus.isSuccess())

        actionStatus = suprsend.user.set("S2", JSONObject().apply {
            put("time", System.currentTimeMillis())
            put("app", "test_sdk")
        })
        actionStatus.assertMessageId()
    }
}