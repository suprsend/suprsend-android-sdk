# SuprSend Android SDK

This is the Android SDK used to integrate SuprSend features like mobile push notifications (FCM) and notification preferences into Android apps written in Kotlin or Java.

> 📘 **Upgrading from 2.x**
>
> In 3.0, every server call is a `suspend` function or takes a callback, apps call `identify` on every launch, and the preferences API is rewritten.
>
> - For migrating to 3.0, follow this [guide](docs/migration-guide.md)
> - Refer the 2.x SDK [documentation](https://github.com/suprsend/suprsend-android-sdk-old/blob/main/jwt/jwtLibrary/README.md)
> - For the legacy 1.x SDK, see [suprsend-android-sdk-old](https://github.com/suprsend/suprsend-android-sdk-old)

[GitHub Link](https://github.com/suprsend/suprsend-android-sdk)

## Documentation

- [Push notifications](docs/push.md)
- [Events and User methods](docs/events-and-user-methods.md)
- [Preferences](docs/preferences.md)
- [Migration guide](docs/migration-guide.md)
- [Changelog](CHANGELOG.md)
- [Example app](app/README.md): login, user methods, tenant switching, preferences and push, built against the local `sdk` module

## Compatibility

| Item                     | Version                     |
| :----------------------- | :-------------------------- |
| Min SDK                  | 19 (Android 4.4 KitKat)     |
| Target / Compile SDK     | 33 (Android 13)             |
| Kotlin                   | 1.3.72 or higher            |
| JVM target               | 1.8 (JDK 1.8+ for building) |
| Firebase Cloud Messaging | Required for push           |

The public API uses no `kotlinx.coroutines` types, so the SDK works with any coroutines version your app uses, or none (Java).

## Installation

Add the SuprSend SDK to your app's `build.gradle` or `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.suprsend:native:3.1.0")
}
```

## Integration

### 1. Initialize SDK

Call `SuprSend.initialize()` in your `Application.onCreate()`. It must run before `identify`: called earlier, `identify`
returns a `VALIDATION_ERROR` ("SuprSend isn't initialized. Call SuprSend.initialize before identify") and changes nothing.

```kotlin
import app.suprsend.AppInfo
import app.suprsend.SuprSend

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        SuprSend.initialize(
            context = this,
            publicApiKey = "YOUR_PUBLIC_API_KEY",
            appInfo = AppInfo(name = "My app", version = BuildConfig.VERSION_NAME) // optional
        )
    }
}
```

```java
// Java: initialize has no overloads, so pass every argument (null for the optional ones).
SuprSend.Companion.initialize(this, "YOUR_PUBLIC_API_KEY", new AppInfo("My app", BuildConfig.VERSION_NAME), null, null);
```

| Params         | Description                                                                                                                    |
| :------------- | :----------------------------------------------------------------------------------------------------------------------------- |
| context\*      | Application `Context`. The SDK keeps `applicationContext`.                                                                     |
| publicApiKey\* | This is public Key used to authenticate API calls to SuprSend. Get it in SuprSend dashboard **ApiKeys -> Public Keys** section |
| appInfo        | Your app's name and version, sent with every request in the client's user agent.                                              |

### 2. Authenticate user

Identify the user so that everything after it is done for that user. Call it after login **and on every app launch**, in `Application.onCreate` after `initialize`. The SDK doesn't remember the user between launches, and until `identify` succeeds other calls return errors.

- After login, wait for the result before opening the logged-in screens.
- To switch users, call `reset` first. Identifying another user while one is signed in returns an error.
- If `identify` fails, call it again.

```kotlin
// suspend form, safe to call from the main thread
val response = SuprSend.shared.identify(
    distinctId = "YOUR_USER_ID",
    options = SuprSend.IdentifyOptions(
        userToken = userTokenData,   // when enhanced security mode is on
        tenantId = "YOUR_TENANT_ID", // only in multi-tenant workspaces
        // suspend: call your backend directly; return null if there's no new token
        refreshUserToken = { oldUserToken, tokenPayload -> yourBackend.getSubscriberJwt("YOUR_USER_ID") }
    )
)

