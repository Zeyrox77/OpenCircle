# Build & Verification Guide

## 1. Prerequisites

- **JDK 17** (e.g., Eclipse Temurin 17)
- **Android SDK 35** (`platforms;android-35`, `build-tools;35.0.0`, `platform-tools`)
- **Gradle Wrapper** included (`gradlew` / `gradlew.bat`, Gradle `8.11.1`)
- **Android Studio** Ladybug / Meerkat or newer (optional for IDE editing)

### Environment Variables (Windows PowerShell)

```powershell
$env:JAVA_HOME = "C:\Users\<your-username>\AppData\Local\Android\jdk-17"
$env:ANDROID_HOME = "C:\Users\<your-username>\AppData\Local\Android\Sdk"
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"
```

Ensure `local.properties` points to your SDK:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

## 2. Import into Android Studio

1. Open Android Studio → **Open** → select this repository root (`AG_Life360`).
2. Wait for Gradle Sync (downloads dependencies from Google Maven & Maven Central).
3. Select the `:app` run configuration and an Android 10+ (`API 29+`) emulator or device.
4. Click **Run**.

## 3. CLI Build & Test Commands

```powershell
# Run all JVM unit tests across all modules
.\gradlew.bat testDebugUnitTest --stacktrace

# Build debug APK
.\gradlew.bat assembleDebug --stacktrace
```

Output APK location:
```
app/build/outputs/apk/debug/app-debug.apk
```

## 4. Verify Generated APK

```powershell
# Inspect package name, SDK versions, and minimal declared permissions
& "$env:ANDROID_HOME\build-tools\35.0.0\aapt2.exe" dump badging app\build\outputs\apk\debug\app-debug.apk

# Install onto a connected device/emulator
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## 5. Automated Test Coverage

| Module | Test File | Covers |
|---|---|---|
| `:core` | `GeoMathTest.kt` | Haversine accuracy, geofence radius & buffer, metric/imperial formatting, GPX & JSON export |
| `:location` | `LocationEngineTest.kt` | Arrival/departure detection, 25 m exit hysteresis stability, distance/speed/trip/most-visited analytics |
| `:life360-adapter` | `Life360RestProviderTest.kt` | OkHttp `MockWebServer`: stringified JSON decoding, HTTP `401`, `403` Cloudflare WAF, `429` rate limit |
| `:authentication` | `SecureCredentialStoreTest.kt` | Encrypted persistence, Bearer prefix stripping, token masking, full wipe |
| `:members` | `MemberFilterSortTest.kt` | Filtering (driving, low battery, at place) & sorting (battery, speed, name) |
