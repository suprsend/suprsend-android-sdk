# Push notifications (FCM)

Step-by-step guide to integrate FCM push notifications into your Android app using SuprSend.

### Pre-Requisites

- Integration of the [Android SDK](../README.md)

## Integration Steps

### 1. Create Firebase project in firebase console

To start sending notifications from FCM, you'll have to first create a firebase project. Create firebase project and application in [firebase console](https://firebase.google.com/) with your application's package name, which you can find in your app's `build.gradle` (`applicationId`) or `AndroidManifest.xml`.

### 2. Add FCM as a vendor in SuprSend

SuprSend sends pushes through your Firebase project, so it needs that project's service account key:

1. In the Firebase console, open **Project settings → Service accounts** and generate a new private key. This downloads a service account JSON file.
2. On the SuprSend dashboard, open **Vendors → Android Push → FCM** and add the service account JSON file.

Refer to the [Firebase FCM vendor guide](https://docs.suprsend.com/docs/firebase-fcm-androidpush) for details.

### 3. Add google-services.json

In the Firebase console, download **google-services.json** for your Android app and add it to your app module's folder (`android/app`). This is the app's Firebase configuration, not the service account file from step 2.

  <img src="https://mintcdn.com/suprsend/jhGzZpggWCp1KSgu/images/docs/e2d76a2-Group_6.png?w=1650&fit=max&auto=format&n=jhGzZpggWCp1KSgu&q=85&s=b4b557c2d369b0f39fc0c684e6da773d" alt="Adding google-services.json to the android/app folder" />

### 4. Add Firebase dependencies and plugins

Add below dependency inside project's `build.gradle` inside dependencies

```groovy
dependencies {
    ...
    classpath 'com.google.gms:google-services:4.3.10' // or latest version
}
```

Add below plugin inside app's `build.gradle`

```groovy
apply plugin: 'com.google.gms.google-services'
```

The SDK already depends on `firebase-messaging` 23.0.6. If your app writes its own `FirebaseMessagingService` (step 5, second option), add the dependency to your app as well, at 23.0.6 or later:

```groovy
implementation("com.google.firebase:firebase-messaging:23.0.6") // or later
```

### 5. Implement push

Push can be implemented in two ways:

#### - Token generation and notifications handled by the SDK (Recommended)

Use this option if all of your Android push notifications are sent through SuprSend. Register the SDK's service in your app's manifest and everything else is ready: the SDK fetches the FCM token on `initialize`, registers it at `identify`, picks up token rotations, renders SuprSend notifications and tracks their delivery, clicks and dismissals.

```xml
<uses-permission android:name="android.permission.INTERNET" />
<!-- If you target API 33 (Android 13) or higher you also need POST_NOTIFICATIONS -->
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

<service
    android:name="app.suprsend.fcm.SSFirebaseMessagingService"
    android:enabled="true"
    android:exported="false">
    <intent-filter>
        <action android:name="com.google.firebase.MESSAGING_EVENT" />
    </intent-filter>
</service>
```

#### - Token generation and notifications handled by your application

Use this approach when your app must own **FCM token registration** and **notification rendering**. For example, you use several push providers, or you mix SuprSend campaigns with your own push types or silent/data messages.

Firebase allows only **one** `FirebaseMessagingService` per app. Register **your** service in the manifest and **do not** declare `SSFirebaseMessagingService`.

1.  Declare your `FirebaseMessagingService` in `AndroidManifest.xml`.
2.  In `onNewToken`, forward token rotations to SuprSend. Initial registration is handled by `SuprSend.initialize()` and `identify()`, so no `FirebaseMessaging.getInstance().token` setup is required.
3.  In `onMessageReceived`, branch on payload type: SuprSend vs everything else. Call `SSNotificationHelper.showFCMNotification(...)` for SuprSend payloads. It sets up the SDK's context for you.

```xml
<uses-permission android:name="android.permission.INTERNET" />
<!-- If you target API 33 (Android 13) or higher you also need POST_NOTIFICATIONS -->
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<service
    android:name=".fcm.AppFirebaseMessagingService"
    android:exported="false">
    <intent-filter>
        <action android:name="com.google.firebase.MESSAGING_EVENT" />
    </intent-filter>
</service>
```

```kotlin
// AppFirebaseMessagingService.kt
import app.suprsend.SuprSend
import app.suprsend.base.ResponseCallback
import app.suprsend.notification.SSNotificationHelper
import app.suprsend.notification.getCustomPushData
import app.suprsend.notification.isSuprSendRemoteMessage
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AppFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        // Adds the new token to the signed-in user; it only sends the request. The SDK fetches this device's current
        // token itself on every initialize() and uses that one for identify, changeTenant and logout.
        SuprSend.shared.user.addFcmPush(token, ResponseCallback { })
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        if (remoteMessage.isSuprSendRemoteMessage()) {
            // SuprSend campaign: the SDK renders it (channels, grouping, images, buttons, deep links)
            // and tracks delivery, clicks and dismissals.
            SSNotificationHelper.showFCMNotification(applicationContext, remoteMessage)

            // Optional: read extra data keys from your SuprSend template.
            val customData = remoteMessage.getCustomPushData()
        } else {
            // Non-SuprSend push: build your own notification or handle data-only payloads.
            val title = remoteMessage.notification?.title ?: remoteMessage.data["title"]
            val body = remoteMessage.notification?.body ?: remoteMessage.data["body"]
            // showYourNotification(title, body, remoteMessage.data)
        }
    }
}
```

With your own service, `onPushPayloadReceived` (see [Notification callbacks](#notification-callbacks)) isn't called: your `onMessageReceived` gets every message instead.

### 6. Ask for notification permission (Android 13, API 33)

From Android 13, apps need the user's permission to show notifications. Without it, the SDK still tracks a SuprSend push as delivered, but doesn't show it.

```kotlin
// YourActivity.kt
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class YourActivity : AppCompatActivity() {

    private val activityResultLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
            if (!isGranted) {
                // Explain why notification permission matters, then open app settings if denied.
                AlertDialog.Builder(this)
                    .setView(R.layout.notification_permission_desc)
                    .setTitle(getString(R.string.app_name))
                    .setPositiveButton("Proceed") { _, _ ->
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            data = Uri.fromParts("package", packageName, null)
                        }
                        startActivity(intent)
                    }
                    .setNegativeButton("Deny") { _, _ -> }
                    .show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activityResultLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

}
```

If the androidx dependency is not present then you will have to add the below dependency in your app dependencies

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("androidx.appcompat:appcompat:1.3.1")
}
```

## Other available methods

### Notification callbacks

Listen for pushes and notification taps, for example to log them or to route the user yourself. Set the listener in `Application.onCreate`, after `initialize`.

```kotlin
SuprSend.setNotificationCallback(object : NotificationCallbackListener {
    override fun onPushPayloadReceived(context: Context, data: Map<String, String>) {
        // Every FCM message received by SSFirebaseMessagingService, SuprSend or not
    }

    override fun onNotificationClicked(notificationActionVo: NotificationActionVo, data: Map<String, String>) {
        // The user tapped a SuprSend notification's body or one of its buttons
    }
})
```

```java
// Java
SuprSend.Companion.setNotificationCallback(new NotificationCallbackListener() {
    @Override
    public void onPushPayloadReceived(@NonNull Context context, @NonNull Map<String, String> data) { }

    @Override
    public void onNotificationClicked(@NonNull NotificationActionVo notificationActionVo, @NonNull Map<String, String> data) { }
});
```

| Callback                | When it's called                                                                                                                                                                                                                                                                                |
| :---------------------- | :---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `onPushPayloadReceived` | For every FCM message `SSFirebaseMessagingService` receives, SuprSend or not, with the message's `data`. Not called when your app uses its own service.                                                                                                                                         |
| `onNotificationClicked` | When the user taps a SuprSend notification's body or one of its buttons, before the SDK opens the link. `notificationActionVo` has the `link`, the button `id` and `title`, and `notificationActionType` (`BODY` or `BUTTON`); `data` has the template's extra data keys. Optional to override. |

### Clicks and deep links

When the user taps a SuprSend notification, the SDK tracks the click and then opens the body's or button's `link` with an `ACTION_VIEW` intent. If there's no link, it opens your app's launcher activity. To handle a link inside your app, declare an intent filter for its scheme, for example:

```xml
<activity android:name=".MainActivity" android:exported="true">
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="yourapp" />
    </intent-filter>
</activity>
```

The [example app](../app/README.md) routes `suprsendandroidexample://home` and `suprsendandroidexample://preferences` this way.

### Tracked notification events

For SuprSend notifications the SDK renders, either through `SSFirebaseMessagingService` or `SSNotificationHelper.showFCMNotification`, it sends these events itself. You don't need to call anything:

| Event                     | Sent when                                        |
| :------------------------ | :----------------------------------------------- |
| `$notification_delivered` | A SuprSend push arrives, including silent pushes |
| `$notification_clicked`   | The user taps the notification body or a button  |
| `$notification_dismiss`   | The user swipes the notification away            |

Call `SuprSend.shared.notificationClicked(notificationActionVo)` only if your app builds the notification for a SuprSend payload itself instead of using `showFCMNotification`. For notifications the SDK shows, it would count the click twice.

### Notification icon

The SDK picks the notification's small icon in this order:

1. The drawable named in the push payload (`smallIconIdentifierName`), if your app has it.
2. A drawable in your app named `ic_suprsend_app_icon`.
3. The SDK's default icon.

Add a monochrome `ic_suprsend_app_icon` drawable to your app (for example `res/drawable/ic_suprsend_app_icon.xml`) so SuprSend notifications show your app's icon.

### Get the device's FCM token

```kotlin
val token: String? = SuprSend.shared.getFcmToken()
```

Returns this device's FCM token as the SDK saved it: fetched on `initialize` and updated by `SSFirebaseMessagingService` when FCM rotates it. It's the token `identify`, `changeTenant` and `reset(true)` add and remove for the user. Null before `initialize`, before Firebase returns the first token on a fresh install, and without Firebase. With your own service, a rotated token is saved here only on the next `initialize`. Reading it sends nothing and is safe on the main thread.

### Reference

| Step                          | API                                                                | Description                                                                                                                                       |
| :---------------------------- | :----------------------------------------------------------------- | :------------------------------------------------------------------------------------------------------------------------------------------------ |
| Detect SuprSend payload       | `remoteMessage.isSuprSendRemoteMessage()`                          | Checks for `supr_send_n_pl` in `RemoteMessage.data`                                                                                               |
| Render SuprSend UI            | `SSNotificationHelper.showFCMNotification(context, remoteMessage)` | Sets up the SDK's context if needed, renders the notification and tracks it; no-op if the message is not a SuprSend payload                       |
| Read template data            | `remoteMessage.getCustomPushData()`                                | The message's `data` without `supr_send_n_pl`: the extra data keys of your SuprSend template                                                      |
| Register FCM token (rotation) | `user.addFcmPush(token, callback)` in `onNewToken`                 | Sends the token for the signed-in user. The device token is fetched by the SDK on `initialize()`                                                  |
| Read the device's FCM token   | `SuprSend.shared.getFcmToken()`                                    | The token the SDK saved on `initialize()`; with your own service, rotations are saved on the next `initialize()`. Null until Firebase returns one |
| Listen to pushes and taps     | `SuprSend.setNotificationCallback(listener)`                       | See [Notification callbacks](#notification-callbacks)                                                                                             |
| Unsubscribe this device       | `SuprSend.shared.reset(unSubscribeNotification = true)`            | On logout: removes this device's token from the user, then clears the session                                                                     |
