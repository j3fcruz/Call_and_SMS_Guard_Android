# Google Play Protect blocking: cause, fix, and what is NOT verified

## Evidence level
I did not receive the exact warning text, device model, Android version, country or the APK that was blocked,
and I could not build an APK in the authoring environment. The cause below is therefore **the best-supported
explanation from Google's published behaviour and this project's manifest, not a confirmed diagnosis**.
Confirm it by reading the warning text on the device (see "How to confirm").

## Most likely cause
Google Play Protect's **Enhanced Fraud Protection** automatically blocks installation of apps that arrive from
"Internet-sideloading sources" (web browsers, messaging apps, file managers) and declare any of
`RECEIVE_SMS`, `READ_SMS`, notification-listener binding, or accessibility-service binding.
It was piloted in Singapore (Feb 2024) and extended to other regions (e.g. India, Oct 2024); it applies on
devices with Google Play services. Sources: Google Security Blog, "Piloting new ways to protect Android users
from financial fraud" (Feb 2024); TechCrunch, 3 Oct 2024.

The **full** edition's manifest declares `READ_SMS` and `RECEIVE_SMS`, which Android *requires* for any app that
can become the default SMS app (`ROLE_SMS`). The rule inspects declared permissions, not intent, so a legitimate
default-SMS app is caught by the same check as malware. The block is therefore expected for the full edition when
the APK is opened from a browser, chat app or file manager.

Other candidate causes considered, with what the project shows:
| Candidate | Finding |
|-----------|---------|
| Excessive permissions | No: only role-required SMS permissions, optional `READ_CONTACTS`; no INTERNET/call log/phone state/accessibility/notification-listener |
| Wrong default-handler implementation | Source declares the four required components; **not verified on a device** |
| Suspicious third-party SDKs | None: no ads, analytics, crash reporting or remote-config SDK (see SECURITY_AUDIT.md). SQLCipher ships native `.so` files, which is normal |
| Malicious/unwanted code | None known; the code is in this repo, reviewable |
| APK signing/structure | Debug builds are signed with the Android debug key; a debug-signed, never-published APK has no reputation. Not the documented trigger, but release builds should use your own key (APK_SIGNING_REPORT.md) |
| Incorrect classification | Possible; cannot be assessed without the APK. Appeal evidence below |

## The smallest legitimate correction (implemented)
Two build editions from one codebase, selected by Gradle product flavor:

| | `full` | `lite` |
|---|--------|--------|
| Call screening (`ROLE_CALL_SCREENING`) | yes | yes |
| Manual message scanner (paste/share) | yes | yes |
| Default SMS app, inbox, quarantine, SMS notifications | **yes** | **no** |
| `READ_SMS`/`RECEIVE_SMS`/`SEND_SMS`/`RECEIVE_MMS`/`RECEIVE_WAP_PUSH`/`POST_NOTIFICATIONS` | declared | **not declared** |
| SMS receivers/services, `SENDTO` handler | declared | **not declared** |
| Application ID | `com.patronhubdevs.callsmsguard` | `com.patronhubdevs.callsmsguard.lite` |

`lite` is not a workaround or disguise: it genuinely has no SMS capability and says so in the UI (the Messages
tab is only the manual scanner). It does **not** provide equivalent protection: the lite edition cannot
intercept, filter or quarantine incoming SMS. That is a real functional reduction, forced by the platform.

All SMS declarations live in `app/src/full/AndroidManifest.xml`; nothing is hidden, obfuscated or loaded
dynamically.

## Ways to run the full edition legitimately
1. **Developer install**: `gradlew.bat :app:installFullDebug` or Run from Android Studio, or `adb install`. Google
   describes the block as applying to browsers/messaging apps/file managers; I did not test whether it applies
   to adb installs on your device.
2. **Google Play** distribution: requires a Play Console Permissions Declaration for the default SMS handler
   use case (restricted permission) and review.
3. Your own choice to change Play Protect settings on your own device. Not recommended as a distribution method.

## How to confirm the cause
Screenshot the full warning (it names the reason), note Android version, region setting, and how the APK was
opened (browser / file manager / adb). Then try the `lite` APK: if it installs from the same source, the SMS
permissions were the trigger.

## Appeal evidence (if lite is blocked too, or full is misclassified)
* This repository and the merged-manifest permission list (`docs/PERMISSION_AUDIT.md`, then the real
  `app/build/intermediates/merged_manifests/**/AndroidManifest.xml` of the built release).
* Statement of purpose and data handling (`docs/PRIVACY_POLICY.md`): all processing on-device, no network permission.
* Release APK SHA-256 and signing certificate fingerprint (procedure in `APK_SIGNING_REPORT.md`).
* Screenshots of the in-app disclosure shown before each role request, and of the Play Protect warning.
Submit through Google's Play Protect appeal process. **No appeal has been made and no approval exists.**
