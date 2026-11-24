package app.suprsend.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.suprsend.BuildConfig
import app.suprsend.R
import app.suprsend.SuprSend
import app.suprsend.base.DeviceInfo
import app.suprsend.base.LocalStorage
import app.suprsend.base.NetworkInfo
import app.suprsend.base.SSConstants
import app.suprsend.base.UrlUtils
import app.suprsend.base.launchOnSdk
import app.suprsend.base.notificationExecutor
import app.suprsend.log.Logger
import app.suprsend.utils.mapToEnum
import app.suprsend.utils.safeBoolean
import app.suprsend.utils.safeJsonArray
import app.suprsend.utils.safeLong
import app.suprsend.utils.safeString
import app.suprsend.utils.toKotlinJsonObject
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "notification"

object SSNotificationHelper {

    private const val BIG_PICTURE_MAX_DIMENSION = 1440
    private const val LARGE_ICON_MAX_DIMENSION = 256

    // PendingIntents to the same component with the same request code share extras (FLAG_UPDATE_CURRENT), so every
    // one gets its own code. Seeded from the clock so codes don't repeat those of notifications from a previous process.
    private val requestCodes = AtomicInteger((System.currentTimeMillis() and 0x7FFFFFFF).toInt())

    private fun nextRequestCode(): Int = requestCodes.incrementAndGet()

