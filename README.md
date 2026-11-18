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

## Preferences

Preferences work like the Swift and web SDKs (`v1/user/{distinct_id}/preference/` APIs).

```kotlin
val preferences = SuprSend.getInstance().user.preferences
val emitter = SuprSend.getInstance().emitter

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
Preferences preferences = SuprSend.getInstance().getUser().getPreferences();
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
- Breaking: preferences API rewritten for parity with the Swift SDK (see "Migrating from 2.x")
- Feature: digest schedule and category properties
- Fix: rapid edits to the same category no longer drop earlier changes
- Fix: preference values are sent correctly on Turkish-locale devices
- Fix: HTTP 4xx responses report their real status code instead of 500

2.0.0
- Feature: JWT support on 2.0.0
```
