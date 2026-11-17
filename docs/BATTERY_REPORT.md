# Battery efficiency report

**This is a design analysis. No battery measurements were taken** (no device was available). Methodology
for measuring is at the end.

## What runs, and when
| Component | Runs | Cost model |
|-----------|------|-----------|
| `GuardCallScreeningService` | only when Android binds it for an incoming call | one short task on a background thread; bounded to 3 s; no network |
| `SmsDeliverReceiver` | only when an SMS arrives; `goAsync()` | one DB read + one insert, then finishes |
| `WapPushReceiver` | only when an MMS notification arrives | parse + one event row |
| `RespondViaMessageService` | only when the user taps "reply with message" in the call UI | started on demand, `stopSelf` when done |
| `SmsSendStatusReceiver` | when a sent SMS reports status | one provider update |
| `MaintenanceWorker` | WorkManager periodic, **every 12 h** | prune old rows + read two role states; no constraints that cause retries beyond WorkManager's backoff |

## Correction to the earlier version of this report
WorkManager's library manifest can merge `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` and `ACCESS_NETWORK_STATE` entries and
its own receivers; those are declared by the library, not used for polling by this app. The foreground-service
permission and `SystemForegroundService` are explicitly removed. Inspect the real merged manifest after building.

## What does not exist
No foreground service, no always-running service, no `AlarmManager`, no wake locks, no polling, no
`BOOT_COMPLETED` receiver, no network, no location, no sensors, no content observers. Thread pools
(`guard-service` x3, `guard-screening` x2) are daemon threads created lazily and idle at no cost.
`RoleAndManifestTest` asserts the app declares exactly two services and three receivers of its own
(WorkManager/AndroidX add their standard components via manifest merge).

## Known costs
* First database open after process start (Keystore unwrap + SQLCipher init); the raw-key form avoids the
  PBKDF2 derivation SQLCipher would otherwise do on every open.
* Each screened call writes one `call_records` row (needed for repeated-call detection) and each event one row.
* Scanning is linear in message length, capped at 5,000 characters; user regex runs under a 50 ms deadline.
* Compose UI work only while the app is in the foreground.

## How to measure
`adb shell dumpsys batterystats --reset`, use the device normally for 24 h with the roles granted, then
`adb shell dumpsys batterystats com.patronhubdevs.callsmsguard` and Android Studio Energy Profiler /
Battery Historian; check `dumpsys jobscheduler` for the single `maintenance` job.
