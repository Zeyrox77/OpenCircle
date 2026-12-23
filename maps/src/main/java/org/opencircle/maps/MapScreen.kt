package org.opencircle.maps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Layers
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
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MapStyle
import org.opencircle.core.model.Place
import org.opencircle.core.model.SyncStatus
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
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import javax.inject.Inject
import kotlin.math.cos
import kotlin.math.sin

data class MapUiState(
    val circles: List<Circle> = emptyList(),
    val activeCircleId: String? = null,
    val circleName: String = "",
    val members: List<CircleMember> = emptyList(),
    val places: List<Place> = emptyList(),
    val selectedMember: CircleMember? = null,
    val selectedMemberTrail: List<LocationHistoryPoint> = emptyList(),
    val mapStyle: MapStyle = MapStyle.OSM_STANDARD,
    val showGeofences: Boolean = true,
    val showTrail: Boolean = true,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val isSyncing: Boolean = false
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

    private val trailFlow = selectedMemberId.flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList())
        else historyDao.observeForMember(id, System.currentTimeMillis() - 48 * 3600_000L)
    }

    val uiState: StateFlow<MapUiState> = combine(
        combine(circleDao.observeAll(), memberDao.observeAll(), placeDao.observeAll()) { c, m, p -> Triple(c, m, p) },
        preferencesRepository.preferencesFlow,
        combine(selectedMemberId, showGeofences, showTrail) { s, g, t -> Triple(s, g, t) },
        trailFlow,
        syncCoordinator.syncStatus
    ) { dbData, prefs, controls, trailEntities, sync ->
        val (circles, members, places) = dbData
        val activeCircle = circles.firstOrNull { it.id == prefs.activeCircleId } ?: circles.firstOrNull()
        val cid = activeCircle?.id
        val circleMembers = members.filter { cid == null || it.circleId == cid }.map { it.toDomain() }
        val circlePlaces = places.filter { cid == null || it.circleId == cid }.map { it.toDomain() }
        val (selId, geofences, trail) = controls
        MapUiState(
            circles = circles.map { it.toDomain() },
            activeCircleId = cid,
            circleName = activeCircle?.name ?: "Map",
            members = circleMembers,
            places = circlePlaces,
            selectedMember = circleMembers.firstOrNull { it.id == selId },
            selectedMemberTrail = trailEntities.map { it.toDomain() }.sortedBy { it.timestampMillis },
            mapStyle = prefs.mapStyle,
            showGeofences = geofences,
            showTrail = trail,
            distanceUnit = prefs.distanceUnit,
            isSyncing = sync is SyncStatus.Syncing
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MapUiState())

    fun selectCircle(circleId: String) {
        viewModelScope.launch { preferencesRepository.setActiveCircleId(circleId) }
    }

    fun selectMember(memberId: String?) { selectedMemberId.value = memberId }
    fun toggleGeofences() { showGeofences.value = !showGeofences.value }
    fun toggleTrail() { showTrail.value = !showTrail.value }
    fun setMapStyle(style: MapStyle) {
        viewModelScope.launch { preferencesRepository.setMapStyle(style) }
    }
    fun syncNow() {
        viewModelScope.launch { syncCoordinator.syncAll(postSystemNotifications = false) }
    }
}