// callback form; the callback runs on the main thread
SuprSend.shared.identify("YOUR_USER_ID", options, ResponseCallback { response -> })
```

```java
// Java: always call complete, with null if there's no new token; requests that need the token wait until you do.
RefreshUserTokenCallback refresher = (oldUserToken, tokenPayload, completion) ->
        yourBackend.getSubscriberJwt("YOUR_USER_ID", completion::complete);
SuprSend.getShared().identify("YOUR_USER_ID",
        new SuprSend.IdentifyOptions(userTokenData, "YOUR_TENANT_ID", refresher), response -> { });
```

| Properties       | Description                                                                                                                                                                                                                                                                                                                                                                                                       |
| :--------------- | :---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| distinctId\*     | Unique identifier to identify a user across platform.                                                                                                                                                                                                                                                                                                                                                             |
| userToken        | Mandatory when enhanced security mode is on. This is ES256 JWT token generated in your server-side. Refer [docs](https://docs.suprsend.com/docs/client-authentication#enhanced-security-mode-with-signed-user-token) to create userToken.                                                                                                                                                                         |
| tenantId         | Needed only when your workspace has multiple tenants. Scopes the identified user's activity to that tenant, and is inherited by events, preferences and the push token. Its value must match `scope.tenant_id` in the `userToken` payload, else it raises a scoping error.                                                                                                                                       |
| refreshUserToken | Called before a request when the userToken expires within 30 s, with the old token and its decoded payload. Return the new token, or null if there isn't one; the request is then sent with the current token. Kotlin: a `suspend` lambda. Java: a `RefreshUserTokenCallback`. |

**Returns:** `ApiResponse`

#### 2.1 Check if user is authenticated

Returns true once `identify` has succeeded in this launch. To also require a userToken, pass `checkUserToken = true`.

```kotlin
SuprSend.shared.isIdentified(checkUserToken = true)

// distinctId of the identified user, or null
SuprSend.shared.getDistinctId()
```

```java
// Java: pass the flag explicitly
SuprSend.getShared().isIdentified(false);
```

### 3. Reset user

This will remove user data from SuprSend instance. This is usually called on logout action. It clears the user, token,
tenant, preference data and queued preference updates. Calls already running aren't waited for, so wait for `reset` to
finish before identifying the next user.

```kotlin
// suspend form
SuprSend.shared.reset(unSubscribeNotification = true)

