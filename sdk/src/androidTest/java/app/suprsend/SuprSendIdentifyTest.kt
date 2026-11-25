package app.suprsend

import app.suprsend.base.AssetHelper
import app.suprsend.base.BaseTest
import app.suprsend.base.NetworkClient
import app.suprsend.base.TestConstants
import app.suprsend.base.TokenGenerator
import app.suprsend.base.assertMessageId
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert
import org.junit.Test
import kotlinx.coroutines.runBlocking

class SuprSendIdentifyTest : BaseTest() {
    private val networkClient = mockk<NetworkClient>()

    @Test
    fun verifyIdentityDistinctIdBlank() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        SuprSend.initialize(
            context = context,
            
            publicApiKey = TestConstants.PUBLIC_API_KEY,
            host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        val actionStatus = suprsend.identify("")
        Assert.assertEquals(ResponseStatus.ERROR, actionStatus.status)
        Assert.assertEquals(ErrorType.VALIDATION_ERROR, actionStatus.error?.type)
        Assert.assertEquals("distinctId is missing", actionStatus.message)
    }

    @Test
    fun verifyIdentityCalledWhenAlreadyIdentified() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken()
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
                host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        var actionStatus = suprsend.identify("U1")
        Assert.assertEquals(true, actionStatus.isSuccess())

        actionStatus = suprsend.identify("U2")
        Assert.assertEquals(false, actionStatus.isSuccess())
        Assert.assertEquals(ResponseStatus.ERROR, actionStatus.status)
        Assert.assertEquals(ErrorType.VALIDATION_ERROR, actionStatus.error?.type)
        Assert.assertEquals("User already loggedin, reset current user to login new user", actionStatus.message)
    }

    @Test
    fun verifyIdentityFailureAfter3Retries() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        every { refreshUserToken.getToken(any()) } returnsMany (
                listOf(
                    TokenGenerator.generateToken(System.currentTimeMillis() - 3000), // Expired Token
                    TokenGenerator.generateToken(System.currentTimeMillis() - 3000), // Expired Token
                    TokenGenerator.generateToken(System.currentTimeMillis() - 3000), // Expired Token
                )
                )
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
                host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        val actionStatus = suprsend.identify("1231")
        Assert.assertEquals(false, actionStatus.isSuccess())
        Assert.assertEquals("Your token is expired, retried 3 times still it failed", actionStatus.message)
    }

    @Test
    fun verifyIdentityRecoveredAt3rdAttempt() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
        every { refreshUserToken.getToken(any()) } returnsMany (
                listOf(
                    TokenGenerator.generateToken(System.currentTimeMillis() - 3000), // Expired Token
                    TokenGenerator.generateToken(System.currentTimeMillis() - 3000), // Expired Token
                    TokenGenerator.generateToken()
                )
                )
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
                host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        val actionStatus = suprsend.identify("1231")
        Assert.assertEquals(true, actionStatus.isSuccess())
    }

    @Test
    fun verifyIdentityFailure() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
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
                host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        val actionStatus = suprsend.identify("1231")
        Assert.assertEquals(false, actionStatus.isSuccess())
    }

    @Test
    fun verifyIdentitySuccess() = runBlocking<Unit> {
        val refreshUserToken = mockk<RefreshUserTokenCallback>(relaxed = true)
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

        every { refreshUserToken.getToken(any()) } returns TokenGenerator.generateToken()
        SuprSend.initialize(
            context = context,
            
            publicApiKey = TestConstants.PUBLIC_API_KEY,
                host = TestConstants.SS_BASE_URL,
        )
        SuprSend.setRefreshUserToken(refreshUserToken)
        SSInternal.networkClient = networkClient
        val suprsend = SuprSend.getInstance()
        suprsend.reset(true)
        val actionStatus = suprsend.identify("1231")
        actionStatus.assertMessageId()
    }

}