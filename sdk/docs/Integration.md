# Integration

## Requirements

| Item                     | Version           |
| ------------------------ | ----------------- |
| Min SDK                  | 19                |
| Target / Compile SDK     | 33                |
| Kotlin                   | 1.3.72+           |
| JVM target               | 1.8               |
| Firebase Cloud Messaging | Required for push |

**Package:** `app.suprsend`  
**Maven coordinates:** `com.suprsend:native:<version>` (latest version: `2.0.3`)

## Installation

Add the SuprSend SDK artifact to your app `build.gradle` or `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.suprsend:native:X.X.X")
}
```

## Integration

### 1. Initialize SDK

Call `SuprSend.initialize()` in your `Application.onCreate()`. It must run before `identify`: called earlier, `identify`
returns a `VALIDATION_ERROR` ("SuprSend isn't initialized. Call SuprSend.initialize before identify") and changes nothing.

```kotlin
import app.suprsend.SuprSend

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        SuprSend.initialize(
            context = this,
            publicApiKey = "YOUR_PUBLIC_API_KEY"
        )
    }
}
```

| Params         | Description                                                                                                                    |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| context\*      | Application `Context`. SDK stores `applicationContext`.                                                                        |
| publicApiKey\* | This is public Key used to authenticate API calls to SuprSend. Get it in SuprSend dashboard **ApiKeys -> Public Keys** section |

### 2.Authenticate User

Authenticate the user so that everything after it is done for that user. Call it after login **and on every app launch**. Like the web and Swift SDKs, the SDK doesn't restore the user on launch; until `identify` runs, other calls return errors. Pass the tenant here too, so the push token is registered for the right tenant.

When the same user identifies again (on a relaunch, or logging in again after logout), no `$identify` request is sent. The device's push token is sent only if the server doesn't have it yet for that user and tenant.

Where to call it:

- **After login**: wait for the result before opening the logged-in screens, and show the error if it fails.
- **On every app launch**: in `Application.onCreate`, after `initialize`, for a user your app has saved. Start it in a coroutine and don't wait for it there, so no screen is blocked. `Application.onCreate` runs for every process, including when Android restores a screen after killing the app in the background; identifying only in a launcher activity misses that case. Calls that need the user should wait for this identify first (for example a shared `Deferred`).
- Keep these calls, and `reset`, in one app-wide object rather than in activities, so a rotation can't cancel them halfway. The example app's `SuprSendSession` shows this.

As in the web and Swift SDKs:

- Identifying the user who is already signed in sends nothing. A different `userToken` replaces the token (leaving it out clears it), and a passed `refreshUserToken` replaces the callback.
- To switch users, call `reset` first; identifying another user while one is signed in returns an error and changes nothing.
- The user is set before the `$identify` request is sent, so calls made meanwhile go out for that user. If the request fails, the session is reset (token and tenant cleared) and you call `identify` again.

```kotlin
// suspend form, safe to call from the main thread
val response = SuprSend.getInstance().identify(
    distinctId = "YOUR_USER_ID",
    options = SuprSend.IdentifyOptions(
        userToken = userTokenData,   // when enhanced security mode is on
        tenantId = "YOUR_TENANT_ID", // only in multi-tenant workspaces
        // suspend: call your backend directly; return null if there's no new token
        refreshUserToken = { oldUserToken, tokenPayload -> yourBackend.getSubscriberJwt("YOUR_USER_ID") }
    )
)

// callback form; the callback runs on the main thread
SuprSend.getInstance().identify("YOUR_USER_ID", options, ResponseCallback { response -> })
```

```java
// Java: always call complete, with null if there's no new token; requests that need the token wait until you do.
RefreshUserTokenCallback refresher = (oldUserToken, tokenPayload, completion) ->
        yourBackend.getSubscriberJwt("YOUR_USER_ID", completion::complete);
SuprSend.Companion.getInstance().identify("YOUR_USER_ID",
        new SuprSend.IdentifyOptions(userTokenData, "YOUR_TENANT_ID", refresher), response -> { });
```

