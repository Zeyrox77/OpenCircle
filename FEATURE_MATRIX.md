# Feature Matrix — OpenCircle vs. Life360

Classification legend:
- **A** — Fully implementable client-side (no Life360 server required)
- **B** — Available via community-documented Life360 REST interface (requires authorized token & unaffected by Cloudflare WAF)
- **C** — Dependent on Life360 server permissions, paid subscriptions, or proprietary SDKs
- **D** — Currently unavailable to independent third-party clients

| Feature | Class | OpenCircle Status | Notes |
|---|---|---|---|
| Account profile display | B | Implemented (Demo + REST) | `GET /v3/users/me` |
| Circles list & switching | B | Implemented (Demo + REST) | `GET /v3/circles` with automatic `GET /v4/circles` fallback on `404`/`410` |
| Circle creation / invitations | C | Documented | Requires server-side write authorization |
| Circle members list | B | Implemented (Demo + REST) | `GET /v3/circles/{id}/members` with `v4` fallback; composite Room key `(circleId, id)` prevents vanishing multi-circle members |
| Profile pictures (avatars) | B | Implemented | Coil HTTPS-normalized photos in lists, detail, peek card, and circular map markers (with initials fallback) |
| Own-device live location sharing | B | Implemented (Opt-in) | Foreground `LocationSharingService` + `PUT /v4/locations` (`X-usercontext`); subject to Cloudflare WAF on live servers |
| Member live coordinates | B | Implemented (Demo + REST) | Tolerant string/number JSON parsing |
| On-demand location update request | B | Implemented (Demo + REST) | Form-encoded `POST .../request` (`type=location`) |
| Server-synced Places | B | Implemented (Demo + REST) | `GET /v3/circles/{id}/places` |
| **Unlimited local custom Places** | **A** | **Implemented** | Room-persisted; no server cap |
| **Local geofencing & hysteresis alerts** | **A** | **Implemented** | Pure Kotlin `LocalGeofenceEngine` (25 m hysteresis) |
| **Battery / charging / Wi-Fi telemetry** | B | **Implemented** | Displayed per member & detail view |
| **Low-battery local alerts** | **A** | **Implemented** | Configurable threshold (10–35%) |
| Speed & driving state indicator | B | Implemented | `speed`, `isDriving`, `inTransit` |
| **High-speed local alerts** | **A** | **Implemented** | Configurable km/h threshold |
| **Unlimited local location history** | **A** | **Implemented** | Room DB with configurable retention (7d/30d/90d/∞) |
| **GPX / JSON history export** | **A** | **Implemented** | Share intent export (`HistoryExporter`) |
| **Interactive OSM / HOT / OpenTopo maps** | **A** | **Implemented** | `osmdroid` with OpenStreetMap, Dark (inverted), Humanitarian, and OpenTopoMap; offline cache, zero API keys |
| **Custom Material 3 theme & Dark Mode** | **A** | **Implemented** | System/Light/Dark + Android 12+ Dynamic Colors |
| **Customizable Dashboard layout** | **A** | **Implemented** | Toggle KPI row, highlights, alerts, quick actions |
| **Search, filter & sort members** | **A** | **Implemented** | Filter driving/at-place/low-battery/charging |
| **Android Home Screen Widget** | **A** | **Implemented** | `OpenCircleStatusWidget` |
| **Configurable sync interval** | **A** | **Implemented** | WorkManager 15–120 min |
| **Offline cached access** | **A** | **Implemented** | Room persists last sync & all history |
| Server-side 30-day cloud history | C | Not available | Life360 Gold/Platinum subscription feature |
| Crash detection & Emergency Dispatch | C | Not available | Proprietary Sentiance/Arity SDK + call center |
| Roadside assistance / Identity theft | C | Not available | Paid commercial services (Plaid/Persona/partners) |
| Tile / Bluetooth tag network | C | Not available | Proprietary BLE mesh & backend protocol |
| Real-time push notifications (FCM) | D | Replaced by local polling | FCM keys belong to Life360 servers |
| In-app sign-in (official `life360.com` web login inside WebView) | B | Implemented | Captures user's own `access_token` on `life360.com` without extracting client credentials; manual token also available |
