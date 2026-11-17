# PatronHubDevs Call & SMS Guard

An offline Android app that screens incoming calls and filters incoming SMS on the device, using
rules you control. No account, no ads, no analytics, **no internet permission**.

> **Build status, read this first:** the source is complete, but this project has **never been built
> with Gradle or run on a device**. The environment it was written in could not download the Android
> Gradle Plugin or any AndroidX/Compose/Room/SQLCipher artifact. See
> [`docs/BUILD_STATUS.md`](docs/BUILD_STATUS.md) for exactly what was and was not verified, and
> [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md) for results. **No APK is included.**

## Features
* **Call protection** via the Android call-screening role (Android 10+): allow/block lists, prefix and
  country-code filters, withheld-number blocking, repeated-call detection, silence or reject. Emergency
  numbers and trusted contacts are never blocked. A decision is always returned within 3 s (fail-open).
* **SMS protection** as the default SMS app (`ROLE_SMS`): sender allow/block lists, offline scam
  detection (phrases, URL analysis, brand impersonation, your own keyword/regex rules, local sender
  history), every classification explained. Suspicious messages go to an encrypted **quarantine**; nothing
  is ever deleted automatically. Without the role the app **does not and cannot** intercept messages;
  the manual scanner (paste or share text) works either way.
* **Privacy:** encrypted database (SQLCipher) with a key wrapped by the Android Keystore, Keystore-encrypted
  settings, passphrase-encrypted backup/restore (PBKDF2-HMAC-SHA256 + AES-256-GCM). No custom cryptography.
* **UI:** Jetpack Compose, Material 3, navy/blue, light and dark, status never by colour alone.

## Windows (Android Studio) quick start
Requirements: Windows 10/11, **Android Studio Ladybug (2024.2.1) or newer**, **JDK 17** (Android Studio's bundled
JBR 17 works: *Settings > Build Tools > Gradle > Gradle JDK*), Android SDK **Platform 35** + Build-Tools 35
(SDK Manager), internet access on first sync. No separate Gradle install is needed; `gradlew.bat` downloads Gradle 8.11.1.
Open the folder `PatronHubDevsCallSmsGuard`, let sync finish, then in a terminal in the project root:
```bat
gradlew.bat --version
gradlew.bat :core:test
gradlew.bat :app:testDebugUnitTest
gradlew.bat :app:assembleDebug
gradlew.bat :app:connectedDebugAndroidTest
```
The debug APK is written to `app\build\outputs\apk\debug\app-debug.apk`. `connectedDebugAndroidTest` needs a running
emulator or a USB-debugging device. Set `ANDROID_HOME` or let Android Studio create `local.properties` (never commit it).
**None of these commands has been executed by the author of this package** (see `docs/BUILD_STATUS.md`).

## Editions and Google Play Protect (read if installation is blocked)
Two Gradle product flavors are built from the same source:
* **`full`**: everything, including the default-SMS role. Declares `READ_SMS`/`RECEIVE_SMS`.
* **`lite`**: call screening + manual message scanner only, **no SMS permission or component**.

Google Play Protect's Enhanced Fraud Protection blocks *internet-sideloaded* installs (browser, chat app, file
manager) of apps declaring `READ_SMS`/`RECEIVE_SMS`, which the default-SMS role requires. This is the most likely
cause of an install block of the full edition; it is not confirmed for your device. See
[`docs/PLAY_PROTECT.md`](docs/PLAY_PROTECT.md). Nothing in this project bypasses Play Protect, and no approval
has been obtained. Windows commands: `gradlew.bat :app:assembleFullDebug`, `gradlew.bat :app:assembleLiteDebug`,
`gradlew.bat :app:installFullDebug` (developer install). Release signing: [`docs/APK_SIGNING_REPORT.md`](docs/APK_SIGNING_REPORT.md).
Audits: [permissions](docs/PERMISSION_AUDIT.md), [security/dependencies](docs/SECURITY_AUDIT.md), [privacy policy](docs/PRIVACY_POLICY.md).

## MMS status
Picture/group messages are **implemented but not verified on any carrier** and are **off by default** (Settings > Messages >
Experimental picture messages). Do not rely on them until the device tests in [`docs/MMS.md`](docs/MMS.md) pass.

## Project layout
```
core/   Pure Kotlin/JVM: all security logic, backup crypto, MMS notification parser, flows. 131 JVM tests.
app/    Android: Room+SQLCipher, Keystore, role control, telephony components, WorkManager, Compose UI.
docs/   ARCHITECTURE, PRIVACY_AND_PERMISSIONS, BATTERY_REPORT, TEST_REPORT, KNOWN_LIMITATIONS, BUILD_STATUS
tools/local-verification/  Script used to verify what could be verified without Gradle (see its README)
```

## Build in Android Studio
Requirements: **Android Studio Ladybug (2024.2.1) or newer**, **JDK 17** (the bundled JBR is fine),
Android SDK **Platform 35** and Build-Tools, internet access for the first Gradle sync.

1. *File > Open* the project folder. Android Studio creates `local.properties` with `sdk.dir`.
2. Let Gradle sync (the wrapper downloads Gradle 8.11.1 from `services.gradle.org`).
3. If a dependency version does not resolve, adjust it in `gradle/libs.versions.toml` (all versions were
   chosen without being able to resolve them; see `docs/BUILD_STATUS.md`). If you use a newer
   `compileSdk` than 35 you also need a newer Android Gradle Plugin.
4. Run: `./gradlew :core:test :app:testDebugUnitTest` (JVM tests)
5. Build the debug APK: `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`
6. Device tests (device or emulator, API 29+ recommended): `./gradlew :app:connectedDebugAndroidTest`
7. Release builds need your own signing config (none is stored in this repo).

### First run on a device
1. Open the app. Dashboard shows **Not protected yet**: expected.
2. Tap **Set as call screening app** and **Set as default SMS app** and accept Android's dialogs.
   Allow notifications when asked.
3. Settings > Region: enter your home country calling code (for example `81`).
4. Emulator checks: `adb emu gsm call +819012345678`, `adb emu sms send +819012345678 "URGENT: Your PayPal account has been suspended. Verify now http://paypal-secure-login.xyz/verify"`.
   The SMS should appear in **Messages > Quarantine** with an explanation.

## Documentation
* [Architecture](docs/ARCHITECTURE.md) · [Privacy & permissions](docs/PRIVACY_AND_PERMISSIONS.md)
* [Battery efficiency report](docs/BATTERY_REPORT.md) · [Test report](docs/TEST_REPORT.md)
* [Known limitations](docs/KNOWN_LIMITATIONS.md) · [Build status](docs/BUILD_STATUS.md)
