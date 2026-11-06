package app.suprsend.android

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.multidex.MultiDex
import app.suprsend.AppInfo
import app.suprsend.NotificationCallbackListener
import app.suprsend.SuprSend
import app.suprsend.log.LogLevel
import app.suprsend.notification.NotificationActionVo

/** Swift example's AppDelegate: configure the SDK once at launch. A stored user is identified by [MainActivity]. */
class ExampleApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        MultiDex.install(this) // minSdk 19
    }

    override fun onCreate() {
        super.onCreate()
        SuprSend.initialize(
            context = this,
            publicApiKey = SuprSendConstants.publicKey,
            appInfo = AppInfo(name = "Android example app", version = BuildConfig.VERSION_NAME),
            host = SuprSendConstants.host
        )
        SuprSend.getInstance().setLogLevel(LogLevel.VERBOSE)

        SuprSend.setNotificationCallback(object : NotificationCallbackListener {
            override fun onPushPayloadReceived(context: Context, data: Map<String, String>) {
                Log.i(SuprSendConstants.TAG, "Push received: $data")
            }

            override fun onNotificationClicked(notificationActionVo: NotificationActionVo, data: Map<String, String>) {
                // Links (e.g. suprsendandroidexample://preferences) are opened by the SDK and routed by MainActivity.
                Log.i(SuprSendConstants.TAG, "Push tapped: link=${notificationActionVo.link} data=$data")
            }
        })
    }
}
