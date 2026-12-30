package org.opencircle.maps

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.MapStyle
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.Place
import org.opencircle.core.model.SyncStatus
import org.opencircle.core.model.ThemeMode
import org.opencircle.core.model.TrailSegment
import org.opencircle.core.result.AppResult
import org.opencircle.location.analytics.TrailProcessor
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.LocationHistoryDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.PlaceDao
import org.opencircle.storage.db.toDomain
import org.opencircle.storage.prefs.UserPreferencesRepository
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import javax.inject.Inject
import kotlin.math.cos
import kotlin.math.sin

enum class TrailWindow(val label: String, val millis: Long) {
    H2("2h", 2 * 3600_000L),
    H6("6h", 6 * 3600_000L),
    H24("24h", 24 * 3600_000L),
    H48("48h", 48 * 3600_000L)
}

data class MapUiState(
    val circles: List<Circle> = emptyList(),
    val activeCircleId: String? = null,
    val circleName: String = "",
    val members: List<CircleMember> = emptyList(),
    val places: List<Place> = emptyList(),
    val selectedMember: CircleMember? = null,
    val selfLocation: MemberLocation? = null,
    val trailSegments: List<TrailSegment> = emptyList(),
    val trailWindow: TrailWindow = TrailWindow.H6,
    val mapStyle: MapStyle = MapStyle.OSM_AUTO,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showGeofences: Boolean = true,
    val showTrail: Boolean = true,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val isSyncing: Boolean = false,
    val syncStatus: SyncStatus = SyncStatus.Idle,
    val motionMode: MotionMode = MotionMode.MOVING,
    val shareOwnLocation: Boolean = false,
    val foregroundSyncSeconds: Int = 15
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class MapViewModel @Inject constructor(
    circleDao: CircleDao,
    memberDao: MemberDao,
    placeDao: PlaceDao,
    private val historyDao: LocationHistoryDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val syncCoordinator: CircleSyncCoordinator
) : ViewModel() {
    private val selectedMemberId = MutableStateFlow<String?>(null)
    private val showGeofences = MutableStateFlow(true)
    private val showTrail = MutableStateFlow(true)
    private val trailWindowFlow = MutableStateFlow(TrailWindow.H6)
    private val signedInUserId = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            signedInUserId.value = preferencesRepository.getSignedInUserId()
        }
    }

    private val trailFlow = combine(selectedMemberId, trailWindowFlow) { id, window -> id to window }
        .flatMapLatest { (id, window) ->
            if (id.isNullOrBlank()) flowOf(emptyList())
            else historyDao.observeForMember(id, System.currentTimeMillis() - window.millis)
        }

    private val controlsFlow = combine(
        selectedMemberId, showGeofences, showTrail, trailWindowFlow
    ) { s, g, t, w -> QuadControls(s, g, t, w) }

    private val syncMetaFlow = combine(
        syncCoordinator.syncStatus, syncCoordinator.motionMode, signedInUserId
    ) { s, m, uid -> Triple(s, m, uid) }

    private data class QuadControls(
        val selectedId: String?,
        val geofences: Boolean,
        val trail: Boolean,
        val window: TrailWindow
    )

    val uiState: StateFlow<MapUiState> = combine(
        combine(circleDao.observeAll(), memberDao.observeAll(), placeDao.observeAll()) { c, m, p -> Triple(c, m, p) },
        preferencesRepository.preferencesFlow,
        controlsFlow,
        trailFlow,
        syncMetaFlow
    ) { dbData, prefs, controls, trailEntities, syncMeta ->
        val (circles, members, places) = dbData
        val activeCircle = circles.firstOrNull { it.id == prefs.activeCircleId } ?: circles.firstOrNull()
        val cid = activeCircle?.id
        val circleMembers = members.filter { cid == null || it.circleId == cid }.map { it.toDomain() }
        val circlePlaces = places.filter { cid == null || it.circleId == cid }.map { it.toDomain() }
        val (sync, motion, selfId) = syncMeta
        val selectedMember = circleMembers.firstOrNull { it.id == controls.selectedId }
        val selfMemberId = if (selectedMember?.isSimulated == true || prefs.providerMode.name == "DEMO") {
            "demo-m-alex"
        } else {
            selfId
        }
        val selfLoc = selfMemberId?.let { id -> circleMembers.firstOrNull { it.id == id }?.location }
        val segments = if (selectedMember != null && controls.trail) {
            TrailProcessor.buildSegments(
                rawPoints = trailEntities.map { it.toDomain() },
                liveLocation = selectedMember.location
            )
        } else {
            emptyList()
        }
        MapUiState(
            circles = circles.map { it.toDomain() },
            activeCircleId = cid,
            circleName = activeCircle?.name ?: "Map",
            members = circleMembers,
            places = circlePlaces,
            selectedMember = selectedMember,
            selfLocation = selfLoc,
            trailSegments = segments,
            trailWindow = controls.window,
            mapStyle = prefs.mapStyle,
            themeMode = prefs.themeMode,
            showGeofences = controls.geofences,
            showTrail = controls.trail,
            distanceUnit = prefs.distanceUnit,
            isSyncing = sync is SyncStatus.Syncing,
            syncStatus = sync,
            motionMode = motion,
            shareOwnLocation = prefs.shareOwnLocation,
            foregroundSyncSeconds = prefs.foregroundSyncIntervalSeconds
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MapUiState())

    fun selectCircle(circleId: String) {
        viewModelScope.launch { preferencesRepository.setActiveCircleId(circleId) }
    }

    fun selectMember(memberId: String?) { selectedMemberId.value = memberId }
    fun toggleGeofences() { showGeofences.value = !showGeofences.value }
    fun toggleTrail() { showTrail.value = !showTrail.value }
    fun setTrailWindow(window: TrailWindow) { trailWindowFlow.value = window }
    fun setMapStyle(style: MapStyle) {
        viewModelScope.launch { preferencesRepository.setMapStyle(style) }
    }
    fun syncNow() {
        viewModelScope.launch { syncCoordinator.syncAll(postSystemNotifications = false, forceFullRefresh = true) }
    }
    suspend fun pingMember(circleId: String, memberId: String): String {
        return when (val res = syncCoordinator.requestMemberLocationUpdate(circleId, memberId)) {
            is AppResult.Success -> "Location refresh requested"
            is AppResult.Error -> res.error.userMessage
        }
    }
}

