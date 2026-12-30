# APK Static Analysis — Life360 Android (`v26.48.0`)

> **Methodology & Ethics:** Read-only structural analysis performed on the user-supplied APKMirror bundle inside the workspace. **No secrets, API keys, private keys, client secrets, or authentication tokens were extracted**, and no obfuscation bypassing, certificate pinning bypass, or runtime hooking was performed. Static presence of a package or class does **not** prove that a server endpoint is reachable or authorized for third-party clients.

## 1. Bundle Metadata (`info.json` & `AndroidManifest.xml`)

| Field | Value |
|---|---|
| File | `com.life360.android.safetymapd_26.48.0-2966390_1arch_2dpi_17lang_...apkm` |
| Package Name | `com.life360.android.safetymapd` |
| Version Name / Code | `26.48.0` / `2966390` |
| Post Date | `2026-12-20 20:59:45` |
| `minSdk` / `targetSdk` / `compileSdk` | `29` (Android 10) / `36` (Android 16) / `36` |
| Application Class | `com.life360.android.shared.Life360BaseApplication` |
| `allowBackup` / `usesCleartextTraffic` | `false` / `false` (uses `networkSecurityConfig`) |
| Split APKs | `base.apk` (126.7 MB, 4,896 entries), `split_config.arm64_v8a.apk` (5.7 MB), `xxhdpi` (15.9 MB), `xxxhdpi` (23.2 MB), 17 language splits |

## 2. DEX & Native Footprint

- **10 primary DEX files** (`classes.dex` – `classes10.dex`) plus `assets/audience_network/classes.dex` (Meta Ads).
- **94,894 total classes** across the 10 primary DEX files.
- **Native libraries (`arm64-v8a`):**
  - `libtensorflowlite_jni.so` (4.50 MB) — On-device ML inference
  - `libsentiance_breakpad.so` (431 KB) — Sentiance crash reporting
  - `librenderscript-toolkit.so` (409 KB) — Image processing
  - `libargon2jni.so` (212 KB) / `libargon2native.so` (31 KB) — Password/key hashing
  - `libimage_processing_util_jni.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`, `libsurface_util_jni.so`
- **Notable TFLite Assets:** On-device driving/crash models from Sentiance (`CrashDetector.default.9_8.tflite`, `CrashDetector2w.default.6_2.tflite`, `DrivingEvents.default.6_0.tflite`, `PhoneUsage.default.3_3.tflite`, `TransportClassifier.default.5_4.tflite`, `TransportClassifierPostProc.default.1_2.tflite`), plus `braking_named_tflite.tflite`, `gravity_default_model.tflite`, and `PIH5SecNegTime.tflite`.

## 3. Application Components

- **Activities (45):** Primary launcher `com.life360.koko.root.RootActivity`, plus debug activities (Uber integration, destination prediction, recommendations), Braze WebView, Zendesk Support, Plaid Link, Persona KYC, Moloco/Vungle/Google Ads/Audience Network, AppHarbr dashboard, Billing proxies, Car App permission activity.
- **Services (37):**
  - Foreground location/sync services (Android 14+ `fgType`): `EventController` (`fgType=8`), `BluetoothDeviceSosBackgroundService` (`fgType=8`), `NearbyDevicesFgService` (`fgType=26`), `TileButtonActionSyncService` (`fgType=1`), `DriverBehaviorService` (`fgType=8`), `SilentModeAlertAudioService` (`fgType=2`), Sentiance `ForegroundService` (`fgType=2056`), Arity `CoreEngineForegroundService` / `GeofenceInitiatorService` (`fgType=8`).
  - Messaging/WorkManager/DB: `L360FirebaseMessagingService`, `RemoteWorkManagerService`, `MultiInstanceInvalidationService`, `SystemJobService`.
- **Receivers (90):** Broad sensor/location wake-up mesh (geofence, BLE scan, trip timeout, movement detection, driving behavior, sleep classification, parking geofence, Arity geofence, WhatsApp OTP receiver, AppsFlyer install receiver, WatchOverMe).
- **Providers (13):** Process init providers, eventskit IPC providers, FileProviders (Plaid, Persona, Zendesk, Cropper), Car App connection provider.
- **Deep Links / Intent Schemes (13):** `life360://`, `Life360://open`, `https://i.lf360.co`, `life360partnerintegrations://oauth2callback`, `plaid://`, `geo://`, `sms://`, `mailto://`.

## 4. Permissions Comparison (51 vs 5)

