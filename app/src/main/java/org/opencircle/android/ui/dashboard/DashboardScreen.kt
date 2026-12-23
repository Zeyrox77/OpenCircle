package org.opencircle.android.ui.dashboard

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.AppNotification
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DashboardConfig
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.LocationUploadStatus
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.ServerConfirmation
import org.opencircle.core.model.SyncStatus
import org.opencircle.core.model.AppUpdateInfo
import org.opencircle.core.model.UpdateCheckState
import org.opencircle.core.model.UpdateDownloadState
import org.opencircle.location.sharing.BackgroundReadinessHelper
import org.opencircle.location.sharing.LocationSharingService
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.members.MemberListCard
import org.opencircle.network.update.AppUpdateManager
import org.opencircle.settings.UpdateAvailableDialog
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.NotificationDao
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.db.toDomain
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject

data class DashboardUiState(
    val circles: List<Circle> = emptyList(),
    val activeCircle: Circle? = null,
    val members: List<CircleMember> = emptyList(),
    val placesCount: Int = 0,
    val recentAlerts: List<AppNotification> = emptyList(),
    val unreadAlerts: Int = 0,
    val providerMode: ProviderMode = ProviderMode.DEMO,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val config: DashboardConfig = DashboardConfig(),
    val syncStatus: SyncStatus = SyncStatus.Idle,
    val shareOwnLocation: Boolean = false,
    val locationUploadStatus: LocationUploadStatus = LocationUploadStatus.Disabled,
    val motionMode: MotionMode = MotionMode.MOVING,
    val foregroundSyncSeconds: Int = 15,
    val selfMemberId: String? = null,
    val lowBatteryCount: Int = 0,
    val drivingCount: Int = 0,
    val permissionsPrompted: Boolean = true
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    circleDao: CircleDao,
    memberDao: MemberDao,
    placeDao: PlaceDao,
    notificationDao: NotificationDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val syncCoordinator: CircleSyncCoordinator,
    private val updateManager: AppUpdateManager
) : ViewModel() {

    val updateCheckState: StateFlow<UpdateCheckState> = updateManager.checkState
    val updateDownloadState: StateFlow<UpdateDownloadState> = updateManager.downloadState
    val dismissedUpdateTag: StateFlow<String?> = updateManager.dismissedTag
    val installedVersionName: String get() = updateManager.installedVersionName()

    private val signedInUserId = MutableStateFlow<String?>(null)

    private val syncStateFlow = combine(
        syncCoordinator.syncStatus,
        syncCoordinator.locationUploadStatus,
        syncCoordinator.motionMode,
        signedInUserId
    ) { sync, upload, motion, uid -> QuadSync(sync, upload, motion, uid) }

    private data class QuadSync(
        val sync: SyncStatus,
        val upload: LocationUploadStatus,
        val motion: MotionMode,
        val uid: String?
    )

    val uiState: StateFlow<DashboardUiState> = combine(
        combine(circleDao.observeAll(), memberDao.observeAll(), placeDao.observeAll()) { c, m, p -> Triple(c, m, p) },
        notificationDao.observeAll(),
        preferencesRepository.preferencesFlow,
        syncStateFlow
    ) { db, notifEntities, prefs, syncData ->
        val (circles, members, places) = db
        val domainCircles = circles.map { it.toDomain() }
        val activeCircle = domainCircles.firstOrNull { it.id == prefs.activeCircleId } ?: domainCircles.firstOrNull()
        val cid = activeCircle?.id
        val circleMembers = members.filter { cid == null || it.circleId == cid }.map { it.toDomain() }
        val circlePlacesCount = places.count { cid == null || it.circleId == cid }
        val notifs = notifEntities.map { it.toDomain() }
        val selfId = if (prefs.providerMode == ProviderMode.DEMO) "demo-m-alex" else syncData.uid

        DashboardUiState(
            circles = domainCircles,
            activeCircle = activeCircle,
            members = circleMembers,
            placesCount = circlePlacesCount,
            recentAlerts = notifs.take(3),
            unreadAlerts = notifs.count { !it.isRead },
            providerMode = prefs.providerMode,
            distanceUnit = prefs.distanceUnit,
            config = prefs.dashboardConfig,
            syncStatus = syncData.sync,
            shareOwnLocation = prefs.shareOwnLocation,
            locationUploadStatus = syncData.upload,
            motionMode = syncData.motion,
            foregroundSyncSeconds = prefs.foregroundSyncIntervalSeconds,
            selfMemberId = selfId,
            lowBatteryCount = circleMembers.count {
                (it.batteryPercent ?: 100) <= prefs.alertSettings.lowBatteryThresholdPercent && !it.isCharging
            },
            drivingCount = circleMembers.count { it.location?.isDriving == true },
            permissionsPrompted = prefs.permissionsPrompted
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardUiState())

    init {
        viewModelScope.launch {
            signedInUserId.value = preferencesRepository.getSignedInUserId()
            syncCoordinator.syncIfStale()
        }
    }

    fun selectCircle(circleId: String) {
        viewModelScope.launch { preferencesRepository.setActiveCircleId(circleId) }
    }

    fun refresh() {
        viewModelScope.launch { syncCoordinator.syncAll(postSystemNotifications = true) }
    }

    fun setShareOwnLocation(context: android.content.Context, enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShareOwnLocation(enabled)
            if (enabled) {
                LocationSharingService.start(context)
            } else {
                LocationSharingService.stop(context)
                syncCoordinator.markLocationSharingDisabled()
            }
        }
    }

    fun sendLocationNow() {
        viewModelScope.launch { syncCoordinator.publishOwnLocationNow(locationMode = "fore") }
    }

    fun markPermissionsPrompted() {
        viewModelScope.launch { preferencesRepository.setPermissionsPrompted(true) }
    }

    fun downloadUpdate(update: AppUpdateInfo) {
        viewModelScope.launch { updateManager.downloadUpdate(update) }
    }

    fun dismissUpdateBanner(tagName: String) {
        viewModelScope.launch { updateManager.dismissUpdate(tagName) }
    }

    fun resetUpdateDownload() = updateManager.resetDownloadState()
    fun canInstallPackages(): Boolean = updateManager.canInstallPackages()
    fun createInstallApkIntent(file: java.io.File): android.content.Intent = updateManager.createInstallApkIntent(file)
    fun createUnknownSourcesSettingsIntent(): android.content.Intent = updateManager.createUnknownSourcesSettingsIntent()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    onOpenMap: () -> Unit,
    onOpenCircles: () -> Unit,
    onOpenPlaces: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenMemberDetail: (String) -> Unit,
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val updateCheckState by viewModel.updateCheckState.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val dismissedUpdateTag by viewModel.dismissedUpdateTag.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showCircleMenu by remember { mutableStateOf(false) }
    var showReadinessDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var enableSharingAfterPrompt by remember { mutableStateOf(false) }
    var readiness by remember { mutableStateOf(BackgroundReadinessHelper.check(context)) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }

    val triggerReadinessRefresh: () -> Unit = {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            BackgroundReadinessHelper.refreshReadinessBurst(context) { updated ->
                readiness = updated
            }
        }
    }

    DisposableEffect(lifecycleOwner, view) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                triggerReadinessRefresh()
            }
        }
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                triggerReadinessRefresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            }
            refreshJob?.cancel()
        }
    }

    val batterySettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        triggerReadinessRefresh()
    }

    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        triggerReadinessRefresh()
    }

    val activityRecognitionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        triggerReadinessRefresh()
        if (state.shareOwnLocation) {
            runCatching { LocationSharingService.start(context) }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val current = BackgroundReadinessHelper.check(context)
        readiness = current
        triggerReadinessRefresh()
        if (enableSharingAfterPrompt && current.hasForegroundLocation) {
            viewModel.setShareOwnLocation(context, true)
        }
        enableSharingAfterPrompt = false
        if (current.hasForegroundLocation &&
            (!current.hasBackgroundLocation || !current.isBatteryUnrestricted || !current.hasActivityRecognition)
        ) {
            showReadinessDialog = true
        }
    }

    LaunchedEffect(state.permissionsPrompted) {
        if (!state.permissionsPrompted) {
            viewModel.markPermissionsPrompted()
            val current = BackgroundReadinessHelper.check(context)
            readiness = current
            if (!current.hasForegroundLocation || !current.hasActivityRecognition || !current.hasNotificationPermission) {
                enableSharingAfterPrompt = false
                permissionLauncher.launch(BackgroundReadinessHelper.primaryRuntimePermissions())
            }
        }
    }

    val requestSharingPermissions = {
        enableSharingAfterPrompt = true
        permissionLauncher.launch(BackgroundReadinessHelper.primaryRuntimePermissions())
    }

    PullToRefreshBox(
        isRefreshing = state.syncStatus is SyncStatus.Syncing,
        onRefresh = viewModel::refresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header with clickable Circle Switcher
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("OpenCircle", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Box {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable(enabled = state.circles.size > 1) {
                                    showCircleMenu = true
                                }
                            ) {
                                Text(
                                    state.activeCircle?.name ?: "Loading circles...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (state.circles.size > 1) {
                                    Icon(Icons.Outlined.ArrowDropDown, contentDescription = "Switch circle")
                                }
                            }
                            DropdownMenu(expanded = showCircleMenu, onDismissRequest = { showCircleMenu = false }) {
                                state.circles.forEach { circle ->
                                    DropdownMenuItem(
                                        text = { Text(circle.name) },
                                        onClick = {
                                            viewModel.selectCircle(circle.id)
                                            showCircleMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = onOpenNotifications) {
                        BadgedBox(
                            badge = {
                                if (state.unreadAlerts > 0) {
                                    Badge { Text("${state.unreadAlerts.coerceAtMost(99)}") }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Notifications, contentDescription = "Alerts")
                        }
                    }
                    if (state.syncStatus is SyncStatus.Syncing) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = viewModel::refresh) {
                            Icon(Icons.Outlined.Sync, contentDescription = "Sync now")
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.providerMode == ProviderMode.DEMO) {
                        AssistChip(
                            onClick = onOpenSettings,
                            label = { Text("Simulated Demo Data") },
                            leadingIcon = { Icon(Icons.Outlined.Science, null, Modifier.size(16.dp)) }
                        )
                    }
                    val syncLabel = when (val s = state.syncStatus) {
                        is SyncStatus.Success -> "Synced ${GeoMath.formatRelativeTime(s.syncedAtMillis)} • Live ${state.foregroundSyncSeconds}s"
                        is SyncStatus.Failed -> "Sync issue (${s.code})"
                        SyncStatus.Syncing -> "Syncing..."
                        SyncStatus.Idle -> "Ready • Live ${state.foregroundSyncSeconds}s"
                    }
                    Text(syncLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // GitHub Release Update Banner (shown automatically when a newer release exists)
            val availableUpdate = (updateCheckState as? UpdateCheckState.UpdateAvailable)?.update
            if (availableUpdate != null && dismissedUpdateTag != availableUpdate.tagName) {
                item(key = "update_banner_${availableUpdate.tagName}") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Update Available: ${availableUpdate.tagName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    "New GitHub release ready to download & install",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            TextButton(onClick = { viewModel.dismissUpdateBanner(availableUpdate.tagName) }) {
                                Text("Later")
                            }
                            Button(onClick = { showUpdateDialog = true }) {
                                Text("Update")
                            }
                        }
                    }
                }
            }

            // Live Own-Location Sharing Card
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.shareOwnLocation) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Share My Location", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                val statusText = when (val u = state.locationUploadStatus) {
                                    LocationUploadStatus.Disabled -> if (state.shareOwnLocation) "Active" else "Off — view-only mode"
                                    LocationUploadStatus.WaitingForFix -> "Acquiring GPS fix..."
                                    LocationUploadStatus.Uploading -> "Uploading position..."
                                    is LocationUploadStatus.Success -> {
                                        val tag = formatProviderTag(u.provider, u.isMock)
                                        val coords = GeoMath.formatCoordinates(u.latitude, u.longitude)
                                        when (u.confirmation) {
                                            ServerConfirmation.CONFIRMED ->
                                                "Confirmed ${GeoMath.formatRelativeTime(u.uploadedAtMillis)} • $coords ($tag)"
                                            ServerConfirmation.MISMATCH_OR_STALE -> {
                                                val diag = u.diagnostics
                                                when {
                                                    !diag?.serverIssueTitle.isNullOrBlank() ->
                                                        "Server issue: ${diag?.serverIssueTitle} • Tap Details"
                                                    diag?.serverDeltaMeters != null ->
                                                        "Sent ($tag), server still shows old location (${GeoMath.formatDistance(diag.serverDeltaMeters!!, state.distanceUnit)} away) • Tap Details"
                                                    else ->
                                                        "Sent ($tag), but server did not return a location • Tap Details"
                                                }
                                            }
                                            ServerConfirmation.UNKNOWN ->
                                                "Sent ${GeoMath.formatRelativeTime(u.uploadedAtMillis)} • $coords ($tag)"
                                        }
                                    }
                                    is LocationUploadStatus.Failed -> "${u.code}: ${u.message}"
                                }
                                val isWarningStatus = state.locationUploadStatus is LocationUploadStatus.Failed ||
                                    (state.locationUploadStatus as? LocationUploadStatus.Success)?.confirmation == ServerConfirmation.MISMATCH_OR_STALE
                                Text(
                                    statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isWarningStatus) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (state.shareOwnLocation) {
                                TextButton(onClick = viewModel::sendLocationNow) { Text("Send") }
                            }
                            Switch(
                                checked = state.shareOwnLocation,
                                onCheckedChange = { enable ->
                                    if (enable) requestSharingPermissions()
                                    else viewModel.setShareOwnLocation(context, false)
                                }
                            )
                        }
                        val successWithDiag = state.locationUploadStatus as? LocationUploadStatus.Success
                        if (successWithDiag?.diagnostics != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AssistChip(
                                    onClick = { showDiagnosticsDialog = true },
                                    label = { Text("Details") }
                                )
                                val deltaText = successWithDiag.diagnostics?.serverDeltaMeters?.let {
                                    "Delta: ${GeoMath.formatDistance(it, state.distanceUnit)}"
                                }
                                if (deltaText != null) {
                                    Text(
                                        deltaText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        if (state.shareOwnLocation) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.DirectionsWalk, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    "Mode: ${state.motionMode.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (!readiness.hasBackgroundLocation || !readiness.isBatteryUnrestricted || !readiness.hasActivityRecognition) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (!readiness.hasBackgroundLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        AssistChip(
                                            onClick = { backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                                            label = { Text("Allow all the time") },
                                            leadingIcon = { Icon(Icons.Outlined.MyLocation, null, Modifier.size(16.dp)) }
                                        )
                                    }
                                    if (!readiness.isBatteryUnrestricted) {
                                        AssistChip(
                                            onClick = {
                                                batterySettingsLauncher.launch(
                                                    BackgroundReadinessHelper.createBatteryOptimizationIntent(context)
                                                )
                                            },
                                            label = { Text("Unrestricted battery") },
                                            leadingIcon = { Icon(Icons.Outlined.BatteryChargingFull, null, Modifier.size(16.dp)) }
                                        )
                                    }
                                    if (!readiness.hasActivityRecognition) {
                                        AssistChip(
                                            onClick = { activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) },
                                            label = { Text("Motion Sensor") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DirectionsWalk, null, Modifier.size(16.dp)) }
                                        )
                                    }
                                }
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Background, Battery & Motion: Ready",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sync error banner
            val failedStatus = state.syncStatus as? SyncStatus.Failed
            if (failedStatus != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val title = when (failedStatus.code) {
                                "HTTP_401", "CONFIG_ERROR" -> "Not signed in or session expired"
                                "HTTP_403_WAF" -> "Life360 blocked the request"
                                else -> "Sync failed (${failedStatus.code})"
                            }
                            Text(
                                title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                failedStatus.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            when (failedStatus.code) {
                                "HTTP_401", "CONFIG_ERROR" -> {
                                    Button(onClick = onOpenLogin) { Text("Sign in again") }
                                }
                                else -> {
                                    TextButton(onClick = viewModel::refresh) { Text("Retry") }
                                }
                            }
                        }
                    }
                }
            }

            // KPI Row
            if (state.config.showKpiRow) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        KpiCard("Members", "${state.members.size}", Icons.Outlined.Groups, Modifier.weight(1f))
                        KpiCard("Driving", "${state.drivingCount}", Icons.Outlined.DirectionsCar, Modifier.weight(1f))
                        KpiCard("Places", "${state.placesCount}", Icons.Outlined.Place, Modifier.weight(1f))
                        KpiCard("Low Bat", "${state.lowBatteryCount}", Icons.Outlined.BatteryAlert, Modifier.weight(1f))
                    }
                }
            }

            // Quick Actions
            if (state.config.showQuickActions) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(onClick = onOpenMap, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Map")
                        }
                        FilledTonalButton(onClick = onOpenPlaces, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Place, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Places")
                        }
                        FilledTonalButton(onClick = onOpenCircles, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Groups, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Circles")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(onClick = onOpenHistory, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.History, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Local History")
                        }
                        FilledTonalButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Settings, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Settings")
                        }
                    }
                }
            }

            // Member Highlights
            if (state.config.showMemberHighlights) {
                item {
                    Text("Circle Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                if (state.providerMode != ProviderMode.DEMO && state.members.isEmpty() && state.syncStatus !is SyncStatus.Syncing) {
                    item {
                        Text(
                            "No circle data loaded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val selfLoc = state.selfMemberId?.let { sid -> state.members.firstOrNull { it.id == sid }?.location }
                items(state.members, key = { "${it.circleId}:${it.id}" }) { member ->
                    val dist = if (member.id != state.selfMemberId && selfLoc != null && member.location != null) {
                        GeoMath.haversineDistanceMeters(
                            selfLoc.latitude, selfLoc.longitude,
                            member.location!!.latitude, member.location!!.longitude
                        ).takeIf { it >= 25.0 }
                    } else null
                    MemberListCard(
                        member = member,
                        unit = state.distanceUnit,
                        onClick = { onOpenMemberDetail(member.id) },
                        distanceFromUserMeters = dist
                    )
                }
            }

            // Recent Alerts
            if (state.config.showRecentAlerts && state.recentAlerts.isNotEmpty()) {
                item {
                    Text("Recent Alerts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                items(state.recentAlerts, key = { it.id }) { alert ->
                    Card(
                        onClick = onOpenNotifications,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(alert.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text(alert.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showDiagnosticsDialog) {
        val upload = state.locationUploadStatus as? LocationUploadStatus.Success
        val diag = upload?.diagnostics
        if (upload != null && diag != null) {
            val reportText = buildString {
                appendLine("OpenCircle v0.1.9 Location Sync Report")
                appendLine("Local fix: ${GeoMath.formatCoordinates(upload.latitude, upload.longitude)} (${formatProviderTag(upload.provider, upload.isMock)}, ±${upload.accuracyMeters.toInt()}m)")
                appendLine("Device reg: ${diag.deviceRegistrationSummary.ifBlank { "n/a" }}")
                appendLine("PUT v4/locations: ${diag.v4StatusSummary.ifBlank { "n/a" }}")
                appendLine("POST GPI2 ingest: ${diag.gpi2StatusSummary.ifBlank { "n/a" }}")
                val serverCoords = if (diag.serverLatitude != null && diag.serverLongitude != null) {
                    GeoMath.formatCoordinates(diag.serverLatitude!!, diag.serverLongitude!!)
                } else {
                    "none"
                }
                appendLine("Server coords: $serverCoords")
                diag.serverDeltaMeters?.let { appendLine("Server delta: ${GeoMath.formatDistance(it, state.distanceUnit)}") }
                if (!diag.serverIssueType.isNullOrBlank() || !diag.serverIssueTitle.isNullOrBlank() || diag.serverDisconnected) {
                    appendLine("Server issue: ${diag.serverIssueTitle ?: "n/a"} (type=${diag.serverIssueType ?: "n/a"}, disconnected=${diag.serverDisconnected})")
                }
                appendLine("Confirmation: ${diag.confirmation.name}")
            }
            AlertDialog(
                onDismissRequest = { showDiagnosticsDialog = false },
                title = { Text("Location Sync Diagnostics") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(reportText.trim(), style = MaterialTheme.typography.bodySmall)
                        if (diag.serverIssueType?.contains("permission", ignoreCase = true) == true) {
                            Text(
                                "Tip: Sign out of the official Life360 app while testing OpenCircle. Leaving it signed in with GPS off can make Life360 hide your pin.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (diag.confirmation == ServerConfirmation.MISMATCH_OR_STALE) {
                            Text(
                                "Tip: The upload reached the server, but Life360 still returned an older coordinate. Check the HTTP statuses above or sign out of the official app temporarily.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("OpenCircle Diagnostics", reportText))
                            Toast.makeText(context, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                        }
                    ) { Text("Copy Report") }
                },
                confirmButton = {
                    TextButton(onClick = { showDiagnosticsDialog = false }) { Text("Close") }
                }
            )
        }
    }

    if (showReadinessDialog) {
        AlertDialog(
            onDismissRequest = { showReadinessDialog = false },
            title = { Text("Keep Location Sharing Reliable") },
            text = {
                val dialogView = LocalView.current
                DisposableEffect(dialogView) {
                    val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                        if (hasFocus) triggerReadinessRefresh()
                    }
                    dialogView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
                    onDispose {
                        if (dialogView.viewTreeObserver.isAlive) {
                            dialogView.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "To keep sharing your location reliably when OpenCircle is closed or the screen is off:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!readiness.hasBackgroundLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Button(
                            onClick = { backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow Location All the Time")
                        }
                    } else {
                        Text("✓ Background location allowed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (!readiness.hasActivityRecognition) {
                        Button(
                            onClick = { activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow Motion & Activity Sensor")
                        }
                    } else {
                        Text("✓ Motion & Activity sensor allowed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (!readiness.isBatteryUnrestricted) {
                        Button(
                            onClick = {
                                batterySettingsLauncher.launch(
                                    BackgroundReadinessHelper.createBatteryOptimizationIntent(context)
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Set Battery to Unrestricted")
                        }
                    } else {
                        Text("✓ Battery set to Unrestricted", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showReadinessDialog = false }) { Text("Done") }
            }
        )
    }

    val dialogUpdate = (updateCheckState as? UpdateCheckState.UpdateAvailable)?.update
    if (showUpdateDialog && dialogUpdate != null) {
        UpdateAvailableDialog(
            currentVersion = viewModel.installedVersionName,
            update = dialogUpdate,
            downloadState = updateDownloadState,
            canInstallPackages = viewModel::canInstallPackages,
            onStartDownload = { viewModel.downloadUpdate(dialogUpdate) },
            onCreateInstallIntent = viewModel::createInstallApkIntent,
            onCreateUnknownSourcesIntent = viewModel::createUnknownSourcesSettingsIntent,
            onDismiss = {
                showUpdateDialog = false
                if (updateDownloadState is UpdateDownloadState.Failed) {
                    viewModel.resetUpdateDownload()
                }
            }
        )
    }
}

private fun formatProviderTag(provider: String, isMock: Boolean): String = when (provider.lowercase()) {
    "gps" -> if (isMock) "GPS Mock" else "GPS"
    "fused" -> if (isMock) "Fused Mock" else "Fused"
    "network" -> if (isMock) "Network Mock" else "Network"
    else -> if (isMock) "Mock" else provider.replaceFirstChar { it.uppercase() }
}

@Composable
private fun KpiCard(label: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
