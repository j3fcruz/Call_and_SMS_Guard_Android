# Test report

All numbers below come from the logs in `docs/test-results/`, produced by `tools/local-verification/run.sh`.
Read `BUILD_STATUS.md` for what each verification level means. **Nothing here was run by Gradle.**

## 1. Runs that actually happened (this version)

| Suite | Result | Real or substitute? |
|-------|--------|---------------------|
| `:core` JVM unit tests | **178 passed, 0 failed** | Real test code, executed by a JUnit-4-compatible runner (`tools/local-verification`), not by Gradle |
| `app/src/test` `UiLogicTest` | **16 passed, 0 failed** | same |
| `:core` + UI-logic compile | 0 errors, 0 warnings (`-Werror`) | real Kotlin 2.1.20 compiler |
| `platform/` + `telephony/` compile (incl. MMS provider, vault, transport, receivers, image loader) | 0 errors | against a real Android API 34 `android.jar` |
| `data/`, `di/`, `work/` type-check | 0 errors | **hand-written stubs of Room/SQLCipher/WorkManager; NOT an integration test** |

Total JVM test cases: **194** (178 core + 16 UI-logic). MMS-specific JVM cases: 44
(`MmsPduTest`, `MmsEngineTest`, `ConversationTest`) plus settings-compatibility tests in `BackupTest`.

### `:core` tests per class (178 total)
| Class | Tests |
|-------|-------|
| BackupTest | 17 |
| CallScreeningTest | 18 |
| ConversationTest | 5 |
| FlowsTest | 17 |
| MmsEngineTest | 25 |
| MmsPduTest | 14 |
| NumberTest | 15 |
| RoleAndMmsTest | 9 |
| RuleMatcherTest | 9 |
| SmsEngineTest | 14 |
| ThreatScannerTest | 22 |
| UrlTest | 13 |

### MMS cases requested and where they are covered
| Topic | Tests (all JVM, run) |
|-------|----------------------|
| MMS parsing | `parsesACarrierStyleRetrieveConf`, `composedMessageParsesBackToTheSameContent`, `attachmentOnlyAndTextOnlyMessagesWork`, WAP-push parser tests |
| Attachment handling | `successfulDownloadStoresTextSubjectAndAttachmentsThroughTheVault`, `attachmentStorageFailureStillKeepsTheText`, `deletingIsOnlyDoneByExplicitRequestAndRemovesFilesToo` |
| Malformed PDUs | `everyTruncationOfAValidPduIsRejectedCleanly`, `randomCorruptionAndGarbageNeverThrowAnythingButFormatErrors` (10,000 mutated inputs), `malformedStructuresAreRejected`, `hugeDeclaredLengthsDoNotAllocate`, `aDamagedPduIsAPermanentFailureNotARetryLoop` |
| Oversized files | `oversizedMessageIsRejectedBeforeParsing`, `oversizedPartIsDroppedAndCountedNotLoaded`, `oversizedAttachmentIsDroppedButTheMessageIsKept`, `oversizedNotificationIsRefusedWithoutDownloading`, `invalidAndOversizedRequestsAreRejectedBeforeAnythingIsStored` |
| Failed downloads | `failedDownloadsRetryWithBackoffThenGiveUpAndSayWhy`, `apnProblemsFailImmediatelyWithGuidance`, `platformRefusingToStartCountsAsAFailureAndIsRetried`, `unreadableDownloadedFileIsATransientIoError` |
| Failed sends | `failedSendsRetryThenFailVisibly`, `platformRefusingToSendIsRetried`, `storageFailureStopsTheSendInsteadOfSendingSomethingUnrecoverable` |
| Duplicate delivery | `duplicateNotificationsDoNotStartASecondDownload`, `duplicateDownloadCallbacksHaveNoSecondEffect`, `duplicateSendCallbacksAreIgnored` |
| Role revocation | `withoutTheRoleNothingIsReceivedOrSent`, `revocationStopsPendingRetriesButNeverDeletesAnything`, `anAlreadyDownloadedMessageIsStillStoredIfTheRoleVanishesMidDownload` |
| Unified conversations | `ConversationTest` (5 tests) |
Caveat: the parser/composer are tested against byte vectors I wrote (one hand-built, independently of the
composer) and against each other. They have **not** been tested against real carrier PDUs or the AOSP parser.

## 2. History (unchanged)
The original 110/113 -> 113/113 -> 131/131 reconciliation is in git history of this file's earlier version: the
three first failures were test bugs, no production code changed for them. Counts since then only increased; no test was
removed or weakened. Later additions: settings v2/v3 compatibility, hardening, editions, and the MMS suites above.

## 3. Written but NOT run (need real dependencies and a device)
| File | What it verifies | Needs |
|------|------------------|-------|
| `androidTest/MmsStorageTest` | attachment files encrypted and name-bound, oversize refused, MMS DB not plain SQLite and reopens, duplicate transaction ids, engine with REAL storage and a FAKE carrier, scratch provider refuses bad names | device/emulator (**fake carrier transport: says nothing about real MMS**) |
| `androidTest/DatabaseEncryptionTest`, `KeystoreCipherTest`, `RoleAndManifestTest` (now 5 receivers + provider), `TelephonyWorkflowTest`, `WorkManagerConfigTest`, `GuardUiTest` | as before | device |
No instrumented test sends or receives a real MMS. **No device or SIM test of any kind has been performed.**

## 4. Gradle test tasks
`./gradlew :core:test :app:testDebugUnitTest :app:connectedDebugAndroidTest` have **never been run**.
