# suprsend-android-sdk

SuprSend Android SDK with JWT support.

- `sdk/`: the library.
- `app/`: an example app (sign in, user and channel methods, preferences) that builds against the local `sdk`. See [app/README.md](app/README.md).

For the legacy 1.x SDK, see [suprsend-android-sdk-old](https://github.com/suprsend/suprsend-android-sdk-old).

## Compatibility

This SDK is compatible with:

- **Android SDK**: 
  - Minimum SDK: 19 (Android 4.4 KitKat)
  - Target SDK: 33 (Android 13)
  - Compile SDK: 33
- **JDK / JVM**: 
  - JDK 1.8 or higher (for building)
  - JVM target 1.8
  - The library is compiled with JVM target 1.8
- **Kotlin**: 
  - Kotlin 1.3.72 (used in SDK compilation)
  - Compatible with Kotlin 1.3.72 and higher versions

**Minimum Requirements:**
- Android SDK 19 or higher
- Kotlin 1.3.72 or higher
- JDK 1.8 or higher (for building)
- JVM target 1.8

## User and events

`identify`, `track`, `reset` and every `user` method come in two forms, like the preference methods below:

- a `suspend` function (Kotlin), safe to call from the main thread;
- the same parameters plus a trailing `ResponseCallback<ApiResponse>` (Java and Kotlin). The callback runs on the main
  thread, and the returned `Cancellable` skips it.

Requests run in parallel on background threads, with no ordering between them: a call made after another can
finish first. Wait for `identify` to finish before calls that need the user, for `reset` to finish before identifying
the next user, and for a call to finish before one that must reach the server after it (for example `set` then `unset`
of the same key). With `suspend` functions in one coroutine this happens on its own; with callbacks, make the next call
from the callback. Cancelling (the coroutine or the `Cancellable`) skips the result; a request that has already started
is still sent.

```kotlin
val suprSend = SuprSend.shared

lifecycleScope.launch {
    suprSend.identify("user-1", SuprSend.IdentifyOptions(
        userToken = token,
        tenantId = "tenant",
        // Called when the token expires within 30 s: return the new token, or null if there isn't one.
        refreshUserToken = { oldUserToken, tokenPayload -> api.fetchUserToken("user-1") }
    ))
    suprSend.track("viewed_home", JSONObject().put("source", "push"))
    // Attribute one event to another tenant; the active tenant doesn't change.
    suprSend.track("order_placed", JSONObject(), SuprSend.TrackOptions(tenantId = "brand-b"))
    val response = suprSend.user.addEmail("user@example.com")
    if (!response.isSuccess()) showError(response.error?.message)
}

// Callback form. Kotlin 1.3: pass `ResponseCallback { response -> … }` instead of a bare lambda.
suprSend.user.set("plan", "pro") { response -> render(response) }

// Logout: removes this device's push token from the user (if asked) and clears the user and preferences.
lifecycleScope.launch { suprSend.reset(unSubscribeNotification = true) }
```

```java
// Java: calls run in parallel, so make the calls that need the user from identify's callback.
SuprSend suprSend = SuprSend.getShared();
// Called when the token expires within 30 s. Always call complete, with null if there's no new token.
RefreshUserTokenCallback refresher = (oldUserToken, tokenPayload, completion) ->
        backend.fetchUserToken("user-1", completion::complete);
suprSend.identify("user-1", new SuprSend.IdentifyOptions(token, "tenant", refresher), identified -> {
    if (!identified.isSuccess()) return;
    suprSend.track("viewed_home", response -> { });
    emailRequest = suprSend.getUser().addEmail("user@example.com", response -> render(response));
});
// later, e.g. in onDestroy(): if (emailRequest != null) emailRequest.cancel();
```

With `key, value` methods (`set`, `setOnce`, `append`, `remove`), always pass the value: inside a coroutine
`set("plan") { … }` passes the lambda as the value, not as a callback. A list, set, map or array value is sent as a
JSON array or object, e.g. `set("tags", listOf("a", "b"))`; values inside it follow `JSONObject.wrap`, so an enum or
custom class inside a list is sent as `null`. Keys starting with `$` or `ss_` are reserved for SuprSend and dropped from
`set`, `setOnce`, `increment`, `append`, `remove`, `unset` and `track` properties (use `addEmail`, `setPreferredLanguage`
and the other channel methods instead). A user call left with nothing to send returns `VALIDATION_ERROR` "data provided
is empty" and sends nothing.

### Migrating from 2.x

| 2.x | 3.0 |
|---|---|
| `SuprSend.getInstance()` (Java: `SuprSend.Companion.getInstance()`) | `SuprSend.shared` (Java: `SuprSend.getShared()`) |
| `SuprSend.getInstance().setLogLevel(level)` | `SuprSend.setLogLevel(level)` (Java: `SuprSend.Companion.setLogLevel(level)`), next to `setLogger` |
| `SuprSend.changeTenant(tenantId)` | `SuprSend.shared.changeTenant(tenantId, PushTokenAction.NONE)` (`suspend`, or with a callback) |
| `identify(distinctId, userToken, tenantId, refreshUserToken)` (blocking, `@WorkerThread`) | `suspend identify(distinctId, IdentifyOptions(userToken, tenantId, refreshUserToken))` |
| `identityAsync(…, ActionStatusCallback)` | `identify(distinctId, options, callback)` |
| `RefreshUserTokenCallback.getToken(distinctId): String` (blocking) | Kotlin: `IdentifyOptions(refreshUserToken = { oldUserToken, tokenPayload -> … })`, a `suspend` lambda returning the new token or null. Java: `RefreshUserTokenCallback.refresh(oldUserToken, tokenPayload, completion)` |
| `SuprSend.setRefreshUserToken(callback)` | Pass the callback in `IdentifyOptions` on each sign-in |
| `track(eventName)` / `track(eventName, properties)` (blocking) | `suspend track(eventName, properties = null, options: TrackOptions? = null)` |
| `trackEventAsync(eventName, [properties], ActionStatusCallback)` | `track(eventName, [properties], [options], callback)` |
| `reset(unSubscribeNotification)` (blocking, returns nothing) | `suspend reset(unSubscribeNotification): ApiResponse` |
| `resetAsync(unSubscribeNotification, ActionStatusCallback)` (never called back on success) | `reset(unSubscribeNotification, callback)` |
| `user.xxx(…)` (blocking) | `suspend user.xxx(…)`, same name and parameters |
| `user.xxxAsync(…, ActionStatusCallback)` | `user.xxx(…, callback)` |
| `ActionStatusCallback.onComplete(ApiResponse)` | `ResponseCallback<ApiResponse>.onResponse(ApiResponse)`, always on the main thread |
| `response.errorType` / `response.message` | `response.error?.type` / `response.error?.message` (`ResponseError`, in `app.suprsend.model`) |

## Preferences

Preferences work like the Swift and web SDKs (`v1/user/{distinct_id}/preference/` APIs).

```kotlin
val preferences = SuprSend.shared.user.preferences
val emitter = SuprSend.shared.emitter

// Suspend form: safe to call from the main thread, the request runs on Dispatchers.IO.
lifecycleScope.launch {
    val response = preferences.getPreferences(Preferences.Args(tenantId = "tenant", showOptOutChannels = true))
    render(response.body)
}

// Callback form, for code without coroutines. The callback runs on the main thread;
// cancel the returned request (e.g. in onDestroy) to skip it.
// Kotlin 1.3: pass `ResponseCallback { response -> … }` instead of a bare lambda.
val request = preferences.getPreferences(Preferences.Args(tenantId = "tenant")) { response -> render(response.body) }
// later, e.g. in onDestroy(): request.cancel()

// Safe on the main thread: changes local data at once and returns it. The request is sent 1s later,
// and rapid changes to the same category are combined into one request.
render(preferences.updateCategoryPreference("marketing", PreferenceOptions.OPT_OUT).body)

// Server results. Listeners run on the main thread; remove them when the screen goes away.
val updated = emitter.on(Emitter.Event.PREFERENCES_UPDATED) { render(it.body) }
val failed = emitter.on(Emitter.Event.PREFERENCES_ERROR) { showError(it.error?.message) }
emitter.off(updated)
emitter.off(failed)
```

`getPreferences`, `getCategories`, `getCategory`, `getOverallChannelPreferences`,
`updateDigestScheduleInCategory` and `updatePropertiesInCategory` all come in both forms: a `suspend` function
(Kotlin), and the same parameters plus a trailing `ResponseCallback` (Java and Kotlin). The callback form returns
a `Cancellable`. Neither form exposes kotlinx.coroutines types, so the SDK works with any coroutines version your
app uses, or none.

```java
// Java
Preferences preferences = SuprSend.getShared().getUser().getPreferences();
Cancellable request = preferences.getPreferences(response -> render(response.getBody()));
// later, e.g. in onDestroy(): request.cancel();
```

`data` and every returned `PreferenceData` are immutable snapshots, so they can be handed straight to a
RecyclerView `DiffUtil`. After a failed update the optimistic change stays in `data` until the next
`getPreferences()`. Preference data is kept in memory only. `SuprSend.reset()` cancels queued updates, so a
change made just before logout is never sent for the next user.

### Migrating from 2.x

| 2.x | 3.0 |
|---|---|
| `user.getPreferences()` | `user.preferences` (Java: `getPreferences()`) |
| `setPreferenceConfig(tenantId, showOptOutChannels)` | `Preferences.Args(tenantId, showOptOutChannels, tags, locale)` passed to `getPreferences(args)`; later calls reuse it |
| `fetchUserPreference(fetchRemote = true)` | `getPreferences(args)` |
| `fetchUserPreference(fetchRemote = false)` | `preferences.data` |
| `fetchCategories(limit, offset)` | `getCategories(Preferences.CategoryArgs(limit = …, offset = …))` → typed `CategoriesData` |
| `fetchCategory(category)` | `getCategory(category, args)` → typed `Category` |
| `fetchOverallChannelPreferences()` | `getOverallChannelPreferences(args)` |
| `updateChannelPreferenceInCategory(category, channel, preference)` | `updateChannelPreferenceInCategory(channel, preference, category, args)` |
| `updateOverallChannelPreference(channel, ChannelPreferenceOptions)` | `updateOverallChannelPreference(channel, ChannelLevelPreferenceOptions, args)` |
| Fetch methods block the calling thread (`@WorkerThread`) | `suspend` functions, plus callback overloads delivered on the main thread |
| Update methods block ~2s and return the server response | Return immediately with local data; the server result arrives via `emitter` |
| `registerCallback(PreferenceCallback)` / `unRegisterCallback()` | `emitter.on(Event.PREFERENCES_UPDATED / PREFERENCES_ERROR)` / `emitter.off(listener)` |
| `SubCategory`, `Channel`, `subCategories`, `preferenceOptions` | `Category`, `CategoryChannel`, `subcategories`, `preference` |
| — | New: `updateDigestScheduleInCategory`, `updatePropertiesInCategory` |

#Release Notes

```
3.0.0
- Breaking: `SuprSend.getInstance()` is replaced by the `SuprSend.shared` property (Java: `SuprSend.getShared()`, no
  `Companion` needed), like `Courier.shared` / `Knock.shared`
- Breaking: `setLogLevel` moved from the instance to the class, next to `setLogger`: `SuprSend.setLogLevel(level)`
- Breaking: `changeTenant` is an instance method with one form, `SuprSend.shared.changeTenant(tenantId, pushTokenAction)`
  (`suspend`, or with a callback). The class-level `SuprSend.changeTenant(tenantId)` is removed; use `PushTokenAction.NONE`
  for the same result
- Breaking: `SuprSend.initCache()` is internal. `initialize` already restores the saved public key and host
- Breaking: the `initialize(context, host)` overload (no API key) is internal; apps call
  `initialize(context, publicApiKey, appInfo, clientInfo, host)`
- Breaking: preferences API rewritten for parity with the Swift SDK (see "Migrating from 2.x")
- Breaking: identify, track, reset and user methods are `suspend` functions plus callback overloads; the blocking
  methods, `…Async` methods and `ActionStatusCallback` are removed. `identify` takes `IdentifyOptions`.
- Fix: async callbacks are always delivered on the main thread, including on failure
- Fix: reset's callback is called on success
- Feature: digest schedule options and category properties. `Category.digestScheduleOptions` lists the schedules the
  user can choose (from `digest_schedule_options`); the active one has `isUserSelected`, else `isDefault`. `interval`
  is null for the instantly schedule. `Category.properties` is a list, one entry per property.
- Feature: `getFcmToken()` returns this device's FCM token as the SDK saved it (the one identify, changeTenant and
  `reset(true)` use), or null before initialize or before Firebase returns one. Reading it sends nothing.
- Fix: rapid edits to the same category no longer drop earlier changes
- Fix: preference values are sent correctly on Turkish-locale devices
- Fix: HTTP 4xx responses report their real status code instead of 500
- Fix: when the server rejects identify, track or a user method, the response carries the server's reason, like the
  web SDK: `error.type` (e.g. `TOKEN_INVALID`, `TOKEN_EXPIRED`, `VALIDATION_ERROR`) and `error.message` (e.g. "Token
  is expired"). Before, there was no reason; preference calls already had it. `NETWORK_ERROR` still means no reply
  arrived.
- Breaking: `ApiResponse` reports failures like the preference responses and the web and Swift SDKs:
  `error: ResponseError(type, message)` replaces `errorType` and `message`, and is set whenever `status` is `ERROR`
  (its fields are null if the server gave no reason). `ResponseError` moved from `app.suprsend.user.preference` to
  `app.suprsend.model`. Java: `getError().getType()` / `getError().getMessage()`.
- Breaking: a `LoggerCallback` set with `setLogger` only receives messages at or above the `setLogLevel` level (OFF by
  default). Request and response bodies, push payloads and the FCM token are logged only at VERBOSE, and user token
  values are never logged.
- Fix: non-ASCII text (Hindi, CJK, emoji, accents) in events, user properties and preferences is no longer corrupted
- Fix: identifying the same user again after an app restart no longer fails with "User already loggedin"
- Fix: a malformed SuprSend push payload no longer crashes the app
- Fix: notification images download with timeouts and a 5 MB limit and are scaled down, so a slow or huge image can't
  block or crash push rendering
- Fix: network requests time out (15 s connect, 30 s read); notification events that fail mid-request are queued and
  retried
- Fix: a malformed user token returns `TOKEN_INVALID` without refresh attempts; preference calls return error
  responses instead of throwing
- Fix: tapping a notification's body could act like one of its buttons
- Fix: a categories response that can't be parsed is an error instead of success with no data
- Breaking: the SDK no longer restores the signed-in user on launch. Like the web and Swift SDKs, call `identify` on
  every launch (pass the tenant in `IdentifyOptions`); until then `isIdentified()` is false and calls return errors.
- Fix: the push token is synced at identify for the current user and tenant, and sent only when the server doesn't
  have it yet. It's no longer re-sent on every launch when a tenant is set, and a failed send is retried on the next
  launch. Identifying the same user again after logout needs no `$identify` request.
- Feature: `changeTenant(tenantId, PushTokenAction.NONE / COPY / MOVE)` also moves or copies the push token to the
  new tenant, with rollback on failure (like the web and Swift SDKs)
- Change: notification delivered, clicked and dismissed events no longer send `tenant_id`; the server resolves it from
  the notification id (like the web and Swift SDKs)
- Feature: `track(eventName, properties, TrackOptions(tenantId))` attributes one event to a tenant without changing the
  active tenant (like the web SDK's track options)
- Breaking: a failed `identify` is no longer retried by later calls: it resets the session, and until `identify` is
  called again `track` and user calls return "User isn't authenticated. Call identify method before performing any
  action" (like the web and Swift SDKs)
- Change: email and phone numbers are checked like the web and Swift SDKs (email `\S+@\S+\.\S+`, phone E.164
  `^\+[1-9]\d{1,14}$`), with their error messages; the `libphonenumber` dependency and the public `isValidEmail()`
  extension are removed
- Change: the user token is refreshed like the web and Swift SDKs: 30 s before it expires, once per request. If that
  fails the request is still sent with the current token. Tokens that can't be decoded or have no expiry aren't
  refreshed, and a `token_invalid` reply no longer triggers a refresh. The token is now sent with every request whenever
  one is set, even without a refresh callback
- Breaking: the token refresh callback works like the web and Swift SDKs: it gets the old token and its decoded payload
  and returns the new token or null (a `suspend` lambda in Kotlin, `RefreshUserTokenCallback.refresh(…, completion)` in
  Java). `RefreshUserTokenCallback.getToken(distinctId)` and `SuprSend.setRefreshUserToken` are removed: pass the
  callback in `IdentifyOptions`. A new session replaces it (identifying without one clears it), so a later user never
  gets the last user's callback
- Change: `identify` works step for step like the web and Swift SDKs. Identifying the signed-in user again sends
  nothing: a different `userToken` only replaces the token, and leaving it out clears it. Identifying another user while
  one is signed in fails without changing the session. The user is set before `$identify` is sent, so calls made
  meanwhile go out for that user, and a failed `$identify` resets the session (token and tenant cleared)
- Change: a refreshed token is applied only if the user and token haven't changed meanwhile, and without a push token
  sync; logging out no longer waits for a refresh in progress
- Change: `user.addFcmPush` and `user.removeFcmPush` only send the `$append` / `$remove` request, every time. They no
  longer save the token as this device's token, skip repeat sends, or clear it on remove, and `addFcmPush` before
  `identify` is an error instead of being sent later. The device token that `identify`, `changeTenant` and
  `reset(true)` use is the one the SDK fetches itself (on `initialize` and in `SSFirebaseMessagingService.onNewToken`)
- Fix: preference updates go to the tenant the preferences were loaded for, including the default tenant, even after
  `changeTenant` (like the web SDK). Previously, preferences loaded with no tenant were updated on the new tenant using
  the default tenant's data. Call `getPreferences` again after `changeTenant` to edit the new tenant's preferences
- Fix: `track` with a blank event name returns `VALIDATION_ERROR` "event name is missing" and sends nothing (like the
  web SDK)
- Fix: `user.set`, `setOnce`, `append` and `remove(key, value)` send a list, set, map or array value as a JSON array or
  object (including nested ones). On Android it was sent as its `toString()` text, e.g. `"[a, b]"` or `"{x=1}"`. Other
  values are sent as before
- Fix: `identify` before `SuprSend.initialize` returns `VALIDATION_ERROR` "SuprSend isn't initialized. Call
  SuprSend.initialize before identify" and changes nothing. It used to fail but leave the user set, so `isIdentified()`
  was true and identify after `initialize` sent no `$identify` or push token
- Fix: reserved keys work like the web and Swift SDKs. Only keys **starting** with `$` or `ss_` (any case) are dropped;
  keys with `$` elsewhere (e.g. `price_in_$`) used to be dropped too and are now sent. `unset` also drops reserved and
  blank keys; it used to send them (e.g. `unset("$email")`)
- Change: `set`, `setOnce`, `increment`, `append`, `remove` and `unset` return `VALIDATION_ERROR` "data provided is
  empty" and send nothing when no key is left (none given, or all reserved), like the web SDK. They used to send an empty
  operator (e.g. `{"$set":{}}`) and report success; `set(JSONObject())` already failed but without an error type
- Breaking: unused public declarations are removed: `ApiResponse.toResponse()` and `app.suprsend.base.Response`,
  `createSubUrl()`, `InBoxStyleVo` and `NotificationVo.inboxStyleVo`, `BigTextVo.title` and `contentText`,
  `SSFirebaseMessagingService.TAG` and `NetworkType.readableName`. `NetworkClient`, `NetworkType` and `PeriodicJob`
  are now internal

2.0.0
- Feature: JWT support on 2.0.0
```
