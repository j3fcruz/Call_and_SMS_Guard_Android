# MMS (picture and group messages)

**Status: IMPLEMENTED, NOT VERIFIED ON A CARRIER. Experimental and OFF by default.**
Neither incoming nor outgoing MMS has been tested on a device with a SIM, so this app must not be described as
a complete messaging application. See "Device tests" below for exactly what has and has not been done.

## How it works
Incoming
1. Android delivers a `WAP_PUSH_DELIVER` broadcast to the default SMS app. `WapPushParser` extracts the MMS
   notification (transaction id, sender, size, download address).
2. If "Experimental picture messages" is ON, `MmsEngine.onNotification` checks the SMS role, rejects unusable or
   non-http(s) download addresses, drops duplicates (unique per transaction id) and refuses messages over 8 MB.
3. `MmsTransportAndroid` calls `SmsManager.downloadMultimediaMessage`; the telephony stack does the carrier HTTP
   transfer using the SIM's own MMS settings (this app has no INTERNET permission) and writes the PDU into a
   scratch file exposed by `MmsScratchProvider` (not exported; one validated file name at a time, URI-granted to
   `com.android.phone`).
4. `MmsDownloadReceiver` -> `MmsEngine.onDownloadResult`: `MmsPduParser` parses the m-retrieve-conf, text and
   subject are scanned with the same offline engine as SMS (suspicious messages are HELD, attachments kept, never
   deleted), attachments are written one-by-one to AES-256-GCM files (Android Keystore key), metadata goes to the
   encrypted `guard_mms.db`. The scratch PDU is deleted immediately.
Outgoing
1. The UI picks files with the system picker (no storage permission). `AttachmentLoader` re-encodes photos as JPEG
   (this also strips EXIF/GPS) and shrinks them to fit the carrier limit (`SmsManager` carrier config, default 300 KB).
2. `MmsEngine.send` requires the SMS role, builds an m-send-req with `MmsPduComposer`, refuses invalid recipients
   or oversize messages with a readable reason, stores an encrypted copy, then calls `sendMultimediaMessage`.
3. `MmsSendReceiver` reports the result; success removes the stored PDU copy.
Failures and retries
* `MmsRetryPolicy` maps `SmsManager.MMS_ERROR_*` codes: configuration/APN errors are not retried and tell the user
  where to look; network/HTTP/IO errors retry after 1, 5 and 30 minutes (max 4 attempts, never past the carrier's
  retrieval window) through a WorkManager one-time job that survives reboot. Final failures are visible with a
  **Retry** button. Duplicate callbacks are ignored.
Role revocation
* Without the SMS role nothing is downloaded or sent; pending retries stop and the item shows "no longer your default
  SMS app" with Retry; **nothing is deleted**. Data the carrier already handed over is still stored.
Unified conversations
* SMS (system provider) and MMS (encrypted store) for the same person/group are merged into one conversation by
  normalized address (`ConversationMerger`), ordered by time.
`ACTION_SENDTO`
* `sms:`, `smsto:`, `mms:`, `mmsto:` are handled (multiple recipients, `subject`, `body`).

## Limits
Incoming message 8 MB; one part 5 MB (larger parts are dropped and reported, the text is kept); 50 parts; 20
recipients; subject 200 chars; text 20,000 chars.

## Stored where
`guard_mms.db` (SQLCipher, own file so the main database needed no migration) + `files/mms/*.bin` (Keystore
AES-GCM, each file bound to its name). Excluded from Android backup. **Not included in the app's encrypted backup file.**
Transient plaintext: the PDU in the cache scratch folder while Android reads/writes it.

## Known gaps / risks (all unverified)
* The composed PDU has no SMIL part and uses multipart/mixed; carriers *usually* accept this, but that is unproven.
* Whether the platform acknowledges (m-notifyresp-ind) a downloaded message to the carrier is platform behaviour not
  verified here; carriers may resend the notification, which the duplicate check absorbs.
* Group MMS addressing, dual-SIM selection, delivery/read reports, video thumbnails, and RCS are not implemented.
* Attachments are decoded with Android's own image decoder (standard MMS attack surface), after size limits.
* The PDU parser/composer were tested against byte vectors written by me and against each other, not against real
  carrier traffic.

## Device tests
COMPLETED: none. No device, SIM or carrier was available.
NOT COMPLETED (required before claiming MMS support):
1. Receive a picture MMS from another phone (text + JPEG) as the default SMS app, on mobile data.
2. Receive an MMS with only text/subject; with a video; with 2+ attachments.
3. Receive while Wi-Fi is on and mobile data is off; confirm the "mobile data" message and retry.
4. Send a picture MMS to another phone; confirm it arrives intact; send with subject; send to two recipients.
5. Send with an attachment above the carrier limit; confirm the shrink/refusal message.
6. Trigger a failure (airplane mode) on send and on download; confirm retries and the Retry button.
7. Revoke the SMS role with a pending retry; confirm nothing is lost and Retry works after re-granting.
8. Confirm the scratch provider is not reachable from another app, and no scratch files remain after use.
9. Verify the MMS database is unreadable without the key (pull the file with adb on a debuggable build).
10. Repeat on at least two carriers.
Do not enable "Experimental picture messages" for daily use until 1 and 4 have passed.
