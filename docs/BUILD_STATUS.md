# Build status and verification levels

Nothing below is rounded up. Each layer is labelled with the strongest verification it received.

| Layer | Level reached | How |
|-------|--------------|-----|
| `:core` (security engine, backup, flows) | **Source compilation + JVM tests** | `kotlinc` 2.1.20 with `-Werror`; 131 tests run with a JUnit-compatible runner (real JUnit unavailable) |
| `app/ui/logic` (pure presentation logic) | **Source compilation + JVM tests** | same method; 10 tests |
| `app/platform`, `app/telephony` (incl. MMS provider, vault, transport, receivers, image loader) | **Real-API compilation** | compiled against a real Android API 34 `android.jar` (stubs from the SDK), zero errors/warnings. Not run |
| `app/data`, `app/di`, `app/work` | **Stub verification only** | compiled against hand-written stubs of Room, SQLCipher, WorkManager and `Flow` (`tools/local-verification/stubs`). Checks Kotlin types only. Room's generated code, SQLCipher's native library and WorkManager were never present |
| `app/ui` Compose screens, ViewModels, `MainActivity` | **Not compiled at all** | no Compose or lifecycle artifacts available. Reviewed by reading only |
| `app/src/test` (other than `UiLogicTest`), `app/src/androidTest` | **Written, never compiled or run** | need the real build |
| Gradle configuration (`*.gradle.kts`, version catalog, manifest merge, resources) | **Never evaluated** | manifest and resource XML are well-formed (parsed), nothing more |
| Gradle build / APK | **Not performed** | blocked, see below |
| Device or emulator testing | **Not performed** | none available |

## Exact blockers (probed from the build sandbox)
DNS resolution fails (`curl: (6) Could not resolve host`) for every host Gradle needs:
`dl.google.com`, `maven.google.com`, `repo.maven.apache.org`, `repo1.maven.org`, `plugins.gradle.org`,
`services.gradle.org`. Only `github.com`/GitHub release assets were reachable, which is how the Kotlin
compiler, Gradle 8.11.1 and an Android `android.jar` were obtained. The sandbox also has no `javac` and no
Android SDK. Consequently: the Android Gradle Plugin, KSP, Compose, Room, SQLCipher, WorkManager, AndroidX
and real JUnit could not be fetched, so `gradlew` could not run past plugin resolution.

## Unverified assumptions to check first
1. Dependency versions in `gradle/libs.versions.toml` are pinned from memory and have never been resolved.
2. SQLCipher accepting the raw-key form `x'<64 hex>'` through `SupportOpenHelperFactory` (documented
   SQLCipher behaviour, but not exercised). `DatabaseEncryptionTest` will tell you.
3. Compose code compiles as written (reviewed manually only).
4. The Gradle wrapper was generated offline from the real 8.11.1 distribution; it has not downloaded anything yet.

## Reproducing what *was* verified
`KOTLINC_HOME=... ANDROID_JAR=... tools/local-verification/run.sh` (see its README). Output logs from the
run used for this release are in `docs/test-results/`.

## Running the real build (the step still outstanding)
This project has been verified only at the levels in the table above. To get a real result, push it to
GitHub; `.github/workflows/android.yml` runs `./gradlew --version`, `:core:test`, `:app:testDebugUnitTest`,
`:app:assembleDebug` and (emulator, API 34) `:app:connectedDebugAndroidTest`, and uploads the APK and reports.
Expect to fix first-build compile errors in the Compose/ViewModel layer and possibly dependency versions.
Note on counts: the "141 JVM tests" are 131 in `:core` plus 10 in `app/ui/logic`.
