# Client-Side Features — Maximizing User Freedom

Many restrictions in the proprietary Life360 app are **UI or subscription paywall decisions**, not technical impossibilities. OpenCircle implements everything legitimately controllable on the user's own Android device.

## 100% Local Client-Side Capabilities (No Server Required)

| Capability | How OpenCircle Delivers It |
|---|---|
| **Original Ad-Free Interface** | Pure Jetpack Compose + Material 3; zero ad SDKs, zero upsell banners, zero cross-sell tabs. |
| **Dark Mode & Dynamic Colors** | System / Light / Dark modes plus Android 12+ Material You dynamic palettes. |
| **Customizable Dashboard** | Users can toggle KPI cards, member highlights, recent alerts, and quick action tiles. |
| **Advanced Open Maps** | `osmdroid` with 4 switchable keyless open tile styles (OpenStreetMap, OpenStreetMap Dark via inverted tiles, Humanitarian, OpenTopoMap), required attribution overlay, automatic offline tile caching, member initials markers, geofence polygons, and polyline trails—no Google Maps or Carto API keys. |
| **Unlimited Custom Places** | Add as many local geofenced Places as desired (50 m–2000 m radius) in Room—no free-tier cap of 2 places. |
| **Local Geofencing Engine** | Pure-Kotlin Haversine evaluator with 25 m exit hysteresis buffer emits arrival/departure notifications even when the upstream server has no geofence quota left. |
| **Unlimited Local History** | Every sync records moved breadcrumbs (`≥20 m` or `≥10 min`) into Room with selectable retention (`7d`, `30d`, `90d`, or `∞`). |
| **Local Analytics** | `LocationAnalyticsCalculator` computes distance traveled, max speed, average moving speed, trip segment counts, and most visited place purely on-device. |
| **GPX & JSON Export** | One-tap export via Android Share Intent (`HistoryExporter`). |
| **Custom Local Alert Rules** | Configurable low-battery percentage threshold (10–35%), speed threshold (80–160 km/h), and per-place arrival/departure toggles. |
| **Powerful Search, Filter & Sort** | Filter members by Driving, At Place, Low Battery, or Charging; sort by Name, Battery, Recency, or Speed. |
| **Configurable Sync Interval** | WorkManager periodic refresh adjustable between 15 and 120 minutes. |
| **Offline Access** | All circles, members, places, history, and notifications remain readable offline from Room. |
| **Home Screen Widget** | `OpenCircleStatusWidget` gives instant access and last-update timestamp on the launcher. |
| **Encrypted Token Storage** | Android Keystore AES-256-GCM storage with masked previews and one-tap wipe. |

## What Still Requires Server-Side Support

- Real-time push updates from other people's phones without polling.
- Official Life360 server account creation, circle invites, and cloud-hosted place syncing.
- Paid emergency dispatch, roadside assistance, identity protection, and Tile hardware mesh.
- Bypassing Life360's Cloudflare WAF (`403 Forbidden`), which OpenCircle explicitly refuses to do.