| Properties       | Description                                                                                                                                                                                                                               |
| ---------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| distinctId\*     | Unique identifier to identify a user across platform.                                                                                                                                                                                     |
| userToken        | Mandatory when enhanced security mode is on. This is ES256 JWT token generated in your server-side. Refer [docs](https://docs.suprsend.com/docs/client-authentication#enhanced-security-mode-with-signed-user-token) to create userToken. |
| tenantId         | Needed only when your workspace has multiple tenants/brands. Scopes the identified users activity to that tenant. Its value must match `scope.tenant_id` in the `userToken` payload, else it raises a scoping error.                      |
| refreshUserToken | Called by the SDK before a request when the userToken expires within 30 s (as in the web and Swift SDKs), with the old token and its decoded payload (`exp`, `sub`, tenant scope, …). Return the new token, or null if there isn't one; on null, blank or an exception the request is still sent with the current token. Overlapping requests share one call. Kotlin: a `suspend` lambda. Java: a `RefreshUserTokenCallback`. A new session replaces it, and identifying without one clears it. |

#### 2.1 Check if user is authenticated

Returns true once `identify` has succeeded in this launch (the SDK doesn't restore the user on launch). To also require a userToken, pass `checkUserToken = true`.

```kotlin
SuprSend.getInstance().isIdentified(checkUserToken = true)
```

### 3. Reset user

This will remove user data from SuprSend instance. This is usually called on logout action.

```kotlin
// suspend form
SuprSend.getInstance().reset(unSubscribeNotification = true)

// callback form
SuprSend.getInstance().reset(true, ResponseCallback { response -> })
```

| Params                  | Description                                                            |
| ----------------------- | ---------------------------------------------------------------------- |
| unSubscribeNotification | When `true`, removes the device FCM token from the subscriber profile. |

## Change active tenant

Switch the active tenant of the identified user. Later events and preference calls use the new tenant.

```kotlin
// the push token stays where it is
SuprSend.changeTenant("YOUR_TENANT_ID")

// also decide what happens to this device's push token (suspend form; a callback form takes a ResponseCallback)
val response = SuprSend.changeTenant("YOUR_TENANT_ID", PushTokenAction.MOVE)
```

| PushTokenAction | What happens to this device's push token                         |
| --------------- | ---------------------------------------------------------------- |
| `NONE`          | Stays attached to the current tenant (same as `changeTenant(id)`) |
| `COPY`          | Also attached to the new tenant; stays on the current one         |
| `MOVE`          | Detached from the current tenant, then attached to the new one    |

If attaching to the new tenant fails, the previous tenant is restored (`MOVE` re-attaches the token to it) and the error is returned. Passing `null` or a blank id clears the tenant. Before `identify`, the tenant is switched without sending anything.

## Response Structure

```kotlin
data class ApiResponse(
    val status: ResponseStatus,       // SUCCESS or ERROR
    val statusCode: Int? = null,
    val body: String? = null,         // the server's reply
    val error: ResponseError? = null, // set whenever status is ERROR
    val exception: Exception? = null  // the cause of a network failure or an unexpected exception
) {
    fun isSuccess(): Boolean
}

data class ResponseError(
    val type: ErrorType? = null,      // e.g. VALIDATION_ERROR, NETWORK_ERROR, TOKEN_INVALID, TOKEN_EXPIRED
    val message: String? = null       // e.g. "provided email is invalid", "Token is expired"
)
```

Preference calls return the same `error: ResponseError` in `PreferenceAPIResponse`, `CategoryAPIResponse` and
`CategoriesAPIResponse`. `NETWORK_ERROR` means no reply arrived (offline, timeout); other types come from the SDK's
checks or the server's reply. `type` and `message` are null when the server gave no reason.