    /**
     * Push work runs on a background thread, where an uncaught throwable kills the host app. Only SuprSend payloads
     * are parsed here. Logging is guarded too, since it calls the app's LoggerCallback.
     */
    private inline fun runGuarded(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            runCatching { Logger.e(TAG, name, t) }
        }
    }

    fun showSSNotification(context: Context, notificationPayloadJson: String?, pushData: Map<String, String>? = null) {
        try {
            if (notificationPayloadJson.isNullOrBlank())
                return
            notificationExecutor.execute {
                runGuarded("showSSNotification") {
                    showRawNotification(
                        context = context.applicationContext,
                        rawNotification = notificationPayloadJson.getRawNotification(),
                        pushData = pushData
                    )
                }
            }
        } catch (e: Exception) {
            Logger.e(TAG, "Message data payload exception ", e)
        }
    }

    fun showFCMNotification(context: Context, remoteMessage: RemoteMessage) {
        try {
            SuprSend.initialize(context = context)
            Logger.i(TAG, "showFCMNotification")
            notificationExecutor.execute {
                runGuarded("showFCMNotification") {
                    Logger.i(TAG, "Message Id : ${remoteMessage.messageId}")
                    if (remoteMessage.isSuprSendRemoteMessage()) {
                        showRawNotification(
                            context = context.applicationContext,
                            rawNotification = remoteMessage.getRawNotification(),
                            pushVendor = SSConstants.PUSH_VENDOR_FCM,
                            pushData = remoteMessage.getCustomPushData()
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Logger.e(TAG, "Message data payload exception ", e)
        }
    }

    private fun showRawNotification(
        context: Context,
        rawNotification: RawNotification,
        pushVendor: String? = null,
        pushData: Map<String, String>? = null
    ) {
        try {
            Logger.v(TAG, "showRawNotification $rawNotification")

            // Duplicate guard: a notification group is rendered once, even if its push arrives again.
            val showNotificationId = String.format(SSConstants.CONFIG_NOTIFICATION_GROUP_SHOWN, rawNotification.notificationGroupId)
            val isShown = LocalStorage.getValue(showNotificationId)?.toBoolean()
            Logger.i(TAG, "Notification isShown : ${rawNotification.notificationGroupId} $isShown")
            LocalStorage.setValue(showNotificationId, "true")

            val areNotificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            val isChannelEnabled = rawNotification.channelId
                ?.let { channelId ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        notificationManager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
                    } else {
                        true
                    }
                } ?: true

            if (!isChannelEnabled) {
                Logger.e(TAG, "User has disabled the channel ${rawNotification.channelId}")
            }

            val deliveredProperties = JSONObject().apply {
                put("id", rawNotification.id)
                if (pushVendor != null) {
                    put(SSConstants.PUSH_VENDOR, pushVendor)
                    put(SSConstants.ID_PROVIDER, pushVendor)
                }
                put("are_notifications_enabled", areNotificationsEnabled)
                put("has_channel_support", Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                put("channel_id", rawNotification.channelId)
                put("is_channel_enabled", isChannelEnabled)
                put("is_silent_push", rawNotification.silentPush)
            }
            launchOnSdk("notificationDelivered") {
                SuprSend.getInstance().track(SSConstants.S_EVENT_NOTIFICATION_DELIVERED, deliveredProperties)
            }

            if (rawNotification.silentPush) {
                Logger.i(TAG, "This is silent push ignored ui rendering")
                return
            }

            if (isShown == true)
                return

            if (!areNotificationsEnabled) {
                Logger.e(TAG, "Notifications are disabled please request the Manifest.permission.POST_NOTIFICATIONS permission")
                return
            }
            showNotificationInternal(context, rawNotification.getNotificationVo(), pushData)
        } catch (e: Exception) {
            Logger.e(TAG, "showRawNotification", e)
        }
    }

    private fun showNotificationInternal(
        context: Context,
        notificationVo: NotificationVo,
        pushData: Map<String, String>? = null
    ) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        setChannel(context = context, notificationManager = notificationManager, notificationChannelVo = notificationVo.notificationChannelVo)

        val notificationBuilder = NotificationCompat.Builder(context, notificationVo.notificationChannelVo.id)
        setBasicVo(context = context, notificationBuilder = notificationBuilder, notificationVo = notificationVo, pushData = pushData)
        setStyle(builder = notificationBuilder, notificationVo = notificationVo)
        setNotificationAction(context = context, notificationBuilder = notificationBuilder, notificationVo = notificationVo, pushData = pushData)

        notificationVo.notificationBasicVo.group?.let {
            val notificationBasicVo = notificationVo.notificationBasicVo
            val smallIcon = context.getDrawableIdFromName(notificationBasicVo.smallIconDrawableName) ?: R.drawable.ic_notification
            val groupNotification = NotificationCompat
                .Builder(context, notificationVo.notificationChannelVo.id)
                .setGroup(notificationBasicVo.group)
                .setSmallIcon(smallIcon)
                .setAutoCancel(true)
                .setGroupSummary(true)

            notificationBasicVo.groupSubText?.let { subText ->
                groupNotification.setSubText(subText)
            }

            notificationBasicVo.groupShowWhenTimeStamp?.let { showWhenTimeStamp ->
                groupNotification.setShowWhen(showWhenTimeStamp)
            }

            notificationBasicVo.groupWhenTimeStamp?.let { whenTimeStamp ->
                groupNotification.setWhen(whenTimeStamp)
            }
            notificationManager.notify(notificationBasicVo.group.hashCode(), groupNotification.build())
        }
        notificationManager.notify(notificationVo.id.hashCode(), notificationBuilder.build())
    }

    private fun setNotificationAction(
        context: Context,
        notificationBuilder: NotificationCompat.Builder,
        notificationVo: NotificationVo,
        pushData: Map<String, String>? = null
    ) {
        try {
            notificationVo.actions?.forEach { notificationActionVo ->
                val actionIcon = context.getDrawableIdFromName(notificationActionVo.iconDrawableName) ?: 0
                val actionIntent = NotificationRedirectionActivity.getIntent(context, notificationActionVo, pushData)
                actionIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                notificationBuilder.addAction(
                    actionIcon,
                    notificationActionVo.title,
                    PendingIntent.getActivity(
                        context,
                        nextRequestCode(),
                        actionIntent,
                        getPendingIntentFlag()
                    )
                )
            }
        } catch (e: Exception) {
            Logger.e(TAG, "setNotificationAction", e)
        }
    }

    private fun setBasicVo(
        context: Context,
        notificationBuilder: NotificationCompat.Builder,
        notificationVo: NotificationVo,
        pushData: Map<String, String>? = null
    ) {
        val notificationBasicVo = notificationVo.notificationBasicVo

        notificationBuilder.setChannelId(notificationVo.notificationChannelVo.id)

        notificationBuilder.priority = when (notificationBasicVo.priority) {
            NotificationPriority.HIGH -> NotificationCompat.PRIORITY_HIGH
            NotificationPriority.LOW -> NotificationCompat.PRIORITY_LOW
            NotificationPriority.MAX -> NotificationCompat.PRIORITY_MAX
            NotificationPriority.MIN -> NotificationCompat.PRIORITY_MIN
            NotificationPriority.DEFAULT -> NotificationCompat.PRIORITY_DEFAULT
        }

        notificationBuilder.setContentTitle(notificationBasicVo.contentTitle)
        notificationBuilder.setContentText(notificationBasicVo.contentText)
        notificationBuilder.setTicker(notificationBasicVo.tickerText)

        if (notificationVo.bigPictureVo == null) {
            notificationBasicVo.largeIconUrl?.let { largeIconUrl ->
                if (largeIconUrl.isNotBlank())
                    notificationBuilder.setLargeIcon(loadLargeIcon(largeIconUrl))
            }
        }

        notificationBasicVo.sound?.let { sound ->
            sound.createRawSoundUri(context)?.let { soundUri ->
                notificationBuilder.setSound(soundUri)
            }
        }

        notificationBasicVo.color?.let { stringColorCode ->
            if (stringColorCode.isNotBlank())
                notificationBuilder.color = Color.parseColor(stringColorCode)
        }

        val smallIcon = context
            .getDrawableIdFromName(notificationBasicVo.smallIconDrawableName)
            ?: context.getDrawableIdFromName("ic_suprsend_app_icon")
            ?: R.drawable.ic_notification

        notificationBuilder.setSmallIcon(smallIcon)

        notificationBasicVo.subText?.let { subText ->
            notificationBuilder.setSubText(subText)
        }

        notificationBasicVo.showWhenTimeStamp?.let { showWhenTimeStamp ->
            notificationBuilder.setShowWhen(showWhenTimeStamp)
        }

        notificationBasicVo.whenTimeStamp?.let { whenTimeStamp ->
            notificationBuilder.setWhen(whenTimeStamp)
        }

        notificationBasicVo.timeoutAfter?.let { timeoutAfter ->
            notificationBuilder.setTimeoutAfter(timeoutAfter)
        }

        notificationBasicVo.autoCancel?.let { autoCancel ->
            notificationBuilder.setAutoCancel(autoCancel)
        }

        notificationBasicVo.onGoing?.let { onGoing ->
            notificationBuilder.setOngoing(onGoing)
        }

        val notificationDeleteIntent = SSNotificationDismissBroadcastReceiver.notificationDismissIntent(context, NotificationDismissVo(notificationId = notificationVo.id))
        notificationDeleteIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        val notificationDeletePI = PendingIntent.getBroadcast(context, nextRequestCode(), notificationDeleteIntent, getPendingIntentFlag())
        notificationBuilder.setDeleteIntent(notificationDeletePI)

        notificationBasicVo.category?.let { category ->
            notificationBuilder.setCategory(category)
        }

        notificationBasicVo.group?.let { group ->
            notificationBuilder.setGroup(group)
        }

        notificationBasicVo.sortKey?.let { sortKey ->
            notificationBuilder.setSortKey(sortKey)
        }

        notificationBasicVo.localOnly?.let { localOnly ->
            notificationBuilder.setLocalOnly(localOnly)
        }

        try {
            val notificationActionVo = notificationVo.getNotificationBodyActionVo()
            val contentIntent = NotificationRedirectionActivity.getIntent(context, notificationActionVo, pushData)
            contentIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            val contentPI = PendingIntent.getActivity(context, nextRequestCode(), contentIntent, getPendingIntentFlag())
            notificationBuilder.setContentIntent(contentPI)
        } catch (e: Exception) {
            Logger.e(TAG, "setBasicVo", e)
        }
    }

    private fun getPendingIntentFlag(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_UPDATE_CURRENT
    }

    private fun setChannel(context: Context, notificationManager: NotificationManager, notificationChannelVo: NotificationChannelVo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        notificationManager.getNotificationChannel(notificationChannelVo.id)?.run {
            name = notificationChannelVo.name
            description = notificationChannelVo.description
            notificationManager.createNotificationChannel(this)
            return
        }

        val importance = when (notificationChannelVo.channelImportance) {
            NotificationChannelImportance.HIGH -> NotificationManager.IMPORTANCE_HIGH
            NotificationChannelImportance.LOW -> NotificationManager.IMPORTANCE_LOW
            NotificationChannelImportance.MAX -> NotificationManager.IMPORTANCE_MAX
            NotificationChannelImportance.MIN -> NotificationManager.IMPORTANCE_MIN
            NotificationChannelImportance.DEFAULT -> NotificationManager.IMPORTANCE_DEFAULT
        }

        val notificationChannel = NotificationChannel(notificationChannelVo.id, notificationChannelVo.name, importance).apply {
            description = notificationChannelVo.description
            lockscreenVisibility = when (notificationChannelVo.channelLockScreenVisibility) {
                NotificationChannelVisibility.PUBLIC -> Notification.VISIBILITY_PUBLIC
                NotificationChannelVisibility.PRIVATE -> Notification.VISIBILITY_PRIVATE
                NotificationChannelVisibility.SECRET -> Notification.VISIBILITY_SECRET
            }
            setShowBadge(notificationChannelVo.showBadge)
            notificationChannelVo.channelSound.createRawSoundUri(context = context)?.let { channelSoundUri ->
                setSound(channelSoundUri, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            }
        }
        notificationManager.createNotificationChannel(notificationChannel)
    }

    private fun setStyle(builder: NotificationCompat.Builder, notificationVo: NotificationVo) {
        handleBigTextVo(notificationVo, builder)
        handleBigPictureVo(notificationVo, builder)
    }

    private fun handleBigPictureVo(notificationVo: NotificationVo, builder: NotificationCompat.Builder) {
        val bigPictureVo = notificationVo.bigPictureVo ?: return
        val bigPictureStyle = NotificationCompat.BigPictureStyle()

        bigPictureVo.bigContentTitle?.let { bigContentTitle ->
            bigPictureStyle.setBigContentTitle(bigContentTitle)
        }

        bigPictureVo.summaryText?.let { summaryText ->
            bigPictureStyle.setSummaryText(summaryText)
        }

        bigPictureVo.bigPictureUrl?.let { bigPictureUrl ->
            bigPictureStyle
                .bigPicture(
                    BitmapHelper
                        .getBitmapFromUrl(
                            UrlUtils
                                .createNotificationBannerImage(
                                    bigPictureUrl,
                                    DeviceInfo.getDeviceWidthPixel(),
                                    UrlUtils.calculateQuality(NetworkInfo.getNetworkType())
                                ),
                            BIG_PICTURE_MAX_DIMENSION
                        )
                )
        }

        bigPictureVo.largeIconUrl?.let { largeIconUrl ->
            bigPictureStyle.bigLargeIcon(loadLargeIcon(largeIconUrl))
        }

        builder.setStyle(bigPictureStyle)
    }

    private fun handleBigTextVo(notificationVo: NotificationVo, builder: NotificationCompat.Builder) {
        val bigTextVo = notificationVo.bigTextVo ?: return

        val bigTextStyle = NotificationCompat.BigTextStyle()

        bigTextVo.bigContentTitle?.let { bigContentTitle ->
            bigTextStyle.setBigContentTitle(bigContentTitle)
        }

        bigTextVo.summaryText?.let { summaryText ->
            bigTextStyle.setSummaryText(summaryText)
        }

        bigTextVo.bigText?.let { bigText ->
            bigTextStyle.bigText(bigText)
        }

        builder.setStyle(bigTextStyle)
    }

    private fun loadLargeIcon(url: String): Bitmap? =
        BitmapHelper.getBitmapFromUrl(
            UrlUtils.createNotificationLogoImage(url, 200, UrlUtils.calculateQuality(NetworkInfo.getNetworkType())),
            LARGE_ICON_MAX_DIMENSION
        )
}

private fun Context.getDrawableIdFromName(drawableName: String?): Int? {
    return getIdentifierIdFromName(drawableName, "drawable")
}

private fun Context.getIdentifierIdFromName(resourceName: String?, defType: String): Int? {
    resourceName ?: return null
    return try {
        resources.getIdentifier(resourceName, defType, packageName).takeIf { it != 0 }
    } catch (e: Exception) {
        Logger.e("utils", "$defType $resourceName not found")
        null
    }
}

fun RemoteMessage.isSuprSendRemoteMessage(): Boolean {
    return data.containsKey(SSConstants.NOTIFICATION_PAYLOAD)
}

fun RemoteMessage.getCustomPushData(): Map<String, String> {
    return data.filterKeys { it != SSConstants.NOTIFICATION_PAYLOAD }
}

fun RemoteMessage.getRawNotification(): RawNotification {
    val notificationPayload = (data[SSConstants.NOTIFICATION_PAYLOAD] ?: "")
    return notificationPayload.getRawNotification()
}

private fun String.getRawNotification(): RawNotification {
    val notificationPayloadJO = toKotlinJsonObject()

    if (BuildConfig.DEBUG) {
        Logger.v(TAG, "Payload : $this")
    }

    val id = notificationPayloadJO.safeString("id") ?: ""

    return RawNotification(
        id = id,
        notificationGroupId = notificationPayloadJO.safeString("notificationGroupId") ?: id,
        silentPush = notificationPayloadJO.safeBoolean("silentPush") ?: false,
        channelId = notificationPayloadJO.safeString("channelId"),
        channelName = notificationPayloadJO.safeString("channelName"),
        channelDescription = notificationPayloadJO.safeString("channelDescription"),
        channelShowBadge = notificationPayloadJO.safeBoolean("channelShowBadge"),
        channelLockScreenVisibility = notificationPayloadJO.safeString("channelLockScreenVisibility").mapToEnum<NotificationChannelVisibility>(),
        channelImportance = notificationPayloadJO.safeString("channelImportance").mapToEnum<NotificationChannelImportance>(),
        channelSound = notificationPayloadJO.safeString("channelSound"),

        priority = notificationPayloadJO.safeString("priority").mapToEnum<NotificationPriority>(),

        smallIconDrawableName = notificationPayloadJO.safeString("smallIconIdentifierName"),
        color = notificationPayloadJO.safeString("color"),
        notificationTitle = notificationPayloadJO.safeString("notificationTitle"),
        subText = notificationPayloadJO.safeString("subText"),
        shortDescription = notificationPayloadJO.safeString("shortDescription"),
        longDescription = notificationPayloadJO.safeString("longDescription"),
        tickerText = notificationPayloadJO.safeString("tickerText"),
        iconUrl = notificationPayloadJO.safeString("iconUrl"),
        imageUrl = notificationPayloadJO.safeString("imageUrl"),
        deeplink = notificationPayloadJO.safeString("deeplink"),
        sound = notificationPayloadJO.safeString("sound"),

        category = notificationPayloadJO.safeString("category"),

        group = notificationPayloadJO.safeString("group"),
        groupSubText = notificationPayloadJO.safeString("groupSubText"),
        groupShowWhenTimeStamp = notificationPayloadJO.safeBoolean("groupShowWhenTimeStamp"),
        groupWhenTimeStamp = notificationPayloadJO.safeLong("groupWhenTimeStamp"),
        sortKey = notificationPayloadJO.safeString("sortKey"),

        onGoing = notificationPayloadJO.safeBoolean("onGoing"),
        autoCancel = notificationPayloadJO.safeBoolean("autoCancel"),

        timeoutAfter = notificationPayloadJO.safeLong("timeoutAfter"),

        showWhenTimeStamp = notificationPayloadJO.safeBoolean("showWhenTimeStamp"),
        whenTimeStamp = notificationPayloadJO.safeLong("whenTimeStamp"),

        localOnly = notificationPayloadJO.safeBoolean("localOnly"),

        actions = getActions(notificationPayloadJO)
    )
}

private fun getActions(notificationPayloadJO: JSONObject): List<NotificationActionVo>? {
    val actions = notificationPayloadJO.safeJsonArray("actions") ?: return null
    return (0 until actions.length()).map { i ->
        val actionObj = actions.getJSONObject(i)
        NotificationActionVo(
            id = actionObj.safeString("id"),
            title = actionObj.safeString("title"),
            link = actionObj.safeString("link"),
            iconDrawableName = actionObj.safeString("iconIdentifierName"),
            notificationId = actionObj.safeString("notificationId"),
            notificationActionType = actionObj.safeString("notificationActionType").mapToEnum<NotificationActionType>()
        )
    }
}

private fun String?.createRawSoundUri(context: Context): Uri? {
    val fileName = this ?: return null
    if (fileName.isBlank()) {
        return null
    }
    val soundFile = fileName.substringBeforeLast(".")
    context.getIdentifierIdFromName(soundFile, "raw") ?: return null
    return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.packageName + "/raw/" + soundFile)
}
