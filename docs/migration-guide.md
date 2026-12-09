# Migration guide

## Migrating to v3 from v2

v3 changes how the SDK is called. The main changes:

- Every server call is a `suspend` function or takes a callback, and is safe to call from the main thread.
- Apps call `identify` on every launch; the SDK no longer restores the user.
- The preferences API is rewritten, with typed models and instant local updates.

For a summary of all changes, see the [changelog](../CHANGELOG.md#300).

> 📘 The 2.x SDK documentation is in [suprsend-android-sdk-old](https://github.com/suprsend/suprsend-android-sdk-old/blob/main/jwt/jwtLibrary/README.md).

### Getting the SDK instance

`SuprSend.getInstance()` is replaced by the `SuprSend.shared` property. Class-level setup methods (`initialize`, `setLogLevel`, `setLogger`, `setNotificationCallback`) stay on the class.

```kotlin
// v3
SuprSend.shared.track("test")          // Java: SuprSend.getShared().track("test", response -> { })
SuprSend.setLogLevel(LogLevel.VERBOSE) // Java: SuprSend.Companion.setLogLevel(LogLevel.VERBOSE)
```

```kotlin
// v2
SuprSend.getInstance().track("test")
SuprSend.getInstance().setLogLevel(LogLevel.VERBOSE)
```

### Suspend functions and callbacks

In v2 most methods blocked the calling thread (`@WorkerThread`), and the `…Async` variants took an `ActionStatusCallback`. In v3 every server call is a `suspend` function, plus an overload with a trailing `ResponseCallback` that runs on the main thread and returns a `Cancellable`. Requests run in parallel, so wait for one to finish when the next must reach the server after it. See [Calling the SDK](../README.md#calling-the-sdk).

```kotlin
// v3
lifecycleScope.launch {
    val response = SuprSend.shared.user.set("plan", "pro")
    if (!response.isSuccess()) showError(response.error?.message)
}
SuprSend.shared.user.set("plan", "pro", ResponseCallback { response -> })
```

```kotlin
// v2
val response = SuprSend.getInstance().user.set("plan", "pro") // on a background thread
SuprSend.getInstance().user.setAsync("plan", "pro", object : ActionStatusCallback { … })
```

### Identify on every launch

v2 restored the signed-in user from disk on launch. v3 doesn't: call `identify` after login **and on every app launch**, in `Application.onCreate` after `initialize`. Until then `isIdentified()` is false and other calls return "User isn't authenticated". `identify` takes its optional arguments in `IdentifyOptions`, and a failed `identify` is no longer retried by later calls. See [Authenticate user](../README.md#2-authenticate-user).

```kotlin
// v3
SuprSend.shared.identify("user-1", SuprSend.IdentifyOptions(userToken = token, tenantId = "tenant"))
```

```kotlin
// v2
SuprSend.getInstance().identify("user-1", token, "tenant", refreshUserToken)
```

### Token refresh

The refresh callback changes. It gets the old token and its decoded payload and returns the new token, or null. It's called 30 s before the token expires, once per request, and it's passed in `IdentifyOptions` on each sign-in instead of `SuprSend.setRefreshUserToken`.

```kotlin
// v3, Kotlin: a suspend lambda
SuprSend.IdentifyOptions(userToken = token, refreshUserToken = { oldUserToken, tokenPayload -> api.fetchUserToken("user-1") })
```

```java
// v3, Java: always call complete, with null if there's no new token
RefreshUserTokenCallback refresher = (oldUserToken, tokenPayload, completion) ->
        backend.fetchUserToken("user-1", completion::complete);
new SuprSend.IdentifyOptions(token, "tenant", refresher);
```

### Responses

`ApiResponse.errorType` and `message` are replaced by `error: ResponseError(type, message)`, which is set whenever `status` is `ERROR` and carries the server's reason. `ResponseError` moved to `app.suprsend.model`. See [Response structure](../README.md#response-structure).

```kotlin
// v3
response.error?.type    // Java: response.getError().getType()
response.error?.message // Java: response.getError().getMessage()
```

```kotlin
// v2
response.errorType
response.message
```

### Changing tenants

`changeTenant` is an instance method that can also copy or move this device's push token. `PushTokenAction.NONE` behaves like v2. See [Change active tenant](../README.md#change-active-tenant).

```kotlin
// v3
SuprSend.shared.changeTenant("tenant-2", PushTokenAction.NONE)
```

```kotlin
// v2
SuprSend.changeTenant("tenant-2")
```

### Method reference

| 2.x                                                                                        | 3.0                                                                                                                                                                                                                     |
| ------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `SuprSend.getInstance()` (Java: `SuprSend.Companion.getInstance()`)                        | `SuprSend.shared` (Java: `SuprSend.getShared()`)                                                                                                                                                                        |
| `SuprSend.getInstance().setLogLevel(level)`                                                | `SuprSend.setLogLevel(level)` (Java: `SuprSend.Companion.setLogLevel(level)`), next to `setLogger`                                                                                                                      |
| `SuprSend.changeTenant(tenantId)`                                                          | `SuprSend.shared.changeTenant(tenantId, PushTokenAction.NONE)` (`suspend`, or with a callback)                                                                                                                          |
| `identify(distinctId, userToken, tenantId, refreshUserToken)` (blocking, `@WorkerThread`)  | `suspend identify(distinctId, IdentifyOptions(userToken, tenantId, refreshUserToken))`                                                                                                                                  |
| `identityAsync(…, ActionStatusCallback)`                                                   | `identify(distinctId, options, callback)`                                                                                                                                                                               |
| `RefreshUserTokenCallback.getToken(distinctId): String` (blocking)                         | Kotlin: `IdentifyOptions(refreshUserToken = { oldUserToken, tokenPayload -> … })`, a `suspend` lambda returning the new token or null. Java: `RefreshUserTokenCallback.refresh(oldUserToken, tokenPayload, completion)` |
| `SuprSend.setRefreshUserToken(callback)`                                                   | Pass the callback in `IdentifyOptions` on each sign-in                                                                                                                                                                  |
| `track(eventName)` / `track(eventName, properties)` (blocking)                             | `suspend track(eventName, properties = null, options: TrackOptions? = null)`                                                                                                                                            |
| `trackEventAsync(eventName, [properties], ActionStatusCallback)`                           | `track(eventName, [properties], [options], callback)`                                                                                                                                                                   |
| `reset(unSubscribeNotification)` (blocking, returns nothing)                               | `suspend reset(unSubscribeNotification): ApiResponse`                                                                                                                                                                   |
| `resetAsync(unSubscribeNotification, ActionStatusCallback)` (never called back on success) | `reset(unSubscribeNotification, callback)`                                                                                                                                                                              |
| `user.xxx(…)` (blocking)                                                                   | `suspend user.xxx(…)`, same name and parameters                                                                                                                                                                         |
| `user.xxxAsync(…, ActionStatusCallback)`                                                   | `user.xxx(…, callback)`                                                                                                                                                                                                 |
| `ActionStatusCallback.onComplete(ApiResponse)`                                             | `ResponseCallback<ApiResponse>.onResponse(ApiResponse)`, always on the main thread                                                                                                                                      |
| `response.errorType` / `response.message`                                                  | `response.error?.type` / `response.error?.message` (`ResponseError`, in `app.suprsend.model`)                                                                                                                           |

### Preferences

The preferences API is rewritten. Reads are `suspend` functions or take a callback. Updates change the local data at once and return it, then send the request 1 s later; the server's result arrives through `SuprSend.shared.emitter`. Data is kept in memory only. See [Preferences](preferences.md).

| 2.x                                                                 | 3.0                                                                                                                   |
| ------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------- |
| `user.getPreferences()`                                             | `user.preferences` (Java: `getPreferences()`)                                                                         |
| `setPreferenceConfig(tenantId, showOptOutChannels)`                 | `Preferences.Args(tenantId, showOptOutChannels, tags, locale)` passed to `getPreferences(args)`; later calls reuse it |
| `fetchUserPreference(fetchRemote = true)`                           | `getPreferences(args)`                                                                                                |
| `fetchUserPreference(fetchRemote = false)`                          | `preferences.data`                                                                                                    |
| `fetchCategories(limit, offset)`                                    | `getCategories(Preferences.CategoryArgs(limit = …, offset = …))` → typed `CategoriesData`                             |
| `fetchCategory(category)`                                           | `getCategory(category, args)` → typed `Category`                                                                      |
| `fetchOverallChannelPreferences()`                                  | `getOverallChannelPreferences(args)`                                                                                  |
| `updateChannelPreferenceInCategory(category, channel, preference)`  | `updateChannelPreferenceInCategory(channel, preference, category, args)`                                              |
| `updateOverallChannelPreference(channel, ChannelPreferenceOptions)` | `updateOverallChannelPreference(channel, ChannelLevelPreferenceOptions, args)`                                        |
| Fetch methods block the calling thread (`@WorkerThread`)            | `suspend` functions, plus callback overloads delivered on the main thread                                             |
| Update methods block ~2s and return the server response             | Return immediately with local data; the server result arrives via `emitter`                                           |
| `registerCallback(PreferenceCallback)` / `unRegisterCallback()`     | `emitter.on(Event.PREFERENCES_UPDATED / PREFERENCES_ERROR)` / `emitter.off(listener)`                                 |
| `SubCategory`, `Channel`, `subCategories`, `preferenceOptions`      | `Category`, `CategoryChannel`, `subcategories`, `preference`                                                          |
| —                                                                   | New: `updateDigestScheduleInCategory`, `updatePropertiesInCategory`                                                   |

### Push token methods

`user.addFcmPush` and `user.removeFcmPush` only send the `$append` / `$remove` request. They no longer save the token as this device's token, and `addFcmPush` before `identify` is an error instead of being sent later. The SDK registers this device's token itself (on `initialize`, at `identify` and in `SSFirebaseMessagingService.onNewToken`). To unsubscribe this device on logout, use `reset(unSubscribeNotification = true)`. See [Push notifications](push.md).

### Logging

`setLogLevel` moved to the class: `SuprSend.setLogLevel(level)`. A `LoggerCallback` set with `setLogger` now only receives messages at or above that level, which is OFF by default. See [Logging](../README.md#logging).

### Removed

| Removed in v3                                                                                                               | Use instead                                                  |
| :-------------------------------------------------------------------------------------------------------------------------- | :----------------------------------------------------------- |
| Inbox (`SuprsendInbox`) and the `socket.io-client` dependency                                                               | —                                                            |
| `isValidEmail()` extension and the `libphonenumber` dependency                                                              | `addEmail` / `addSms` validate and return `VALIDATION_ERROR` |
| `SuprSend.initCache()`                                                                                                      | Nothing: `initialize` restores the saved public key and host |
| `initialize(context, host)` (no API key)                                                                                    | `initialize(context, publicApiKey, appInfo)`                 |
| `ApiResponse.toResponse()`, `app.suprsend.base.Response`, `createSubUrl()`                                                  | —                                                            |
| `InBoxStyleVo`, `NotificationVo.inboxStyleVo`, `BigTextVo.title` and `contentText`                                          | —                                                            |
| `SSFirebaseMessagingService.TAG`, `NetworkType.readableName`; `NetworkClient`, `NetworkType` and `PeriodicJob` are internal | —                                                            |

After migrating, test every SDK call your app makes. If you face any issue in migration process please reach out to us on our [slack community](https://join.slack.com/t/suprsendcommunity/shared_invite/zt-3932rw936-XNWY1RC8bsffh4if4ZyoXQ) or drop an email to us on [support@suprsend.com](mailto:support@suprsend.com)
