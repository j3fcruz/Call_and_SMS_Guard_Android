# Security and dependency audit

Declared dependencies (`gradle/libs.versions.toml`); **versions were never resolved and no vulnerability scan
(e.g. OWASP dependency-check, `gradle dependencies`) has been run: NOT VERIFIED.** Run
`gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath` and a scanner after your first sync.

| Dependency | Purpose | Notes |
|-----------|---------|-------|
| AndroidX core, activity, lifecycle, Compose BOM, Material 3, icons-core | UI | Google/AndroidX |
| Room (runtime, ktx, KSP compiler) | database | compile-time codegen |
| `net.zetetic:sqlcipher-android` | encrypted SQLite | ships native libraries per ABI; BSD-style licence; keep updated |
| `androidx.sqlite` | SQLite API | |
| WorkManager | 12-hourly maintenance | adds boot/wake-lock manifest entries (see PERMISSION_AUDIT) |
| kotlinx-coroutines-android | async | |
No advertising, analytics, crash-reporting, attribution or remote-config SDKs. No dynamic code loading, reflection
based loading, or obfuscation tricks; release uses standard R8 shrinking.

Cryptography: only platform primitives (Android Keystore AES-GCM; JCA PBKDF2WithHmacSHA256 + AES/GCM for backups;
SQLCipher for the database). No custom algorithms. No hardcoded secrets or keys; release signing material is read
from Gradle properties/environment and is excluded from the repo.

Known security-relevant limits: delivered SMS sit in the system provider (not app-encrypted); detection is
heuristic; fail-open design (calls/messages are allowed/delivered if screening fails).

Not performed: APK content inspection (no APK), native-library inventory of a built APK, signature verification.
Do these on the first real build: `unzip -l app-release.apk | findstr .so`, `apkanalyzer manifest print`.
