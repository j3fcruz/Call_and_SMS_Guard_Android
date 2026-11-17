# Known limitations

**Verification**
* Never built with Gradle, never run on a device, and MMS never exercised against a carrier. Compose UI, ViewModels and `MainActivity` have not been
  compiled. See `BUILD_STATUS.md`. Expect to fix some compile errors on first build.
* No APK is provided.

**Platform**
* Call screening needs Android 10+ (the role does not exist earlier); on older versions it is shown as unavailable.
* Only the role holder can screen calls / receive SMS. Without roles the app protects nothing automatically.
* An app cannot give up a role by itself; "Manage" opens Android settings.
* Android only calls the screening service for incoming calls; blocked calls cannot be hidden from the call log by design here.

**Messaging**
* **MMS is implemented but UNVERIFIED and OFF by default** (Settings > Messages > Experimental picture messages). Neither
  receiving nor sending has been tested on a real carrier or device, so Guard must not be treated as a complete messaging
  app yet. With the switch off, picture messages are not received while Guard is the default SMS app (an event and a
  notification say so). Group MMS addressing, dual-SIM choice, delivery/read reports and RCS are not implemented.
  Picture messages are stored only in this app (encrypted) and are not in the encrypted backup. See `MMS.md`.
* Delivered SMS are kept in the system provider, which this app does not encrypt (needed so messages survive
  switching SMS apps). Only quarantined messages are in the encrypted database.
* Contact names are not shown (no contacts permission by default); conversations show numbers.
* Dual-SIM selection is not implemented (the system default SIM is used).
* The inbox does not live-update on external changes; it refreshes on resume/after sending.
* Delivery reports are not requested.

**Detection**
* Rule-based; will miss scams and flag some legitimate messages. No threat intelligence, no machine learning.
* Built-in brand list is small (~20) and phrase lists are mostly English with a few Japanese terms; not user-editable
  (your own keyword/regex rules are).
* Registrable-domain detection uses a short built-in multi-part-suffix list, not the full Public Suffix List.
* Number handling is not libphonenumber: no numbering-plan validation; national numbers need a home country code.
* The regex deadline stops runaway user patterns at 50 ms but the static validator cannot catch every unsafe pattern.

**Backup**
* Backs up rules, trusted contacts, quarantine and settings only (not the SMS inbox, call history or events).
  A forgotten passphrase cannot be recovered. Restore replaces current data.

**Other**
* Versions of all dependencies are unverified (never resolved). `targetSdk` 35 was chosen without checking for newer.
* No localization (English only); no tablet-specific layouts beyond Compose's adaptivity.