// callback form
SuprSend.shared.reset(true, ResponseCallback { response -> })
```

| Params                    | Description                                                                         |
| :------------------------ | :---------------------------------------------------------------------------------- |
| unSubscribeNotification\* | When `true`, removes this device's FCM token from the user before clearing the session. |

**Returns:** `ApiResponse`. It succeeds once local state is cleared.

## Change active tenant

Once a tenant is set in `identify`, events and preference calls are scoped to the active tenant. Use this method to switch the active tenant of an identified user. This is meant for users whose `userToken` scopes multiple tenants (`scope.tenant_id` as an array): identify once and switch between tenants without resetting the session.

```kotlin
// suspend form; a callback form takes a ResponseCallback as the last argument
val response = SuprSend.shared.changeTenant("YOUR_TENANT_ID", PushTokenAction.MOVE)
```

| Properties        | Description                                                                                                                         |
| :---------------- | :---------------------------------------------------------------------------------------------------------------------------------- |
| tenantId\*        | Tenant to switch to. Must be one of the tenants scoped in `userToken`. `null` or a blank id clears the tenant (the default tenant). |
| pushTokenAction\* | What to do with this device's push token, see below.                                                                                |

| PushTokenAction | What happens to this device's push token                       |
| :-------------- | :------------------------------------------------------------- |
| `NONE`          | Stays attached to the current tenant; only the tenant changes  |
| `COPY`          | Also attached to the new tenant; stays on the current one      |
| `MOVE`          | Detached from the current tenant, then attached to the new one |

**Returns:** `ApiResponse`

> **Note**
>
> Preferences already fetched keep the tenant they were loaded for: call `getPreferences` again after `changeTenant` to load the new tenant's preferences.
>
> If attaching to the new tenant fails, the previous tenant is restored (`MOVE` re-attaches the token to it) and the error is returned. Before `identify`, the tenant is switched without sending anything.

## Calling the SDK

`identify`, `track`, `reset`, `changeTenant`, the `user` methods and the preference reads each come in two forms:

| Form                                            | Use from          | Result                                                                                   |
| :---------------------------------------------- | :---------------- | :--------------------------------------------------------------------------------------- |
| `suspend` function                              | Kotlin coroutines | Returned when the call finishes. Safe to call from the main thread.                      |
| Same parameters + a trailing `ResponseCallback` | Java or Kotlin    | Delivered on the main thread. Call `cancel()` on the returned `Cancellable` to skip it. |

Calls run in parallel, so a call made later can finish first. When order matters, wait for the previous call to finish:

- `identify` before any call that needs the user
- `reset` before identifying the next user
- `set` before `unset` of the same key

In a coroutine, `suspend` calls already run one after another. With callbacks, make the next call from inside the callback.

```kotlin
lifecycleScope.launch {
    SuprSend.shared.identify("user-1", SuprSend.IdentifyOptions(userToken = token))
    SuprSend.shared.track("viewed_home") // runs after identify has finished
}

// Kotlin 1.3: wrap the callback as ResponseCallback { … }; a bare lambda needs Kotlin 1.4+.
SuprSend.shared.track("viewed_home", ResponseCallback { response -> })
```

```java
SuprSend suprSend = SuprSend.getShared();
suprSend.identify("user-1", new SuprSend.IdentifyOptions(token), identified -> {
    if (identified.isSuccess()) suprSend.track("viewed_home", response -> { });
});
```

## Response structure

Almost all the methods in this SDK return `ApiResponse`:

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

| ErrorType            | Meaning                                                    |
| :------------------- | :--------------------------------------------------------- |
| `VALIDATION_ERROR`   | A check failed (SDK or server); nothing changed            |
| `NETWORK_ERROR`      | No reply arrived                                           |
| `TOKEN_INVALID`      | The user token is malformed, or the server rejected it     |
| `TOKEN_EXPIRED`      | The user token has expired                                 |
| `PERMISSION_DENIED`  | The server refused the request                             |
| `NOT_FOUND`          | The server didn't find the resource                        |
| `UNSUPPORTED_ACTION` | The server doesn't support the request                     |
| `UNKNOWN_ERROR`      | Anything else, including an unexpected exception in the SDK |

## Logging

The SDK logs nothing by default. Set a level, ideally before `initialize` so its logs show up too:

```kotlin
SuprSend.setLogLevel(LogLevel.VERBOSE)

// Optional: also receive the messages, e.g. to forward them to your crash reporter.
SuprSend.setLogger(object : LoggerCallback {
    override fun v(tag: String, message: String) { }
    override fun i(tag: String, message: String) { }
    override fun e(tag: String, message: String, throwable: Throwable?) { }
})
```

```java
// Java
SuprSend.Companion.setLogLevel(LogLevel.VERBOSE);
```

| LogLevel  | Logs                                                                                    |
| :-------- | :-------------------------------------------------------------------------------------- |
| `VERBOSE` | Everything, including request and response bodies, push payloads and the FCM token     |
| `DEBUG`   | Same as `INFO` (the SDK has no debug-level messages)                                     |
| `INFO`    | Info and error messages                                                                 |
| `ERROR`   | Errors only                                                                             |
| `OFF`     | Nothing (default)                                                                       |
