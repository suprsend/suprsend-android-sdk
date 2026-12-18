# Android example app

A small Android app that uses the [SuprSend Android SDK](../sdk) from this repository (the local `:sdk` module).

For the SDK's documentation, see the [repository README](../README.md) and [docs](../docs).

## What it covers

- **Login screen**: enter a distinct id (and optional tenant) to identify the user, with or without a JWT user token.
- **Home screen**:
  - switch the active tenant
  - open Preferences
  - track an event
  - every user method (`set`, `setOnce`, `increment`, `append`, `remove`, `unset`, each in key/value and dictionary form)
  - every channel method (email, SMS, WhatsApp, Slack, MS Teams, Android push, language, timezone)
  - set location: asks for location permission, then sends this device's location with `user.setLocation`, along with the permission state and the precision granted (`fine` or `coarse`)
  - logout
- **Preferences screen**: category toggles, channel pills, and per-channel "All / Required" controls. Changes show at once; the SDK sends them about 1s later and reports the result through `SuprSend.shared.emitter`.
- **Preference options** (gear at the top right of Preferences): the `getPreferences` arguments, which are tenant id, show opt-out channels, tags and locale. Submit saves them and Preferences reloads with them; the SDK reuses them for the updates made there. They are kept across launches and cleared on logout. An empty tenant id uses the active tenant. Tags are sent as plain text, or as a map if you type a JSON object.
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

Debug builds allow plain http (`src/debug/AndroidManifest.xml`), so `tokenBaseURL` can be a local token server, e.g.
`http://127.0.0.1:8787` after `adb reverse tcp:8787 tcp:8787`. Release builds need https.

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

- **Tenant switch**: "Switch" calls `SuprSend.shared.changeTenant(tenant, PushTokenAction.MOVE)`. It moves this device's push token from the current tenant to the new one, and later events and preference calls use the new tenant. Leave the field empty to switch back to the default tenant (`changeTenant(null, …)`). The tenant is saved only if the switch succeeds.
- **Identify on every launch**: the SDK doesn't restore the user on launch, so every process identifies the saved user. `SuprSendSession` owns this:
  - `ExampleApp.onCreate` calls `SuprSendSession.start()` after `initialize`. It starts identifying the saved user (with the saved tenant) without blocking any screen. `Application.onCreate` runs for every process, including when Android restores Home or Preferences after killing the app in the background.
  - Screens call `SuprSendSession.ready()` before their SDK calls. It waits for that identify and retries it if it failed (for example offline at launch).
  - Login, logout and tenant switches also go through `SuprSendSession`. They run in its app-wide scope, so rotating the screen can't cancel them halfway. Login opens Home only if identify succeeds, and shows the error otherwise.
- **Sample push token**: "add / remove Android push" add and remove a sample token on the user. They don't change this device's real FCM token, which the SDK registers itself on launch and uses for tenant switches and logout.
