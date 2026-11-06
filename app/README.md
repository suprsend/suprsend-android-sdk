# Android example app

A small Android app that uses the [SuprSend Android SDK](../sdk) from this repository (the local `:sdk` module).
It follows the Swift SDK's example app screen for screen, without the inbox.

## What it covers

- **Login screen**: enter a distinct id (and optional tenant) to identify the user, with or without a JWT user token.
- **Home screen**:
  - switch the active tenant
  - open Preferences
  - track an event
  - every user method (`set`, `setOnce`, `increment`, `append`, `remove`, `unset`, each in key/value and dictionary form)
  - every channel method (email, SMS, WhatsApp, Slack, MS Teams, Android push, language, timezone)
  - logout
- **Preferences screen**: category toggles, channel pills, and per-channel "All / Required" controls. Changes show at once; the SDK sends them about 1s later and reports the result through `SuprSend.getInstance().emitter`.
- **Push notifications**: the SDK's `SSFirebaseMessagingService` shows SuprSend pushes and syncs the FCM token after `identify`. Android 13+ asks for notification permission on the Home screen.
- **Deep links**: `suprsendandroidexample://home` and `suprsendandroidexample://preferences`, including links in pushes.

## Configure

Copy the template to `secrets.properties` in this folder and fill in your public key:

```sh
cp app/secrets.example.properties app/secrets.properties
```

```properties
publicKey=SS.PUBK.…
# optional override for self-hosted collectors
host=
# backend that mints JWT user tokens: GET {tokenBaseURL}/authentication-token/{distinct_id}?tenant_id=…
tokenBaseURL=
```

`secrets.properties` is gitignored, so your keys stay out of commits. Any value left empty falls back to the SDK's
default. If the file is missing, the app still builds and runs.

### Push

Put your Firebase project's `google-services.json` (package `app.suprsend.android`) in `app/`. It's gitignored too.
Without it the app builds and runs, but push isn't registered.

## Build and run

The project uses AGP 4.1 / Gradle 6.5, which need JDK 11:

```sh
JAVA_HOME=/path/to/jdk-11 ./gradlew -Dorg.gradle.java.home=$JAVA_HOME :app:installDebug
```

Smoke tests (Robolectric): `./gradlew :app:testDebugUnitTest`.

Try a deep link on a running device or emulator:

```sh
adb shell am start -d suprsendandroidexample://preferences
```

## Notes

- **Tenant switch**: "Switch" calls `SuprSend.changeTenant(...)`, which changes the tenant locally for later events and preference calls. Unlike the Swift SDK, it doesn't move the push token.
- **Sample push token**: the "add Android push" button registers a sample token. The real FCM token is synced again on the next launch.
