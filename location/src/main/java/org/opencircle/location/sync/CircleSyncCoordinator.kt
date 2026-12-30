package org.opencircle.location.sync

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.opencircle.adapter.ProviderRouter
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.AppNotification
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.LocationPublishReport
import org.opencircle.core.model.LocationUploadDiagnostics
import org.opencircle.core.model.LocationUploadStatus
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.NotificationCategory
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.ServerConfirmation
import org.opencircle.core.model.SyncStatus
import org.opencircle.core.provider.CircleDataProvider
import org.opencircle.core.result.AppError
import org.opencircle.core.result.AppResult
import org.opencircle.location.analytics.TrailProcessor
import org.opencircle.location.device.DeviceTelemetryProvider
import org.opencircle.location.device.LocationCandidate
import org.opencircle.location.device.LocationFixSelector
import org.opencircle.location.geofence.GeofenceTransition
import org.opencircle.location.geofence.LocalGeofenceEngine
import org.opencircle.location.sharing.LocationPublishPolicy
import org.opencircle.notifications.AlertDispatcher
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.LocationHistoryDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.NotificationDao
import org.opencircle.storage.db.OpenCircleDatabase
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.db.toDomain
import org.opencircle.storage.db.toEntity
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CircleSyncCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: OpenCircleDatabase,
    private val providerRouter: ProviderRouter,
    private val telemetryProvider: DeviceTelemetryProvider,
    private val circleDao: CircleDao,
    private val memberDao: MemberDao,
    private val placeDao: PlaceDao,
    private val historyDao: LocationHistoryDao,
    private val notificationDao: NotificationDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val alertDispatcher: AlertDispatcher,
    private val publishPolicy: LocationPublishPolicy
) {
    private val mutex = Mutex()
    private val publishMutex = Mutex()
    private val geofenceEngine = LocalGeofenceEngine()
    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _locationUploadStatus = MutableStateFlow<LocationUploadStatus>(LocationUploadStatus.Disabled)
    val locationUploadStatus: StateFlow<LocationUploadStatus> = _locationUploadStatus.asStateFlow()

    private val _motionMode = MutableStateFlow(MotionMode.MOVING)
    val motionMode: StateFlow<MotionMode> = _motionMode.asStateFlow()

    private val lastWakeByCircle = ConcurrentHashMap<String, Long>()
    private val lastPlacesSyncByCircle = ConcurrentHashMap<String, Long>()
    private val consecutiveRateLimits = AtomicInteger(0)

    @Volatile
    private var lastSuccessfulSyncMillis: Long = 0L

    @Volatile
    private var lastFullSyncMillis: Long = 0L

    fun updateMotionMode(mode: MotionMode) {
        _motionMode.value = mode
    }

    suspend fun wakeActiveCircleIfDue(minCooldownMs: Long = 120_000L): Boolean {
        val prefs = preferencesRepository.current()
        if (!prefs.smartRealTimeWakeEnabled) return false
        val provider = providerRouter.resolveActiveProvider()
        if (provider.isSimulated) return false
        val circleId = prefs.activeCircleId ?: circleDao.getAll().firstOrNull()?.id ?: return false
        val now = System.currentTimeMillis()
        val prevWake = lastWakeByCircle[circleId] ?: 0L
        if (prevWake > 0L && (now - prevWake) < minCooldownMs) return false
        lastWakeByCircle[circleId] = now
        return when (val res = provider.startSmartRealTime(circleId)) {
            is AppResult.Success -> res.data
            is AppResult.Error -> {
                if (res.error.code == "HTTP_429") consecutiveRateLimits.incrementAndGet()
                false
            }
        }
    }

    suspend fun recommendedForegroundIntervalMillis(
        isMapVisible: Boolean,
        isPrimaryScreen: Boolean,
        configuredSeconds: Int
    ): Long {
        val baseMs = configuredSeconds.coerceIn(10, 60) * 1000L
        val targetMs = when {
            isMapVisible -> {
                val activeCircleId = preferencesRepository.current().activeCircleId
                val anyDriving = if (activeCircleId != null) {
                    memberDao.getByCircle(activeCircleId).any { it.isDriving }
                } else false
                if (anyDriving) minOf(baseMs, 10_000L) else baseMs
            }
            isPrimaryScreen -> maxOf(baseMs, 20_000L)
            else -> 60_000L
        }
        val backoffs = consecutiveRateLimits.get().coerceIn(0, 4)
        return if (backoffs > 0) {
            minOf(targetMs * (1L shl backoffs), 120_000L)
        } else {
            targetMs
        }
    }

    suspend fun syncIfStale(maxAgeMillis: Long = 20_000L): SyncStatus {
        val age = System.currentTimeMillis() - lastSuccessfulSyncMillis
        val current = _syncStatus.value
        if (lastSuccessfulSyncMillis > 0L && age < maxAgeMillis && current is SyncStatus.Success) {
            return current
        }
        return syncAll(postSystemNotifications = false)
    }

    /**
     * Fast single-request sync for foreground polling ticks: fetches only the active circle's
     * members (1 HTTP round-trip instead of 1 + 2N) and evaluates alerts against cached Places.
     * Automatically upgrades to a full sync every 5 minutes (or when no cache exists yet).
     */
    suspend fun syncActiveCircleFast(postSystemNotifications: Boolean = true): SyncStatus {
        val now = System.currentTimeMillis()
        val prefs = preferencesRepository.current()
        if (prefs.providerMode == ProviderMode.DEMO) {
            return syncAll(postSystemNotifications = postSystemNotifications, forceFullRefresh = false)
        }
        val cachedCircles = circleDao.getAll()
        val activeCircle = cachedCircles.firstOrNull { it.id == prefs.activeCircleId } ?: cachedCircles.firstOrNull()
        if (activeCircle == null || lastFullSyncMillis == 0L || (now - lastFullSyncMillis) >= FULL_SYNC_TTL_MS) {
            return syncAll(postSystemNotifications = postSystemNotifications, forceFullRefresh = false)
        }

        return mutex.withLock {
            _syncStatus.value = SyncStatus.Syncing
            val provider = providerRouter.resolveActiveProvider()
            if (provider.isSimulated) {
                return@withLock SyncStatus.Idle
            }
            val circleId = activeCircle.id
            val previousMembers = memberDao.getByCircle(circleId)
                .map { it.toDomain() }
                .associateBy { it.id }
            val cachedPlaces = placeDao.getByCircle(circleId).map { it.toDomain() }

            when (val membersRes = provider.getMembers(circleId)) {
                is AppResult.Error -> {
                    if (membersRes.error.code == "HTTP_429") consecutiveRateLimits.incrementAndGet()
                    val failed = SyncStatus.Failed(
                        message = membersRes.error.userMessage,
                        code = membersRes.error.code,
                        attemptedAtMillis = now
                    )
                    _syncStatus.value = failed
                    failed
                }
                is AppResult.Success -> {
                    val members = membersRes.data
                    database.withTransaction {
                        if (members.isEmpty()) {
                            memberDao.deleteByCircle(circleId)
                        } else {
                            memberDao.deleteStaleInCircle(circleId, members.map { it.id })
                            memberDao.upsertAll(members.map { it.toEntity() })
                        }
                    }

                    for (member in members) {
                        recordHistoryIfChanged(member, now)
                        evaluateMemberAlerts(previousMembers[member.id], member, prefs.alertSettings, postSystemNotifications)
                    }

                    if (prefs.alertSettings.placeAlertsEnabled) {
                        val transitions = geofenceEngine.evaluateTransitions(previousMembers, members, cachedPlaces)
                        for (ev in transitions) {
                            val action = if (ev.transition == GeofenceTransition.ENTERED) "arrived at" else "left"
                            alertDispatcher.dispatch(
                                AppNotification(
                                    title = if (ev.transition == GeofenceTransition.ENTERED) "Arrived: ${ev.place.name}" else "Left: ${ev.place.name}",
                                    message = "${ev.memberName} $action ${ev.place.name}",
                                    category = if (ev.transition == GeofenceTransition.ENTERED) NotificationCategory.PLACE_ARRIVAL else NotificationCategory.PLACE_DEPARTURE,
                                    memberId = ev.memberId,
                                    circleId = ev.circleId,
                                    timestampMillis = now
                                ),
                                postSystemNotification = postSystemNotifications
                            )
                        }
                    }

                    consecutiveRateLimits.set(0)
                    lastSuccessfulSyncMillis = now
                    updateWidgetState(activeCircle.name, members.size, now)

                    val success = SyncStatus.Success(
                        syncedAtMillis = now,
                        isSimulated = false,
                        memberCount = members.size
                    )
                    _syncStatus.value = success
                    success
                }
            }
        }
    }

    suspend fun syncAll(
        postSystemNotifications: Boolean = true,
        forceFullRefresh: Boolean = false
    ): SyncStatus = mutex.withLock {
        _syncStatus.value = SyncStatus.Syncing
        val now = System.currentTimeMillis()
        val prefs = preferencesRepository.current()

        database.withTransaction {
            if (prefs.providerMode == ProviderMode.DEMO) {
                circleDao.deleteBySimulated(false)
                memberDao.deleteBySimulated(false)
            } else {
                circleDao.deleteBySimulated(true)
                memberDao.deleteBySimulated(true)
                placeDao.deleteDemoPlaces()
                historyDao.deleteDemoHistory()
                notificationDao.deleteDemoNotifications()
            }
        }

        val provider = providerRouter.resolveActiveProvider()

        if (!provider.isSimulated && preferencesRepository.getSignedInUserId().isNullOrBlank()) {
            (provider.getAccount() as? AppResult.Success)?.data?.id
                ?.takeIf { it.isNotBlank() }
                ?.let { preferencesRepository.setSignedInUserId(it) }
        }

        val circlesResult = provider.getCircles()
        val circles = when (circlesResult) {
            is AppResult.Error -> {
                if (circlesResult.error.code == "HTTP_429") consecutiveRateLimits.incrementAndGet()
                val failed = SyncStatus.Failed(
                    message = circlesResult.error.userMessage,
                    code = circlesResult.error.code,
                    attemptedAtMillis = now
                )
                _syncStatus.value = failed
                return@withLock failed
            }
            is AppResult.Success -> circlesResult.data
        }

        val circleIds = circles.map { it.id }
        val activeCircleId = if (circleIds.isEmpty()) {
            database.withTransaction {
                circleDao.clearAll()
                memberDao.clearAll()
            }
            preferencesRepository.clearActiveCircleId()
            null
        } else {
            database.withTransaction {
                circleDao.deleteNotIn(circleIds)
                memberDao.deleteNotInCircles(circleIds)
                circleDao.upsertAll(circles.map { it.toEntity() })
            }
            if (prefs.activeCircleId == null || prefs.activeCircleId !in circleIds) {
                val firstId = circles.first().id
                preferencesRepository.setActiveCircleId(firstId)
                firstId
            } else {
                prefs.activeCircleId
            }
        }

        var totalMembers = 0
        var activeCircleMemberCount = 0
        var firstMemberError: AppError? = null
        val orderedCircles = circles.sortedByDescending { it.id == activeCircleId }
        val recordedMemberIds = HashSet<String>()

        for (circle in orderedCircles) {
            val previousMembers = memberDao.getByCircle(circle.id)
                .map { it.toDomain() }
                .associateBy { it.id }

            val existingPlaces = placeDao.getByCircle(circle.id)
            val lastPlacesFetch = lastPlacesSyncByCircle[circle.id] ?: 0L
            val placesAreFresh = !forceFullRefresh &&
                existingPlaces.any { !it.isLocalOnly } &&
                lastPlacesFetch > 0L &&
                (now - lastPlacesFetch) < PLACES_SYNC_TTL_MS

            val fetchedPlaces = when {
                prefs.providerMode == ProviderMode.DEMO -> {
                    if (existingPlaces.none { !it.isLocalOnly }) {
                        (provider.getPlaces(circle.id) as? AppResult.Success)?.data
                    } else null
                }
                placesAreFresh -> null
                else -> (provider.getPlaces(circle.id) as? AppResult.Success)?.data
            }

            if (fetchedPlaces != null) {
                lastPlacesSyncByCircle[circle.id] = now
                database.withTransaction {
                    if (prefs.providerMode != ProviderMode.DEMO) {
                        placeDao.deleteSyncedByCircle(circle.id)
                    }
                    placeDao.upsertAll(fetchedPlaces.map { it.toEntity() })
                }
            }

            val allPlaces = placeDao.getByCircle(circle.id).map { it.toDomain() }

            when (val membersRes = provider.getMembers(circle.id)) {
                is AppResult.Error -> {
                    if (firstMemberError == null) firstMemberError = membersRes.error
                }
                is AppResult.Success -> {
                    val members = membersRes.data
                    totalMembers += members.size
                    if (circle.id == activeCircleId) {
                        activeCircleMemberCount = members.size
                    }

                    // Atomic delete-stale + upsert prevents mid-sync flicker
                    database.withTransaction {
                        if (members.isEmpty()) {
                            memberDao.deleteByCircle(circle.id)
                        } else {
                            memberDao.deleteStaleInCircle(circle.id, members.map { it.id })
                            memberDao.upsertAll(members.map { it.toEntity() })
                        }
                    }

                    for (member in members) {
                        if (recordedMemberIds.add(member.id)) {
                            recordHistoryIfChanged(member, now)
                        }
                        evaluateMemberAlerts(previousMembers[member.id], member, prefs.alertSettings, postSystemNotifications)
                    }

                    if (prefs.alertSettings.placeAlertsEnabled) {
                        val transitions = geofenceEngine.evaluateTransitions(previousMembers, members, allPlaces)
                        for (ev in transitions) {
                            val action = if (ev.transition == GeofenceTransition.ENTERED) "arrived at" else "left"
                            alertDispatcher.dispatch(
                                AppNotification(
                                    title = if (ev.transition == GeofenceTransition.ENTERED) "Arrived: ${ev.place.name}" else "Left: ${ev.place.name}",
                                    message = "${ev.memberName} $action ${ev.place.name}",
                                    category = if (ev.transition == GeofenceTransition.ENTERED) NotificationCategory.PLACE_ARRIVAL else NotificationCategory.PLACE_DEPARTURE,
                                    memberId = ev.memberId,
                                    circleId = ev.circleId,
                                    timestampMillis = now
                                ),
                                postSystemNotification = postSystemNotifications
                            )
                        }
                    }
                }
            }
        }

        if (prefs.localHistoryRetentionDays > 0) {
            val cutoff = now - prefs.localHistoryRetentionDays * 86_400_000L
            historyDao.pruneOlderThan(cutoff)
        }

        if (totalMembers == 0 && firstMemberError != null) {
            if (firstMemberError.code == "HTTP_429") consecutiveRateLimits.incrementAndGet()
            val failed = SyncStatus.Failed(
                message = firstMemberError.userMessage,
                code = firstMemberError.code,
                attemptedAtMillis = now
            )
            _syncStatus.value = failed
            return@withLock failed
        }

        consecutiveRateLimits.set(0)
        lastSuccessfulSyncMillis = now
        lastFullSyncMillis = now
        val activeCircleName = circles.firstOrNull { it.id == activeCircleId }?.name ?: "OpenCircle"
        updateWidgetState(activeCircleName, activeCircleMemberCount, now)

        val success = SyncStatus.Success(
            syncedAtMillis = now,
            isSimulated = provider.isSimulated,
            memberCount = totalMembers
        )
        _syncStatus.value = success
        success
    }

    fun markLocationSharingDisabled() {
        publishPolicy.reset()
        _locationUploadStatus.value = LocationUploadStatus.Disabled
    }

    fun markLocationSharingPermissionMissing() {
        _locationUploadStatus.value = LocationUploadStatus.Failed(
            code = "PERMISSION_DENIED",
            message = "Location permission is required to share your position.",
            attemptedAtMillis = System.currentTimeMillis()
        )
    }

    private suspend fun resolveSignedInUserId(provider: CircleDataProvider): String? {
        if (provider.isSimulated) return "demo-user-alex"
        preferencesRepository.getSignedInUserId()?.let { return it }
        val accountId = (provider.getAccount() as? AppResult.Success)?.data?.id?.takeIf { it.isNotBlank() }
        if (accountId != null) {
            preferencesRepository.setSignedInUserId(accountId)
        }
        return accountId
    }

    suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport> {
        val provider = providerRouter.resolveActiveProvider()
        val userId = resolveSignedInUserId(provider)
        val circleIds = circleDao.getAll().map { it.id }
        return provider.publishOwnLocation(telemetry.copy(userId = userId, circleIds = circleIds))
    }

    suspend fun publishAndRefresh(telemetry: DeviceTelemetry): LocationUploadStatus = publishMutex.withLock {
        _locationUploadStatus.value = LocationUploadStatus.Uploading
        val now = System.currentTimeMillis()
        val provider = providerRouter.resolveActiveProvider()
        val userId = resolveSignedInUserId(provider)
        val circleIds = circleDao.getAll().map { it.id }
        val enriched = telemetry.copy(userId = userId, circleIds = circleIds)
        return@withLock when (val res = provider.publishOwnLocation(enriched)) {
            is AppResult.Success -> {
                val report = res.data
                publishPolicy.recordPublished(
                    LocationCandidate(
                        provider = enriched.provider,
                        latitude = enriched.latitude,
                        longitude = enriched.longitude,
                        accuracyMeters = enriched.accuracyMeters,
                        altitudeMeters = enriched.altitudeMeters,
                        speedMetersPerSecond = enriched.speedMetersPerSecond,
                        bearingDegrees = enriched.bearingDegrees,
                        timeMillis = enriched.timestampMillis,
                        elapsedRealtimeNanos = 0L,
                        isMock = enriched.isMock,
                        isFreshActive = true
                    ),
                    publishedAtMillis = now
                )
                // Allow upstream location ingestion pipeline to commit before re-fetching
                if (!provider.isSimulated) {
                    delay(2_500L)
                }
                // Deliver Place/Battery/Speed alerts promptly during background sharing cycles
                syncAll(postSystemNotifications = true)

                val prefs = preferencesRepository.current()
                val targetId = if (provider.isSimulated) "demo-m-alex" else userId
                val selfEntity = if (!targetId.isNullOrBlank()) {
                    val activeMatch = prefs.activeCircleId?.let { cid ->
                        memberDao.getByCircle(cid).firstOrNull { it.id == targetId }
                    }
                    activeMatch ?: memberDao.getById(targetId)
                } else null

                val serverLat = selfEntity?.latitude
                val serverLon = selfEntity?.longitude
                val deltaMeters = if (serverLat != null && serverLon != null) {
                    GeoMath.haversineDistanceMeters(enriched.latitude, enriched.longitude, serverLat, serverLon)
                } else null

                val confirmation = when {
                    provider.isSimulated -> ServerConfirmation.CONFIRMED
                    selfEntity != null && (selfEntity.isDisconnected || !selfEntity.locationIssueType.isNullOrBlank()) ->
                        ServerConfirmation.MISMATCH_OR_STALE
                    deltaMeters != null && deltaMeters <= 250.0 -> ServerConfirmation.CONFIRMED
                    selfEntity != null -> ServerConfirmation.MISMATCH_OR_STALE
                    else -> ServerConfirmation.UNKNOWN
                }

                val diagnostics = LocationUploadDiagnostics(
                    deviceRegistrationSummary = report.deviceRegistrationSummary,
                    v4StatusSummary = report.v4StatusSummary,
                    gpi2StatusSummary = report.gpi2StatusSummary,
                    serverLatitude = serverLat,
                    serverLongitude = serverLon,
                    serverTimestampMillis = selfEntity?.lastUpdatedMillis ?: 0L,
                    serverDeltaMeters = deltaMeters,
                    serverIssueType = selfEntity?.locationIssueType,
                    serverIssueTitle = selfEntity?.locationIssueTitle,
                    serverDisconnected = selfEntity?.isDisconnected ?: false,
                    confirmation = confirmation
                )

                val ok = LocationUploadStatus.Success(
                    uploadedAtMillis = now,
                    latitude = enriched.latitude,
                    longitude = enriched.longitude,
                    provider = enriched.provider,
                    isMock = enriched.isMock,
                    accuracyMeters = enriched.accuracyMeters,
                    confirmation = confirmation,
                    diagnostics = diagnostics
                )
                _locationUploadStatus.value = ok
                ok
            }
            is AppResult.Error -> {
                val fail = LocationUploadStatus.Failed(res.error.code, res.error.userMessage, now)
                _locationUploadStatus.value = fail
                fail
            }
        }
    }

    suspend fun publishOwnLocationNow(locationMode: String = "fore"): LocationUploadStatus {
        if (!telemetryProvider.hasLocationPermission()) {
            val err = LocationUploadStatus.Failed(
                code = "PERMISSION_DENIED",
                message = "Location permission not granted.",
                attemptedAtMillis = System.currentTimeMillis()
            )
            _locationUploadStatus.value = err
            return err
        }
        _locationUploadStatus.value = LocationUploadStatus.WaitingForFix
        val telemetry = telemetryProvider.captureCurrentTelemetry(locationMode)
        if (telemetry == null) {
            val err = LocationUploadStatus.Failed(
                code = "NO_FIX",
                message = "No GPS/network location fix available yet. Make sure device Location is turned on.",
                attemptedAtMillis = System.currentTimeMillis()
            )
            _locationUploadStatus.value = err
            return err
        }
        return publishAndRefresh(telemetry)
    }

    private fun updateWidgetState(circleName: String, memberCount: Int, updatedMillis: Long) {
        val prefs = context.getSharedPreferences(WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_WIDGET_CIRCLE_NAME, circleName)
            .putInt(KEY_WIDGET_MEMBER_COUNT, memberCount)
            .putLong(KEY_WIDGET_UPDATED_MILLIS, updatedMillis)
            .apply()
        val component = ComponentName(context, "org.opencircle.android.widget.OpenCircleStatusWidget")
        val ids = runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(component) }.getOrNull()
        if (ids != null && ids.isNotEmpty()) {
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                this.component = component
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            runCatching { context.sendBroadcast(intent) }
        }
    }

    suspend fun testConnection(): AppResult<String> {
        val provider = providerRouter.resolveActiveProvider()
        return when (val accountRes = provider.getAccount()) {
            is AppResult.Error -> accountRes
            is AppResult.Success -> {
                val label = if (accountRes.data.isSimulated) "Demo Mode (Simulated Local)" else "Live Authorized Connection"
                AppResult.Success("OK — $label • Signed in as ${accountRes.data.displayName}")
            }
        }
    }

    suspend fun requestMemberLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> =
        providerRouter.resolveActiveProvider().requestLocationUpdate(circleId, memberId)

    /**
     * Best-effort fetch of server-side member history, deduplicating against already stored
     * local breadcrumbs. Silently returns 0 on errors or simulated demo mode so offline
     * history always stays intact.
     */
    suspend fun syncMemberHistoryFromServer(
        circleId: String,
        memberId: String,
        sinceMillis: Long
    ): Int {
        if (circleId.isBlank() || memberId.isBlank()) return 0
        val provider = providerRouter.resolveActiveProvider()
        if (provider.isSimulated) return 0
        val sinceSec = (sinceMillis / 1000L).takeIf { it > 0L }
        val fetched = when (val res = provider.getMemberHistory(circleId, memberId, sinceSec)) {
            is AppResult.Success -> res.data
            is AppResult.Error -> return 0
        }
        val validIncoming = fetched
            .filter { TrailProcessor.isValidTrailPoint(it) }
            .sortedBy { it.timestampMillis }
        if (validIncoming.isEmpty()) return 0

        val existingTimestamps = historyDao
            .getForMemberAsc(memberId, (sinceMillis - 60_000L).coerceAtLeast(0L))
            .map { it.timestampMillis }
            .toMutableList()

        val toInsert = ArrayList<LocationHistoryPoint>()
        for (pt in validIncoming) {
            val isDup = existingTimestamps.any { kotlin.math.abs(it - pt.timestampMillis) <= 5_000L }
            if (!isDup) {
                existingTimestamps.add(pt.timestampMillis)
                toInsert.add(pt)
            }
        }
        if (toInsert.isNotEmpty()) {
            historyDao.insertAll(toInsert.map { it.toEntity() })
        }
        return toInsert.size
    }

    private suspend fun recordHistoryIfChanged(member: CircleMember, nowMillis: Long) {
        val loc = member.location ?: return
        if (!LocationFixSelector.isValidCoordinates(loc.latitude, loc.longitude)) return
        if (loc.accuracyMeters.isFinite() && loc.accuracyMeters > TrailProcessor.MAX_ACCURACY_METERS) return

        val existingCount = historyDao.countForMember(member.id)
        if (existingCount == 0 && member.isSimulated) {
            val seeded = providerRouter.demoProvider.generateSeedHistory(member, nowMillis)
            historyDao.insertAll(seeded.map { it.toEntity() })
        }

        val pointTs = loc.timestampMillis.takeIf { it > 0L } ?: nowMillis
        val latest = historyDao.getLatestForMember(member.id)
        val shouldInsert = if (latest == null) {
            true
        } else {
            if (pointTs <= latest.timestampMillis) return
            val movedMeters = GeoMath.haversineDistanceMeters(
                latest.latitude, latest.longitude, loc.latitude, loc.longitude
            )
            val dtSeconds = (pointTs - latest.timestampMillis) / 1000.0
            // Drop sudden single-step impossible teleport spikes (e.g. cell-tower jump)
            if (dtSeconds in 1.0..120.0 && movedMeters > 500.0 && (movedMeters / dtSeconds) > TrailProcessor.MAX_REALISTIC_SPEED_MPS) {
                return
            }
            val minMove = if (loc.isDriving || loc.speedMetersPerSecond >= 2.0f) 15.0 else 25.0
            val placeChanged = !loc.placeName.isNullOrBlank() && loc.placeName != latest.placeName
            movedMeters >= minMove || placeChanged || (pointTs - latest.timestampMillis) >= 60 * 60_000L
        }

        if (shouldInsert) {
            val label = loc.placeName?.takeIf { it.isNotBlank() }
                ?: loc.addressLine?.takeIf { it.isNotBlank() }
            historyDao.insert(
                LocationHistoryPoint(
                    memberId = member.id,
                    circleId = member.circleId,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracyMeters = loc.accuracyMeters,
                    speedMetersPerSecond = loc.speedMetersPerSecond,
                    batteryPercent = member.batteryPercent,
                    isDriving = loc.isDriving,
                    placeName = label,
                    timestampMillis = pointTs
                ).toEntity()
            )
        }
    }

    private suspend fun evaluateMemberAlerts(
        previous: CircleMember?,
        current: CircleMember,
        alertSettings: org.opencircle.core.model.AlertSettings,
        postSystemNotification: Boolean
    ) {
        val now = System.currentTimeMillis()
        if (alertSettings.lowBatteryEnabled) {
            val currBat = current.batteryPercent
            val prevBat = previous?.batteryPercent
            if (currBat != null && currBat <= alertSettings.lowBatteryThresholdPercent &&
                !current.isCharging &&
                (prevBat == null || prevBat > alertSettings.lowBatteryThresholdPercent)
            ) {
                alertDispatcher.dispatch(
                    AppNotification(
                        title = "Low Battery: ${current.firstName}",
                        message = "${current.displayName}'s battery dropped to $currBat%",
                        category = NotificationCategory.LOW_BATTERY,
                        memberId = current.id,
                        circleId = current.circleId,
                        timestampMillis = now
                    ),
                    postSystemNotification = postSystemNotification
                )
            }
        }

        if (alertSettings.speedAlertEnabled) {
            val currSpeed = current.location?.speedKmh ?: 0f
            val prevSpeed = previous?.location?.speedKmh ?: 0f
            if (currSpeed >= alertSettings.speedThresholdKmh && prevSpeed < alertSettings.speedThresholdKmh) {
                alertDispatcher.dispatch(
                    AppNotification(
                        title = "Speed Alert: ${current.firstName}",
                        message = "${current.displayName} reached ${currSpeed.toInt()} km/h",
                        category = NotificationCategory.SPEED_ALERT,
                        memberId = current.id,
                        circleId = current.circleId,
                        timestampMillis = now
                    ),
                    postSystemNotification = postSystemNotification
                )
            }
        }
    }

    companion object {
        const val WIDGET_PREFS_NAME = "opencircle_widget_state"
        const val KEY_WIDGET_CIRCLE_NAME = "circle_name"
        const val KEY_WIDGET_MEMBER_COUNT = "member_count"
        const val KEY_WIDGET_UPDATED_MILLIS = "updated_millis"
        private const val PLACES_SYNC_TTL_MS = 5 * 60_000L
        private const val FULL_SYNC_TTL_MS = 5 * 60_000L
    }
}

@HiltWorker
class CircleSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncCoordinator: CircleSyncCoordinator,
    private val preferencesRepository: UserPreferencesRepository,
    private val telemetryProvider: DeviceTelemetryProvider
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = preferencesRepository.current()
        if (prefs.shareOwnLocation && telemetryProvider.hasLocationPermission()) {
            syncCoordinator.publishOwnLocationNow(locationMode = "srt")
        }
        return when (syncCoordinator.syncAll(postSystemNotifications = true)) {
            is SyncStatus.Success -> Result.success()
            is SyncStatus.Failed -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "opencircle_periodic_sync"

        fun schedule(context: Context, intervalMinutes: Int) {
            val safeMinutes = intervalMinutes.coerceIn(15, 120).toLong()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<CircleSyncWorker>(safeMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
