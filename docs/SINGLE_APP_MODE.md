# Using Call & SMS Guard as your single protection app

## What Android allows
* **One default SMS app at a time.** While Guard holds `ROLE_SMS`, other messaging apps stop receiving new texts. Guard
  now shows which app currently owns the role when it is not Guard.
* **Call screening and the dialer are different roles.** Guard holds the *call-screening* role. It does not implement a
  dialer (`ROLE_DIALER`), so a separate phone app (e.g. Secure Phone) remains your dialer. Screening works alongside it;
  verify on your phone that blocked calls are silenced/rejected.
* The system SMS inbox is shared, so existing history stays visible to other apps.

## Hardening added in this version
* `FLAG_SECURE` on from the first frame: no screenshots, screen recording or recent-apps preview of message content
  (Settings > Screen privacy to switch it off).
* Explicit `dataExtractionRules` excluding all app data from cloud backup and device transfer (`allowBackup` was already off).
* Shared text and `sms:` bodies handed in by other apps are capped at 20,000 characters.
* All exported SMS components remain protected by system-only permissions (`BROADCAST_SMS`, `BROADCAST_WAP_PUSH`,
  `SEND_RESPOND_VIA_MESSAGE`).
* Settings format v2 (adds the screen-privacy flag) still reads v1 files; tested.

## What still stops Guard from being your ONLY messaging app
* **MMS is implemented but has not been tested with any carrier** (`MMS.md`). It is OFF by default. Until incoming and
  outgoing MMS pass the device tests listed there, keep another app as the default for daily texting, or accept that
  picture messages may not work.
* No contact names (needs the optional contacts permission), no dual-SIM choice, no RCS.
