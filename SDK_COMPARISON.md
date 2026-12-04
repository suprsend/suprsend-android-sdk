# Android SDK: `improvement` branch vs v2 (JWT)

| | |
|---|---|
| **Old** | [v2 JWT SDK](https://github.com/suprsend/suprsend-android-sdk/tree/main/jwt): `jwt/jwtLibrary`, version 2.0.3 |
| **New** | `improvement` branch: `sdk/`, version 3.0.0 |
| **Scope** | SDK only (`app.suprsend.*`) |

---

## 1. At a glance

- **Works like the web and Swift SDKs.** identify, user tokens, tenants and preferences now behave the same way.
- **Safe on the main thread.** Every server call is a `suspend` function (Kotlin) or takes a callback (Java and Kotlin).
- **Preferences rewritten.** Models are typed, the screen updates instantly, results arrive as events, and digest schedules and category properties are supported.
- **Inbox removed.**

| Area | v2 (JWT) | `improvement` |
|---|---|---|
| Calling the SDK | Blocking calls + `…Async(ActionStatusCallback)` | `suspend` + callback (`ResponseCallback`, on the main thread) |
| Order of calls | 1 background thread, one call at a time | Calls run in parallel |
| User after app restart | Restored from disk | Not restored: call `identify` on every launch |
| `identify` params | `(distinctId, userToken, tenantId, refreshUserToken)` | `(distinctId, IdentifyOptions)` |
| Token refresh | `getToken(distinctId)`, 3 s before expiry, up to 3 tries | `(oldToken, payload) → newToken?`, 30 s before expiry, 1 try |
| Errors | `errorType` + `message`; HTTP errors reported as 500 | `error = ResponseError(type, message)`; real status code + server's reason |
| Push token | Sent after `$identify`; not tracked per user or tenant | Sent once per user + tenant |
| Tenant switch | `SuprSend.changeTenant(tenantId)` (class) | `SuprSend.shared.changeTenant(tenantId, NONE / COPY / MOVE)` (instance), which can also move the push token |
| Preferences | Blocking, cached on disk, `PreferenceCallback` | Instant local update, sent 1 s later, result via `Emitter` |
| Inbox | ✅ `SuprsendInbox` | ❌ Removed |
| Dependencies | `libphonenumber`, `socket.io-client` | Both removed |

---

## 2. Architecture

### How a call runs

**v2**
```
App ──► user.set(...)  ──blocks the caller (must not run on the main thread)──► Server
                                                                    │
                                              ApiResponse returned ◄┘

App ──► user.setAsync(..., callback)
           │
           ▼
   1 shared background thread (queue: one call at a time) ──► Server
           │
           ▼
   callback on the main thread (on an exception: on the background thread)
```

**New**
```
Kotlin ──► suspend user.set(...)        (any thread, including main)
Java   ──► user.set(..., callback)      returns Cancellable
              │
              ▼
   background threads (Dispatchers.IO, in parallel) ──► Server
              │
              ▼
   suspend  → ApiResponse returned
   callback → called on the main thread (skipped if cancel() was called)
```

### Preference update

**v2**
```
updateCategoryPreference(...) ──blocks ~2 s──► Server ──► returns Response<JSONObject>
                                                     └──► PreferenceCallback.onUpdate (background thread)
```

**New**
```
updateCategoryPreference(...) ──► local data changed and returned at once
                                    │
                                    └─ 1 s later (last change per category wins) ──► Server
                                                                                       │
                     emitter: PREFERENCES_UPDATED  or  PREFERENCES_ERROR  (main thread) ◄┘
```

### identify (new)
```
identify(id, options)
  ├─ another user signed in? ──► error, nothing changes
  ├─ same user?              ──► only the token is updated, nothing sent
  └─ new user                ──► set user + token ──► send $identify
                                                      (skipped if this device identified this user before)
                                                      ├─ ok   ──► sync push token
                                                      └─ fail ──► session reset, app calls identify again
```

### Other changes
- **Token refresh:**
  - One refresh at a time; other requests wait and reuse the new token.
  - If the refresh fails, the request still goes out with the old token.
- **Token header:** sent on every request when a token is set. In v2 it was sent only when a refresh callback was set.
- **Push token:**
  - The SDK owns the device token, which it gets on `initialize` and in `onNewToken`.
  - It sends the token once per user + tenant.
  - `addFcmPush` / `removeFcmPush` are plain requests.
- **Preferences:**
  - Kept in memory only; the old disk cache is deleted on `initialize`.
  - New endpoints: `v2/subscriber/{id}/…` → `v1/user/{id}/preference/…`.
- **Logout (`reset`):** cancels queued preference updates, so they never reach the next user.
- **Network:** 15 s connect / 30 s read timeouts, UTF-8 bodies. `NetworkClient` is now internal.

---

## 3. Public API (new)

> Every method that calls the server has **two forms**:
> - Kotlin: `suspend fun x(...)` returns the response.
> - Java and Kotlin: `fun x(..., callback: ResponseCallback<T>)` returns `Cancellable`. The callback runs on the main thread.
>
> The tables show the `suspend` form. ✅ in **Cb** = it also has the callback form. 🆕 = not in v2.

### `SuprSend.shared`

| Method | Params | Returns | Cb |
|---|---|---|---|
| `identify` | `distinctId: String, options: IdentifyOptions? = null` | `ApiResponse` | ✅ |
| `isIdentified` | `checkUserToken: Boolean? = null` | `Boolean` | |
| `getDistinctId` | none | `String?` | |
| `getFcmToken` 🆕 | none | `String?` | |
| `track` | `eventName: String, properties: JSONObject? = null, options: TrackOptions? = null` | `ApiResponse` | ✅ |
| `reset` | `unSubscribeNotification: Boolean` | `ApiResponse` (v2: nothing) | ✅ |
| `changeTenant` 🆕 | `tenantId: String?, pushTokenAction: PushTokenAction` | `ApiResponse` | ✅ |
| `notificationClicked` | `notificationActionVo: NotificationActionVo, data: Map<String, String> = emptyMap()` | `Unit` | |
| `user` | property | `User` | |
| `emitter` 🆕 | property | `Emitter` | |

| Option class | Fields |
|---|---|
| `IdentifyOptions` 🆕 | `userToken: String? = null, tenantId: String? = null, refreshUserToken: RefreshUserToken? = null`. Java: `(userToken, tenantId, RefreshUserTokenCallback)` |
| `TrackOptions` 🆕 | `tenantId: String? = null` (applies to this one event only) |

### `SuprSend` (static)

| Method | Params | Returns | Cb |
|---|---|---|---|
| `shared` 🆕 | property (Java: `SuprSend.getShared()`) | `SuprSend` | |
| `initialize` | `context: Context, publicApiKey: String, appInfo: AppInfo? = null, clientInfo: ClientInfo? = null, host: String? = null` | `Unit` | |
| `setLogLevel` | `level: LogLevel` (moved here from the instance) | `Unit` | |
| `setLogger` | `loggerCallback: LoggerCallback` | `Unit` | |
| `setNotificationCallback` | `notificationCallbackListener: NotificationCallbackListener` | `Unit` | |

### `SuprSend.shared.user`

Every method returns `ApiResponse` and has the callback form ✅.

| Method | Params |
|---|---|
| `setPreferredLanguage` | `language: String` |
| `setTimezone` | `timezone: String` |
| `set` / `setOnce` | `key: String, value: Any` or `properties: JSONObject` |
| `unset` | `key: String` or `keys: List<String>` |
| `increment` | `key: String, value: Number` or `properties: Map<String, Number>` |
| `append` / `remove` | `key: String, value: Any` or `properties: JSONObject` |
| `addEmail` / `removeEmail` | `email: String` |
| `addSms` / `removeSms` | `mobile: String` (E.164, e.g. `+15555550100`) |
| `addWhatsapp` / `removeWhatsapp` | `mobile: String` (E.164) |
| `addSlack` / `removeSlack` | `properties: JSONObject` |
| `addMSTeams` / `removeMSTeams` | `properties: JSONObject` |
| `addFcmPush` / `removeFcmPush` | `token: String` |
| `preferences` | property → `Preferences` (Java: `getPreferences()`) |

### `user.preferences`

| Method | Params | Returns | Cb |
|---|---|---|---|
| `getPreferences` | `args: Args? = null` | `PreferenceAPIResponse` | ✅ |
| `getCategories` | `args: CategoryArgs? = null` | `CategoriesAPIResponse` | ✅ |
| `getCategory` | `category: String, args: Args? = null` | `CategoryAPIResponse` | ✅ |
| `getOverallChannelPreferences` | `args: Args? = null` | `PreferenceAPIResponse` | ✅ |
| `updateCategoryPreference` | `category: String, preference: PreferenceOptions, args: Args? = null` | `PreferenceAPIResponse` (instant) | |
| `updateChannelPreferenceInCategory` | `channel: String, preference: PreferenceOptions, category: String, args: Args? = null` | `PreferenceAPIResponse` (instant) | |
| `updateOverallChannelPreference` | `channel: String, preference: ChannelLevelPreferenceOptions, args: Args? = null` | `PreferenceAPIResponse` (instant) | |
| `updateDigestScheduleInCategory` 🆕 | `category: String, digestSchedule: UpdateCategoryDigestSchedulePayload, args: Args? = null` | `CategoryAPIResponse` | ✅ |
| `updatePropertiesInCategory` 🆕 | `category: String, properties: List<UpdateCategoryPropertyPayload>, args: Args? = null` | `CategoryAPIResponse` | ✅ |
| `data` | property | `PreferenceData?` (latest loaded data) | |
| `reset` | none | `Unit` | |

The 3 `update…Preference` methods are plain functions, safe on the main thread. The server's result comes through `emitter`.

| Args class | Fields (all optional, default `null`) |
|---|---|
| `Preferences.Args` | `tenantId: String?, showOptOutChannels: Boolean?, tags: PreferenceTags?, locale: String?` |
| `Preferences.CategoryArgs` | the same + `limit: Int?, offset: Int?` |

### `SuprSend.shared.emitter` 🆕

| Method | Params | Returns |
|---|---|---|
| `on` | `event: Emitter.Event, callback: (PreferenceAPIResponse) -> Unit` | `Emitter.Listener` |
| `off` | `listener: Emitter.Listener` | `Unit` |
| `off` | `event: Emitter.Event` | `Unit` |

Events: `PREFERENCES_UPDATED`, `PREFERENCES_ERROR`. Listeners run on the main thread.

### Main types

| Type | Shape |
|---|---|
| `ApiResponse` | `status: ResponseStatus, statusCode: Int?, body: String?, error: ResponseError?, exception: Exception?` + `isSuccess()` |
| `ResponseError` 🆕 | `type: ErrorType?, message: String?` |
| `ErrorType` | `VALIDATION_ERROR, NETWORK_ERROR, UNKNOWN_ERROR, PERMISSION_DENIED, UNSUPPORTED_ACTION, NOT_FOUND`, 🆕 `TOKEN_INVALID`, 🆕 `TOKEN_EXPIRED` |
| `ResponseCallback<T>` 🆕 | `onResponse(response: T)`, called on the main thread |
| `Cancellable` 🆕 | `cancel()` skips the callback; a request already sent still completes |
| `RefreshUserToken` 🆕 (Kotlin) | `suspend (oldUserToken: String, tokenPayload: JSONObject) -> String?` |
| `RefreshUserTokenCallback` (Java) | `refresh(oldUserToken: String, tokenPayload: JSONObject, completion: Completion)`, then call `completion.complete(userToken: String?)` |
| `PushTokenAction` 🆕 | `NONE` (keep on old tenant), `COPY` (add to new tenant), `MOVE` (remove from old, add to new) |
| `PreferenceAPIResponse` 🆕 | `status, statusCode, body: PreferenceData?, error: ResponseError?` + `isSuccess()` |
| `CategoryAPIResponse` 🆕 | the same, `body: Category?` |
| `CategoriesAPIResponse` 🆕 | the same, `body: CategoriesData?` (`meta` + `results: List<Category>`) |

**Preference data** (all immutable):
```
PreferenceData
 ├─ sections: List<Section>?
 │    └─ Section(name, description, subcategories: List<Category>?)
 │         └─ Category(name, category, description, preference, isEditable,
 │                     channels: List<CategoryChannel>?,
 │                     digestScheduleOptions: List<CategoryDigestSchedule>?   🆕
 │                     properties: List<CategoryProperties>?)                 🆕
 └─ channelPreferences: List<ChannelPreference>?   → ChannelPreference(channel, isRestricted)
```

**Enums:**
- `PreferenceOptions` (`OPT_IN`, `OPT_OUT`)
- `ChannelLevelPreferenceOptions` (`ALL`, `REQUIRED`)
- 🆕 `DigestFrequency`, `WeekDay`, `EditPolicy`, `PropertyValueType`
- Tags filter: `PreferenceTags.of(String)` or `PreferenceTags.of(Map)`

**Unchanged:**
- `NotificationCallbackListener`, `LoggerCallback`, `LogLevel`
- `AppInfo`, `ClientInfo`
- `SSFirebaseMessagingService`, `SSNotificationHelper.showSSNotification / showFCMNotification`
- `RemoteMessage.isSuprSendRemoteMessage / getCustomPushData / getRawNotification`

---

## 4. Removed / renamed (v2 → new)

### SuprSend and User

| v2 | New |
|---|---|
| `SuprSend.getInstance()` (Java: `SuprSend.Companion.getInstance()`) | `SuprSend.shared` (Java: `SuprSend.getShared()`) |
| `SuprSend.getInstance().setLogLevel(level)` | `SuprSend.setLogLevel(level)` (next to `setLogger`) |
| `SuprSend.changeTenant(tenantId)` (class) | `SuprSend.shared.changeTenant(tenantId, PushTokenAction.NONE)` (instance; `suspend` or callback) |
| `identify(distinctId, userToken, tenantId, refreshUserToken)`, blocking | `identify(distinctId, IdentifyOptions(userToken, tenantId, refreshUserToken))` |
| `identityAsync(…, ActionStatusCallback)` | `identify(distinctId, options, callback)` |
| `track(eventName)`, `track(eventName, properties)`, blocking | `track(eventName, properties?, options?)` |
| `trackEventAsync(…, ActionStatusCallback)` | `track(…, callback)` |
| `reset(…)`, returns nothing | `reset(…)`, returns `ApiResponse` |
| `resetAsync(…, ActionStatusCallback)` | `reset(…, callback)` |
| `user.xxx(…)`, blocking | `user.xxx(…)`, same name and params, `suspend` |
| `user.xxxAsync(…, ActionStatusCallback)` | `user.xxx(…, callback)` |
| `ActionStatusCallback.onComplete(ApiResponse)` | `ResponseCallback<ApiResponse>.onResponse(ApiResponse)` |
| `RefreshUserTokenCallback.getToken(distinctId): String` | Kotlin: `RefreshUserToken` lambda. Java: `RefreshUserTokenCallback.refresh(old, payload, completion)` |
| `SuprSend.setRefreshUserToken(callback)` | Pass it in `IdentifyOptions` |
| `ApiResponse.errorType`, `ApiResponse.message` | `ApiResponse.error?.type`, `ApiResponse.error?.message` |
| `SuprsendInbox`, the `inbox` package, `SuprSend.setInboxBaseUrl(url)` | ❌ Removed |
| `ApiResponse.toResponse()`, `app.suprsend.base.Response<T>` | ❌ Removed |

### Preferences

| v2 | New |
|---|---|
| `user.getPreferences()` | `user.preferences` (Java `getPreferences()` still works) |
| `setPreferenceConfig(tenantId, showOptOutChannels)` | `Preferences.Args(...)`, passed per call |
| `fetchUserPreference(fetchRemote = true)` | `getPreferences(args)` |
| `fetchUserPreference(fetchRemote = false)` | `preferences.data` |
| `fetchCategories(limit, offset)` → `Response<JSONObject>` | `getCategories(CategoryArgs(limit = …, offset = …))` → typed `CategoriesData` |
| `fetchCategory(category)` → `Response<JSONObject>` | `getCategory(category, args)` → typed `Category` |
| `fetchOverallChannelPreferences()` | `getOverallChannelPreferences(args)` |
| `updateCategoryPreference(category, preference)`, blocks ~2 s | `updateCategoryPreference(category, preference, args)`, instant |
| `updateChannelPreferenceInCategory(category, channel, preference)` | `updateChannelPreferenceInCategory(channel, preference, category, args)` ⚠️ **param order changed** |
| `updateOverallChannelPreference(channel, ChannelPreferenceOptions)` | `updateOverallChannelPreference(channel, ChannelLevelPreferenceOptions, args)` |
| `registerCallback(PreferenceCallback)` / `unRegisterCallback()` | `emitter.on(…)` / `emitter.off(…)` |
| `SubCategory`, `Channel`, `ChannelPreferenceOptions` | `Category`, `CategoryChannel`, `ChannelLevelPreferenceOptions` |
| `Section.subCategories`, `.preferenceOptions` | `Section.subcategories`, `.preference` |
| `PreferenceOptions.getNetworkName()` | `PreferenceOptions.wireValue` |
| `NoInternetException` | ❌ Removed (offline returns `ErrorType.NETWORK_ERROR`) |

### Other public items removed
- Extensions `isValidEmail()`, `Boolean?.isTrue()`, `Any?.convertToList()`, and `createSubUrl()`
- `InBoxStyleVo`, `NotificationVo.inboxStyleVo`, `BigTextVo.title` / `contentText`
- `SSFirebaseMessagingService.TAG`, `NetworkType.readableName`
- Now internal: `NetworkClient`, `NetworkType`, `PeriodicJob`, `SuprSend.initCache()`, `SuprSend.initialize(context, host)`

---

## 5. Behaviour changes (same API, different result)

| What | Before (v2) | Now |
|---|---|---|
| App restart | User restored from disk | Call `identify` again; until then `isIdentified()` is `false` |
| `identify` same user again (after restart) | Could fail with "User already loggedin" | Works: only updates the token, sends nothing |
| `identify` fails | Retried silently by later calls | Session is reset; the app calls `identify` again |
| `identify` before `initialize` | Failed but left the user set | Returns `VALIDATION_ERROR`, changes nothing |
| Token header | Sent only if a refresh callback was set | Sent whenever a token is set |
| `token_invalid` reply | Token cleared + refresh | Returned as `ErrorType.TOKEN_INVALID` |
| HTTP errors | Always reported as 500, no reason | Real status code + server's reason in `error` |
| Phone check | `libphonenumber` (real-number check) | E.164 format only: `^\+[1-9]\d{1,14}$` |
| Email check | Android `Patterns.EMAIL_ADDRESS` | `\S+@\S+\.\S+` (same as web/Swift) |
| Reserved keys | Dropped if `$` is anywhere in the key | Dropped only if the key starts with `$` or `ss_` |
| Nothing left to send (e.g. `set(JSONObject())`) | Empty request sent, success | `VALIDATION_ERROR` "data provided is empty" |
| List/Map value in `set`, `append`, … | Sent as text `"[a, b]"` | Sent as a JSON array/object |
| `track("")` | Sent | `VALIDATION_ERROR` "event name is missing" |
| Non-English text (Hindi, emoji, …) | Corrupted | Sent correctly (UTF-8) |
| Push token | Sent after `$identify`; one saved token counted as "sent" for every user and tenant | Tracked per user + tenant; a failed send is retried on the next launch |
| `addFcmPush` / `removeFcmPush` | Changed the saved device token | Only send the request |
| Notification delivered / clicked / dismissed events | Included `tenant_id` | No `tenant_id`; the server finds it from the notification id |
| Logger callback | Got every message | Only messages ≥ `setLogLevel` (default `OFF`) |
| Reset callback | `resetAsync` never called back on success | `reset(…, callback)` always calls back |
| Push rendering | A bad payload or huge image could crash or hang | Guarded; images limited to 5 MB, with timeouts |
