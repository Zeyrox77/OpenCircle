package org.opencircle.circles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.Place
import org.opencircle.core.model.SyncStatus
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.db.toDomain
import org.opencircle.storage.db.toEntity
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.util.UUID
import javax.inject.Inject

data class CirclesUiState(
    val circles: List<Circle> = emptyList(),
    val activeCircleId: String? = null,
    val memberCounts: Map<String, Int> = emptyMap(),
    val placeCounts: Map<String, Int> = emptyMap(),
    val syncStatus: SyncStatus = SyncStatus.Idle
)

@HiltViewModel
class CirclesViewModel @Inject constructor(
    circleDao: CircleDao,
    memberDao: MemberDao,
    placeDao: PlaceDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val syncCoordinator: CircleSyncCoordinator
) : ViewModel() {
    val uiState: StateFlow<CirclesUiState> = combine(
        circleDao.observeAll(),
        memberDao.observeAll(),
        placeDao.observeAll(),
        preferencesRepository.preferencesFlow,
        syncCoordinator.syncStatus
    ) { circles, members, places, prefs, sync ->
        CirclesUiState(
            circles = circles.map { it.toDomain() },
            activeCircleId = prefs.activeCircleId ?: circles.firstOrNull()?.id,
            memberCounts = members.groupingBy { it.circleId }.eachCount(),
            placeCounts = places.groupingBy { it.circleId }.eachCount(),
            syncStatus = sync
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CirclesUiState())

    fun selectCircle(circleId: String) {
        viewModelScope.launch { preferencesRepository.setActiveCircleId(circleId) }
    }

    fun syncNow() {
        viewModelScope.launch { syncCoordinator.syncAll(postSystemNotifications = false, forceFullRefresh = true) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CirclesScreen(
    onOpenPlaces: () -> Unit,
    onBack: (() -> Unit)? = null,
    viewModel: CirclesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Circles") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::syncNow) {
                        Icon(Icons.Outlined.Sync, contentDescription = "Sync circles")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    "Switch your active group or inspect synced metadata",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

        items(state.circles, key = { it.id }) { circle ->
            val isActive = circle.id == state.activeCircleId
            val accent = runCatching { Color(android.graphics.Color.parseColor(circle.colorHex)) }
                .getOrDefault(MaterialTheme.colorScheme.primary)
            val mCount = state.memberCounts[circle.id] ?: circle.memberCount
            val pCount = state.placeCounts[circle.id] ?: 0

            Card(
                onClick = { viewModel.selectCircle(circle.id) },
                colors = CardDefaults.cardColors(
                    containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Groups, contentDescription = null, tint = accent)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                circle.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (isActive) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = "Active",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Text(
                            "$mCount members • $pCount places",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (circle.isSimulated) {
                            Spacer(Modifier.height(4.dp))
                            AssistChip(
                                onClick = {},
                                label = { Text("Simulated Demo") },
                                leadingIcon = { Icon(Icons.Outlined.Science, null, Modifier.size(14.dp)) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Circle Management & Places", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Creating or inviting members to official Life360 Circles requires Life360 server-side API authorization. Local custom Places and geofence alerts are unlimited and managed directly on your device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = onOpenPlaces) {
                            Text("Manage Synced & Local Places")
                        }
                    }
                }
            }
        }
    }
    }
}

data class PlacesUiState(
    val activeCircleId: String = "",
    val activeCircleName: String = "",
    val places: List<Place> = emptyList(),
    val members: List<CircleMember> = emptyList()
)

@HiltViewModel
class PlacesViewModel @Inject constructor(
    circleDao: CircleDao,
    memberDao: MemberDao,
    private val placeDao: PlaceDao,
    preferencesRepository: UserPreferencesRepository
) : ViewModel() {
    val uiState: StateFlow<PlacesUiState> = combine(
        circleDao.observeAll(),
        memberDao.observeAll(),
        placeDao.observeAll(),
        preferencesRepository.preferencesFlow
    ) { circles, members, places, prefs ->
        val activeCircle = circles.firstOrNull { it.id == prefs.activeCircleId } ?: circles.firstOrNull()
        val cid = activeCircle?.id.orEmpty()
        PlacesUiState(
            activeCircleId = cid,
            activeCircleName = activeCircle?.name.orEmpty(),
            places = places.filter { it.circleId == cid }.map { it.toDomain() },
            members = members.filter { it.circleId == cid }.map { it.toDomain() }
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlacesUiState())

    fun addLocalPlace(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        notifyArrival: Boolean,
        notifyDeparture: Boolean
    ) {
        val cid = uiState.value.activeCircleId.ifBlank { return }
        viewModelScope.launch {
            placeDao.upsert(
                Place(
                    id = "local-${UUID.randomUUID()}",
                    circleId = cid,
                    name = name.trim(),
                    latitude = latitude,
                    longitude = longitude,
                    radiusMeters = radiusMeters,
                    address = GeoMath.formatCoordinates(latitude, longitude),
                    isLocalOnly = true,
                    notifyOnArrival = notifyArrival,
                    notifyOnDeparture = notifyDeparture
                ).toEntity()
            )
        }
    }

    fun updateLocalPlace(
        existing: Place,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        notifyArrival: Boolean,
        notifyDeparture: Boolean
    ) {
        if (!existing.isLocalOnly) return
        viewModelScope.launch {
            placeDao.upsert(
                existing.copy(
                    name = name.trim(),
                    latitude = latitude,
                    longitude = longitude,
                    radiusMeters = radiusMeters,
                    address = GeoMath.formatCoordinates(latitude, longitude),
                    notifyOnArrival = notifyArrival,
                    notifyOnDeparture = notifyDeparture
                ).toEntity()
            )
        }
    }

    fun deleteLocalPlace(placeId: String) {
        viewModelScope.launch { placeDao.deleteLocalPlace(placeId) }
    }
}

@Composable
fun PlacesScreen(
    onOpenPlaceOnMap: (Double, Double) -> Unit = { _, _ -> },
    viewModel: PlacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPlace by remember { mutableStateOf<Place?>(null) }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Outlined.Add, contentDescription = "Add local place")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Places & Geofences", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Unlimited local geofences evaluated on-device • ${state.activeCircleName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (state.places.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Place,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                            Text("No places yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Tap + to add a custom local geofence for arrival and departure alerts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            items(state.places, key = { it.id }) { place ->
                val insideMembers = state.members.filter { m ->
                    val loc = m.location ?: return@filter false
                    GeoMath.isInsideGeofence(loc.latitude, loc.longitude, place)
                }
                Card(
                    onClick = { onOpenPlaceOnMap(place.latitude, place.longitude) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Place,
                            contentDescription = null,
                            tint = if (place.isLocalOnly) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (place.isLocalOnly) "LOCAL" else "SYNCED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (place.isLocalOnly) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                "${place.address ?: GeoMath.formatCoordinates(place.latitude, place.longitude)} • ${place.radiusMeters.toInt()}m radius",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                if (insideMembers.isEmpty()) "No members currently inside"
                                else "Inside: ${insideMembers.joinToString { it.firstName }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (insideMembers.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (place.isLocalOnly) {
                            IconButton(onClick = { editingPlace = place }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit local place")
                            }
                            IconButton(onClick = { viewModel.deleteLocalPlace(place.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete local place")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        val fallbackLoc = state.members.firstNotNullOfOrNull { it.location }
        val defaultLat = fallbackLoc?.latitude ?: 48.1351
        val defaultLon = fallbackLoc?.longitude ?: 11.5820
        CreateLocalPlaceDialog(
            title = "New Local Place",
            confirmLabel = "Create",
            initialName = "",
            defaultLat = defaultLat,
            defaultLon = defaultLon,
            initialRadius = 150f,
            initialNotifyArrival = true,
            initialNotifyDeparture = true,
            onDismiss = { showCreateDialog = false },
            onSubmit = { name, lat, lon, radius, arr, dep ->
                viewModel.addLocalPlace(name, lat, lon, radius, arr, dep)
                showCreateDialog = false
            }
        )
    }

    editingPlace?.let { existing ->
        CreateLocalPlaceDialog(
            title = "Edit Local Place",
            confirmLabel = "Save",
            initialName = existing.name,
            defaultLat = existing.latitude,
            defaultLon = existing.longitude,
            initialRadius = existing.radiusMeters.toFloat(),
            initialNotifyArrival = existing.notifyOnArrival,
            initialNotifyDeparture = existing.notifyOnDeparture,
            onDismiss = { editingPlace = null },
            onSubmit = { name, lat, lon, radius, arr, dep ->
                viewModel.updateLocalPlace(existing, name, lat, lon, radius, arr, dep)
                editingPlace = null
            }
        )
    }
}

@Composable
private fun CreateLocalPlaceDialog(
    title: String,
    confirmLabel: String,
    initialName: String,
    defaultLat: Double,
    defaultLon: Double,
    initialRadius: Float,
    initialNotifyArrival: Boolean,
    initialNotifyDeparture: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, Double, Double, Double, Boolean, Boolean) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var latText by remember { mutableStateOf(defaultLat.toString()) }
    var lonText by remember { mutableStateOf(defaultLon.toString()) }
    var radius by remember { mutableFloatStateOf(initialRadius.coerceIn(50f, 2000f)) }
    var notifyArrival by remember { mutableStateOf(initialNotifyArrival) }
    var notifyDeparture by remember { mutableStateOf(initialNotifyDeparture) }

    val parsedLat = latText.trim().replace(',', '.').toDoubleOrNull()
    val parsedLon = lonText.trim().replace(',', '.').toDoubleOrNull()
    val coordsInRange = parsedLat != null && parsedLon != null &&
        parsedLat in -90.0..90.0 && parsedLon in -180.0..180.0 &&
        !(parsedLat == 0.0 && parsedLon == 0.0)
    val coordError = when {
        latText.isBlank() || lonText.isBlank() -> null
        parsedLat == null || parsedLon == null -> "Enter valid numeric coordinates."
        parsedLat !in -90.0..90.0 -> "Latitude must be between -90 and 90."
        parsedLon !in -180.0..180.0 -> "Longitude must be between -180 and 180."
        parsedLat == 0.0 && parsedLon == 0.0 -> "Coordinates cannot be 0, 0."
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Place Name") },
                    placeholder = { Text("e.g. Grandma's House") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it },
                        label = { Text("Latitude") },
                        singleLine = true,
                        isError = parsedLat != null && parsedLat !in -90.0..90.0,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = lonText,
                        onValueChange = { lonText = it },
                        label = { Text("Longitude") },
                        singleLine = true,
                        isError = parsedLon != null && parsedLon !in -180.0..180.0,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }
                coordError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text("Geofence radius: ${radius.toInt()} m", style = MaterialTheme.typography.labelMedium)
                Slider(value = radius, onValueChange = { radius = it }, valueRange = 50f..2000f)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Arrival alert", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = notifyArrival, onCheckedChange = { notifyArrival = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Departure alert", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = notifyDeparture, onCheckedChange = { notifyDeparture = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && coordsInRange,
                onClick = {
                    val lat = parsedLat ?: return@Button
                    val lon = parsedLon ?: return@Button
                    onSubmit(
                        name,
                        lat,
                        lon,
                        radius.toDouble(),
                        notifyArrival,
                        notifyDeparture
                    )
                }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
