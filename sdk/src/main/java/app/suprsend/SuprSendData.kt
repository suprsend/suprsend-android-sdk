package app.suprsend

import app.suprsend.base.SSConstants

// @Volatile fields change at runtime and are read by SDK calls running in parallel on different threads.
internal data class SuprSendData(
    @Volatile var distinctId: String? = null,
    @Volatile var tenantId: String? = null,
    var host: String = SSConstants.DEFAULT_BASE_API_URL,

    var publicApiKey: String? = null,
    @Volatile var refreshUserToken: RefreshUserToken? = null,

    //Push notification
    var notificationCallbackListener: NotificationCallbackListener? = null,

    var clientInfo: ClientInfo? = null,

    var userAgent: String? = null,
    var clientUserAgentJson: String? = null,

    @Volatile var userToken: String? = null,

    // Push token sync, for this launch only: the key being sent right now (a second sync for it is skipped), and a key
    // whose send failed (not retried until the next launch). See SSInternal.syncPushToken.
    var pushTokenSendingKey: String? = null,
    var pushTokenFailedKey: String? = null
)