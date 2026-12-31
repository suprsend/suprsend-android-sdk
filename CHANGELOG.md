# Changelog

## 3.1.1

### Changed

- `identify` now also sends `$anon_id` in the `$identify` event, set to the user's distinct id like `$identified_id`.

## 3.1.0

### Added

- `user.setLocation(UserLocation(lat, lng, accuracyMeters, recordedAt, permission, precision))` sends the user's location for the active tenant. `permission` is the new `LocationPermission` enum, and `precision` is the precision the user granted (`fine` or `coarse`), sent as passed. See [Set Location](docs/events-and-user-methods.md#set-location).

### Fixed

- Signing in again after logout as the same user sends `$identify` again, so the server checks the user token. 3.0.0 skipped the request for the last signed-in user and returned success even when the token was missing, expired or invalid.

## 3.0.0

Major release. See the [migration guide](docs/migration-guide.md) to upgrade from 2.x.

### Breaking

- `SuprSend.getInstance()` is replaced by `SuprSend.shared` (Java: `SuprSend.getShared()`).
- `identify`, `track`, `reset`, `changeTenant` and the `user` methods are `suspend` functions with callback overloads. The blocking and `…Async` methods and `ActionStatusCallback` are removed.
- Call `identify` on every app launch: the SDK no longer restores the user. It takes `IdentifyOptions(userToken, tenantId, refreshUserToken)`.
- The token refresh callback gets the old token and its payload and returns the new token. `setRefreshUserToken` and `RefreshUserTokenCallback.getToken` are removed.
- Failures are reported in `ApiResponse.error` (`ResponseError(type, message)`), replacing `errorType` and `message`.
- `changeTenant(tenantId, pushTokenAction)` is now an instance method.
- `setLogLevel` moved to the class: `SuprSend.setLogLevel(level)`.
- The preferences API is rewritten (see the [migration guide](docs/migration-guide.md#preferences)).
- The inbox and unused public APIs are removed (listed in the [migration guide](docs/migration-guide.md#removed)).

### Added

- `changeTenant` can copy or move this device's push token to the new tenant (`PushTokenAction.COPY` / `MOVE`).
- `TrackOptions(tenantId)` attributes a single event to a tenant.
- Digest schedules and category properties in preferences, with `updateDigestScheduleInCategory` and `updatePropertiesInCategory`.
- `getFcmToken()` returns this device's FCM token.

### Changed

- The user token is refreshed 30 s before it expires.
- The push token is sent at `identify` only when the server doesn't have it yet for that user and tenant.
- `user.addFcmPush` and `removeFcmPush` only send the request; the SDK manages this device's token itself.
- Only keys starting with `$` or `ss_` are dropped from user properties and events.

### Fixed

- Callbacks are always delivered on the main thread.
- Errors carry the server's reason and the real HTTP status code.
- Non-ASCII text in events, user properties and preferences is no longer corrupted.
- Malformed push payloads and large notification images no longer crash the app.
- Network requests time out, and failed notification events are retried.
- Tapping a notification's body no longer triggers one of its buttons.
- Rapid preference changes to the same category are no longer lost.
- Preference updates go to the tenant the preferences were loaded for, even after `changeTenant`.
- List and map values in user properties are sent as JSON.

## 2.0.0

### Added

- JWT support
