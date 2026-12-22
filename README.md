# OpenCircle — Open-Source Android Alternative Client

[![Android CI](https://github.com/Zeyrox77/OpenCircle/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Zeyrox77/OpenCircle/actions/workflows/android-ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/Zeyrox77/OpenCircle)](https://github.com/Zeyrox77/OpenCircle/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**OpenCircle** is an independent, ad-free, modular, open-source Android client engineered with **Kotlin, Jetpack Compose, Material 3, Room, DataStore, Hilt, Retrofit/OkHttp, Coil, WorkManager, Android Keystore, and osmdroid**.

It provides a native Android interface for circle-based location awareness and demonstrates how much functionality can run completely locally on the user's device while isolating backend communication behind a clean provider adapter interface (`CircleDataProvider`).

> **Important Status Notice:** Life360 **does not provide an official public developer API**. Third-party integrations are frequently blocked by Cloudflare WAF (`HTTP 403 Forbidden`). Therefore, OpenCircle launches in **Demo / Simulated Mode** by default (clearly labeled throughout the UI) and optionally supports an **experimental user-supplied Bearer token mode** or a **custom self-hosted HTTPS endpoint**. OpenCircle never extracts secrets, never bypasses authentication or Cloudflare protections, and contains zero ads or tracking SDKs.

## Key Highlights

- **Original Material 3 UI**: Teal/Slate/Amber color system with optional Android 12+ Material You dynamic colors, Dark/Light/System theme modes, and customizable dashboard layout.
- **12 Clean Gradle Modules**: `:app`, `:core`, `:storage`, `:authentication`, `:network`, `:life360-adapter`, `:location`, `:circles`, `:members`, `:maps`, `:notifications`, `:settings`.
- **Interactive OpenStreetMap Maps (`osmdroid`)**: Switchable keyless open tile styles (OpenStreetMap, OpenStreetMap Dark via inverted tiles, Humanitarian, OpenTopoMap), copyright attribution, place geofence circles, 48-hour member history trails, and offline tile caching—zero API keys required.
- **Unlimited Local Places & Geofencing**: Pure-Kotlin Haversine geofence engine with 25 m exit hysteresis buffer—evaluated entirely on device.
- **Local Location History & Analytics**: Room-backed persistent history, configurable retention, trip/speed/distance statistics, and one-tap **GPX / JSON export**.
- **Two-Way Live Location Sharing**: Opt-in foreground location service (`LocationSharingService`) with persistent notification + Stop action, boot auto-resume, guided **Background Location ("Allow all the time")** and **Unrestricted Battery** setup dialogs, and `PUT /v4/locations` support.
- **Real Profile Pictures (`Coil`)**: HTTPS-normalized avatars with status rings and initials fallback across Dashboard, Members, Member Detail, Map peek card, and circular map markers.
- **In-App Sign-In**: Embedded official `life360.com` WebView login that captures your own session `access_token`, wipes WebView cookies/storage, and encrypts it in Android Keystore (`AES/GCM/NoPadding`).
- **Privacy & Minimal Permissions**: Only **10 app-declared permissions** (vs **51** in the official Life360 v26.48.0 APK), zero ads, zero tracking SDKs, zero hardcoded secrets.
- **Android Home Screen Widget**: Quick status overview widget (`OpenCircleStatusWidget`).

## Licensing Recommendation

OpenCircle recommends **GPL-3.0-or-later** (`SPDX-License-Identifier: GPL-3.0-or-later`):

| License | Type | Why / Trade-offs |
|---|---|---|
| **GPL-3.0-or-later** *(Recommended)* | Strong copyleft | Ensures forks and derivative Android apps remain open-source and ad-free. Aligns with privacy-focused F-Droid/community clients. |
| **Apache-2.0** | Permissive + patent grant | Easier commercial reuse; compatible with most Kotlin/Android libraries. Allows proprietary forks. |
| **MIT** | Permissive | Minimal legal text, maximum freedom, no explicit patent grant. |

See [LICENSE](LICENSE) for the notice and link to the official FSF text.

## Documentation Index

- [ARCHITECTURE.md](ARCHITECTURE.md) — Modular architecture, Mermaid diagrams, data flow, provider adapter design.
- [APK_ANALYSIS.md](APK_ANALYSIS.md) — Verified static analysis of the user-supplied `com.life360.android.safetymapd` v26.48.0 APKM bundle.
- [API_RESEARCH.md](API_RESEARCH.md) — Research across GitHub, Home Assistant, and undocumented REST interfaces (with 9-point evaluations).
- [FEATURE_MATRIX.md](FEATURE_MATRIX.md) — Complete A/B/C/D classification of Life360 features.
- [CLIENT_SIDE_FEATURES.md](CLIENT_SIDE_FEATURES.md) — Exact boundary between local client-side capabilities and server-side requirements.
- [SECURITY.md](SECURITY.md) — Encryption, TLS, log redaction, permission audit, and ethical/ToS boundaries.
- [BUILD.md](BUILD.md) — Toolchain setup, Gradle CLI commands, Android Studio import, tests, and APK verification.
- [CONTRIBUTING.md](CONTRIBUTING.md) — Contribution guidelines and security policy.

## Download

Download the latest ready-to-install Android APK (plus SHA-256 checksum) from [GitHub Releases](https://github.com/Zeyrox77/OpenCircle/releases/latest). Requires Android 10+ (API 29+).

## Quick Start

```powershell
# Run automated unit tests across all modules
.\gradlew.bat testDebugUnitTest

# Build installable debug APK
.\gradlew.bat assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`.
