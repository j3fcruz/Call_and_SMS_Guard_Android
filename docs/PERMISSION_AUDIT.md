# Permission audit

Source-manifest audit. **The merged release manifest was NOT inspected** (no Gradle build was possible); library
manifests (WorkManager, AndroidX) add entries. After building, inspect
`app/build/intermediates/merged_manifests/<variant>/**/AndroidManifest.xml` and compare with this table;
`RoleAndManifestTest` checks the installed package on a device.

| Permission | Edition | Class | Why / decision |
|-----------|---------|-------|----------------|
| `READ_SMS` | full | Essential for default-SMS role | Required to read the inbox as default SMS app. Never requested at runtime; Android grants it with the role. Cannot be removed without losing the feature |
| `RECEIVE_SMS` | full | Essential for role | Required for `SMS_DELIVER`. No `SMS_RECEIVED` listener exists |
| `SEND_SMS` | full | Essential for role | Sending replies |
| `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | full | Essential for role | Role eligibility; MMS content is not downloaded (documented) |
| `POST_NOTIFICATIONS` | full | Conditionally required | Only way to announce a received message; asked after the SMS role is granted |
| `READ_CONTACTS` | both | **Optional** | Only requested if the user enables "Trust my address book"; single lookup per event, nothing copied. Kept because the alternative (app-internal trusted list + system contact picker) exists, so users who do not opt in never grant it |
| `WRITE_SMS` | none | Unnecessary | Not declared; the default SMS app writes the provider without it |
| `READ_CALL_LOG`, `WRITE_CALL_LOG` | none | Unnecessary | Call screening needs neither; repeated-call detection uses the app's own records |
| `READ_PHONE_STATE`, `READ_PHONE_NUMBERS` | none | Unnecessary | Not used |
| `INTERNET`, `ACCESS_NETWORK_STATE` | none declared | Unnecessary | No network code. WorkManager's library manifest may merge `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`; they give no data access and are unused by this app's logic |
| `FOREGROUND_SERVICE*`, WorkManager `SystemForegroundService` | none | Unnecessary | Explicitly removed via `tools:node="remove"` |
| Accessibility / notification-listener binding | none | — | Never declared (the Play Protect triggers) |

Roles (not permissions): `ROLE_CALL_SCREENING` (both), `ROLE_SMS` (full). Both are user-approved in system dialogs
after an in-app disclosure (`roleDisclosure`) and are read live, so revocation is detected on resume and
protection is shown as inactive; SMS data access ends because the provider refuses non-default apps and the UI
checks the role before every read.

## MMS additions (no new permissions)
MMS uses `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` and `SEND_SMS`, already declared for the default-SMS role, plus the system
`SmsManager` MMS APIs (no `INTERNET`, no `WRITE_APN_SETTINGS`). New non-permission declarations (full edition only):
an unexported `MmsScratchProvider` (`grantUriPermissions`, serves one validated `*.pdu` name inside the cache folder),
two unexported receivers (`MmsDownloadReceiver`, `MmsSendReceiver`) reachable only through this app's own PendingIntents,
and `<queries>` for `com.android.phone` (needed to grant that process access to the scratch file). The lite edition
declares none of these.
