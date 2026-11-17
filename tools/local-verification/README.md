# Local (no-Gradle) verification

For environments that cannot download the Android Gradle Plugin. This is **not** a replacement for
`./gradlew test`; it only proves what it says in its own output:

| Step | What it proves |
|------|----------------|
| `:core` compile, `-Werror` | The security engine compiles with Kotlin 2.1.20 and zero warnings |
| `:core` tests | Run with a minimal JUnit-4-compatible runner (`Shim.kt`, `Runner.kt`) because real JUnit could not be downloaded. Test sources are unchanged and import real `org.junit.*` |
| UI-logic compile + tests | `ui/logic/UiLogic.kt` and its test (pure Kotlin, no Android) |
| Framework layer compile | `platform/` and `telephony/` compiled against a real `android.jar` (API 34 stubs) |
| Data layer type-check | `data/`, `di/`, `work/` compiled against **hand-written stubs** of Room/SQLCipher/WorkManager. This only checks Kotlin types; it is **stub verification, not a real dependency build** |

Compose screens and ViewModels are **not** compiled by this script (no Compose artifacts available).

Usage: `KOTLINC_HOME=/path/to/kotlinc ANDROID_JAR=/path/to/android.jar tools/local-verification/run.sh`
