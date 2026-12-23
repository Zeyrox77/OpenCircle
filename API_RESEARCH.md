# API & Community Integration Research

## 1. Executive Summary

Life360 **does not offer an official public developer portal, REST API specification, or third-party mobile SDK**. All existing community tools rely on undocumented internal REST endpoints originally used by Life360's web and mobile apps.

Crucially, **Home Assistant deprecated and removed its core Life360 integration** after Life360 deployed Cloudflare bot/TLS-fingerprint protection (`HTTP 403 Forbidden`) blocking non-browser and third-party API clients.

## 2. Investigated Community Sources

| Source | Focus | Status |
|---|---|---|
| `pnbruckner/ha-life360` | Community HACS integration for Home Assistant | Active workarounds; supports manual Bearer token due to MFA/CAPTCHA/password blocks; fragile across upstream & `aiohttp` changes |
| `krconv/life360-api-docs` | Community OpenAPI/ReDoc docs mapping `v3`/`v4` endpoints | Reference documentation only (unofficial, not endorsed by Life360) |
| `kaylathedev/life360-node-api` | Unofficial Node.js REST wrapper | Community reference |
| `preaverage/life360-private-api` | Unofficial TypeScript wrapper | Community reference |
| `canopas/group-track-android` | Open-source Android family tracker alternative | Independent backend (not Life360 protocol) |
| `Viguru24/Kin-Tracker` | Open-source Compose Android safety radar | Independent backend (not Life360 protocol) |
| Home Assistant Core Issue History | Official removal of built-in `life360` integration | Confirmed blocked by Cloudflare WAF (`403`) |

## 3. Nine-Point Evaluation of Observed Interfaces

### A. `GET /v3/users/me` (`https://api-cloudfront.life360.com`)
1. **What it does:** Fetches authenticated user profile metadata.
2. **How it works:** Standard HTTPS GET returning JSON (`id`, `firstName`, `lastName`, `loginEmail`, `avatar`).
3. **Officially documented?** No.
4. **Authorized for third-party apps?** No public developer grant; personal account access may conflict with ToS.
5. **Auth requirements:** `Authorization: Bearer <access_token>`.
6. **Available data:** Basic profile info.
7. **Limitations:** Subject to Cloudflare `403`, token expiration, and rate limits (`429`).
8. **Compatibility:** Integrated in `Life360ApiService` (used for Connection Diagnostics).
9. **Android client fit:** Yes, via optional user-supplied Bearer token mode.

### B. `GET /v3/circles`
1. **What it does:** Lists Circles the authenticated account belongs to.
2. **How it works:** HTTPS GET returning `{ "circles": [...] }`.
3. **Officially documented?** No.
4. **Authorized?** Unofficial / consumer account only.
5. **Auth requirements:** Bearer token.
6. **Available data:** Circle `id`, `name`, `color`, `memberCount`.
7. **Limitations:** Cloudflare WAF `403`, schema changes without notice.
8. **Compatibility:** Integrated in `Life360RestProvider`.
9. **Android client fit:** Yes (read-only).

### C. `GET /v3/circles/{circleId}/members`
1. **What it does:** Fetches all members in a circle with latest location & device telemetry.
2. **How it works:** HTTPS GET returning `{ "members": [...] }`. Note: numeric and boolean fields (`latitude`, `longitude`, `accuracy`, `speed`, `battery`, `charge`, `wifiState`, `isDriving`, `timestamp`) are frequently returned as **JSON strings**.
3. **Officially documented?** No.
4. **Authorized?** Unofficial.
5. **Auth requirements:** Bearer token.
6. **Available data:** Name, avatar, admin flag, lat/lon, accuracy, speed, battery %, charging, Wi-Fi state, driving flag, place name, address, timestamp.
7. **Limitations:** Subject to WAF blocks; polling too often causes `429`.
8. **Compatibility:** Integrated with tolerant `JsonPrimitive` parser and verified via `MockWebServer` in `Life360RestProviderTest`.
9. **Android client fit:** Yes.

