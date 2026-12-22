# Architecture — OpenCircle

OpenCircle follows a clean, adapter-based, multi-module Android architecture built with **Kotlin + Jetpack Compose + Material 3 + Hilt + Room + DataStore + Retrofit/OkHttp + WorkManager + osmdroid**.

## 1. Module Dependency Graph

```mermaid
flowchart TD
    app[":app<br/>Navigation, Theme, Dashboard, Widget"]
    circles[":circles<br/>Circles & Places UI"]
    members[":members<br/>Members, Details & History UI"]
    maps[":maps<br/>osmdroid Interactive Map UI"]
    settings[":settings<br/>Settings & Diagnostics UI"]
    notifications[":notifications<br/>Alert Dispatcher & Center UI"]
    location[":location<br/>Sync Coordinator, Worker, Geofence, Analytics"]
    adapter[":life360-adapter<br/>Demo, Life360 REST, ProviderRouter"]
    network[":network<br/>Retrofit API, DTOs, OkHttp TLS"]
    auth[":authentication<br/>Keystore AES-256-GCM, Auth UI"]
    storage[":storage<br/>Room DB & DataStore Preferences"]
    core[":core<br/>Domain Models, GeoMath, CircleDataProvider"]

    app --> circles & members & maps & settings & notifications & location & adapter & network & auth & storage & core
    circles --> location & adapter & storage & core
    members --> location & adapter & storage & core
    maps --> location & storage & core
    settings --> auth & adapter & location & storage & core
    location --> adapter & notifications & storage & core
    notifications --> storage & core
    adapter --> network & auth & storage & core
    network --> auth & storage & core
    auth --> storage & core
    storage --> core
```

## 2. Provider Adapter Pattern

The UI, Room cache, geofence engine, analytics calculator, and notification center **never depend on Retrofit DTOs or Life360-specific endpoints**. Everything talks to `CircleDataProvider` inside `:core`:

- **`DemoCircleDataProvider`** (default): Runs 100% locally with two simulated circles (`Miller Family`, `Alpine Weekend Crew`), realistic coordinates, optional movement drift on sync, 6 saved places, and 18+ seeded trip breadcrumbs per member. Every emitted model sets `isSimulated = true`.
- **`Life360RestProvider`**: Translates the community-documented `v3` REST schema (`v3/users/me`, `v3/circles`, `v3/circles/{id}/members`, `v3/circles/{id}/places`, `v3/circles/{id}/members/{id}/request`) into domain models using tolerant `JsonPrimitive` parsing (handling stringified numbers and booleans like `"48.1351"`, `"85"`, `"1"`). Maps HTTP `401`, `403` (Cloudflare WAF), `429`, and `5xx` into typed `AppError` states without attempting bypasses.
- **`ProviderRouter`**: Reads `UserPreferences.providerMode` and routes calls dynamically to `DEMO`, `LIFE360_TOKEN`, or `CUSTOM_ENDPOINT` (any user-configured HTTPS bridge implementing the same schema).

## 3. Data & Sync Flow

```mermaid
sequenceDiagram
    participant UI as Compose UI (Dashboard/Map/Members)
    participant WM as CircleSyncWorker / Manual Refresh
    participant SC as CircleSyncCoordinator
    participant PR as ProviderRouter
    participant DB as Room (OpenCircleDatabase)
    participant GF as LocalGeofenceEngine
    participant ND as AlertDispatcher

    WM->>SC: syncAll()
    SC->>PR: getCircles(), getPlaces(), getMembers()
    PR-->>SC: AppResult<Success | Error>
    SC->>DB: Upsert circles, synced places (preserving local places), members
    SC->>DB: Append location_history breadcrumb (if moved ≥20m or ≥10m elapsed)
    SC->>GF: evaluateTransitions(previousMembers, currentMembers, allPlaces)
    GF-->>SC: ENTERED / EXITED events (25m exit hysteresis)
    SC->>ND: Dispatch Place / Low Battery / Speed notifications
    ND->>DB: Persist to notifications table
    DB-->>UI: Reactive Flow updates
```

## 4. Storage Schema (Room `opencircle.db`, version `2`)

| Table | Primary Key | Purpose |
|---|---|---|
| `circles` | `(id)` | Cached circle metadata & active member counts |
| `members` | **`(circleId, id)`** | Per-circle member state (prevents cross-circle overwrite when the same user belongs to multiple circles!). Migrated cleanly from v1 via `MIGRATION_1_2`. |
| `places` | **`(circleId, id)`** | Synced places (`isLocalOnly = false`) + unlimited user-created local places (`isLocalOnly = true`) |
| `location_history` | `(id autogen)` | Indexed `(memberId, timestampMillis)` local breadcrumbs for trails, stats, and GPX/JSON export |
| `notifications` | `(id autogen)` | Local alert inbox with read/unread state |

All circle/member/place sync writes execute atomically inside `database.withTransaction { ... }` so Room never emits half-cleared mid-sync snapshots.

## 5. Two-Way Location Sharing & Avatars

- **`DeviceTelemetryProvider`** (`:location`): Reads real device GPS/network/fused location (`LocationManager`), battery percentage, charging status (`BatteryManager`), and Wi-Fi state (`ConnectivityManager`).
- **`LocationSharingService`** (`:location`): Foreground location service (`foregroundServiceType="location"`) with persistent notification + Stop action that publishes telemetry via `CircleSyncCoordinator` → `ProviderRouter` → `PUT /v4/locations` (Base64 `X-usercontext`).
- **Avatars (`Coil`)**: `MemberAvatar` renders real HTTPS-normalized profile photos with status rings and initials fallback across Members, Dashboard, Member Detail, Map peek card, and circular-clipped `osmdroid` map markers.

Preferences live in Jetpack **DataStore Preferences** (`opencircle_preferences`). Sensitive Bearer tokens are isolated in private SharedPreferences (`opencircle_secure_creds`) encrypted with **Android Keystore AES-256-GCM** and explicitly excluded from cloud backups (`backup_rules.xml`, `data_extraction_rules.xml`).