private fun tileSourceFor(style: MapStyle): OnlineTileSourceBase = when (style) {
    MapStyle.OSM_AUTO, MapStyle.OSM_STANDARD, MapStyle.OSM_DARK -> TileSourceFactory.MAPNIK
    MapStyle.OSM_HUMANITARIAN -> XYTileSource(
        "OsmHot", 0, 19, 256, ".png",
        arrayOf("https://a.tile.openstreetmap.fr/hot/", "https://b.tile.openstreetmap.fr/hot/"),
        "© OpenStreetMap contributors, Tiles: HOT / OSM France"
    )
    MapStyle.OPEN_TOPO -> XYTileSource(
        "OpenTopoMap", 0, 17, 256, ".png",
        arrayOf("https://a.tile.opentopomap.org/", "https://b.tile.opentopomap.org/"),
        "© OpenStreetMap contributors, SRTM | Style © OpenTopoMap (CC-BY-SA)"
    )
}

private data class MarkerIconKey(
    val memberId: String,
    val avatarUrl: String?,
    val avatarBitmapId: Int,
    val selected: Boolean,
    val initials: String,
    val colorInt: Int,
    val isDriving: Boolean,
    val isCharging: Boolean,
    val isLowBattery: Boolean
)

@Composable
fun MapScreen(
    focusMemberId: String? = null,
    focusLat: Double? = null,
    focusLon: Double? = null,
    onOpenMemberDetail: (String) -> Unit,
    onOpenHistory: (String) -> Unit = {},
    viewModel: MapViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showLayerMenu by remember { mutableStateOf(false) }
    var showCircleMenu by remember { mutableStateOf(false) }
    var showTrailWindowMenu by remember { mutableStateOf(false) }
    var autoCenteredCircleKey by remember { mutableStateOf<String?>(null) }

    val isSystemDark = isSystemInDarkTheme()
    val isAppDark = when (state.themeMode) {
        ThemeMode.SYSTEM -> isSystemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val effectiveDarkTiles = state.mapStyle == MapStyle.OSM_DARK ||
        (state.mapStyle == MapStyle.OSM_AUTO && isAppDark)

    // Cache decoded profile photos for osmdroid markers using Coil's shared ImageLoader
    val avatarBitmaps = remember { mutableStateMapOf<String, Bitmap>() }
    val imageLoader = context.imageLoader

    LaunchedEffect(state.members) {
        val urls = state.members.mapNotNull { it.avatarUrl }.distinct()
        for (url in urls) {
            if (avatarBitmaps.containsKey(url)) continue
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val req = ImageRequest.Builder(context)
                        .data(url)
                        .size(128)
                        .allowHardware(false)
                        .build()
                    val result = imageLoader.execute(req)
                    if (result is SuccessResult) (result.drawable as? BitmapDrawable)?.bitmap else null
                }.getOrNull()
            }
            if (bmp != null) avatarBitmaps[url] = bmp
        }
    }

    DisposableEffect(focusMemberId) {
        if (!focusMemberId.isNullOrBlank()) viewModel.selectMember(focusMemberId)
        onDispose {}
    }

    val mapView = remember {
        MapView(context).apply {
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(13.0)
        }
    }
    val copyrightOverlay = remember(context) { CopyrightOverlay(context) }
    val markerIconCache = remember { mutableMapOf<MarkerIconKey, BitmapDrawable>() }
    val lastOverlaySignature = remember { arrayOf<Any?>(null) }

    // Auto-center on focusLat/focusLon, focusMemberId, or active circle members
    LaunchedEffect(state.activeCircleId, state.members, focusMemberId, focusLat, focusLon) {
        if (focusLat != null && focusLon != null && focusLat in -90.0..90.0 && focusLon in -180.0..180.0) {
            val placeKey = "place:$focusLat,$focusLon"
            if (autoCenteredCircleKey != placeKey) {
                autoCenteredCircleKey = placeKey
                mapView.post {
                    mapView.controller.animateTo(GeoPoint(focusLat, focusLon), 16.0, 450L)
                }
            }
            return@LaunchedEffect
        }

        val pts = state.members.mapNotNull { it.location }.map { GeoPoint(it.latitude, it.longitude) }
        if (pts.isEmpty()) return@LaunchedEffect

        if (!focusMemberId.isNullOrBlank()) {
            val target = state.members.firstOrNull { it.id == focusMemberId }?.location
            if (target != null && autoCenteredCircleKey != "focus:$focusMemberId") {
                autoCenteredCircleKey = "focus:$focusMemberId"
                mapView.post {
                    mapView.controller.animateTo(GeoPoint(target.latitude, target.longitude), 15.0, 450L)
                }
                return@LaunchedEffect
            }
        }

        val circleKey = state.activeCircleId ?: "default"
        if (autoCenteredCircleKey != circleKey) {
            autoCenteredCircleKey = circleKey
            mapView.post {
                if (pts.size >= 2) {
                    val box = BoundingBox.fromGeoPoints(pts)
                    mapView.zoomToBoundingBox(box, true, 120)
                } else {
                    mapView.controller.setZoom(14.5)
                    mapView.controller.setCenter(pts.first())
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    val avatarSnapshot = avatarBitmaps.toMap()

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { mapView },
            update = { mv ->
                val targetSource = tileSourceFor(state.mapStyle)
                if (mv.tileProvider.tileSource.name() != targetSource.name()) {
                    mv.setTileSource(targetSource)
                }
                mv.overlayManager.tilesOverlay.setColorFilter(
                    if (effectiveDarkTiles) TilesOverlay.INVERT_COLORS else null
                )
                if (effectiveDarkTiles) {
                    mv.overlayManager.tilesOverlay.loadingBackgroundColor = AndroidColor.rgb(15, 23, 42)
                    mv.overlayManager.tilesOverlay.loadingLineColor = AndroidColor.rgb(30, 41, 59)
                } else {
                    mv.overlayManager.tilesOverlay.loadingBackgroundColor = AndroidColor.rgb(226, 232, 240)
                    mv.overlayManager.tilesOverlay.loadingLineColor = AndroidColor.rgb(203, 213, 225)
                }

                val overlaySignature = listOf(
                    state.showGeofences,
                    state.showTrail,
                    state.places,
                    state.trailSegments,
                    state.members,
                    state.selectedMember?.id,
                    avatarSnapshot.keys
                )
                if (lastOverlaySignature[0] == overlaySignature) {
                    return@AndroidView
                }
                lastOverlaySignature[0] = overlaySignature

                mv.overlays.clear()
                mv.overlays.add(copyrightOverlay)

                // 1. Place geofence circles
                if (state.showGeofences) {
                    state.places.forEach { place ->
                        val circlePoly = Polygon(mv).apply {
                            points = Polygon.pointsAsCircle(
                                GeoPoint(place.latitude, place.longitude),
                                place.radiusMeters
                            )
                            fillPaint.color = if (place.isLocalOnly) AndroidColor.argb(40, 217, 119, 6)
                            else AndroidColor.argb(38, 15, 118, 110)
                            outlinePaint.color = if (place.isLocalOnly) AndroidColor.rgb(217, 119, 6)
                            else AndroidColor.rgb(15, 118, 110)
                            outlinePaint.strokeWidth = 3f
                            title = place.name
                        }
                        mv.overlays.add(circlePoly)
                    }
                }

                // 2. Selected member cleaned & segmented history trails (no cross-map laser lines)
                if (state.showTrail && state.trailSegments.isNotEmpty()) {
                    val lastIdx = state.trailSegments.lastIndex
                    state.trailSegments.forEachIndexed { idx, segment ->
                        val isLatest = idx == lastIdx
                        val alpha = if (isLatest) 235 else 155
                        val baseColor = if (segment.isDriving) {
                            AndroidColor.argb(alpha, 37, 99, 235) // Royal Blue for driving
                        } else {
                            AndroidColor.argb(alpha, 13, 148, 136) // Teal for walking/general
                        }
                        val line = Polyline(mv).apply {
                            setPoints(segment.points.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = baseColor
                            outlinePaint.strokeWidth = if (segment.isDriving) 8f else 6f
                            outlinePaint.strokeCap = Paint.Cap.ROUND
                            outlinePaint.strokeJoin = Paint.Join.ROUND
                        }
                        mv.overlays.add(line)
                    }
                }

                // 3. Member markers with cached profile photos, status rings & anti-overlap spread
                val density = context.resources.displayMetrics.density
                val positioned = spreadOverlappingMembers(state.members)
                positioned.forEach { (member, point) ->
                    val loc = member.location ?: return@forEach
                    val colorInt = runCatching { AndroidColor.parseColor(member.avatarColorHex) }
                        .getOrDefault(AndroidColor.rgb(15, 118, 110))
                    val bmp = member.avatarUrl?.let { avatarSnapshot[it] }
                    val isDriving = loc.isDriving
                    val isCharging = member.isCharging
                    val isLowBattery = (member.batteryPercent ?: 100) <= 20 && !isCharging
                    val isSelected = member.id == state.selectedMember?.id
                    val iconKey = MarkerIconKey(
                        memberId = member.id,
                        avatarUrl = member.avatarUrl,
                        avatarBitmapId = bmp?.let(System::identityHashCode) ?: 0,
                        selected = isSelected,
                        initials = member.initials,
                        colorInt = colorInt,
                        isDriving = isDriving,
                        isCharging = isCharging,
                        isLowBattery = isLowBattery
                    )
                    val iconDrawable = markerIconCache.getOrPut(iconKey) {
                        createAvatarMarkerDrawable(
                            resources = context.resources,
                            initials = member.initials,
                            color = colorInt,
                            selected = isSelected,
                            isDriving = isDriving,
                            isCharging = isCharging,
                            isLowBattery = isLowBattery,
                            avatarBitmap = bmp,
                            density = density
                        )
                    }
                    val marker = Marker(mv).apply {
                        position = point
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = member.displayName
                        snippet = loc.placeName ?: loc.addressLine ?: ""
                        icon = iconDrawable
                        setOnMarkerClickListener { _, _ ->
                            viewModel.selectMember(member.id)
                            mv.controller.animateTo(point)
                            true
                        }
                    }
                    mv.overlays.add(marker)
                }

                mv.invalidate()
            },
            modifier = Modifier.fillMaxSize()
        )

        // Top floating circle switcher + filters + member chips
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = 12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.circles.size > 1) {
                item {
                    Box {
                        FilterChip(
                            selected = true,
                            onClick = { showCircleMenu = true },
                            label = { Text(state.circleName) },
                            leadingIcon = { Icon(Icons.Outlined.Groups, null, Modifier.size(16.dp)) }
                        )
                        DropdownMenu(expanded = showCircleMenu, onDismissRequest = { showCircleMenu = false }) {
                            state.circles.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text(c.name) },
                                    onClick = {
                                        viewModel.selectCircle(c.id)
                                        showCircleMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
            item {
                FilterChip(
                    selected = state.showGeofences,
                    onClick = viewModel::toggleGeofences,
                    label = { Text("Places") },
                    leadingIcon = { Icon(Icons.Outlined.Place, null, Modifier.size(16.dp)) }
                )
            }
            item {
                FilterChip(
                    selected = state.showTrail,
                    onClick = viewModel::toggleTrail,
                    label = { Text("Trail") },
                    leadingIcon = { Icon(Icons.Outlined.Timeline, null, Modifier.size(16.dp)) }
                )
            }
            if (state.showTrail && state.selectedMember != null) {
                item {
                    Box {
                        FilterChip(
                            selected = true,
                            onClick = { showTrailWindowMenu = true },
                            label = { Text("Trail: ${state.trailWindow.label}") }
                        )
                        DropdownMenu(expanded = showTrailWindowMenu, onDismissRequest = { showTrailWindowMenu = false }) {
                            TrailWindow.entries.forEach { w ->
                                DropdownMenuItem(
                                    text = { Text("Last ${w.label}") },
                                    onClick = {
                                        viewModel.setTrailWindow(w)
                                        showTrailWindowMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
            items(state.members, key = { "${it.circleId}:${it.id}" }) { m ->
                FilterChip(
                    selected = m.id == state.selectedMember?.id,
                    onClick = {
                        viewModel.selectMember(m.id)
                        m.location?.let { loc ->
                            mapView.controller.animateTo(GeoPoint(loc.latitude, loc.longitude), 15.0, 450L)
                        }
                    },
                    label = { Text(m.firstName.ifBlank { m.displayName }) }
                )
            }
        }

        // Right floating map controls
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { if (!state.isSyncing) viewModel.syncNow() }
            ) {
                if (state.isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Sync, contentDescription = "Sync now")
                }
            }
            Box {
                SmallFloatingActionButton(onClick = { showLayerMenu = true }) {
                    Icon(Icons.Outlined.Layers, contentDescription = "Map style")
                }
                DropdownMenu(expanded = showLayerMenu, onDismissRequest = { showLayerMenu = false }) {
                    MapStyle.entries.forEach { style ->
                        DropdownMenuItem(
                            text = { Text(style.label) },
                            onClick = {
                                viewModel.setMapStyle(style)
                                showLayerMenu = false
                            }
                        )
                    }
                }
            }
            FloatingActionButton(
                onClick = {
                    val pts = state.members.mapNotNull { it.location }.map { GeoPoint(it.latitude, it.longitude) }
                    if (pts.size >= 2) {
                        val box = BoundingBox.fromGeoPoints(pts)
                        mapView.zoomToBoundingBox(box, true, 120)
                    } else if (pts.size == 1) {
                        mapView.controller.animateTo(pts.first(), 15.0, 450L)
                    }
                }
            ) {
                Icon(Icons.Outlined.CenterFocusStrong, contentDescription = "Fit all members")
            }
        }

        // Bottom overlay column: live status pill stacks dynamically above the peek card (never overlaps)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                tonalElevation = 3.dp,
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.Start)
            ) {
                val pillText = buildString {
                    if (state.isSyncing) append("Syncing...")
                    else append("Live • ${state.foregroundSyncSeconds}s")
                    if (state.shareOwnLocation) {
                        append(" • ")
                        append(
                            when (state.motionMode) {
                                MotionMode.STATIONARY -> "Eco"
                                MotionMode.MOVING -> "Moving"
                                MotionMode.DRIVING -> "Driving"
                            }
                        )
                    }
                }
                Text(
                    text = pillText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            // Bottom member peek card with real avatar photo, distance, and quick actions
            state.selectedMember?.let { member ->
                val accent = runCatching { Color(AndroidColor.parseColor(member.avatarColorHex)) }
                    .getOrDefault(MaterialTheme.colorScheme.primary)
                val loc = member.location
                val distanceFromSelf = if (state.selfLocation != null && loc != null &&
                    (state.selfLocation!!.latitude != loc.latitude || state.selfLocation!!.longitude != loc.longitude)
                ) {
                    GeoMath.haversineDistanceMeters(
                        state.selfLocation!!.latitude, state.selfLocation!!.longitude,
                        loc.latitude, loc.longitude
                    ).takeIf { it >= 25.0 }
                } else null

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .border(2.dp, accent, CircleShape)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(member.initials, color = accent, fontWeight = FontWeight.Bold)
                                if (!member.avatarUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(member.avatarUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = member.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(member.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    when {
                                        loc?.isDriving == true -> "Driving • ${GeoMath.formatSpeed(loc.speedKmh, state.distanceUnit)}"
                                        !loc?.placeName.isNullOrBlank() -> "At ${loc?.placeName}"
                                        else -> loc?.addressLine ?: "Location unknown"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val metaLine = buildString {
                                    append("Battery ${member.batteryPercent ?: "?"}%")
                                    append(" • ${GeoMath.formatRelativeTime(member.lastUpdatedMillis)}")
                                    if (distanceFromSelf != null) {
                                        append(" • ${GeoMath.formatDistance(distanceFromSelf, state.distanceUnit)} away")
                                    }
                                }
                                Text(metaLine, style = MaterialTheme.typography.labelSmall)
                                if (!member.locationIssueTitle.isNullOrBlank() || member.isDisconnected) {
                                    Text(
                                        member.locationIssueTitle ?: "Device disconnected",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            IconButton(onClick = { onOpenHistory(member.id) }) {
                                Icon(Icons.Outlined.History, contentDescription = "History")
                            }
                            IconButton(onClick = { viewModel.selectMember(null) }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Close")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                enabled = loc != null,
                                onClick = {
                                    if (loc != null) {
                                        val label = Uri.encode(member.displayName)
                                        val uri = Uri.parse("geo:${loc.latitude},${loc.longitude}?q=${loc.latitude},${loc.longitude}($label)")
                                        val intent = Intent(Intent.ACTION_VIEW, uri)
                                        runCatching { context.startActivity(intent) }
                                            .onFailure {
                                                Toast.makeText(context, "No maps app installed", Toast.LENGTH_SHORT).show()
                                            }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Navigation, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Navigate")
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val msg = viewModel.pingMember(member.circleId, member.id)
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.MyLocation, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Ping")
                            }
                            Button(
                                onClick = { onOpenMemberDetail(member.id) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Details")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Slightly fans out markers that share nearly identical coordinates (within ~15m)
 * so every family member's avatar stays visible and clickable.
 */
private fun spreadOverlappingMembers(members: List<CircleMember>): List<Pair<CircleMember, GeoPoint>> {
    val withLoc = members.mapNotNull { m -> m.location?.let { m to it } }
    val clusters = mutableListOf<MutableList<Pair<CircleMember, org.opencircle.core.model.MemberLocation>>>()
    for (entry in withLoc) {
        val target = clusters.firstOrNull { cluster ->
            val ref = cluster.first().second
            GeoMath.haversineDistanceMeters(ref.latitude, ref.longitude, entry.second.latitude, entry.second.longitude) < 15.0
        }
        if (target != null) target.add(entry) else clusters.add(mutableListOf(entry))
    }

    val result = mutableListOf<Pair<CircleMember, GeoPoint>>()
    for (cluster in clusters) {
        if (cluster.size == 1) {
            val (m, loc) = cluster.first()
            result += m to GeoPoint(loc.latitude, loc.longitude)
        } else {
            val offsetDeg = 0.00014 // ~15m radial spread
            cluster.forEachIndexed { idx, (m, loc) ->
                val angle = (2.0 * Math.PI * idx) / cluster.size
                val lat = loc.latitude + sin(angle) * offsetDeg
                val lon = loc.longitude + cos(angle) * offsetDeg
                result += m to GeoPoint(lat, lon)
            }
        }
    }
    return result
}

private fun createAvatarMarkerDrawable(
    resources: android.content.res.Resources,
    initials: String,
    color: Int,
    selected: Boolean,
    isDriving: Boolean,
    isCharging: Boolean,
    isLowBattery: Boolean,
    avatarBitmap: Bitmap?,
    density: Float
): BitmapDrawable {
    val sizePx = ((if (selected) 54 else 46) * density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val outerRadius = (sizePx / 2f) - 2f * density
    val borderWidth = (if (selected) 3.5f else 2.8f) * density
    val innerRadius = outerRadius - borderWidth

    // Outer status/selection ring (Life360-style live state cue)
    val ringColor = when {
        selected -> AndroidColor.BLACK
        isDriving -> AndroidColor.rgb(37, 99, 235)
        isCharging -> AndroidColor.rgb(5, 150, 105)
        isLowBattery -> AndroidColor.rgb(220, 38, 38)
        else -> AndroidColor.WHITE
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = ringColor }
    canvas.drawCircle(cx, cy, outerRadius, borderPaint)

    // Accent halo behind image
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    canvas.drawCircle(cx, cy, innerRadius, fillPaint)

    if (avatarBitmap != null && !avatarBitmap.isRecycled) {
        canvas.save()
        val clipPath = Path().apply { addCircle(cx, cy, innerRadius, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        val bw = avatarBitmap.width
        val bh = avatarBitmap.height
        val side = minOf(bw, bh)
        val sx = (bw - side) / 2
        val sy = (bh - side) / 2
        val srcRect = Rect(sx, sy, sx + side, sy + side)
        val dstRect = Rect(
            (cx - innerRadius).toInt(),
            (cy - innerRadius).toInt(),
            (cx + innerRadius).toInt(),
            (cy + innerRadius).toInt()
        )
        canvas.drawBitmap(avatarBitmap, srcRect, dstRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    } else {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = AndroidColor.WHITE
            textSize = (if (selected) 15f else 13f) * density
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val textY = cy - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(initials.take(2), cx, textY, textPaint)
    }

    // Small bottom-right status badge for driving or low battery
    val badgeColor = when {
        isDriving -> AndroidColor.rgb(37, 99, 235)
        isLowBattery -> AndroidColor.rgb(220, 38, 38)
        else -> null
    }
    if (badgeColor != null) {
        val bx = sizePx - 9f * density
        val by = sizePx - 9f * density
        val br = 6.5f * density
        canvas.drawCircle(bx, by, br + 1.2f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = AndroidColor.WHITE })
        canvas.drawCircle(bx, by, br, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = badgeColor })
        val symbol = if (isDriving) "▶" else "!"
        val symPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = AndroidColor.WHITE
            textSize = 7.5f * density
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText(symbol, bx, by - ((symPaint.descent() + symPaint.ascent()) / 2f), symPaint)
    }

    return BitmapDrawable(resources, bitmap)
}
