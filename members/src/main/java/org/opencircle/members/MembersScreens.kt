package org.opencircle.members

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.geo.HistoryExporter
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DayTimelineGroup
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.DrivingSummary
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MapStyle
import org.opencircle.core.model.Place
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.ThemeMode
import org.opencircle.core.model.TimelineEvent
import org.opencircle.core.model.TrailSegment
import org.opencircle.core.result.AppResult
import org.opencircle.location.analytics.LocationAnalyticsCalculator
import org.opencircle.location.analytics.TimelineBuilder
import org.opencircle.location.analytics.TrailProcessor
import org.opencircle.location.device.ReverseGeocoderCache
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.LocationHistoryDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.db.toDomain
import org.opencircle.storage.db.toEntity
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

data class MembersUiState(
    val circleName: String = "",
    val members: List<CircleMember> = emptyList(),
    val selfMemberId: String? = null,
    val query: String = "",
    val filter: MemberFilter = MemberFilter.ALL,
    val sort: MemberSort = MemberSort.NAME,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC
)

@HiltViewModel
class MembersViewModel @Inject constructor(
    circleDao: CircleDao,
    memberDao: MemberDao,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    private val queryFlow = MutableStateFlow("")
    private val filterFlow = MutableStateFlow(MemberFilter.ALL)
    private val sortFlow = MutableStateFlow(MemberSort.NAME)
    private val signedInUserId = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            signedInUserId.value = preferencesRepository.getSignedInUserId()
        }
    }

    val uiState: StateFlow<MembersUiState> = combine(
        circleDao.observeAll(),
        memberDao.observeAll(),
        preferencesRepository.preferencesFlow,
        combine(queryFlow, filterFlow, sortFlow) { q, f, s -> Triple(q, f, s) },
        signedInUserId
    ) { circles, members, prefs, controls, uid ->
        val activeCircle = circles.firstOrNull { it.id == prefs.activeCircleId } ?: circles.firstOrNull()
        val circleMembers = members
            .filter { activeCircle == null || it.circleId == activeCircle.id }
            .map { it.toDomain() }
        val (q, f, s) = controls
        val selfId = if (prefs.providerMode == ProviderMode.DEMO) "demo-m-alex" else uid
        MembersUiState(
            circleName = activeCircle?.name ?: "All Circles",
            members = MemberFilterSortHelper.apply(
                members = circleMembers,
                query = q,
                filter = f,
                sort = s,
                lowBatteryThreshold = prefs.alertSettings.lowBatteryThresholdPercent
            ),
            selfMemberId = selfId,
            query = q,
            filter = f,
            sort = s,
            distanceUnit = prefs.distanceUnit
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MembersUiState())

    fun updateQuery(q: String) { queryFlow.value = q }
    fun selectFilter(f: MemberFilter) { filterFlow.value = f }
    fun selectSort(s: MemberSort) { sortFlow.value = s }
}

