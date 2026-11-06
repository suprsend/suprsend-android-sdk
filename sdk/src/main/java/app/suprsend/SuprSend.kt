package app.suprsend

import android.content.Context
import androidx.annotation.WorkerThread
import app.suprsend.SSInternal.suprSendData
import app.suprsend.base.ActionStatusCallback
import app.suprsend.base.SSConstants
import app.suprsend.base.sdkExecutorService
import app.suprsend.event.EventFlushHandler
import app.suprsend.log.LogLevel
import app.suprsend.log.Logger
import app.suprsend.log.LoggerCallback
import app.suprsend.model.ApiResponse
import app.suprsend.model.ResponseStatus
import app.suprsend.notification.NotificationActionType
import app.suprsend.notification.NotificationActionVo
import app.suprsend.user.User
import app.suprsend.user.preference.Preferences
import app.suprsend.utils.ClientUserAgentBuilder
import app.suprsend.utils.runOnUIThread
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject

class SuprSend private constructor() {

    /** Preference events (`PREFERENCES_UPDATED`, `PREFERENCES_ERROR`). Listeners run on the main thread. */
    val emitter = Emitter()

    val user = User(emitter)

    @WorkerThread
    fun identify(distinctId: String, userToken: String? = null, tenantId: String? = null, refreshUserToken: RefreshUserTokenCallback? = null): ApiResponse {
        if (userToken != null)
            suprSendData.userToken = userToken
        if (tenantId != null)
            suprSendData.tenantId = tenantId
        return SSInternal.identity( // identify
            distinctId = distinctId,
            refreshUserToken = refreshUserToken
        )
    }

    fun identityAsync(distinctId: String, userToken: String? = null, tenantId: String? = null, refreshUserToken: RefreshUserTokenCallback? = null, actionStatusCallback: ActionStatusCallback? = null) {
        sdkExecutorService.execute {
            try {
                val actionStatus = identify(distinctId, userToken, tenantId, refreshUserToken)
                actionStatusCallback?.let {
                    SSInternal.context.runOnUIThread { it.onComplete(actionStatus) }
                }
            } catch (e: Exception) {
                actionStatusCallback?.onComplete(ApiResponse(status = ResponseStatus.ERROR, message = "Failed to execute identityAsync", exception = e))
            }
        }
    }

    fun isIdentified(checkUserToken: Boolean? = null): Boolean {
        return if (checkUserToken == true) {
            !SSInternal.suprSendData.distinctId.isNullOrBlank() && !SSInternal.getToken().isNullOrBlank()
        } else {
            !SSInternal.suprSendData.distinctId.isNullOrBlank()
        }
    }

    fun getDistinctId(): String? {
        return SSInternal.suprSendData.distinctId
    }

    @WorkerThread
    fun track(eventName: String): ApiResponse {
        return SSInternal.trackEvent(
            eventName = eventName
        )
    }

    fun trackEventAsync(eventName: String, actionStatusCallback: ActionStatusCallback? = null) {
        sdkExecutorService.execute {
            try {
                val actionStatus = track(eventName)
                actionStatusCallback?.let {
                    SSInternal.context.runOnUIThread {
                        it.onComplete(actionStatus)
                    }
                }
            } catch (e: Exception) {
                actionStatusCallback?.onComplete(ApiResponse(status = ResponseStatus.ERROR, message = "Failed to execute identityAsync", exception = e))
            }
        }
    }

    @WorkerThread
    fun track(eventName: String, properties: JSONObject): ApiResponse {
        return SSInternal.trackEvent(
            eventName = eventName,
            properties = properties
        )
    }

    fun trackEventAsync(eventName: String, properties: JSONObject, actionStatusCallback: ActionStatusCallback? = null) {
        sdkExecutorService.execute {
            try {
                val actionStatus = track(eventName, properties)
                actionStatusCallback?.let {
                    SSInternal.context.runOnUIThread {
                        it.onComplete(actionStatus)
                    }
                }
            } catch (e: Exception) {
                actionStatusCallback?.onComplete(ApiResponse(status = ResponseStatus.ERROR, message = "Failed to execute identityAsync", exception = e))
            }
        }
    }

    @WorkerThread
    fun reset(unSubscribeNotification: Boolean) {
        SSInternal.reset(unSubscribeNotification)
    }

