package org.opencircle.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.opencircle.authentication.AuthRepository
import org.opencircle.authentication.store.SecureCredentialStore
import org.opencircle.authentication.ui.ConnectionSetupSheet
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.AlertSettings
import org.opencircle.core.model.AppUpdateInfo
import org.opencircle.core.model.DashboardConfig
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.LocationUploadStatus
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.ServerConfirmation
import org.opencircle.core.model.ThemeMode
import org.opencircle.core.model.UpdateCheckState
import org.opencircle.core.model.UpdateDownloadState
import org.opencircle.core.model.UserPreferences
import org.opencircle.core.result.AppResult
import org.opencircle.location.sharing.BackgroundReadinessHelper
import org.opencircle.location.sharing.LocationSharingService
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.location.sync.CircleSyncWorker
import org.opencircle.network.update.AppUpdateManager
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.LocationHistoryDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.NotificationDao
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val authRepository: AuthRepository,
    private val credentialStore: SecureCredentialStore,
    private val syncCoordinator: CircleSyncCoordinator,
    private val circleDao: CircleDao,
    private val memberDao: MemberDao,
    private val placeDao: PlaceDao,
    private val historyDao: LocationHistoryDao,
    private val notificationDao: NotificationDao,
    private val updateManager: AppUpdateManager
) : ViewModel() {
    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    val locationUploadStatus: StateFlow<LocationUploadStatus> = syncCoordinator.locationUploadStatus
    val motionMode: StateFlow<MotionMode> = syncCoordinator.motionMode
    val updateCheckState: StateFlow<UpdateCheckState> = updateManager.checkState
    val updateDownloadState: StateFlow<UpdateDownloadState> = updateManager.downloadState
    val installedVersionName: String get() = updateManager.installedVersionName()

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoCheckUpdates(enabled) }
    }

    fun checkForUpdatesNow() {
        viewModelScope.launch { updateManager.checkForUpdates(force = true) }
    }

    fun downloadUpdate(update: AppUpdateInfo) {
        viewModelScope.launch { updateManager.downloadUpdate(update) }
    }

    fun resetUpdateDownload() = updateManager.resetDownloadState()
    fun canInstallPackages(): Boolean = updateManager.canInstallPackages()
    fun createInstallApkIntent(file: java.io.File): android.content.Intent = updateManager.createInstallApkIntent(file)
    fun createUnknownSourcesSettingsIntent(): android.content.Intent = updateManager.createUnknownSourcesSettingsIntent()

    fun maskedLife360Preview(): String? = credentialStore.maskedLife360Preview()
    fun maskedCustomPreview(): String? = credentialStore.maskedCustomPreview()

    fun useDemoMode() { viewModelScope.launch { authRepository.activateDemoMode(); syncCoordinator.syncAll(false) } }
    fun saveLife360Token(token: String) { viewModelScope.launch { authRepository.configureLife360Token(token); syncCoordinator.syncAll(false) } }
    fun saveCustomEndpoint(url: String, token: String) { viewModelScope.launch { authRepository.configureCustomEndpoint(url, token); syncCoordinator.syncAll(false) } }
    fun clearAllTokens() { viewModelScope.launch { authRepository.clearAllCredentialsAndRevertToDemo(); syncCoordinator.syncAll(false) } }

    fun signOut(context: Context) {
        viewModelScope.launch {
            LocationSharingService.stop(context)
            preferencesRepository.setShareOwnLocation(false)
            syncCoordinator.markLocationSharingDisabled()
            // Clear local Room tables BEFORE flipping consent (which unmounts SettingsViewModel)
            clearLocalCacheSuspend()
            authRepository.signOut()
        }
    }

    fun setShareOwnLocation(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShareOwnLocation(enabled)
            if (enabled) LocationSharingService.start(context)
            else {
                LocationSharingService.stop(context)
                syncCoordinator.markLocationSharingDisabled()
            }
        }
    }

    fun setLocationPublishIntervalSeconds(seconds: Int) {
        viewModelScope.launch { preferencesRepository.setLocationPublishIntervalSeconds(seconds) }
    }

    fun setAdaptiveMotionTracking(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAdaptiveMotionTracking(enabled)
            if (preferences.value.shareOwnLocation) {
                runCatching { LocationSharingService.start(context) }
            }
        }
    }

    fun setForegroundSyncIntervalSeconds(seconds: Int) {
        viewModelScope.launch { preferencesRepository.setForegroundSyncIntervalSeconds(seconds) }
    }

    fun setSmartRealTimeWakeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setSmartRealTimeWakeEnabled(enabled) }
    }

    fun sendLocationNow() {
        viewModelScope.launch { syncCoordinator.publishOwnLocationNow(locationMode = "fore") }
    }

    fun setThemeMode(mode: ThemeMode) { viewModelScope.launch { preferencesRepository.setThemeMode(mode) } }
    fun setDynamicColors(enabled: Boolean) { viewModelScope.launch { preferencesRepository.setDynamicColors(enabled) } }
    fun setDistanceUnit(unit: DistanceUnit) { viewModelScope.launch { preferencesRepository.setDistanceUnit(unit) } }
    fun setSyncInterval(minutes: Int) { viewModelScope.launch { preferencesRepository.setSyncIntervalMinutes(minutes) } }
    fun setHistoryRetention(days: Int) { viewModelScope.launch { preferencesRepository.setHistoryRetentionDays(days) } }
    fun setDemoSimulation(enabled: Boolean) { viewModelScope.launch { preferencesRepository.setDemoSimulationEnabled(enabled) } }
    fun updateAlerts(settings: AlertSettings) { viewModelScope.launch { preferencesRepository.updateAlertSettings(settings) } }
    fun updateDashboard(config: DashboardConfig) { viewModelScope.launch { preferencesRepository.updateDashboardConfig(config) } }

    suspend fun testConnection(): String {
        return when (val res = syncCoordinator.testConnection()) {
            is AppResult.Success -> res.data
            is AppResult.Error -> "${res.error.code}: ${res.error.userMessage}"
        }
    }

    fun syncNow() { viewModelScope.launch { syncCoordinator.syncAll(false) } }

    private suspend fun clearLocalCacheSuspend() {
        historyDao.clearAll()
        notificationDao.clearAll()
        memberDao.clearAll()
        placeDao.clearAll()
        circleDao.clearAll()
    }

    fun clearLocalCache() {
        viewModelScope.launch { clearLocalCacheSuspend() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onOpenLife360Login: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val uploadStatus by viewModel.locationUploadStatus.collectAsStateWithLifecycle()
    val motionMode by viewModel.motionMode.collectAsStateWithLifecycle()
    val updateCheckState by viewModel.updateCheckState.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showConnectionSheet by remember { mutableStateOf(false) }
    var showReadinessDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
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
        if (prefs.shareOwnLocation) {
            runCatching { LocationSharingService.start(context) }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val current = BackgroundReadinessHelper.check(context)
        readiness = current
        triggerReadinessRefresh()
        if (current.hasForegroundLocation) {
            viewModel.setShareOwnLocation(context, true)
            if (!current.hasBackgroundLocation || !current.isBatteryUnrestricted || !current.hasActivityRecognition) {
                showReadinessDialog = true
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Customize appearance, sync behavior, alert rules, and provider connections",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Data Source & Connection
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Key, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Data Source & Connection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Active Mode: " + when (prefs.providerMode) {
                            ProviderMode.DEMO -> "Demo / Simulated (Offline)"
                            ProviderMode.LIFE360_TOKEN -> "Life360 Authorized Token (Experimental)"
                            ProviderMode.CUSTOM_ENDPOINT -> "Custom HTTPS Endpoint (${prefs.customBaseUrl})"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (prefs.providerMode == ProviderMode.DEMO) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Simulate movement drift on sync", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Switch(checked = prefs.demoSimulationEnabled, onCheckedChange = viewModel::setDemoSimulation)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenLife360Login) { Text("Sign in with Life360") }
                        OutlinedButton(onClick = { showSignOutConfirm = true }) { Text("Sign out") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showConnectionSheet = true }) { Text("Configure") }
                        OutlinedButton(onClick = {
                            scope.launch { testResult = viewModel.testConnection() }
                        }) { Text("Test Connection") }
                    }
                    testResult?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Live Location Sharing
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.MyLocation, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Live Location Sharing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    ToggleRow("Share my device location with circles", prefs.shareOwnLocation) { enable ->
                        if (enable) {
                            locationPermissionLauncher.launch(BackgroundReadinessHelper.primaryRuntimePermissions())
                        } else {
                            viewModel.setShareOwnLocation(context, false)
                        }
                    }
                    ToggleRow("Adaptive motion battery saver", prefs.adaptiveMotionTracking) { enable ->
                        viewModel.setAdaptiveMotionTracking(context, enable)
                    }
                    if (prefs.shareOwnLocation) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Outlined.DirectionsWalk, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Active tracking profile: ${motionMode.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    var publishIntervalDraft by remember(prefs.locationPublishIntervalSeconds) {
                        mutableFloatStateOf(prefs.locationPublishIntervalSeconds.toFloat())
                    }
                    Text("Upload interval: ${publishIntervalDraft.toInt()}s", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = publishIntervalDraft,
                        onValueChange = { publishIntervalDraft = it },
                        onValueChangeFinished = {
                            viewModel.setLocationPublishIntervalSeconds(publishIntervalDraft.toInt())
                            if (prefs.shareOwnLocation) {
                                LocationSharingService.start(context)
                            }
                        },
                        valueRange = 30f..300f
                    )
                    val statusLine = when (val u = uploadStatus) {
                        LocationUploadStatus.Disabled -> "Location publishing is turned off"
                        LocationUploadStatus.WaitingForFix -> "Waiting for GPS/network fix..."
                        LocationUploadStatus.Uploading -> "Uploading telemetry..."
                        is LocationUploadStatus.Success -> {
                            val tag = formatProviderTag(u.provider, u.isMock)
                            val acc = if (u.accuracyMeters > 0f) " ±${u.accuracyMeters.toInt()}m" else ""
                            when (u.confirmation) {
                                ServerConfirmation.CONFIRMED ->
                                    "Confirmed ${GeoMath.formatRelativeTime(u.uploadedAtMillis)} • ${GeoMath.formatCoordinates(u.latitude, u.longitude)} ($tag$acc)"
                                ServerConfirmation.MISMATCH_OR_STALE -> {
                                    val diag = u.diagnostics
                                    when {
                                        !diag?.serverIssueTitle.isNullOrBlank() ->
                                            "Server issue: ${diag?.serverIssueTitle} (tap Upload Diagnostics)"
                                        diag?.serverDeltaMeters != null ->
                                            "Sent ($tag), server still shows old location (${GeoMath.formatDistance(diag.serverDeltaMeters!!, prefs.distanceUnit)} away)"
                                        else ->
                                            "Sent ($tag), server did not return a location"
                                    }
                                }
                                ServerConfirmation.UNKNOWN ->
                                    "Last sent ${GeoMath.formatRelativeTime(u.uploadedAtMillis)} • ${GeoMath.formatCoordinates(u.latitude, u.longitude)} ($tag$acc)"
                            }
                        }
                        is LocationUploadStatus.Failed -> "${u.code}: ${u.message}"
                    }
                    val isWarning = uploadStatus is LocationUploadStatus.Failed ||
                        (uploadStatus as? LocationUploadStatus.Success)?.confirmation == ServerConfirmation.MISMATCH_OR_STALE
                    Text(
                        statusLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isWarning) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = viewModel::sendLocationNow) {
                            Text("Send Location Now")
                        }
                        if ((uploadStatus as? LocationUploadStatus.Success)?.diagnostics != null) {
                            OutlinedButton(onClick = { showDiagnosticsDialog = true }) {
                                Text("Upload Diagnostics")
                            }
                        }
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
                                    leadingIcon = { Icon(Icons.Outlined.MyLocation, null, Modifier.width(16.dp)) }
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
                                    leadingIcon = { Icon(Icons.Outlined.BatteryChargingFull, null, Modifier.width(16.dp)) }
                                )
                            }
                            if (!readiness.hasActivityRecognition) {
                                AssistChip(
                                    onClick = { activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) },
                                    label = { Text("Motion Sensor (Eco)") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DirectionsWalk, null, Modifier.width(16.dp)) }
                                )
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Background, Battery & Motion ready",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Appearance
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Palette, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Appearance & Units", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Dynamic Material You colors", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = prefs.dynamicColors, onCheckedChange = viewModel::setDynamicColors)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DistanceUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = prefs.distanceUnit == unit,
                                onClick = { viewModel.setDistanceUnit(unit) },
                                label = { Text(if (unit == DistanceUnit.METRIC) "Metric (km)" else "Imperial (mi)") }
                            )
                        }
                    }
                }
            }
        }

        // Dashboard Customization
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Dashboard Layout", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val cfg = prefs.dashboardConfig
                    ToggleRow("Show KPI summary cards", cfg.showKpiRow) {
                        viewModel.updateDashboard(cfg.copy(showKpiRow = it))
                    }
                    ToggleRow("Show member highlights", cfg.showMemberHighlights) {
                        viewModel.updateDashboard(cfg.copy(showMemberHighlights = it))
                    }
                    ToggleRow("Show recent alerts", cfg.showRecentAlerts) {
                        viewModel.updateDashboard(cfg.copy(showRecentAlerts = it))
                    }
                    ToggleRow("Show quick action tiles", cfg.showQuickActions) {
                        viewModel.updateDashboard(cfg.copy(showQuickActions = it))
                    }
                }
            }
        }

        // Sync & Alert Rules
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CloudSync, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Sync & Local Alert Rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text("Live foreground refresh:", style = MaterialTheme.typography.bodySmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(10, 15, 20, 30, 45).forEach { sec ->
                            FilterChip(
                                selected = prefs.foregroundSyncIntervalSeconds == sec,
                                onClick = { viewModel.setForegroundSyncIntervalSeconds(sec) },
                                label = { Text("${sec}s") }
                            )
                        }
                    }
                    ToggleRow("Smart Real-Time circle wake on open", prefs.smartRealTimeWakeEnabled) {
                        viewModel.setSmartRealTimeWakeEnabled(it)
                    }
                    var syncIntervalDraft by remember(prefs.syncIntervalMinutes) {
                        mutableFloatStateOf(prefs.syncIntervalMinutes.toFloat())
                    }
                    Text("Background sync interval: ${syncIntervalDraft.toInt()} min", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = syncIntervalDraft,
                        onValueChange = { syncIntervalDraft = it },
                        onValueChangeFinished = {
                            val minutes = syncIntervalDraft.toInt()
                            viewModel.setSyncInterval(minutes)
                            CircleSyncWorker.schedule(context, minutes)
                        },
                        valueRange = 15f..120f,
                        steps = 6
                    )
                    val a = prefs.alertSettings
                    var lowBatteryDraft by remember(a.lowBatteryThresholdPercent) {
                        mutableFloatStateOf(a.lowBatteryThresholdPercent.toFloat())
                    }
                    ToggleRow("Local place arrival/departure alerts", a.placeAlertsEnabled) {
                        viewModel.updateAlerts(a.copy(placeAlertsEnabled = it))
                    }
                    ToggleRow("Low battery alerts (${lowBatteryDraft.toInt()}%)", a.lowBatteryEnabled) {
                        viewModel.updateAlerts(a.copy(lowBatteryEnabled = it))
                    }
                    if (a.lowBatteryEnabled) {
                        Slider(
                            value = lowBatteryDraft,
                            onValueChange = { lowBatteryDraft = it },
                            onValueChangeFinished = {
                                viewModel.updateAlerts(a.copy(lowBatteryThresholdPercent = lowBatteryDraft.toInt()))
                            },
                            valueRange = 10f..35f
                        )
                    }
                    ToggleRow("High speed alerts (${a.speedThresholdKmh} km/h)", a.speedAlertEnabled) {
                        viewModel.updateAlerts(a.copy(speedAlertEnabled = it))
                    }
                    OutlinedButton(onClick = viewModel::syncNow) { Text("Run Sync Now") }
                }
            }
        }

        // App Updates (GitHub Releases)
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("App Updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Current version: v${viewModel.installedVersionName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ToggleRow("Automatically check for GitHub updates", prefs.autoCheckUpdates) {
                        viewModel.setAutoCheckUpdates(it)
                    }
                    val updateStatusText = when (val s = updateCheckState) {
                        UpdateCheckState.Idle -> "Checks GitHub Releases automatically every 4 hours"
                        UpdateCheckState.Checking -> "Checking GitHub Releases…"
                        is UpdateCheckState.UpToDate -> "You're up to date (v${s.currentVersion})"
                        is UpdateCheckState.UpdateAvailable -> "Update available: ${s.update.tagName}"
                        is UpdateCheckState.Error -> s.message
                    }
                    val updateStatusColor = when (updateCheckState) {
                        is UpdateCheckState.UpdateAvailable -> MaterialTheme.colorScheme.primary
                        is UpdateCheckState.Error -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(updateStatusText, style = MaterialTheme.typography.bodySmall, color = updateStatusColor)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            enabled = updateCheckState !is UpdateCheckState.Checking,
                            onClick = viewModel::checkForUpdatesNow
                        ) {
                            if (updateCheckState is UpdateCheckState.Checking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.width(16.dp).height(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("Check for Updates")
                        }
                        val avail = (updateCheckState as? UpdateCheckState.UpdateAvailable)?.update
                        if (avail != null) {
                            Button(onClick = { showUpdateDialog = true }) {
                                Text("Update to ${avail.tagName}")
                            }
                        }
                    }
                }
            }
        }

        // Data & Storage
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Security, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Data & Storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text("Local history retention:", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "∞", 7 to "7d", 30 to "30d", 90 to "90d").forEach { (days, label) ->
                            FilterChip(
                                selected = prefs.localHistoryRetentionDays == days,
                                onClick = { viewModel.setHistoryRetention(days) },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedButton(onClick = { showClearCacheConfirm = true }) {
                        Icon(Icons.Outlined.DeleteOutline, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Local Cache")
                    }
                }
            }
        }

        // Minimal Open-Source Version Footer
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    "OpenCircle v0.1.9 • GPL-3.0 Open Source",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Zero ads • Zero tracking • Encrypted with Android Keystore",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }

    if (showConnectionSheet) {
        ConnectionSetupSheet(
            currentMode = prefs.providerMode,
            currentCustomUrl = prefs.customBaseUrl,
            maskedLife360Preview = viewModel.maskedLife360Preview(),
            maskedCustomPreview = viewModel.maskedCustomPreview(),
            onDismiss = { showConnectionSheet = false },
            onSelectDemo = viewModel::useDemoMode,
            onSaveLife360Token = viewModel::saveLife360Token,
            onSaveCustomEndpoint = viewModel::saveCustomEndpoint,
            onClearTokens = viewModel::clearAllTokens
        )
    }

    if (showDiagnosticsDialog) {
        val upload = uploadStatus as? LocationUploadStatus.Success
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
                diag.serverDeltaMeters?.let { appendLine("Server delta: ${GeoMath.formatDistance(it, prefs.distanceUnit)}") }
                if (!diag.serverIssueType.isNullOrBlank() || !diag.serverIssueTitle.isNullOrBlank() || diag.serverDisconnected) {
                    appendLine("Server issue: ${diag.serverIssueTitle ?: "n/a"} (type=${diag.serverIssueType ?: "n/a"}, disconnected=${diag.serverDisconnected})")
                }
                appendLine("Confirmation: ${diag.confirmation.name}")
            }
            AlertDialog(
                onDismissRequest = { showDiagnosticsDialog = false },
                title = { Text("Location Upload Diagnostics") },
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

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = { Text("Sign out of OpenCircle?") },
            text = {
                Text(
                    "This stops live location sharing, removes your stored session token from Android Keystore, and clears cached circle data on this device.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) { Text("Cancel") }
            },
            confirmButton = {
                Button(onClick = {
                    showSignOutConfirm = false
                    viewModel.signOut(context)
                }) { Text("Sign out") }
            }
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("Clear local cache?") },
            text = {
                Text(
                    "This removes cached circles, members, places, alerts, and local location history stored on this device. Your login session stays intact.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) { Text("Cancel") }
            },
            confirmButton = {
                Button(onClick = {
                    showClearCacheConfirm = false
                    viewModel.clearLocalCache()
                    Toast.makeText(context, "Local cache cleared", Toast.LENGTH_SHORT).show()
                }) { Text("Clear Cache") }
            }
        )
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
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
