# Events and User methods

Call [identify](../README.md#2-authenticate-user) first: before it, these methods return "User isn't authenticated. Call identify method before performing any action" and send nothing.

## Trigger Events

You can trigger events from the app to SuprSend using the `track` method. This can be used to trigger [event-based workflows](https://docs.suprsend.com/docs/trigger-workflow#event-based-trigger).

```kotlin
suspend fun track(eventName: String, properties: JSONObject? = null, options: SuprSend.TrackOptions? = null): ApiResponse
```

```kotlin
val response = SuprSend.shared.track("test", JSONObject().put("name", "john doe"))

// attribute a single event to a tenant in multi-tenant workspaces
val response = SuprSend.shared.track("test", JSONObject().put("name", "john doe"), SuprSend.TrackOptions(tenantId = "tenant-1"))
```

```java
// Java
SuprSend.getShared().track("test", response -> { });
SuprSend.getShared().track("test", new JSONObject(Collections.singletonMap("name", "john doe")), response -> { });
SuprSend.getShared().track("test", new JSONObject(), new SuprSend.TrackOptions("tenant-1"), response -> { });
```

| Properties  | Description                                                                                                                                                                                                                                                                                                       |
| :---------- | :---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| eventName\* | Name of the event. A blank name returns `VALIDATION_ERROR` "event name is missing" and sends nothing.                                                                                                                                                                                                             |
| properties  | Properties of the event. Keys starting with `$` or `ss_` are reserved for SuprSend and dropped.                                                                                                                                                                                                                   |
| tenantId    | Needed only when your workspace has multiple tenants. Attributes this single event to that tenant. Defaults to the active tenant set in [identify](../README.md#2-authenticate-user) or [changeTenant](../README.md#change-active-tenant). Passing it here doesn't change the active tenant of the session. |

If you are passing `tenantId` in track method, make sure it matches `scope.tenant_id` passed while creating [userToken](https://docs.suprsend.com/docs/client-authentication#2-creating-signed-user-jwt-token) else error will be thrown due to scope mismatching.

**Returns:** `ApiResponse`

## Update user profile

**Returns:** `ApiResponse` for every method below.

### Update user channels

Set user channel related information using following methods. It's recommended to use SuprSend's Backend SDKs to set user channels instead of Client SDKs.

```kotlin
val user = SuprSend.shared.user

user.addEmail(email: String)
user.removeEmail(email: String)

// mobile should be as per E.164 standard: https://www.twilio.com/docs/glossary/what-e164
user.addSms(mobile: String)
user.removeSms(mobile: String)

// mobile should be as per E.164 standard
user.addWhatsapp(mobile: String)
user.removeWhatsapp(mobile: String)

user.addSlack(properties: JSONObject)
user.removeSlack(properties: JSONObject)

user.addMSTeams(properties: JSONObject)
user.removeMSTeams(properties: JSONObject)

user.addFcmPush(token: String)
user.removeFcmPush(token: String)
```

### Update user properties

This is the list of available user update methods:

#### Set Timezone

This method will set the user's timezone. Timezone value should be in [IANA timezone format](https://timeapi.io/documentation/iana-timezones).

```kotlin
user.setTimezone(timezone: String)
```

```kotlin
user.setTimezone("America/Bogota")
```

#### Set Language

This method will set the user's preferred language. Language value should be in [ISO 639-1 Alpha-2 format](https://gist.github.com/jrnk/8eb57b065ea0b098d571).

```kotlin
user.setPreferredLanguage(language: String)
```

```kotlin
user.setPreferredLanguage("en")
```

#### Set Location

This method will send the user's location for the active tenant set in [identify](../README.md#2-authenticate-user) or [changeTenant](../README.md#change-active-tenant). The SDK doesn't read the device location or ask for location permission: your app gets the location and passes it here.

```kotlin
user.setLocation(location: UserLocation)

UserLocation(
    lat: Double,
    lng: Double,
    accuracyMeters: Double,
    recordedAt: Long? = null,
    permission: LocationPermission? = null,
    precision: String? = null
)
```

```kotlin
user.setLocation(UserLocation(12.9716, 77.5946, 20.0))

// from an android.location.Location
user.setLocation(
    UserLocation(
        lat = location.latitude,
        lng = location.longitude,
        accuracyMeters = location.accuracy.toDouble(),
        recordedAt = location.time,
        permission = LocationPermission.WHILE_USING,
        precision = "fine"
    )
)
```

```java
// Java
user.setLocation(new UserLocation(12.9716, 77.5946, 20.0), response -> { });
user.setLocation(new UserLocation(12.9716, 77.5946, 20.0, location.getTime(), LocationPermission.WHILE_USING, "fine"), response -> { });
```

| Properties       | Description                                                                                                                                                                              |
| :--------------- | :--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| lat\*            | Latitude, from -90 to 90.                                                                                                                                                                |
| lng\*            | Longitude, from -180 to 180.                                                                                                                                                             |
| accuracyMeters\* | Accuracy radius in meters, 0 or more. Locations less accurate than 500 m are accepted but dropped by SuprSend, so request precise location in your app.                                 |
| recordedAt       | When the location was captured, in milliseconds since the epoch (same as `Location.time`). Defaults to the time of the call.                                                                             |
| permission       | The app's location permission state, if known: `ALWAYS`, `WHILE_USING`, `GRANTED`, `DENIED`, `RESTRICTED`, `PROMPT` or `UNKNOWN`. Prefer `ALWAYS` or `WHILE_USING` over `GRANTED`.       |
| precision        | The location precision the user granted, as the OS reports it: `fine` when `ACCESS_FINE_LOCATION` is granted, `coarse` when only `ACCESS_COARSE_LOCATION` is. Sent as passed.            |

In Java, trailing optional values can be left out of the `UserLocation` constructor; pass `null` to skip one in the middle.

An out-of-range value, `NaN` or infinity returns `VALIDATION_ERROR` and sends nothing. `precision` isn't checked. The location isn't queued when the device is offline: the call returns the error and your app can send again later.

If you are using [userToken](https://docs.suprsend.com/docs/client-authentication#2-creating-signed-user-jwt-token), make sure the active tenant matches `scope.tenant_id` passed while creating it else error will be thrown due to scope mismatching.

#### Set

Set is used to set the custom user property or properties. If the property is already present, its value will be replaced.

```kotlin
user.set(key: String, value: Any)
user.set(properties: JSONObject)
```

```kotlin
user.set("name", "John Doe")
user.set(JSONObject().put("name", "John Doe").put("designation", "manager"))
```

#### Unset

This method will remove user properties.

```kotlin
user.unset(key: String)
user.unset(keys: List<String>)
```

```kotlin
user.unset("wishlist")
user.unset(listOf("wishlist", "cart"))
```

#### Append

This method will add a value to the list for a given property.

```kotlin
user.append(key: String, value: Any)
user.append(properties: JSONObject)
```

```kotlin
user.append("wishlist", "iphone12")
user.append(JSONObject().put("wishlist", "iphone12").put("cart", "Apple airpods"))
```

#### Remove

This method will remove a value from the list for a given property.

```kotlin
user.remove(key: String, value: Any)
user.remove(properties: JSONObject)
```

```kotlin
user.remove("wishlist", "iphone12")
user.remove(JSONObject().put("wishlist", "iphone12").put("cart", "Apple airpods"))
```

#### SetOnce

This method is similar to the set method, but values once set cannot be updated.

```kotlin
user.setOnce(key: String, value: Any)
user.setOnce(properties: JSONObject)
```

```kotlin
user.setOnce("DOB", "1991-10-02")
user.setOnce(JSONObject().put("first_login", "2021-11-02").put("DOB", "1991-10-02"))
```

#### Increment

Add the given amount to an existing user property. If the user does not already have the associated property, the amount will be added to zero. To reduce a property, provide a negative number as the value.

```kotlin
user.increment(key: String, value: Number)
user.increment(properties: Map<String, Number>)
```

```kotlin
user.increment("login_count", 1)
user.increment(mapOf("login_count" to 1, "order_count" to 1))
```

```java
// Java: every method above takes a trailing callback
User user = SuprSend.getShared().getUser();
user.set("name", "John Doe", response -> { });
user.unset(Arrays.asList("wishlist", "cart"), response -> { });
```

> **Note**
>
> - Keys starting with `ss_` or `$` will be ignored. If no key is left, the call returns `VALIDATION_ERROR` "data provided is empty" and sends nothing.
> - With the `key, value` forms, a list, set, map or array value is sent as a JSON array or object, e.g. `set("tags", listOf("a", "b"))`. Values inside it follow `JSONObject.wrap`, so an enum or custom class inside a list is sent as `null`. In a `JSONObject` you build yourself, use `JSONArray` and `JSONObject` for lists and maps.
> - With the `key, value` forms, always pass the value: inside a coroutine, `set("plan") { … }` passes the lambda as the value, not as a callback.