Life360 requests **51 permissions**, including:
- Core location/network: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `FOREGROUND_SERVICE_LOCATION`, `ACTIVITY_RECOGNITION`, `HIGH_SAMPLING_RATE_SENSORS`.
- Hardware & intrusive/commercial permissions: `CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, `CALL_PHONE`, `READ_USER_DICTIONARY`, `NFC`, `BLUETOOTH_SCAN`/`ADVERTISE`/`CONNECT`, `DETECT_SCREEN_CAPTURE`, `DETECT_SCREEN_RECORDING`, `com.android.vending.BILLING`.
- Advertising/tracking permissions: `AD_ID`, `ACCESS_ADSERVICES_AD_ID`, `ACCESS_ADSERVICES_ATTRIBUTION`, `ACCESS_ADSERVICES_TOPICS`, `com.amazon.privacypass.ATTEST`.

By contrast, **OpenCircle** requests only **12 transparent permissions**: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `ACTIVITY_RECOGNITION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `RECEIVE_BOOT_COMPLETED`, and `REQUEST_INSTALL_PACKAGES` (for verified GitHub Release updates). Zero advertising IDs, contacts, microphone, camera, billing, or tracking permissions are requested.

## 5. Observed Library Stack & Architecture Footprint

From `META-INF/*.version` and DEX namespace counts:
- **AndroidX / Jetpack:** Compose `1.10.6`, Material 3 `1.4.0`, Navigation `2.9.8`, Room `2.8.5`, DataStore `1.2.1`, Hilt/Dagger `2.60.1`, WorkManager `2.10.0`, Coroutines `1.11.0`, CameraX `1.4.2`, Car App `1.7.0`, Biometric `1.1.0`, Credentials `1.6.0-beta01`.
- **Networking & Serialization:** OkHttp3 (+ Cronet bridge + TLS), Retrofit2, Ktor Client, gRPC, Protobuf, Gson, Moshi, kotlinx.serialization.
- **Core Life360 Internal Modules (class count):** `membersengine` (1,687), `koko.network` (1,444), `l360networkkit` (1,102), `inapppurchase` (740), `flags` (666), `settings` (605), `nearbydevices` (560), `systemssdk` (523), `model_store.base` (513), `awarenessengineapi` (382), `membersengineapi` (336), `one_time_password` (190), `onboarding` (185), `petfindernetwork` (176), `placesearch.searchbox` (161), `eventhistorycore` (132), `uberintegration` (131).
- **Non-Secret Location Architecture Observed (`v26.48.0`, 2026-12-23):** Dedicated location host `https://location.life360.com` (`LocationPutResponse(places=...)`), device registration via `/v3/users/devices` (`RegisterDeviceToUserRequest`) and `DeviceRegistrationWorker`, GPI2 CloudEvents 1.0 **Binary Content Mode** ingest (`https://gpi2.life360.com/v1/ingest`, required HTTP headers `ce-specversion: 1.0`, `ce-type: com.life360.device.gpi.v1`, `ce-id`, `ce-time` UTC millis, `ce-source` `/ANDROID/{os}/{model}/{version}`, `Content-Type: application/json`) carrying the `Gpi2OutboundSender` body `{"events": [...]}` with `com.life360.device.device-location.v1`, `com.life360.device.device-power.v1`, and `com.life360.device.device-wifi.v1` events (`algorithm: "CLPv1"`), `X-UserContext` header with `device.driveSDKStatus`, and `CircleV3FullMemberIssues` (`disconnected`, `type`, `status`, `title`). Note: `GpiIngestEnvelope` is also present in `systemssdk.gpi`, whereas `Gpi2OutboundSender` uses `IngestBody({"events":[...]})` with binary-mode `ce-*` HTTP headers. No secrets, API keys, or credentials were extracted.
- **Sync, Wake & Continuity Architecture Observed (`v26.48.0`, 2026-12-23):** Real-time updates combine a proprietary MQTT5 Hive stream (`Mqtt5HiveClient` / `DeviceLocationRemoteStreamDataSourceImpl` with Linchpin gRPC & REST failover polling), on-demand circle wake via `POST /v3/circles/{circleId}/smartRealTime/start` (`PostStartSmartRealTimeRequest(ip_address, requestTrace)`), TTL-cached history endpoint `GET /v3/circles/{circleId}/members/{memberId}/history?time=` (`15s` TTL), `MovementWakeGeofenceReceiver` / `MovementWakeLocationReceiver`, and server/client-side `EventLedgerContinuityConfigData` (`splitMaxDistanceMeters`, gap-splitting so tracks never jump across missing data). OpenCircle implements an honest, Google-Play-Services-free equivalent using `TrailProcessor` continuity splitting, optional `ACTIVITY_RECOGNITION` batched step detection + zero-permission `TYPE_SIGNIFICANT_MOTION`, Wi-Fi wakeup, `smartRealTime/start`, and adaptive screen-aware polling.
- **Heavy Third-Party Commercial / Ad / Telemetry SDKs:** Plaid (3,412 classes), Sentiance (3,322), Persona KYC (2,049), Moloco Ads (1,519), Zendesk (928), Vungle/Liftoff Ads (660), Braze CRM (500+), Sentry (500+), AppsFlyer (417), AppHarbr (227), Meta Audience Network (162), IAB OMID (114), Rollbar (56), Arity (47), Google Play Ads/Measurement/Integrity/Billing.
- **Conclusion:** A large fraction of the 126 MB binary is monetization, ad mediation, identity verification, driving telemetry licensing, and cross-sell integrations—none of which are needed by a clean, privacy-respecting open-source client.
