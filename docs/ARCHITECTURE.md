# Architecture

## Principles
* **Deterministic and explainable.** Every decision is a pure function of (input, rules, settings). Each
  result carries a human-readable reason; scores list every contributing finding.
* **Testable core.** Everything with logic lives in `:core` (no Android types). The Android layer only
  adapts platform APIs to small port interfaces.
* **Never lose a message, never miss a call.** Failures degrade to "deliver / allow".
* **Offline.** No network code anywhere; the manifest has no `INTERNET` permission.

## Modules
```
:core (JVM)
  number/     PhoneNumberNormalizer, CallingCodes, EmergencyNumbers
  rules/      NumberRule, AddressNormalizer, RuleMatcher (precedence)
  call/       CallScreeningEngine (pure), CallScreeningProcessor (3 s deadline, fail-open), CallFlow
  threat/     ThreatScanner, Lexicon, UrlAnalysis, Brands, SafeRegex (deadline), SenderReputation
  sms/        SmsProtectionEngine
  flow/       IncomingSmsHandler (+ ports), RoleWatch, event types
  role/       ProtectionStatusEvaluator, RoleState
  backup/     BackupCrypto (PBKDF2+AES-GCM), BackupCodec, binary IO
  settings/   AppSettings + codec
  mms/        WapPushParser (notification only)

:app (Android)
  platform/   Keystore cipher + SecureFile, SettingsStore, RoleController, SmsProviderGateway,
              SmsSender, GuardNotifier, ContactsGateway          (framework APIs only)
  telephony/  GuardCallScreeningService, SmsDeliverReceiver, WapPushReceiver,
              RespondViaMessageService, SmsSendStatusReceiver
  data/       Room entities/DAOs, GuardDatabase (SQLCipher), DatabaseKeyProvider, GuardRepository
  di/         AppContainer (hand-wired graph, implements GuardGraph)
  work/       MaintenanceWorker (12-hourly)
  ui/         MVVM: ViewModels (StateFlow) -> Compose screens; ui/logic = pure presentation logic
```
Dependency direction: `ui -> data/platform -> core`; `telephony -> platform/core` (via `GuardGraph`,
never Room or Compose).

## Call path
`CallScreeningService.onScreenCall` -> background executor -> `CallScreeningProcessor` (inner executor,
`Future.get(3 s)`) -> `CallScreeningEngine.decide` -> `respondToCall` -> *then* `CallFlow.record`
(call record + event). Any exception or timeout = allow. Order of evaluation: disabled, emergency,
trusted contact / opted-in address book, withheld number, user rules, country filter, repeated calls, allow.

## SMS path
`SMS_DELIVER` -> `goAsync()` -> `IncomingSmsHandler.handle` -> `SmsProtectionEngine` ->
inbox (system provider) **or** quarantine (encrypted DB). Fallbacks: evaluation/rule failure -> inbox;
quarantine failure -> inbox; inbox failure -> quarantine (still recoverable); both fail -> only an event.
Trusted/allowed senders are still scanned; suspicious content yields a warning event, never quarantine.

## Rule precedence (calls and SMS identical)
exact allow > exact block > longest matching prefix (allow wins a length tie). Trusted contacts and
emergency numbers sit above all rules.

## Data
* **Encrypted (SQLCipher):** rules, trusted contacts, quarantine, call records, events, sender stats.
  Key = 32 random bytes, stored only as AES-GCM ciphertext wrapped by a non-exportable Keystore key
  (StrongBox if present), in `noBackupFilesDir`.
* **Keystore-encrypted file:** settings.
* **System SMS provider:** delivered messages (see limitations). Managed by Android, not encrypted by this app.

## Roles
`RoleController` reads live state from `RoleManager` every time (no caching). The UI re-reads on
every `ON_RESUME`; `RoleWatch` turns grants/revocations into events (UI resume + 12-hourly worker).
Protection is reported *Active* only while the role is actually held. Android has no API to give a role up,
so "Manage" opens system settings.

## Threat classification (not AI)
Weighted pattern matching: phrase lexicon (EN + a few JA terms), URL features (IP host, userinfo trick,
punycode/mixed-script, shorteners, risky TLDs, hyphens, look-alike of ~20 built-in brands), brand-mention
vs link mismatch, user rules (keyword/regex with a runtime deadline), local sender history. Score 0-100;
>=30 suspicious, >=60 high risk. No network lookups, no learning.
