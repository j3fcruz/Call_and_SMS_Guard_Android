# APK signing and verification report

**Status: NOT VERIFIED. No APK was built, so no hash, fingerprint or signature check exists.** Nothing below is a result.

## Configuration (implemented)
`app/build.gradle.kts` reads `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD` from Gradle properties (`%USERPROFILE%\.gradle\gradle.properties`) or environment
variables. If absent, the release APK is **unsigned**. No keystore or password is stored in the repo or ZIP.
Debug builds use the Android debug key (never distribute those).

## Create a production key (once; back it up, losing it prevents updates)
```bat
keytool -genkeypair -v -keystore patronhubdevs-release.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
```
Keep using the same key for every update of the same application ID (`...callsmsguard` and `...callsmsguard.lite`
are separate apps and may share or use separate keys).

## Build and verify (run on your machine)
```bat
gradlew.bat :app:assembleFullRelease :app:assembleLiteRelease
apksigner verify --verbose --print-certs app\build\outputs\apk\full\release\app-full-release.apk
certutil -hashfile app\build\outputs\apk\full\release\app-full-release.apk SHA256
keytool -list -v -keystore patronhubdevs-release.jks -alias release
apkanalyzer manifest permissions app\build\outputs\apk\full\release\app-full-release.apk
```
Record in this file: APK SHA-256, certificate SHA-256 fingerprint, `apksigner` output, permissions list.
A valid signature does not guarantee Play Protect approval.