    fun resetAsync(unSubscribeNotification: Boolean, actionStatusCallback: ActionStatusCallback? = null) {
        sdkExecutorService.execute {
            try {
                reset(unSubscribeNotification)
            } catch (e: Exception) {
                actionStatusCallback?.onComplete(ApiResponse(status = ResponseStatus.ERROR, message = "Failed to execute identityAsync", exception = e))
            }
        }
    }

    fun notificationClicked(notificationActionVo: NotificationActionVo, data: Map<String, String> = emptyMap()) {
        SSInternal.suprSendData.notificationCallbackListener?.onNotificationClicked(notificationActionVo, data)
        trackEventAsync(
            eventName = SSConstants.S_EVENT_NOTIFICATION_CLICKED,
            properties = JSONObject().apply {
                put("id", notificationActionVo.notificationId)
                if (notificationActionVo.notificationActionType == NotificationActionType.BUTTON) {
                    put("label_id", notificationActionVo.id)
                }
            }
        )
    }

    fun setLogLevel(level: LogLevel) {
        Logger.logLevel = level
    }


    companion object {
        @Volatile
        private var suprsend: SuprSend? = null
        fun getInstance(): SuprSend {
            return suprsend ?: synchronized(this) {
                suprsend ?: SuprSend().also { suprsend = it }
            }
        }

        fun initCache(){
            SSInternal.suprSendData.publicApiKey = SDKPref.publicKey
            SSInternal.suprSendData.distinctId = SDKPref.distinctId
            initHostFromCache()
        }

        private fun initHostFromCache() {
            SSInternal.suprSendData.host = (SDKPref.host?.ifBlank { null }) ?: SSConstants.DEFAULT_BASE_API_URL
        }

        fun initialize(context: Context, host: String? = null) {
            SSInternal.context = context.applicationContext
            Preferences.clearLegacyStore(SSInternal.context)
            initCache()
            if (host != null) {
                SDKPref.host = host
                SSInternal.suprSendData.host = host
            }
            registerFCMToken()
        }

        private fun registerFCMToken() {
            sdkExecutorService.execute {
                if (FirebaseApp.getApps(SSInternal.context).isNotEmpty()) {
                    FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                        if (!task.isSuccessful) {
                            Logger.i(SSConstants.TAG_SUPRSEND, "Fetching FCM registration token failed")
                            return@addOnCompleteListener
                        }
                        val token = task.result
                        if (!token.isNullOrBlank()) {
                            getInstance().user.addFcmPushAsync(token)
                        }
                    }
                }
            }
        }

        fun initialize(
            context: Context,
            publicApiKey: String,
            appInfo: AppInfo? = null, // When clientInfo is null then will respect this app info, for client they are intended to use appInfo not clientInfo(its for internal use)
            clientInfo: ClientInfo? = null, // If you are passing client info then send app info here will not respect app info
            host: String? = null
        ) {
            try {
                initialize(context, host)
                if (host == null) {
                    SDKPref.host = null
                    initHostFromCache()
                }
                SSInternal.suprSendData.publicApiKey = publicApiKey
                SDKPref.publicKey = publicApiKey
                SSInternal.suprSendData.clientInfo = clientInfo ?: ClientInfo(appInfo = appInfo)
                calculateUserAgentInfo()
                // Drain any notification events queued offline; runs every 10s in the background.
                EventFlushHandler.start()
            }catch (e: Exception){
                Logger.e(SSConstants.TAG_SUPRSEND,"initialize",e)
            }
        }

        private fun calculateUserAgentInfo() {
            val info = SSInternal.suprSendData.clientInfo ?: return
            SSInternal.suprSendData.userAgent = ClientUserAgentBuilder.toUserAgentString(info)
            SSInternal.suprSendData.clientUserAgentJson = ClientUserAgentBuilder.toJson(info).toString()
        }

        fun setInboxBaseUrl(inboxBaseUrl: String) {
            SSInternal.suprSendData.inboxBaseUrl = inboxBaseUrl
        }

        fun setRefreshUserToken(refreshUserToken: RefreshUserTokenCallback?) {
            SSInternal.suprSendData.refreshUserToken = refreshUserToken
        }

        fun changeTenant(tenantId: String?) {
            if (tenantId.isNullOrBlank())
                SSInternal.suprSendData.tenantId = null
            else
                SSInternal.suprSendData.tenantId = tenantId
        }

        fun setLogger(loggerCallback: LoggerCallback) {
            SSInternal.loggerCallback = loggerCallback
        }

        fun setNotificationCallback(notificationCallbackListener: NotificationCallbackListener) {
            SSInternal.suprSendData.notificationCallbackListener = notificationCallbackListener
        }
    }

}