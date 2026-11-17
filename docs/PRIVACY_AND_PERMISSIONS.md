# Privacy and permissions

## Data handling
* Nothing leaves the device. The app declares **no `INTERNET`, `ACCESS_NETWORK_STATE`, `READ_CALL_LOG`
  or `READ_PHONE_STATE`** permission, and contains no network code, ad SDK, analytics or crash reporter.
  (`RoleAndManifestTest` asserts the absence of those permissions on an installed build.)
* `allowBackup="false"`: Android cloud backup and device transfer do not copy app data.
* No account. No hardcoded secrets; the database key is generated on the device.
* Links in messages are analysed as text and are never opened or fetched.

## Where data lives
| Data | Location | Protection |
|------|----------|-----------|
| Rules, trusted contacts, quarantined messages, call decisions, events, sender stats | `guard.db` | SQLCipher AES-256; key wrapped by Android Keystore |
| Settings | `settings.bin` | AES-256-GCM, Keystore key |
| Picture messages (MMS): text, subject, recipients | `guard_mms.db` | SQLCipher AES-256, same Keystore-wrapped key |
| MMS attachment files | `files/mms/*.bin` | AES-256-GCM per file, Keystore key, bound to file name |
| Delivered SMS | Android system SMS provider | Android's own storage; **not** encrypted by this app |
| Backup file | wherever you save it | AES-256-GCM, key from your passphrase via PBKDF2-HMAC-SHA256 (600,000 iterations) |

## Permissions
| Permission | Why | When granted |
|-----------|-----|--------------|
| `READ_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | Required of a default SMS app | Only by Android when you make the app the default SMS app. The app never requests them itself and never listens for `SMS_RECEIVED`, so without the role it cannot read or intercept SMS |
| `POST_NOTIFICATIONS` (Android 13+) | Tell you a message arrived / was quarantined | Asked once, after the SMS role is granted. Text hidden by default; never on the lock screen |
| `READ_CONTACTS` | Optional "Trust my address book" | Asked only if you switch that on. Used for a single lookup per call/message, nothing copied. Without it, trusted contacts are the list you keep inside the app (add by number or via the system contact picker, which needs no permission) |
| Role: call screening | Android only lets the role holder screen calls | You approve in a system dialog; revocable in Android settings |
| Role: default SMS app | Required to filter and store SMS | same |

Play-store note: SMS permissions are "restricted"; publishing requires the default-handler declaration.

## Not claimed
No cloud threat intelligence, no AI, no "background SMS blocking" without the default-SMS role.