private fun tileSourceFor(style: MapStyle): OnlineTileSourceBase = when (style) {
    MapStyle.OSM_STANDARD, MapStyle.OSM_DARK -> TileSourceFactory.MAPNIK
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

@Composable
fun MapScreen(
    focusMemberId: String? = null,
    onOpenMemberDetail: (String) -> Unit,
    viewModel: MapViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showLayerMenu by remember { mutableStateOf(false) }
    var showCircleMenu by remember { mutableStateOf(false) }
    var autoCenteredCircleKey by remember { mutableStateOf<String?>(null) }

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
            controller.setZoom(13.0)
        }
    }

    // Auto-center on real members or focusMemberId whenever circle changes or first fix arrives
    LaunchedEffect(state.activeCircleId, state.members, focusMemberId) {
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
                    if (state.mapStyle == MapStyle.OSM_DARK) TilesOverlay.INVERT_COLORS else null
                )
                if (state.mapStyle == MapStyle.OSM_DARK) {
                    mv.overlayManager.tilesOverlay.loadingBackgroundColor = AndroidColor.rgb(15, 23, 42)
                    mv.overlayManager.tilesOverlay.loadingLineColor = AndroidColor.rgb(30, 41, 59)
                } else {
                    mv.overlayManager.tilesOverlay.loadingBackgroundColor = AndroidColor.rgb(226, 232, 240)
                    mv.overlayManager.tilesOverlay.loadingLineColor = AndroidColor.rgb(203, 213, 225)
                }

                mv.overlays.clear()
                mv.overlays.add(CopyrightOverlay(context))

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

                // 2. Selected member history trail
                if (state.showTrail && state.selectedMemberTrail.size >= 2) {
                    val line = Polyline(mv).apply {
                        setPoints(state.selectedMemberTrail.map { GeoPoint(it.latitude, it.longitude) })
                        outlinePaint.color = AndroidColor.rgb(37, 99, 235)
                        outlinePaint.strokeWidth = 7f
                    }
                    mv.overlays.add(line)
                }

                // 3. Member markers with real profile photos + anti-overlap spread
                val density = context.resources.displayMetrics.density
                val positioned = spreadOverlappingMembers(state.members)
                positioned.forEach { (member, point) ->
                    val loc = member.location ?: return@forEach
                    val colorInt = runCatching { AndroidColor.parseColor(member.avatarColorHex) }
                        .getOrDefault(AndroidColor.rgb(15, 118, 110))
                    val bmp = member.avatarUrl?.let { avatarSnapshot[it] }
                    val marker = Marker(mv).apply {
                        position = point
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = member.displayName
                        snippet = loc.placeName ?: loc.addressLine ?: ""
                        icon = createAvatarMarkerDrawable(
                            resources = context.resources,
                            initials = member.initials,
                            color = colorInt,
                            selected = member.id == state.selectedMember?.id,
                            avatarBitmap = bmp,
                            density = density
                        )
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

        // Bottom member peek card with real avatar photo
        state.selectedMember?.let { member ->
            val accent = runCatching { Color(AndroidColor.parseColor(member.avatarColorHex)) }
                .getOrDefault(MaterialTheme.colorScheme.primary)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                        val loc = member.location
                        Text(
                            when {
                                loc?.isDriving == true -> "Driving • ${GeoMath.formatSpeed(loc.speedKmh, state.distanceUnit)}"
                                !loc?.placeName.isNullOrBlank() -> "At ${loc?.placeName}"
                                else -> loc?.addressLine ?: "Location unknown"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Battery ${member.batteryPercent ?: "?"}% • ${GeoMath.formatRelativeTime(member.lastUpdatedMillis)}",
                            style = MaterialTheme.typography.labelSmall
                        )
                        if (!member.locationIssueTitle.isNullOrBlank() || member.isDisconnected) {
                            Text(
                                member.locationIssueTitle ?: "Device disconnected",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Button(onClick = { onOpenMemberDetail(member.id) }) {
                        Text("Details")
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = { viewModel.selectMember(null) }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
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
    avatarBitmap: Bitmap?,
    density: Float
): BitmapDrawable {
    val sizePx = ((if (selected) 52 else 44) * density).toInt()
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val outerRadius = (sizePx / 2f) - 1.5f * density
    val borderWidth = (if (selected) 3.5f else 2.5f) * density
    val innerRadius = outerRadius - borderWidth

    // Outer white/highlight ring
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = if (selected) AndroidColor.BLACK else AndroidColor.WHITE
    }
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

    return BitmapDrawable(resources, bitmap)
}