@Composable
fun MembersScreen(
    onOpenMemberDetail: (String) -> Unit,
    viewModel: MembersViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSortMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Members", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(state.circleName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { showSortMenu = true }) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort members")
                }
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    MemberSort.entries.forEach { sort ->
                        DropdownMenuItem(
                            text = { Text(sort.label) },
                            onClick = {
                                viewModel.selectSort(sort)
                                showSortMenu = false
                            }
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::updateQuery,
            placeholder = { Text("Search name, place, or address") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(8.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(MemberFilter.entries) { filter ->
                FilterChip(
                    selected = state.filter == filter,
                    onClick = { viewModel.selectFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.members.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No matching members", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (state.query.isNotBlank() || state.filter != MemberFilter.ALL) {
                                    "Try clearing your search query or switching the filter chip."
                                } else {
                                    "Sync your circle from Home or Map to load member locations."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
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
    }
}

@Composable
fun MemberListCard(
    member: CircleMember,
    unit: DistanceUnit,
    onClick: () -> Unit,
    distanceFromUserMeters: Double? = null
) {
    val loc = member.location
    val statusText = when {
        loc?.isDriving == true -> "Driving • ${GeoMath.formatSpeed(loc.speedKmh, unit)}"
        !loc?.placeName.isNullOrBlank() -> "At ${loc?.placeName}"
        !loc?.addressLine.isNullOrBlank() -> loc?.addressLine.orEmpty()
        else -> "Location unavailable"
    }

    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MemberAvatar(member = member, size = 50.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        member.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        GeoMath.formatRelativeTime(member.lastUpdatedMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loc?.isDriving == true) {
                        Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                    } else if (!loc?.placeName.isNullOrBlank()) {
                        Icon(Icons.Outlined.Place, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val bat = member.batteryPercent
                    if (bat != null) {
                        val batColor = when {
                            member.isCharging -> MaterialTheme.colorScheme.primary
                            bat <= 20 -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when {
                                    member.isCharging -> Icons.Outlined.BatteryChargingFull
                                    bat <= 20 -> Icons.Outlined.BatteryAlert
                                    else -> Icons.Outlined.BatteryStd
                                },
                                contentDescription = null,
                                tint = batColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Text("$bat%", style = MaterialTheme.typography.labelSmall, color = batColor)
                        }
                    }
                    if (member.isWifiConnected) {
                        Icon(Icons.Outlined.Wifi, contentDescription = "Wi-Fi", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (distanceFromUserMeters != null) {
                        Text(
                            GeoMath.formatDistance(distanceFromUserMeters, unit),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (member.isSimulated) {
                        Text("DEMO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    if (!member.locationIssueTitle.isNullOrBlank() || member.isDisconnected) {
                        Text(
                            member.locationIssueTitle ?: "Disconnected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

data class MemberDetailUiState(
    val member: CircleMember? = null,
    val recentHistory: List<LocationHistoryPoint> = emptyList(),
    val summary: DrivingSummary? = null,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC
)

@HiltViewModel
class MemberDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    memberDao: MemberDao,
    historyDao: LocationHistoryDao,
    preferencesRepository: UserPreferencesRepository,
    private val syncCoordinator: CircleSyncCoordinator
) : ViewModel() {
    val memberId: String = savedStateHandle["memberId"] ?: ""
    private val since7d = System.currentTimeMillis() - 7 * 86_400_000L

    val uiState: StateFlow<MemberDetailUiState> = combine(
        memberDao.observeAll(),
        historyDao.observeForMember(memberId, since7d),
        preferencesRepository.preferencesFlow
    ) { entities, historyEntities, prefs ->
        val domainMember = (
            entities.firstOrNull { it.id == memberId && it.circleId == prefs.activeCircleId }
                ?: entities.firstOrNull { it.id == memberId }
            )?.toDomain()
        val points = historyEntities.map { it.toDomain() }
        MemberDetailUiState(
            member = domainMember,
            recentHistory = points.take(5),
            summary = if (domainMember != null) LocationAnalyticsCalculator.summarize(memberId, points) else null,
            distanceUnit = prefs.distanceUnit
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MemberDetailUiState())

    suspend fun requestUpdate(): String {
        val m = uiState.value.member ?: return "Member not loaded."
        return when (val res = syncCoordinator.requestMemberLocationUpdate(m.circleId, m.id)) {
            is AppResult.Success -> "Location refresh requested for ${m.firstName}."
            is AppResult.Error -> res.error.userMessage
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberDetailScreen(
    onBack: () -> Unit,
    onOpenMap: (String) -> Unit,
    onOpenHistory: (String) -> Unit,
    viewModel: MemberDetailViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.member?.displayName ?: "Member Details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        val member = state.member
        if (member == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Text("Member not found in local cache.")
            }
            return@Scaffold
        }

        val loc = member.location

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MemberAvatar(member = member, size = 64.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(member.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                loc?.placeName ?: loc?.addressLine ?: "No active location",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                "Updated ${GeoMath.formatRelativeTime(member.lastUpdatedMillis)}" + if (member.isSimulated) " • Simulated" else "",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { onOpenMap(member.id) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("On Map")
                    }
                    OutlinedButton(onClick = { onOpenHistory(member.id) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.History, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("History")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val msg = viewModel.requestUpdate()
                                snackbarHostState.showSnackbar(msg)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.MyLocation, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ping Location")
                    }
                    OutlinedButton(
                        onClick = {
                            val coords = loc?.let { GeoMath.formatCoordinates(it.latitude, it.longitude) } ?: return@OutlinedButton
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "${member.displayName}: $coords (${loc.addressLine.orEmpty()})")
                            }
                            context.startActivity(Intent.createChooser(intent, "Share location"))
                        },
                        enabled = loc != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                }
            }

            if (!member.locationIssueTitle.isNullOrBlank() || member.isDisconnected) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                member.locationIssueTitle ?: "Device Disconnected",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            val detail = buildString {
                                if (!member.locationIssueType.isNullOrBlank()) {
                                    append("Server reported issue: ${member.locationIssueType}. ")
                                }
                                if (member.locationIssueType?.contains("permission", ignoreCase = true) == true) {
                                    append("If the official Life360 app is still signed in with GPS disabled, it can report location permissions off and hide your pin.")
                                } else {
                                    append("Check that background location and network access are enabled.")
                                }
                            }
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Device & Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val bat = member.batteryPercent ?: 0
                        Text("Battery: $bat% ${if (member.isCharging) "(Charging)" else "(On battery)"}")
                        LinearProgressIndicator(progress = { bat / 100f }, modifier = Modifier.fillMaxWidth())
                        Text("Wi-Fi: ${if (member.isWifiConnected) "Connected" else "Cellular / Offline"}", style = MaterialTheme.typography.bodySmall)
                        Text("Device: ${member.deviceDescription ?: "Not reported by provider"}", style = MaterialTheme.typography.bodySmall)
                        if (loc != null) {
                            Text("Coordinates: ${GeoMath.formatCoordinates(loc.latitude, loc.longitude)} (±${loc.accuracyMeters.toInt()}m)", style = MaterialTheme.typography.bodySmall)
                            Text("Speed: ${GeoMath.formatSpeed(loc.speedKmh, state.distanceUnit)} • Driving: ${if (loc.isDriving) "Yes" else "No"}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            state.summary?.let { s ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("7-Day Local Analytics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Distance tracked: ${GeoMath.formatDistance(s.totalDistanceMeters, state.distanceUnit)}", style = MaterialTheme.typography.bodySmall)
                            Text("Max speed: ${GeoMath.formatSpeed(s.maxSpeedKmh, state.distanceUnit)}", style = MaterialTheme.typography.bodySmall)
                            Text("Trip segments: ${s.tripSegments} • Breadcrumbs: ${s.pointCount}", style = MaterialTheme.typography.bodySmall)
                            s.mostVisitedPlace?.let { Text("Most visited: $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
}

enum class HistoryRange(val label: String, val millis: Long) {
    H24("24h", 24 * 3600_000L),
    D7("7d", 7 * 86_400_000L),
    D30("30d", 30 * 86_400_000L),
    ALL("All", Long.MAX_VALUE)
}

enum class HistoryViewMode(val label: String) {
    TIMELINE("Timeline"),
    RAW("Raw Points")
}

data class HistoryUiState(
    val members: List<CircleMember> = emptyList(),
    val selectedMember: CircleMember? = null,
    val range: HistoryRange = HistoryRange.D7,
    val viewMode: HistoryViewMode = HistoryViewMode.TIMELINE,
    val dayGroups: List<DayTimelineGroup> = emptyList(),
    val points: List<LocationHistoryPoint> = emptyList(),
    val segments: List<TrailSegment> = emptyList(),
    val resolvedAddresses: Map<String, String> = emptyMap(),
    val isRefreshingServer: Boolean = false,
    val summary: DrivingSummary? = null,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val mapStyle: MapStyle = MapStyle.OSM_AUTO,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val places: List<Place> = emptyList()
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class LocationHistoryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    memberDao: MemberDao,
    private val placeDao: PlaceDao,
    private val historyDao: LocationHistoryDao,
    private val syncCoordinator: CircleSyncCoordinator,
    private val reverseGeocoderCache: ReverseGeocoderCache,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    private val selectedMemberId = MutableStateFlow(savedStateHandle.get<String>("memberId").orEmpty())
    private val selectedRange = MutableStateFlow(HistoryRange.D7)
    private val viewModeFlow = MutableStateFlow(HistoryViewMode.TIMELINE)
    private val resolvedAddressesFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    private val isRefreshingServerFlow = MutableStateFlow(false)
    private var serverRefreshJob: Job? = null
    private var geocodeJob: Job? = null
    private var lastServerSyncKey: String? = null

    private val pointsFlow = combine(selectedMemberId, selectedRange) { id, range ->
        val since = if (range == HistoryRange.ALL) 0L else (System.currentTimeMillis() - range.millis).coerceAtLeast(0L)
        id to since
    }.flatMapLatest { (id, since) ->
        if (id.isBlank()) flowOf(emptyList()) else historyDao.observeForMember(id, since)
    }

    private val controlsFlow = combine(
        selectedMemberId,
        selectedRange,
        viewModeFlow,
        resolvedAddressesFlow,
        isRefreshingServerFlow
    ) { selId, range, mode, addrs, refreshing ->
        HistoryControls(selId, range, mode, addrs, refreshing)
    }

    private data class HistoryControls(
        val selId: String,
        val range: HistoryRange,
        val mode: HistoryViewMode,
        val resolvedAddresses: Map<String, String>,
        val isRefreshingServer: Boolean
    )

    val uiState: StateFlow<HistoryUiState> = combine(
        memberDao.observeAll(),
        placeDao.observeAll(),
        pointsFlow,
        preferencesRepository.preferencesFlow,
        controlsFlow
    ) { memberEntities, placeEntities, ptEntities, prefs, controls ->
        val rawMembers = memberEntities.map { it.toDomain() }
        val activeFirst = rawMembers.sortedByDescending { it.circleId == prefs.activeCircleId }
        val allMembers = activeFirst.distinctBy { it.id }
        val chosen = allMembers.firstOrNull { it.id == controls.selId } ?: allMembers.firstOrNull()
        if (chosen != null && controls.selId.isBlank()) selectedMemberId.value = chosen.id
        val pts = ptEntities.map { it.toDomain() }
        val memberPlaces = placeEntities
            .filter { chosen == null || it.circleId == chosen.circleId }
            .map { it.toDomain() }
        val segs = TrailProcessor.buildSegments(pts).sortedByDescending { it.endTimeMillis }
        val dayGroups = TimelineBuilder.build(
            rawPoints = pts,
            places = memberPlaces,
            liveLocation = chosen?.location
        )
        HistoryUiState(
            members = allMembers,
            selectedMember = chosen,
            range = controls.range,
            viewMode = controls.mode,
            dayGroups = dayGroups,
            points = pts,
            segments = segs,
            resolvedAddresses = controls.resolvedAddresses,
            isRefreshingServer = controls.isRefreshingServer,
            summary = chosen?.let { LocationAnalyticsCalculator.summarize(it.id, pts) },
            distanceUnit = prefs.distanceUnit,
            mapStyle = prefs.mapStyle,
            themeMode = prefs.themeMode,
            places = memberPlaces
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HistoryUiState())

    fun selectMember(memberId: String) {
        selectedMemberId.value = memberId
        lastServerSyncKey = null
    }

    fun selectRange(range: HistoryRange) {
        selectedRange.value = range
        lastServerSyncKey = null
    }

    fun selectViewMode(mode: HistoryViewMode) {
        viewModeFlow.value = mode
    }

    fun ensureServerHistoryLoaded(member: CircleMember?, range: HistoryRange) {
        if (member == null) return
        val key = "${member.circleId}:${member.id}:${range.name}"
        if (key == lastServerSyncKey) return
        lastServerSyncKey = key
        refreshServerHistory(member, range)
    }

    fun refreshServerHistory() {
        refreshServerHistory(uiState.value.selectedMember, uiState.value.range)
    }

    private fun refreshServerHistory(member: CircleMember?, range: HistoryRange) {
        if (member == null) return
        val sinceMillis = if (range == HistoryRange.ALL) {
            System.currentTimeMillis() - 30 * 86_400_000L
        } else {
            (System.currentTimeMillis() - range.millis).coerceAtLeast(0L)
        }
        serverRefreshJob?.cancel()
        serverRefreshJob = viewModelScope.launch {
            isRefreshingServerFlow.value = true
            try {
                syncCoordinator.syncMemberHistoryFromServer(member.circleId, member.id, sinceMillis)
            } finally {
                isRefreshingServerFlow.value = false
            }
        }
    }

    fun resolveMissingAddresses(dayGroups: List<DayTimelineGroup>) {
        val currentMap = resolvedAddressesFlow.value
        val needed = LinkedHashMap<String, Pair<Double, Double>>()
        for (group in dayGroups) {
            for (event in group.events) {
                when (event) {
                    is TimelineEvent.Stay -> {
                        if (event.placeName.isNullOrBlank()) {
                            val key = ReverseGeocoderCache.gridKey(event.latitude, event.longitude)
                            if (key !in currentMap) needed[key] = event.latitude to event.longitude
                        }
                    }
                    is TimelineEvent.Trip -> {
                        if (event.fromLabel.isNullOrBlank()) {
                            val key = ReverseGeocoderCache.gridKey(event.startLatitude, event.startLongitude)
                            if (key !in currentMap) needed[key] = event.startLatitude to event.startLongitude
                        }
                        if (event.toLabel.isNullOrBlank()) {
                            val key = ReverseGeocoderCache.gridKey(event.endLatitude, event.endLongitude)
                            if (key !in currentMap) needed[key] = event.endLatitude to event.endLongitude
                        }
                    }
                }
                if (needed.size >= 25) break
            }
            if (needed.size >= 25) break
        }
        if (needed.isEmpty()) return

        geocodeJob?.cancel()
        geocodeJob = viewModelScope.launch(Dispatchers.IO) {
            val updates = LinkedHashMap<String, String>()
            for ((key, coords) in needed) {
                val label = reverseGeocoderCache.resolve(coords.first, coords.second)
                if (!label.isNullOrBlank()) {
                    updates[key] = label
                }
            }
            if (updates.isNotEmpty()) {
                resolvedAddressesFlow.update { it + updates }
            }
        }
    }

    fun clearSelectedMemberHistory() {
        val id = selectedMemberId.value.ifBlank { return }
        viewModelScope.launch { historyDao.deleteForMember(id) }
    }

    fun saveStayAsLocalPlace(name: String, latitude: Double, longitude: Double) {
        val circleId = uiState.value.selectedMember?.circleId?.takeIf { it.isNotBlank() } ?: return
        val cleanName = name.trim().ifBlank { "Saved Stop" }
        viewModelScope.launch {
            placeDao.upsert(
                Place(
                    id = "local-${UUID.randomUUID()}",
                    circleId = circleId,
                    name = cleanName,
                    latitude = latitude,
                    longitude = longitude,
                    radiusMeters = 150.0,
                    address = GeoMath.formatCoordinates(latitude, longitude),
                    isLocalOnly = true,
                    notifyOnArrival = true,
                    notifyOnDeparture = true
                ).toEntity()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationHistoryScreen(
    onBack: () -> Unit,
    onOpenMap: (String) -> Unit = {},
    viewModel: LocationHistoryViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val timeOnlyFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var selectedEvent by remember { mutableStateOf<TimelineEvent?>(null) }

    LaunchedEffect(state.selectedMember?.id, state.selectedMember?.circleId, state.range) {
        viewModel.ensureServerHistoryLoaded(state.selectedMember, state.range)
    }

    LaunchedEffect(state.dayGroups) {
        if (state.dayGroups.isNotEmpty()) {
            viewModel.resolveMissingAddresses(state.dayGroups)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Location History") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        enabled = state.points.isNotEmpty() && state.selectedMember != null,
                        onClick = { showClearConfirm = true }
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Clear member history")
                    }
                    Box {
                        IconButton(
                            enabled = state.points.isNotEmpty() && state.selectedMember != null,
                            onClick = { showExportMenu = true }
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = "Export history")
                        }
                        DropdownMenu(expanded = showExportMenu, onDismissRequest = { showExportMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Export GPX (Tracks)") },
                                onClick = {
                                    showExportMenu = false
                                    val name = state.selectedMember?.displayName ?: "Member"
                                    val gpx = HistoryExporter.toGpx(name, TrailProcessor.cleanPoints(state.points))
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/gpx+xml"
                                        putExtra(Intent.EXTRA_SUBJECT, "$name - OpenCircle GPX")
                                        putExtra(Intent.EXTRA_TEXT, gpx)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Export GPX"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export JSON (Full Data)") },
                                onClick = {
                                    showExportMenu = false
                                    val name = state.selectedMember?.displayName ?: "Member"
                                    val jsonText = HistoryExporter.toJson(name, TrailProcessor.cleanPoints(state.points))
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/json"
                                        putExtra(Intent.EXTRA_SUBJECT, "$name - OpenCircle History JSON")
                                        putExtra(Intent.EXTRA_TEXT, jsonText)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Export JSON"))
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshingServer,
            onRefresh = viewModel::refreshServerHistory,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.isRefreshingServer) {
                    item {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.members, key = { it.id }) { m ->
                            FilterChip(
                                selected = m.id == state.selectedMember?.id,
                                onClick = { viewModel.selectMember(m.id) },
                                label = { Text(m.firstName) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(HistoryRange.entries) { r ->
                            FilterChip(
                                selected = r == state.range,
                                onClick = { viewModel.selectRange(r) },
                                label = { Text(r.label) }
                            )
                        }
                        items(HistoryViewMode.entries) { mode ->
                            FilterChip(
                                selected = mode == state.viewMode,
                                onClick = { viewModel.selectViewMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                }

                state.summary?.let { s ->
                    val totalStops = state.dayGroups.sumOf { it.stayCount }
                    val totalTrips = state.dayGroups.sumOf { it.tripCount }
                    val reconciledDistance = maxOf(s.totalDistanceMeters, state.dayGroups.sumOf { it.totalDistanceMeters })
                    val reconciledMaxSpeed = maxOf(
                        s.maxSpeedKmh,
                        state.dayGroups.flatMap { it.events }
                            .filterIsInstance<TimelineEvent.Trip>()
                            .maxOfOrNull { it.maxSpeedKmh } ?: 0f
                    )
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text("Distance", style = MaterialTheme.typography.labelSmall)
                                    Text(GeoMath.formatDistance(reconciledDistance, state.distanceUnit), fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Trips", style = MaterialTheme.typography.labelSmall)
                                    Text("$totalTrips", fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Stops", style = MaterialTheme.typography.labelSmall)
                                    Text("$totalStops", fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Max Speed", style = MaterialTheme.typography.labelSmall)
                                    Text(GeoMath.formatSpeed(reconciledMaxSpeed, state.distanceUnit), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (state.viewMode == HistoryViewMode.TIMELINE) {
                    if (state.dayGroups.isEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Text(
                                        "No timeline events yet",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "Stays and trips appear automatically as locations sync from your circle or server history.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedButton(onClick = viewModel::refreshServerHistory) {
                                        Text("Refresh")
                                    }
                                }
                            }
                        }
                    } else {
                        state.dayGroups.forEach { group ->
                            item(key = "day_header_${group.dayKey}") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        group.dayLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val summaryParts = buildList {
                                        add("${group.tripCount} ${if (group.tripCount == 1) "trip" else "trips"}")
                                        if (group.totalDistanceMeters >= 50.0) {
                                            add(GeoMath.formatDistance(group.totalDistanceMeters, state.distanceUnit))
                                        }
                                    }
                                    Text(
                                        summaryParts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            items(
                                count = group.events.size,
                                key = { idx -> "${group.dayKey}_${group.events[idx].id}" }
                            ) { idx ->
                                val event = group.events[idx]
                                val isFirst = idx == 0
                                val isLast = idx == group.events.lastIndex
                                TimelineEventRow(
                                    event = event,
                                    isFirst = isFirst,
                                    isLast = isLast,
                                    resolvedAddresses = state.resolvedAddresses,
                                    distanceUnit = state.distanceUnit,
                                    mapStyle = state.mapStyle,
                                    themeMode = state.themeMode,
                                    timeFormat = timeOnlyFormat,
                                    onInspectEvent = { selectedEvent = event }
                                )
                            }
                        }
                    }
                } else {
                    if (state.points.isEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("No recorded points yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Location breadcrumbs recorded on this device will appear here for the selected range.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    items(state.points.take(150), key = { it.id }) { pt ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (pt.isDriving) Icons.Outlined.DirectionsCar else Icons.Outlined.Place,
                                    contentDescription = null,
                                    tint = if (pt.isDriving) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        pt.placeName ?: if (pt.isDriving) "Driving segment" else "Recorded position",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        GeoMath.formatCoordinates(pt.latitude, pt.longitude),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(dateFormat.format(Date(pt.timestampMillis)), style = MaterialTheme.typography.labelSmall)
                                    if (pt.speedMetersPerSecond > 0.5f) {
                                        Text(
                                            GeoMath.formatSpeed(GeoMath.metersPerSecondToKmh(pt.speedMetersPerSecond), state.distanceUnit),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedEvent?.let { ev ->
        val matchedPlace = if (ev is TimelineEvent.Stay && ev.placeId != null) {
            state.places.firstOrNull { it.id == ev.placeId }
        } else null
        HistoryEventDetailDialog(
            event = ev,
            memberName = state.selectedMember?.displayName.orEmpty(),
            memberId = state.selectedMember?.id,
            resolvedAddresses = state.resolvedAddresses,
            matchedPlace = matchedPlace,
            mapStyle = state.mapStyle,
            themeMode = state.themeMode,
            distanceUnit = state.distanceUnit,
            onDismiss = { selectedEvent = null },
            onOpenLiveMap = onOpenMap,
            onSaveAsLocalPlace = viewModel::saveStayAsLocalPlace
        )
    }

    if (showClearConfirm) {
        val memberName = state.selectedMember?.firstName ?: "this member"
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear history for $memberName?") },
            text = {
                Text(
                    "This deletes all locally recorded breadcrumbs and detected trips for $memberName from this device.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            },
            confirmButton = {
                Button(onClick = {
                    showClearConfirm = false
                    viewModel.clearSelectedMemberHistory()
                    Toast.makeText(context, "History cleared for $memberName", Toast.LENGTH_SHORT).show()
                }) { Text("Clear") }
            }
        )
    }
}

@Composable
private fun TimelineEventRow(
    event: TimelineEvent,
    isFirst: Boolean,
    isLast: Boolean,
    resolvedAddresses: Map<String, String>,
    distanceUnit: DistanceUnit,
    mapStyle: MapStyle,
    themeMode: ThemeMode,
    timeFormat: SimpleDateFormat,
    onInspectEvent: () -> Unit
) {
    val nodeColor = when (event) {
        is TimelineEvent.Stay -> MaterialTheme.colorScheme.primary
        is TimelineEvent.Trip -> if (event.isDriving) Color(0xFF2563EB) else Color(0xFF0D9488)
    }
    val railColor = MaterialTheme.colorScheme.outlineVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {
        // Vertical timeline rail
        Column(
            modifier = Modifier
                .width(34.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .weight(0.5f)
                    .background(if (isFirst) Color.Transparent else railColor)
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(nodeColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (event) {
                        is TimelineEvent.Stay -> Icons.Outlined.Place
                        is TimelineEvent.Trip -> if (event.isDriving) Icons.Outlined.DirectionsCar else Icons.AutoMirrored.Outlined.DirectionsWalk
                    },
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .weight(0.5f)
                    .background(if (isLast) Color.Transparent else railColor)
            )
        }

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp)
        ) {
            when (event) {
                is TimelineEvent.Stay -> StayCard(event, resolvedAddresses, timeFormat, onInspectEvent)
                is TimelineEvent.Trip -> TripCard(event, resolvedAddresses, distanceUnit, mapStyle, themeMode, timeFormat, onInspectEvent)
            }
        }
    }
}

@Composable
private fun StayCard(
    stay: TimelineEvent.Stay,
    resolvedAddresses: Map<String, String>,
    timeFormat: SimpleDateFormat,
    onInspectEvent: () -> Unit
) {
    val label = stay.placeName
        ?: resolvedAddresses[ReverseGeocoderCache.gridKey(stay.latitude, stay.longitude)]
        ?: "Stopped at ${GeoMath.formatCoordinates(stay.latitude, stay.longitude)}"
    val startStr = timeFormat.format(Date(stay.startTimeMillis))
    val endStr = timeFormat.format(Date(stay.endTimeMillis))
    val durationStr = GeoMath.formatDuration(stay.durationMillis)
    val timeSummary = when {
        stay.isOngoing -> "Since $startStr" + if (stay.durationMillis >= 60_000L) " • $durationStr" else ""
        stay.durationMillis >= 60_000L -> "$startStr – $endStr • $durationStr"
        else -> startStr
    }

    Card(
        onClick = onInspectEvent,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (stay.isOngoing) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                "Now",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    timeSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onInspectEvent) {
                Icon(
                    Icons.Outlined.Map,
                    contentDescription = "Inspect stop on map",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun TripCard(
    trip: TimelineEvent.Trip,
    resolvedAddresses: Map<String, String>,
    distanceUnit: DistanceUnit,
    mapStyle: MapStyle,
    themeMode: ThemeMode,
    timeFormat: SimpleDateFormat,
    onInspectEvent: () -> Unit
) {
    val accent = if (trip.isDriving) Color(0xFF2563EB) else Color(0xFF0D9488)
    val startStr = timeFormat.format(Date(trip.startTimeMillis))
    val endStr = timeFormat.format(Date(trip.endTimeMillis))
    val fromText = trip.fromLabel
        ?: resolvedAddresses[ReverseGeocoderCache.gridKey(trip.startLatitude, trip.startLongitude)]
        ?: GeoMath.formatCoordinates(trip.startLatitude, trip.startLongitude)
    val toText = trip.toLabel
        ?: resolvedAddresses[ReverseGeocoderCache.gridKey(trip.endLatitude, trip.endLongitude)]
        ?: GeoMath.formatCoordinates(trip.endLatitude, trip.endLongitude)
    val distPrefix = if (trip.isApproximate) "~" else ""

    Card(
        onClick = onInspectEvent,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (trip.isDriving) "Drive" else "Walk",
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "$startStr – $endStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onInspectEvent, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Outlined.Map,
                        contentDescription = "Inspect route on map",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                "$fromText → $toText",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            TripRouteMiniPreview(
                trip = trip,
                accentColor = accent,
                mapStyle = mapStyle,
                themeMode = themeMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    distPrefix + GeoMath.formatDistance(trip.distanceMeters, distanceUnit),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    GeoMath.formatDuration(trip.durationMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (trip.averageSpeedKmh >= 2f) {
                    Text(
                        "${GeoMath.formatSpeed(trip.averageSpeedKmh, distanceUnit)} avg",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (trip.maxSpeedKmh >= 5f) {
                    Text(
                        "${GeoMath.formatSpeed(trip.maxSpeedKmh, distanceUnit)} max",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }
            }
        }
    }
}
