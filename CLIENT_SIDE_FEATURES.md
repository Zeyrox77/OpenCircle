# Client-Side Features — Maximizing User Freedom

Many restrictions in the proprietary Life360 app are **UI or subscription paywall decisions**, not technical impossibilities. OpenCircle implements everything legitimately controllable on the user's own Android device.

## 100% Local Client-Side Capabilities (No Server Required)

| Capability | How OpenCircle Delivers It |
|---|---|
| **Original Ad-Free Interface** | Pure Jetpack Compose + Material 3; zero ad SDKs, zero upsell banners, zero cross-sell tabs. |
| **Dark Mode & Dynamic Colors** | System / Light / Dark modes plus Android 12+ Material You dynamic palettes. |
| **Customizable Dashboard** | Users can toggle KPI cards, member highlights, recent alerts, and quick action tiles. |
| **Advanced Open Maps** | `osmdroid` with 5 switchable keyless open tile styles (Auto following app theme, OpenStreetMap, OpenStreetMap Dark via inverted tiles, Humanitarian, OpenTopoMap), required attribution overlay, automatic offline tile caching, member photo/initials markers, geofence polygons, **cleaned & segmented Driving/Walk trails** with selectable window (`2h / 6h / 24h / 48h`), distance-to-user readout, and Navigate/Ping/Details quick actions—no Google Maps or Carto API keys. |
| **Unlimited Custom Places** | Add as many local geofenced Places as desired (50 m–2000 m radius) in Room—no free-tier cap of 2 places. |
| **Local Geofencing Engine** | Pure-Kotlin Haversine evaluator with 25 m exit hysteresis buffer emits arrival/departure notifications even when the upstream server has no geofence quota left. |
| **Unlimited Local History & Smart Trails** | Deduplicated per-member breadcrumbs in Room (accuracy ≤ 150 m, spike rejection, monotonic timestamps) with selectable retention (`7d`, `30d`, `90d`, or `∞`), per-member clear button, and `TrailProcessor` segmentation that splits gaps (`>20 min` or `>2 km` or `>250 km/h`) into clean Driving vs. Walk trips—never drawing cross-map laser lines. |
| **Adaptive Motion Battery Saver** | Pure Android SDK hardware monitor (zero Google Play Services): zero-permission `TYPE_SIGNIFICANT_MOTION`, optional FIFO-batched `TYPE_STEP_DETECTOR` (`ACTIVITY_RECOGNITION`), and Wi-Fi transitions switch tracking smoothly between `Stationary • Eco`, `Moving • Live`, and `Driving • High-Precision`. |
| **Local Analytics** | `LocationAnalyticsCalculator` computes spike-free distance traveled, max speed, average moving speed, trip segment counts, and most visited place purely on-device. |
| **GPX & JSON Export** | One-tap export via Android Share Intent (`HistoryExporter`) with automatic `<trkseg>` splitting on gaps/teleports. |
| **Custom Local Alert Rules** | Configurable low-battery percentage threshold (10–35%), speed threshold (80–160 km/h), and per-place arrival/departure toggles. |
| **Powerful Search, Filter & Sort** | Filter members by Driving, At Place, Low Battery, or Charging; sort by Name, Battery, Recency, or Speed. |
| **Adaptive Sync Intervals** | Live foreground refresh (`10s–45s`, screen-aware + auto-boost to `10s` while viewing driving members on Map + `HTTP 429` backoff), optional `smartRealTime/start` wake, and network-constrained WorkManager background sync (`15–120 min`, default `15 min`). |
| **Offline Access** | All circles, members, places, history, and notifications remain readable offline from Room. |
| **Home Screen Widget** | `OpenCircleStatusWidget` gives instant access and last-update timestamp on the launcher. |
| **Encrypted Token Storage** | Android Keystore AES-256-GCM storage with masked previews and one-tap wipe. |

## What Still Requires Server-Side Support

- Real-time push updates from other people's phones without polling.
- Official Life360 server account creation, circle invites, and cloud-hosted place syncing.
- Paid emergency dispatch, roadside assistance, identity protection, and Tile hardware mesh.
- Bypassing Life360's Cloudflare WAF (`403 Forbidden`), which OpenCircle explicitly refuses to do.
