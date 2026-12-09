# Preferences

### Pre-Requisites

- Integration of the [Android SDK](../README.md), with the user identified
- [Configure preference categories](https://docs.suprsend.com/docs/user-preferences#setting-up-preference-categories) on SuprSend dashboard

## Understanding preference structure

This is how a typical preference page will look like:

![Preference structure](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/full-pref-structure.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=46051ca09456c491a19ae6ddb0c45c4b)

Preference Page contains 2 sections:

1. Category-level preference settings (Sections)

   - [Sections](#11-sections)
   - [Categories](#12-categories-sections---sub-categories)
   - [Category Channel](#13-category-channels-sections---sub-categories---channels)

   ![Category level preferences](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-preferences-1.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=bafabe25e611cd63e3a3b3ccce751f92)

2. [Overall Channel-level preference](#2-overall-channel-preferences)

![Overall channel level preferences](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-preferences-2.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=fd37373b6f2f1d5ed5cd42500bc2e53d)

### Preferences data structure

All models are immutable Kotlin data classes in `app.suprsend.user.preference`. Every change produces a new copy, so they are safe to share across threads and to hand straight to a RecyclerView `DiffUtil`.

```kotlin
data class PreferenceData(
    val sections: List<Section>? = null,
    val channelPreferences: List<ChannelPreference>? = null
)

data class ChannelPreference(
    val channel: String,
    val isRestricted: Boolean
)

data class Section(
    val name: String? = null,
    val description: String? = null,
    val subcategories: List<Category>? = null
)

data class Category(
    val name: String,
    val category: String,
    val description: String? = null,
    val preference: PreferenceOptions,
    val isEditable: Boolean,
    val channels: List<CategoryChannel>? = null,
    val digestScheduleOptions: List<CategoryDigestSchedule>? = null,
    val properties: List<CategoryProperties>? = null
)

data class CategoryChannel(
    val channel: String,
    val preference: PreferenceOptions,
    val isEditable: Boolean
)

enum class PreferenceOptions { OPT_IN, OPT_OUT }

enum class ChannelLevelPreferenceOptions { ALL, REQUIRED }
```

Example, as JSON from the server (the SDK maps `is_editable` to `isEditable`, `channel_preferences` to `channelPreferences`, and so on):

```json
{
  "sections": [
    {
      "name": null,
      "subcategories": [
        {
          "name": "Payment and History",
          "category": "payment-and-history",
          "description": "Send updates related to my payment history.",
          "preference": "opt_in",
          "is_editable": false,
          "channels": [
            { "channel": "androidpush", "preference": "opt_in", "is_editable": true },
            { "channel": "email", "preference": "opt_in", "is_editable": false }
          ]
        }
      ]
    },
    {
      "name": "Product Updates",
      "description": "Non-marketing notifications related to authentication, activity updates, reminders etc.",
      "subcategories": [
        {
          "name": "Newsletter",
          "category": "newsletter",
          "description": "Send updates on new feature in the product",
          "preference": "opt_in",
          "is_editable": true,
          "channels": [
            { "channel": "androidpush", "preference": "opt_in", "is_editable": true },
            { "channel": "email", "preference": "opt_out", "is_editable": false }
          ]
        }
      ]
    }
  ],
  "channel_preferences": [
    { "channel": "androidpush", "is_restricted": false },
    { "channel": "email", "is_restricted": true }
  ]
}
```

### 1.1 Sections

This contains the name, description, and subcategories. Loop through the sections list, and for every section item show the heading if there is a name and description, then loop through its subcategories list and show all subcategories under that section heading.

Subcategories can exist without sections as the section is an optional field. In that case, the section's name will not be available. For sections where the name is not present, you can directly show its subcategories list without showing Heading for the section in UI.

![Sections](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-sections.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=ed2462d6b94cea40d797de056896509a)

| Property      | Description                                               |
| :------------ | :-------------------------------------------------------- |
| name          | name of the section                                       |
| description   | description of the section                                |
| subcategories | data of all sub-categories to be shown inside the section |

### 1.2 Categories (sections -> sub-categories)

This is the place where the user sets their category-level preferences. While looping through the subcategories list, show the name and description of every subcategory item in the UI.

![Categories](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-category.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=286bb93a230fccaa45ab9d9f0acd5eb8)

| Property              | Description                                                                                                                                          |
| :-------------------- | :--------------------------------------------------------------------------------------------------------------------------------------------------- |
| category              | This key is the id of the category which is used while updating the preference.                                                                      |
| name                  | name of the category to be shown on the UI                                                                                                           |
| description           | description of the category to be shown on the UI                                                                                                    |
| preference            | This key indicates if the category's preference switch is on or off: **OPT_IN** when the switch is on and **OPT_OUT** when the switch is off          |
| isEditable            | Indicates if the preference switch button is disabled or not. If its value is false then the preference setting for that category can't be edited    |
| channels              | data of all category channels to be shown below the sub-category. Loop through it to show checkboxes under every subcategory item.                   |
| digestScheduleOptions | The digest schedules the user can choose for this category; null when the category has no digest. See [Digest schedules](#digest-schedules).        |
| properties            | Custom properties for this category, one entry per property; null when there are none. See [Category properties](#category-properties).             |

### 1.3 Category channels (sections -> sub-categories -> channels)

This contains a list of channels, channel preference status and whether it's editable or not. While looping through the subcategory list, loop through every subcategory item's channels list and show a checkbox for every channel.

![Category channels](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-category-channels.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=489568f7581a820518898ee90300df01)

| Property   | Description                                                                                                                                  |
| :--------- | :------------------------------------------------------------------------------------------------------------------------------------------- |
| channel    | name of the channel to be shown on UI. The same key will be used as id of the channel while updating the preference.                         |
| preference | This key indicates if the channel's preference switch is on or off: OPT_IN when the switch is on and OPT_OUT when the switch is off         |
| isEditable | Indicates if the preference checkbox is disabled or not. If its value is false then the preference setting for that channel can't be edited |

### 2. Overall channel preferences

It's a list of all channel-level preferences. Loop through the list and for each item, show the UI as given in the below image.

![Overall channel preferences](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-preferences-2.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=fd37373b6f2f1d5ed5cd42500bc2e53d)

| Property     | Description                                                                                                                                                                                                                                                                                    |
| :----------- | :--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| channel      | name of the channel to be shown on UI. The same key will be used as id of the channel while updating the preference.                                                                                                                                                                           |
| isRestricted | This key indicates the restriction level of channel. If restricted, notification will only be sent in the category where this channel is added as mandatory in preference category settings. **True** means Required radio button is selected. **False** means All radio button is selected. |

### Digest schedules

When a category has a digest, `digestScheduleOptions` lists the schedules the user can choose. The active one has `isUserSelected`; when the user hasn't chosen one, it's the one with `isDefault`.

```kotlin
data class CategoryDigestSchedule(
    val id: String,                // pass it to updateDigestScheduleInCategory to choose this schedule
    val label: String,
    val frequency: DigestFrequency, // INSTANTLY, MINUTELY, HOURLY, DAILY, WEEKLY, MONTHLY, WEEKLY_MONDAY_TO_FRIDAY
    val interval: Int?,            // repeat interval in frequency units; null for INSTANTLY
    val weekdays: DigestScheduleField<List<WeekDay>>?,
    val monthdays: DigestScheduleField<List<MonthDay>>?,
    val time: DigestScheduleField<String>?,
    val dtstart: DigestScheduleField<String>?,
    val isDefault: Boolean,
    val isUserSelected: Boolean
)

// The field's default, the user's value (null when not set), and whether the user can change it.
data class DigestScheduleField<T>(
    val editPolicy: EditPolicy?, // LOCKED or EDITABLE
    val defaultValue: T,
    val value: T?
)

data class MonthDay(
    val pos: Int,                  // 1-based position in the month; negative counts from the end
    val day: List<WeekDay>? = null
)
```

### Category properties

`properties` lists the custom properties configured on the category, with the user's value.

```kotlin
data class CategoryProperties(
    val key: String,               // pass it to updatePropertiesInCategory
    val value: PropertyValue?,     // the user's value
    val label: String,
    val editPolicy: EditPolicy,
    val isOptional: Boolean,
    val isOverridden: Boolean,
    val valueType: PropertyValueType, // INTEGER, STRING, STRING_CHOICE, LIST_CHOICE, STRING_DYNAMIC, LIST_DYNAMIC
    val dynamicChoicesKey: String?,
    val defaultValue: PropertyValue,
    val choices: List<ChoiceItem>?  // label and value of each choice, for the choice types
)

// A string, a number, or a list of strings. Create one with PropertyValue.of(…).
sealed class PropertyValue {
    data class StringValue(val value: String) : PropertyValue()
    data class NumberValue(val value: Double) : PropertyValue()
    data class ListValue(val value: List<String>) : PropertyValue()
}
```

## Integration

```kotlin
val preferences = SuprSend.shared.user.preferences // Java: SuprSend.getShared().getUser().getPreferences()
```

The read methods and the digest schedule and properties updates come in two forms: a `suspend` function (Kotlin), and the same parameters plus a trailing `ResponseCallback` (Java and Kotlin) that runs on the main thread and returns a `Cancellable`. The other update methods are plain functions that are safe to call on the main thread.

### Get preferences data

Use this method to get preferences data and create the preferences UI by following the above sections. This method should be called first before any update preference methods.

```kotlin
suspend fun getPreferences(args: Preferences.Args? = null): PreferenceAPIResponse
```

```kotlin
lifecycleScope.launch {
    val response = preferences.getPreferences(Preferences.Args(tenantId = "tenant", locale = "es"))
    if (response.isSuccess()) render(response.body) else showError(response.error?.message)
}

// Callback form. Kotlin 1.3: pass `ResponseCallback { response -> … }` instead of a bare lambda.
val request = preferences.getPreferences(Preferences.Args(tenantId = "tenant")) { response -> render(response.body) }
// later, e.g. in onDestroy(): request.cancel()
```

| Argument (optional) | Description |
| :------------------ | :---------- |
| `tenantId` | Tenant identifier for loading per-tenant preferences. Defaults to the active tenant set in [identify](../README.md#2-authenticate-user) or [changeTenant](../README.md#change-active-tenant). Passing it explicitly overrides the active tenant for that call. |
| `showOptOutChannels` | Whether to include channels the user has opted out of. Defaults to `true`. |
| `tags` | Filter categories by tags. Used to filter preference categories based on user's roles, department or teams (see [Tags](https://docs.suprsend.com/docs/notification-category#tags)). Pass `PreferenceTags.of("tag")` for a string or `PreferenceTags.of(mapOf(…))` for a map, which is sent as JSON. |
| `locale` | Locale code (for example, `es`, `fr`, `de`, `es-AR`) to fetch preference translations in user's locale. When provided, category names and descriptions will be returned in the specified locale. If a translation is missing for the requested locale, the system automatically falls back in this order: `locale-region` (for example, `es-AR`) → `locale` (for example, `es`) → `en` (English - always available). |

The arguments are saved, and later update calls reuse them. The data is saved too: `preferences.data` returns the latest `PreferenceData`, or null before `getPreferences` succeeds. It's kept in memory only.

If you are passing `tenantId` in preference methods, make sure it matches `scope.tenant_id` passed while creating [userToken](https://docs.suprsend.com/docs/client-authentication#2-creating-signed-user-jwt-token) else error will be thrown due to scope mismatching.

**Returns:** `PreferenceAPIResponse`, whose `body` is the `PreferenceData`

```kotlin
data class PreferenceAPIResponse(
    val status: ResponseStatus,
    val statusCode: Int? = null,
    val body: PreferenceData? = null,
    val error: ResponseError? = null
) {
    fun isSuccess(): Boolean
}
```

### Update category preference

This is the category-level switch: it opts the user in or out of a whole category. Call it when the user toggles the category's switch. Show the switch as on when the category's `preference` is `OPT_IN`, and disable it when `isEditable` is false. Calling it for a category that isn't editable returns "Category preference is not editable".

```kotlin
fun updateCategoryPreference(category: String, preference: PreferenceOptions, args: Preferences.Args? = null): PreferenceAPIResponse
```

```kotlin
categorySwitch.isChecked = category.preference == PreferenceOptions.OPT_IN
categorySwitch.isEnabled = category.isEditable
categorySwitch.setOnCheckedChangeListener { _, isChecked ->
    val response = preferences.updateCategoryPreference(category.category, PreferenceOptions.from(isChecked))
    if (response.isSuccess()) render(response.body) else showError(response.error?.message)
}
```

**Returns:** `PreferenceAPIResponse` with the updated local data

### Update channel preference in category

Calling this method will opt-in/opt-out users from that category-level channel. When the category's channel checkbox is editable and the user clicks on the checkbox you can call this method. Opting in to a channel also opts in its category.

```kotlin
fun updateChannelPreferenceInCategory(
    channel: String,
    preference: PreferenceOptions,
    category: String,
    args: Preferences.Args? = null
): PreferenceAPIResponse
```

```kotlin
render(preferences.updateChannelPreferenceInCategory("email", PreferenceOptions.OPT_IN, "newsletter").body)
```

**Returns:** `PreferenceAPIResponse` with the updated local data

![Update channel preference in category](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-update-channel-preference-in-category.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=29a092367c0a467a152bc6fd6bb0421e)

### Update overall channel preference

This method updates the channel-level preference of the user.

```kotlin
fun updateOverallChannelPreference(
    channel: String,
    preference: ChannelLevelPreferenceOptions,
    args: Preferences.Args? = null
): PreferenceAPIResponse
```

```kotlin
render(preferences.updateOverallChannelPreference("email", ChannelLevelPreferenceOptions.REQUIRED).body)
```

**Returns:** `PreferenceAPIResponse` with the updated local data

![Update overall channel preference](https://mintcdn.com/suprsend/ysJyO3LOXwZ5L098/images/docs/mobile-overall-update-channels.png?fit=max&auto=format&n=ysJyO3LOXwZ5L098&q=85&s=43fae7ed01bbb0ddde7ca1ae7fe425f4)

#### How these three updates work

They are optimistic: the method changes `preferences.data` at once and returns it, so update the UI with the returned `body`. The request is sent 1 second later in the background, and rapid changes to the same category (or channel) are combined into one request. The server's result arrives through the [event listeners](#event-listeners). After a failed update, the optimistic change stays in `data` until the next `getPreferences`.

They return an error and change nothing when:

| Case                                                | `error.message`                                        |
| :-------------------------------------------------- | :----------------------------------------------------- |
| `getPreferences` hasn't succeeded yet               | "Call getPreferences method before performing action" |
| The category isn't in the data                      | "Category not found"                                   |
| The category isn't editable                         | "Category preference is not editable"                  |
| The channel isn't in the category                   | "Category's channel not found"                         |
| The channel isn't editable                          | "Channel preference is not editable"                   |
| The channel isn't in the overall channel preferences | "Channel data not found"                               |

Setting the value a category or channel already has returns success and sends nothing.

### Update digest schedule in category

Changes how often the user receives a digest for a category. Pass the `id` of one of the category's `digestScheduleOptions` and only the fields you want to change; a field can be changed when its `editPolicy` is `EDITABLE`. Unlike the preference toggles above, this call is not debounced: the request is sent immediately and the method waits for it. On success the returned response's `body` is the server's updated `Category`. That category is also merged into `preferences.data`, and `PREFERENCES_UPDATED` fires with the full data. On failure the returned response carries the error and `PREFERENCES_ERROR` fires.

```kotlin
val response = preferences.updateDigestScheduleInCategory(
    category = "newsletter",
    digestSchedule = UpdateCategoryDigestSchedulePayload(
        id = "schedule_id",
        time = "09:00",
        weekdays = listOf(WeekDay.MONDAY, WeekDay.FRIDAY)
    )
)
```

`UpdateCategoryDigestSchedulePayload` takes `id` and the optional `time`, `dtstart`, `weekdays` and `monthdays`; fields left null are unchanged.

**Returns:** `CategoryAPIResponse`

### Update properties in category

Sets the user's value for a custom property on a category. Take `key`, `valueType` and `choices` from the category's `properties`. Values are a string, a number or a list of strings, created with `PropertyValue.of(…)`. Like the digest schedule call, this is sent immediately, not debounced, and fires the same events.

```kotlin
val response = preferences.updatePropertiesInCategory(
    category = "newsletter",
    properties = listOf(UpdateCategoryPropertyPayload(key = "region", value = PropertyValue.of("us")))
)
```

**Returns:** `CategoryAPIResponse`

### Event listeners

All preference update APIs are optimistic updates. The actual API call happens in the background with a 1 second debounce, so the SDK provides event listeners to get the updated preference data based on the API call's status. Listen to these events and update the UI accordingly.

`on` returns a listener handle. Listeners run on the main thread and are not removed automatically, so call `off` with the handle when the screen goes away, or `off(Emitter.Event.PREFERENCES_ERROR)` to drop every listener for an event. Events are not replayed to listeners registered later.

```kotlin
val emitter = SuprSend.shared.emitter

// e.g. in onStart()
val updated = emitter.on(Emitter.Event.PREFERENCES_UPDATED) { response -> render(response.body) }
val failed = emitter.on(Emitter.Event.PREFERENCES_ERROR) { response -> showError(response.error?.message) }

// e.g. in onStop()
emitter.off(updated)
emitter.off(failed)
```

| Event                 | Payload                                                         |
| :-------------------- | :-------------------------------------------------------------- |
| `PREFERENCES_UPDATED` | A `PreferenceAPIResponse` whose `body` is the full, current data |
| `PREFERENCES_ERROR`   | A `PreferenceAPIResponse` whose `error` says why the update failed |

For `PREFERENCES_ERROR` you could show an error toast. For `PREFERENCES_UPDATED` you could update the UI with the latest data passed to the listener.

### Tenants and logout

- Updates go to the tenant the preferences were loaded for, even after `changeTenant`. Call `getPreferences` again after `changeTenant` to load and edit the new tenant's preferences.
- Logging out with `SuprSend.shared.reset(…)` clears `preferences.data` and cancels queued updates, so a change made just before logout is never sent for the next user.

### Java

```java
Preferences preferences = SuprSend.getShared().getUser().getPreferences();
Cancellable request = preferences.getPreferences(response -> render(response.getBody()));
// later, e.g. in onDestroy(): request.cancel();

PreferenceAPIResponse updated = preferences.updateCategoryPreference("newsletter", PreferenceOptions.OPT_OUT);

// Emitter listeners are Kotlin functions, so return Unit.INSTANCE.
Emitter.Listener listener = SuprSend.getShared().getEmitter().on(Emitter.Event.PREFERENCES_UPDATED, response -> {
    render(response.getBody());
    return Unit.INSTANCE;
});
```

## Example

For a complete preferences screen, see the example app's [PreferencesActivity.kt](../app/src/main/java/app/suprsend/android/PreferencesActivity.kt) and [PreferenceAdapter.kt](../app/src/main/java/app/suprsend/android/PreferenceAdapter.kt).