### D. `GET /v3/circles/{circleId}/places`
1. **What it does:** Retrieves saved geofenced Places for a circle.
2. **How it works:** HTTPS GET returning `{ "places": [...] }`.
3. **Officially documented?** No.
4. **Authorized?** Unofficial.
5. **Auth requirements:** Bearer token.
6. **Available data:** Place `id`, `name`, `latitude`, `longitude`, `radius`, `address`.
7. **Limitations:** Read-only sync; free tier server-side limits apply on Life360 itself (bypassed locally by OpenCircle's unlimited local places!).
8. **Compatibility:** Integrated in `Life360RestProvider`.
9. **Android client fit:** Yes.

### E. `POST /v3/circles/{circleId}/members/{memberId}/request`
1. **What it does:** Requests an on-demand location refresh ping for a member.
2. **How it works:** Form-encoded HTTPS POST (`type=location`).
3. **Officially documented?** No.
4. **Authorized?** Unofficial.
5. **Auth requirements:** Bearer token.
6. **Available data:** Request acknowledgement.
7. **Limitations:** Unverified live against production; rate-limited server-side.
8. **Compatibility:** Wired in `Life360ApiService` with `@FormUrlEncoded @Field("type")`.
9. **Android client fit:** Yes, with honest error reporting.

### E2. Own-Device Location Publishing (`v3/users/devices`, `v3/users/lpse`, `location.life360.com/v4/locations`, `gpi2.life360.com/v1/ingest`)
1. **What it does:** Registers OpenCircle's random per-install `deviceUdid` with the account and uploads the signed-in user's own GPS coordinates, accuracy, altitude, speed, heading, battery %, charging state, and Wi-Fi state so other Circle members see this phone live.
2. **How it works (observed in Life360 Android `v26.48.0` non-secret schemas & live unauthenticated probes, 2026-12-23):**
   - **Device Registration:** `POST https://api-cloudfront.life360.com/v3/users/devices` (JSON with form-encoded fallback) and `POST https://api-cloudfront.life360.com/v3/users/lpse` (both live, returning JSON `403 Empty Auth header` without a token, not Cloudflare-blocked).
   - **Primary Location Upload:** `PUT https://location.life360.com/v4/locations` (dedicated location host; live probe validates `Authorization` and `X-UserContext` JSON schema) with `Content-Type: application/json`, persistent per-install random `X-Device-Id`, per-request `X-Request-Id`, `driveSDKStatus: "disabled"`, full `flags`, monotonic timestamp, `accuracy >= 1.0`, and the multi-step `lmode` sequence (`fore` → `srt` → `push` for active moves, `srt` → `push` for heartbeats). Returns `LocationPutResponse(places=...)`.
   - **GPI2 Device-State Ingest (best-effort):** `POST https://gpi2.life360.com/v1/ingest` (confirmed authenticated against real Bearer token in `v0.1.2`, which returned `400 Missing or invalid CloudEvent header: ce-specversion must not be blank` prior to the `v0.1.3` fix — **not** Cloudflare-blocked) using **CloudEvents 1.0 Binary Content Mode** HTTP headers (`ce-specversion: 1.0`, `ce-type: com.life360.device.gpi.v1`, `ce-id`, `ce-time` formatted as `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`, `ce-source` formatted as `/ANDROID/{os}/{model}/{version}`, exact `Content-Type: application/json`) and the `Gpi2OutboundSender` JSON body `{"events": [...]}` containing `com.life360.device.device-location.v1`, `com.life360.device.device-power.v1`, and `com.life360.device.device-wifi.v1` events (`algorithm: "CLPv1"`).
   - **Server Issue Feedback:** `GET /v3/circles/{circleId}/members` includes `issues` (`type`, `title`, `status`, `disconnected`), e.g. `location_permission` when the official app is signed in with GPS disabled.
3. **Officially documented?** No.
4. **Authorized?** Unofficial; requires the user's own authorized Bearer token and explicit runtime location consent.
5. **Auth requirements:** Bearer token.
6. **Available data:** Upload HTTP status, matched `places` count, GPI2 response status, and round-trip server position confirmation (`CONFIRMED` / `MISMATCH_OR_STALE` / `UNKNOWN`).
7. **Limitations:** Live upload acceptance still depends on account/session state, whether the official app is simultaneously reporting `location_permission` OFF, and Cloudflare WAF. OpenCircle never fakes official client secrets or spoofs `User-Agent`.
8. **Compatibility:** Implemented in `Life360RestProvider`, `CircleSyncCoordinator`, `LocationFixSelector`, `LocationPublishPolicy`, `LocationSharingService`, and verified with unit + `MockWebServer` tests.
9. **Android client fit:** Yes, opt-in via Dashboard/Settings toggle with persistent foreground notification, Stop button, live coordinate/provider readout, server issue badges, and copyable **Location Sync Diagnostics**.

### E3. `POST /v3/circles/{circleId}/smartRealTime/start` (On-Demand Circle Wake)
1. **What it does:** Asks Life360's backend to wake members in the active circle so they upload fresher positions while the map/app is open.
2. **How it works (observed in Life360 Android `v26.48.0`):** Standard HTTPS `POST` with JSON body `{"ip_address":"","requestTrace":false}` returning `SmartRealTimeTraceId[]`.
3. **Officially documented?** No.
4. **Authorized?** Unofficial; throttled with a 2-minute client-side cooldown per circle in OpenCircle.
5. **Auth requirements:** Bearer token + `X-Device-Id` + `X-Request-Id`.
6. **Available data:** HTTP 2xx acknowledgement (best-effort; failures never block UI).
7. **Limitations:** Live server behavior depends on session permissions and rate limits (`HTTP 429` triggers automatic exponential backoff in `CircleSyncCoordinator`).
8. **Compatibility:** Wired in `Life360ApiService`, `Life360RestProvider`, `ProviderRouter`, and verified via `MockWebServer` test.
9. **Android client fit:** Opt-in toggle (`Smart Real-Time circle wake on open`, enabled by default) invoked when opening the app or Map.

### F. `POST /v3/oauth2/token` (Password Login)
1. **What it does:** Legacy username/password OAuth token exchange.
2. **Why NOT implemented in OpenCircle:** Life360 enforces phone verification, MFA/OTP, CAPTCHA, and Cloudflare WAF challenges. Embedding proprietary app OAuth client credentials would also violate ethical & security boundaries. OpenCircle **never** extracts or ships proprietary client secrets.

## 4. Verified vs. Unverified Status

| Item | Status |
|---|---|
| `MockWebServer` JSON parsing (`members`, `circles`, `places`, `users/me`) | **Verified** via automated JVM unit tests |
| HTTP `401` / `403` (Cloudflare WAF) / `429` error mapping | **Verified** via automated JVM unit tests |
| Live production `api-cloudfront.life360.com` reachability | **Unverified / Known Restricted** (no live token tested; Cloudflare frequently returns `403`) |
| Self-hosted / Custom HTTPS bridge mode | **Supported** via configurable HTTPS base URL |
| Demo / Simulated Mode | **Verified** (runs 100% offline with realistic simulated family dataset) |

## 5. Map Tile Provider Update (Verified 2026-12-22)

- **Carto basemaps (`basemaps.cartocdn.com`) now require an API key** (verified 2026-12-22: returns HTTP `200` with a 2 KB PNG placeholder reading `"API KEY REQUIRED · carto.com/basemaps/apikey"` regardless of `User-Agent`).
- OpenCircle switched exclusively to keyless open tile servers verified returning real map tiles:
  - **OpenStreetMap Standard / Dark** (`tile.openstreetmap.org`, `TileSourceFactory.MAPNIK`; Dark uses inverted colors filter)
  - **Humanitarian** (`tile.openstreetmap.fr/hot/`)
  - **OpenTopoMap** (`tile.opentopomap.org`)

## 6. In-App Sign-In via Official `life360.com` WebView

- **How it works:** OpenCircle loads `https://www.life360.com/login` (which redirects to `/en-eu/login`, HTTP `200`) inside an embedded Android WebView. The user signs in directly on Life360's own page (email/phone, password, OTP/verification code, and any challenge). Using `WebViewCompat.addDocumentStartJavaScript` and `addWebMessageListener` restricted strictly to `https://www.life360.com` and `https://life360.com`, OpenCircle passively reads the `access_token` returned to the user's session (falling back to scanning Web Storage/cookies after redirect), wipes WebView cookies/storage/cache, and encrypts the token in Android Keystore.
- **Why there is no native email/password form:** Calling `/v3/oauth2/token` directly requires Life360's proprietary mobile app client credentials. Extracting or embedding those credentials violates security and ethical boundaries, so OpenCircle does not implement a native password-grant flow.
- **Cloudflare caveat:** Even after successful WebView login, direct REST API calls from OkHttp may still receive HTTP `403` (or an HTML challenge page, now mapped to `AppError.ForbiddenUpstreamWaf`) from Cloudflare WAF. OpenCircle does not spoof the official app's `User-Agent` or bypass bot protection.
