# AQSTR for Android (v2)

Android app for the AQSTR site (aqstr.com). It replaces the Expo app that lived in this repo
(1.0.x, kept on the `expo-1.x` branch and the `v1.0.x` tags) and keeps the same application id,
`com.aqstr.app`, so it installs as an update.

## How it works

The app is a small native Kotlin shell around the web app, so every screen (tasks, earnings,
merchant campaigns, payments) is the same code as the site and ships the moment the site deploys.
What the app adds natively:

| | |
|---|---|
| **Nostr signer (NIP-07)** | `assets/bridge.js` is injected at document start into the AQSTR origin only and provides `window.nostr`. The site's existing "extension" login and task signing use it without changes. |
| **Signer app (NIP-55)** | Signing always goes through a signer app the user installs, such as Amber. It uses the signer's content provider (silent when the user has remembered permission) and falls back to an intent. If no signer app is installed, the app links to Amber. Every signature the signer returns is checked (same event id, valid BIP-340 signature) before the page gets it. |
| **No private keys** | AQSTR never asks for, stores or handles an nsec. It only remembers the user's public key and which signer app to use. Which events need approval is up to the signer app. AQSTR requests sign permission for kinds 22242, 1, 3, 6, 7 and 16, and refuses to sign a login (22242) for any domain except its own. |
| **Links** | Other sites open in the browser; `lightning:`, `nostrconnect:`, `nostr:` and `intent:` links open the matching app (wallet, signer, client). `aqstr://task/…` and `https://aqstr.com/task/…` open in the app (the https links open by default only once `assetlinks.json` is published; see below). |
| **Push notifications** | "New Task Available" alerts for tasks the signed-in user can complete, with an on/off switch; tapping one opens `/task/<id>`. See [Push notifications](#push-notifications). |
| **Other** | Splash screen, pull to refresh, offline screen, clipboard bridge, edge-to-edge, file chooser. |

The bridge is registered with `WebViewCompat.addWebMessageListener` / `addDocumentStartJavaScript`
for the app's origin only, so third-party pages opened in the WebView can't reach the signer.

The web app detects the app through `window.aqstrApp` (`getNativeApp()` in the web app's
`app/lib/signer.client.ts`). Login then shows "Sign in with this phone", and the user menu gets
**Signer settings** (switch signer app, disconnect).

NIP-46 (Nostr Connect / bunker) login is unchanged: it is handled by the web app itself, and it's the
option for users who don't want to install a signer app on the phone.

Early 2.0.0 test builds could import an nsec. On first launch, `SignerStore` deletes any key such a
build left behind, along with its Keystore entry, and the user picks a signer app again.

## Build

Requirements: JDK 17 and the Android SDK (platform 36). Gradle comes from the wrapper.

```bash
./gradlew testDebugUnitTest                 # Nostr serialization, npub bech32, signature checks vs nostr-tools vectors
./gradlew assembleDebug                     # app-debug.apk, id com.aqstr.app.debug, loads https://aqstr.com
./gradlew assembleDebug -Paqstr.baseUrl=http://10.0.2.2:5173   # emulator against `npm run dev -- --host`
./build-release.sh                          # signed APK + AAB in builds/
```

Debug builds allow cleartext only to `10.0.2.2`, `localhost` and `127.0.0.1`, and enable WebView
remote debugging (`chrome://inspect`).

> **Release builds load `https://aqstr.com`.** The old Remix site there has no
> `/api/auth/nostr/*` endpoints, so publish v2 only after the new site is deployed. To ship against
> another host, pass the URL: `./build-release.sh https://staging.aqstr.com`.

## Signing

Copy `keystore.properties.example` to `keystore.properties`. **To update existing installs, sign
with the keystore EAS used for the Expo app** (`npx eas-cli credentials -p android` → Download).
A different key means users must uninstall 1.0.x first.

`versionCode` is `major*10000 + minor*100 + patch` (2.0.0 → 20000), well above the EAS build
numbers.

## App Links

To have `https://aqstr.com/task/…` links open the app without a chooser on Android 12+, serve
`public/.well-known/assetlinks.json` (in the web app) with the release certificate's SHA-256
(`keytool -list -v -keystore aqstr-release.jks`):

```json
[{ "relation": ["delegate_permission/common.handle_all_urls"],
   "target": { "namespace": "android_app", "package_name": "com.aqstr.app",
               "sha256_cert_fingerprints": ["AA:BB:…"] } }]
```

## Push notifications

The server (`announceNewCampaigns` in `app/server/jobs.server.ts`, via `/cron/nostr-posting` or
`ENABLE_SCHEDULER`) posts each newly funded campaign on Nostr, then sends an FCM message to the
devices of users who can complete it (`app/server/push.server.ts`, same rules as claiming a reward).
The message has channel `default` and data `{ taskId, screen, url }`.

To enable push in the app, download `google-services.json` from the **same Firebase project** as the
server's `FIREBASE_SERVICE_ACCOUNT_BASE64` (`aqstr-26113`) and save it as `app/google-services.json`
(committed; it isn't secret). A build variant whose application id isn't in the file builds without
push, and Gradle logs a warning. The current file only has `com.aqstr.app`, so debug builds have no
push. To test push in debug, add a `com.aqstr.app.debug` Android app in that Firebase project and
download the file again.

- **On launch**, the app creates the "New tasks" channel (`default`) and leaves the topic `all` that
  earlier versions used. On Android 13+ it asks for the notification permission once; after that, only when the
  user switches alerts on.
- **On/off switch**: user menu → **Task alerts** (Settings → Notifications). On by default, per device.
  While it is on and someone is signed in, the web app registers the FCM token with
  `/api/push/device`; switching it off or logging out removes it.
- **In the background**, the system shows the notification. Tapping it starts `MainActivity` with the data
  as extras. **In the foreground**, `AqstrMessagingService` shows it itself.
- Either way, `url`/`taskId` go through the same allowlist as deep links and load `/task/<id>`.
- Devices without Google Play services (e.g. GrapheneOS, some Zapstore users) don't receive FCM.

## Known gaps

- The Amber / NIP-55 path follows the spec but hasn't been tested against a real signer app yet.
  Test on a device with Amber installed before release.
- The icons in `app/src/main/res/` are cut from the web app's `public/android-chrome-512x512.png` (brand red
  `#FF5555`). Regenerate them when the logo changes.

## Not carried over from 1.0.x

- **Expo OTA updates**: no longer needed, since the UI ships with the site.
