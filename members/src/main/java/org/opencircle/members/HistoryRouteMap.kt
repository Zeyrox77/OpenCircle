package org.opencircle.members

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.MotionEvent
import android.widget.Toast
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.MapStyle
import org.opencircle.core.model.Place
import org.opencircle.core.model.ThemeMode
import org.opencircle.core.model.TimelineEvent
import org.opencircle.location.device.ReverseGeocoderCache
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

private val StartPinColor = Color(0xFF16A34A)
private val EndPinColor = Color(0xFFDC2626)
private val DriveColor = Color(0xFF2563EB)
private val WalkColor = Color(0xFF0D9488)
private val DarkMapColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

internal data class TileCoord(
    val zoom: Int,
    val urlX: Int,
    val urlY: Int,
    val drawX: Int,
    val drawY: Int
)

internal data class TileViewport(
    val zoom: Int,
    val tilePx: Float,
    val originX: Double,
    val originY: Double,
    val tiles: List<TileCoord>
)

internal object SlippyMapProjection {
    private const val MIN_LAT = -85.0511
    private const val MAX_LAT = 85.0511

    fun lonToWorldX(lon: Double, zoom: Int, tilePx: Float): Double {
        val n = (1 shl zoom).toDouble()
        return ((lon + 180.0) / 360.0) * n * tilePx
    }

    fun latToWorldY(lat: Double, zoom: Int, tilePx: Float): Double {
        val clamped = lat.coerceIn(MIN_LAT, MAX_LAT)
        val latRad = Math.toRadians(clamped)
        val n = (1 shl zoom).toDouble()
        val merc = ln(tan(latRad) + 1.0 / cos(latRad))
        return (1.0 - merc / PI) / 2.0 * n * tilePx
    }

    fun computeViewport(
        coords: List<Pair<Double, Double>>,
        widthPx: Float,
        heightPx: Float,
        tilePx: Float,
        padX: Float,
        padY: Float,
        maxZoom: Int = 16,
        minZoom: Int = 10
    ): TileViewport {
        val safeW = widthPx.coerceAtLeast(1f)
        val safeH = heightPx.coerceAtLeast(1f)
        val safeTilePx = tilePx.coerceAtLeast(32f)
        val availW = (safeW - padX * 2f).coerceAtLeast(16f).toDouble()
        val availH = (safeH - padY * 2f).coerceAtLeast(16f).toDouble()

        val minLat = coords.minOfOrNull { it.first } ?: 48.1351
        val maxLat = coords.maxOfOrNull { it.first } ?: 48.1351
        val minLon = coords.minOfOrNull { it.second } ?: 11.5820
        val maxLon = coords.maxOfOrNull { it.second } ?: 11.5820

        var chosenZoom = minZoom
        for (z in maxZoom downTo minZoom) {
            val x1 = lonToWorldX(minLon, z, safeTilePx)
            val x2 = lonToWorldX(maxLon, z, safeTilePx)
            val y1 = latToWorldY(maxLat, z, safeTilePx)
            val y2 = latToWorldY(minLat, z, safeTilePx)
            val spanX = kotlin.math.abs(x2 - x1)
            val spanY = kotlin.math.abs(y2 - y1)
            if (spanX <= availW && spanY <= availH) {
                chosenZoom = z
                break
            }
        }

        val centerX = (lonToWorldX(minLon, chosenZoom, safeTilePx) + lonToWorldX(maxLon, chosenZoom, safeTilePx)) / 2.0
        val centerY = (latToWorldY(minLat, chosenZoom, safeTilePx) + latToWorldY(maxLat, chosenZoom, safeTilePx)) / 2.0
        val originX = centerX - safeW / 2.0
        val originY = centerY - safeH / 2.0

        val n = 1 shl chosenZoom
        val minTx = floor(originX / safeTilePx).toInt()
        val maxTx = floor((originX + safeW - 0.01) / safeTilePx).toInt()
        val minTy = floor(originY / safeTilePx).toInt().coerceAtLeast(0)
        val maxTy = floor((originY + safeH - 0.01) / safeTilePx).toInt().coerceAtMost(n - 1)

        val tiles = ArrayList<TileCoord>()
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                if (tiles.size >= 16) break
                val wrappedX = ((tx % n) + n) % n
                tiles.add(TileCoord(chosenZoom, wrappedX, ty, tx, ty))
            }
        }
        return TileViewport(
            zoom = chosenZoom,
            tilePx = safeTilePx,
            originX = originX,
            originY = originY,
            tiles = tiles
        )
    }
}

private fun miniPreviewTileUrl(style: MapStyle, tile: TileCoord): String = when (style) {
    MapStyle.OSM_AUTO, MapStyle.OSM_STANDARD, MapStyle.OSM_DARK ->
        "https://tile.openstreetmap.org/${tile.zoom}/${tile.urlX}/${tile.urlY}.png"
    MapStyle.OSM_HUMANITARIAN ->
        "https://a.tile.openstreetmap.fr/hot/${tile.zoom}/${tile.urlX}/${tile.urlY}.png"
    MapStyle.OPEN_TOPO ->
        "https://a.tile.opentopomap.org/${tile.zoom}/${tile.urlX}/${tile.urlY}.png"
}

/**
 * Lightweight, cached OpenStreetMap tile-mosaic preview showing real streets underneath
 * each Timeline Trip route at 60 FPS with zero heavyweight MapView instances inside LazyColumn.
 */
@Composable
fun TripRouteMiniPreview(
    trip: TimelineEvent.Trip,
    accentColor: Color,
    mapStyle: MapStyle = MapStyle.OSM_AUTO,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val isSystemDark = isSystemInDarkTheme()
    val isAppDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val effectiveDarkTiles = mapStyle == MapStyle.OSM_DARK ||
        (mapStyle == MapStyle.OSM_AUTO && isAppDark)

    val bgColor = if (effectiveDarkTiles) Color(0xFF1E293B) else MaterialTheme.colorScheme.surfaceContainerHighest
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val badgeBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
    val badgeFg = MaterialTheme.colorScheme.onSurface

    val coords = remember(trip.id, trip.points) {
        if (trip.points.size >= 2) {
            trip.points.map { it.latitude to it.longitude }
        } else {
            listOf(
                trip.startLatitude to trip.startLongitude,
                trip.endLatitude to trip.endLongitude
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val tilePx = with(density) { 180.dp.toPx() }
        val padX = with(density) { 26.dp.toPx() }
        val padY = with(density) { 22.dp.toPx() }

        val viewport = remember(trip.id, coords, widthPx, heightPx, mapStyle) {
            SlippyMapProjection.computeViewport(
                coords = coords,
                widthPx = widthPx,
                heightPx = heightPx,
                tilePx = tilePx,
                padX = padX,
                padY = padY,
                maxZoom = 16
            )
        }

        val loadedTiles = remember(viewport, mapStyle) { mutableStateMapOf<TileCoord, ImageBitmap>() }
        val imageLoader = context.imageLoader

        LaunchedEffect(viewport, mapStyle) {
            if (widthPx <= 0f || heightPx <= 0f) return@LaunchedEffect
            coroutineScope {
                viewport.tiles.map { tile ->
                    async(Dispatchers.IO) {
                        val url = miniPreviewTileUrl(mapStyle, tile)
                        val req = ImageRequest.Builder(context)
                            .data(url)
                            .addHeader("User-Agent", "OpenCircle-Android/0.2.0 (+https://opencircle.org)")
                            .allowHardware(false)
                            .build()
                        val bmp = runCatching {
                            val res = imageLoader.execute(req)
                            (res as? SuccessResult)?.drawable?.let { drawable ->
                                (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.asImageBitmap()
                            }
                        }.getOrNull()
                        if (bmp != null) {
                            withContext(Dispatchers.Main) {
                                loadedTiles[tile] = bmp
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@ComposeCanvas

            // 1. Subtle fallback grid (visible while tiles stream in or offline)
            val gridStepX = w / 5f
            val gridStepY = h / 3f
            for (i in 1..4) {
                drawLine(gridColor, Offset(gridStepX * i, 0f), Offset(gridStepX * i, h), strokeWidth = 1f)
            }
            for (j in 1..2) {
                drawLine(gridColor, Offset(0f, gridStepY * j), Offset(w, gridStepY * j), strokeWidth = 1f)
            }

            // 2. Real OpenStreetMap tiles projected cleanly
            val drawTileSize = IntSize(ceil(viewport.tilePx).toInt() + 1, ceil(viewport.tilePx).toInt() + 1)
            for (tile in viewport.tiles) {
                val img = loadedTiles[tile] ?: continue
                val dstX = (tile.drawX * viewport.tilePx - viewport.originX).roundToInt()
                val dstY = (tile.drawY * viewport.tilePx - viewport.originY).roundToInt()
                drawImage(
                    image = img,
                    dstOffset = IntOffset(dstX, dstY),
                    dstSize = drawTileSize,
                    colorFilter = if (effectiveDarkTiles) DarkMapColorFilter else null
                )
            }

            if (coords.isEmpty()) return@ComposeCanvas

            // 3. Pixel-exact route projection onto the same Web Mercator grid
            val offsets = coords.map { (lat, lon) ->
                Offset(
                    x = (SlippyMapProjection.lonToWorldX(lon, viewport.zoom, viewport.tilePx) - viewport.originX).toFloat(),
                    y = (SlippyMapProjection.latToWorldY(lat, viewport.zoom, viewport.tilePx) - viewport.originY).toFloat()
                )
            }

            if (offsets.size >= 2) {
                val path = Path().apply {
                    moveTo(offsets.first().x, offsets.first().y)
                    for (i in 1 until offsets.size) {
                        lineTo(offsets[i].x, offsets[i].y)
                    }
                }
                drawPath(
                    path = path,
                    color = Color.White.copy(alpha = 0.85f),
                    style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = path,
                    color = accentColor,
                    style = Stroke(
                        width = 3.8.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = if (trip.isApproximate) {
                            PathEffect.dashPathEffect(floatArrayOf(12f, 9f), 0f)
                        } else null
                    )
                )
            }

            val startPt = offsets.first()
            val endPt = offsets.last()
            val outerR = 7.dp.toPx()
            val innerR = 4.6.dp.toPx()
            drawCircle(Color.White, radius = outerR, center = startPt)
            drawCircle(StartPinColor, radius = innerR, center = startPt)
            drawCircle(Color.White, radius = outerR, center = endPt)
            drawCircle(EndPinColor, radius = innerR, center = endPt)
        }

        Surface(
            color = badgeBg,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
        ) {
            Text(
                text = "© OSM",
                style = MaterialTheme.typography.labelSmall,
                color = badgeFg.copy(alpha = 0.78f),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        Surface(
            color = badgeBg,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
        ) {
            Text(
                text = if (trip.isApproximate) "Direct • Tap for map" else "Tap for map",
                style = MaterialTheme.typography.labelSmall,
                color = badgeFg,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
private fun createInteractiveHistoryMapView(context: android.content.Context): MapView =
    MapView(context).apply {
        setMultiTouchControls(true)
        isTilesScaledToDpi = true
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        controller.setZoom(14.5)
        setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

/**
 * Interactive osmdroid detail dialog shown when tapping any Stay or Trip in Location History.
 */
@Composable
fun HistoryEventDetailDialog(
    event: TimelineEvent,
    memberName: String,
    memberId: String?,
    resolvedAddresses: Map<String, String>,
    matchedPlace: Place?,
    mapStyle: MapStyle,
    themeMode: ThemeMode,
    distanceUnit: DistanceUnit,
    onDismiss: () -> Unit,
    onOpenLiveMap: (String) -> Unit,
    onSaveAsLocalPlace: ((name: String, lat: Double, lon: Double) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isSystemDark = isSystemInDarkTheme()
    val isAppDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val effectiveDarkTiles = mapStyle == MapStyle.OSM_DARK ||
        (mapStyle == MapStyle.OSM_AUTO && isAppDark)

    val dateTimeFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val mapView = remember { createInteractiveHistoryMapView(context) }

    val fitCamera: () -> Unit = {
        mapView.post {
            when (event) {
                is TimelineEvent.Trip -> {
                    val pts = routeGeoPoints(event)
                    if (pts.size >= 2) {
                        val minLat = pts.minOf { it.latitude }
                        val maxLat = pts.maxOf { it.latitude }
                        val minLon = pts.minOf { it.longitude }
                        val maxLon = pts.maxOf { it.longitude }
                        if ((maxLat - minLat) < 0.0005 && (maxLon - minLon) < 0.0005) {
                            mapView.controller.setZoom(16.0)
                            mapView.controller.setCenter(pts.first())
                        } else {
                            runCatching {
                                mapView.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts), true, 90)
                            }.onFailure {
                                mapView.controller.setZoom(14.0)
                                mapView.controller.setCenter(pts.first())
                            }
                        }
                    } else if (pts.isNotEmpty()) {
                        mapView.controller.setZoom(15.5)
                        mapView.controller.setCenter(pts.first())
                    }
                }
                is TimelineEvent.Stay -> {
                    mapView.controller.setZoom(16.0)
                    mapView.controller.setCenter(GeoPoint(event.latitude, event.longitude))
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        fitCamera()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    val title = when (event) {
        is TimelineEvent.Trip -> if (event.isDriving) "Drive Route" else "Walk Route"
        is TimelineEvent.Stay -> "Stop Details"
    }
    val subtitle = buildString {
        append(memberName.ifBlank { "Member" })
        append(" • ")
        append(dateTimeFmt.format(Date(event.startTimeMillis)))
        append(" • ")
        append(timeFmt.format(Date(event.startTimeMillis)))
        if (event.endTimeMillis > event.startTimeMillis) {
            append(" – ")
            append(timeFmt.format(Date(event.endTimeMillis)))
        }
    }

    val density = context.resources.displayMetrics.density

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val headerColor = when (event) {
                        is TimelineEvent.Trip -> if (event.isDriving) DriveColor else WalkColor
                        is TimelineEvent.Stay -> MaterialTheme.colorScheme.primary
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(headerColor.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when (event) {
                                is TimelineEvent.Trip -> if (event.isDriving) Icons.Outlined.DirectionsCar else Icons.AutoMirrored.Outlined.DirectionsWalk
                                is TimelineEvent.Stay -> Icons.Outlined.Place
                            },
                            contentDescription = null,
                            tint = headerColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }

                // Interactive osmdroid map (outside any scroll container for smooth 1-finger pan)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(290.dp)
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    AndroidView(
                        factory = { mapView },
                        update = { mv ->
                            val targetSource = tileSourceForHistory(mapStyle)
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

                            mv.overlays.clear()
                            mv.overlays.add(CopyrightOverlay(context))

                            when (event) {
                                is TimelineEvent.Trip -> {
                                    val geoPoints = routeGeoPoints(event)
                                    val lineColor = if (event.isDriving) {
                                        AndroidColor.rgb(37, 99, 235)
                                    } else {
                                        AndroidColor.rgb(13, 148, 136)
                                    }
                                    if (geoPoints.size >= 2) {
                                        val casing = Polyline(mv).apply {
                                            setPoints(geoPoints)
                                            outlinePaint.color = AndroidColor.argb(190, 255, 255, 255)
                                            outlinePaint.strokeWidth = 14f
                                            outlinePaint.strokeCap = Paint.Cap.ROUND
                                            outlinePaint.strokeJoin = Paint.Join.ROUND
                                        }
                                        val line = Polyline(mv).apply {
                                            setPoints(geoPoints)
                                            outlinePaint.color = lineColor
                                            outlinePaint.strokeWidth = 9f
                                            outlinePaint.strokeCap = Paint.Cap.ROUND
                                            outlinePaint.strokeJoin = Paint.Join.ROUND
                                            if (event.isApproximate) {
                                                outlinePaint.pathEffect = DashPathEffect(floatArrayOf(22f, 16f), 0f)
                                            }
                                        }
                                        mv.overlays.add(casing)
                                        mv.overlays.add(line)

                                        mv.overlays.add(
                                            Marker(mv).apply {
                                                position = geoPoints.first()
                                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                                this.title = "Start"
                                                icon = createPinDrawable(
                                                    context.resources,
                                                    "A",
                                                    AndroidColor.rgb(22, 163, 74),
                                                    density
                                                )
                                            }
                                        )
                                        mv.overlays.add(
                                            Marker(mv).apply {
                                                position = geoPoints.last()
                                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                                this.title = "End"
                                                icon = createPinDrawable(
                                                    context.resources,
                                                    "B",
                                                    AndroidColor.rgb(220, 38, 38),
                                                    density
                                                )
                                            }
                                        )
                                    }
                                }
                                is TimelineEvent.Stay -> {
                                    val center = GeoPoint(event.latitude, event.longitude)
                                    val radius = matchedPlace?.radiusMeters ?: 85.0
                                    mv.overlays.add(
                                        Polygon(mv).apply {
                                            points = Polygon.pointsAsCircle(center, radius)
                                            fillPaint.color = AndroidColor.argb(42, 15, 118, 110)
                                            outlinePaint.color = AndroidColor.rgb(15, 118, 110)
                                            outlinePaint.strokeWidth = 3f
                                        }
                                    )
                                    mv.overlays.add(
                                        Marker(mv).apply {
                                            position = center
                                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                            this.title = event.placeName ?: "Stop"
                                            icon = createPinDrawable(
                                                context.resources,
                                                "●",
                                                AndroidColor.rgb(15, 118, 110),
                                                density
                                            )
                                        }
                                    )
                                }
                            }
                            mv.invalidate()
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    SmallFloatingActionButton(
                        onClick = fitCamera,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Icon(Icons.Outlined.CenterFocusStrong, contentDescription = "Recenter route")
                    }
                }

                // Scrollable Details section (keeps MapView touch handling unobstructed)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                when (event) {
                    is TimelineEvent.Trip -> {
                        val fromText = event.fromLabel
                            ?: resolvedAddresses[ReverseGeocoderCache.gridKey(event.startLatitude, event.startLongitude)]
                            ?: GeoMath.formatCoordinates(event.startLatitude, event.startLongitude)
                        val toText = event.toLabel
                            ?: resolvedAddresses[ReverseGeocoderCache.gridKey(event.endLatitude, event.endLongitude)]
                            ?: GeoMath.formatCoordinates(event.endLatitude, event.endLongitude)
                        val distPrefix = if (event.isApproximate) "~" else ""

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(StartPinColor)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(fromText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(EndPinColor)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(toText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                }
                                if (event.isApproximate) {
                                    Text(
                                        "Direct path shown (no intermediate GPS points were recorded between these stops).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    StatCell("Distance", distPrefix + GeoMath.formatDistance(event.distanceMeters, distanceUnit))
                                    StatCell("Duration", GeoMath.formatDuration(event.durationMillis))
                                    StatCell("Avg", GeoMath.formatSpeed(event.averageSpeedKmh, distanceUnit))
                                    StatCell("Max", GeoMath.formatSpeed(event.maxSpeedKmh, distanceUnit))
                                    StatCell("Points", "${event.pointCount}")
                                }
                            }
                        }
                    }
                    is TimelineEvent.Stay -> {
                        val label = event.placeName
                            ?: resolvedAddresses[ReverseGeocoderCache.gridKey(event.latitude, event.longitude)]
                            ?: "Stopped location"
                        val durationStr = GeoMath.formatDuration(event.durationMillis)
                        val timeRange = when {
                            event.isOngoing -> "Since ${timeFmt.format(Date(event.startTimeMillis))}" +
                                if (event.durationMillis >= 60_000L) " • $durationStr" else ""
                            event.durationMillis >= 60_000L ->
                                "${timeFmt.format(Date(event.startTimeMillis))} – ${timeFmt.format(Date(event.endTimeMillis))} • $durationStr"
                            else -> timeFmt.format(Date(event.startTimeMillis))
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    if (event.isOngoing) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                "Currently here",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(timeRange, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    GeoMath.formatCoordinates(event.latitude, event.longitude),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Bottom action row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val targetLat = when (event) {
                        is TimelineEvent.Trip -> event.endLatitude
                        is TimelineEvent.Stay -> event.latitude
                    }
                    val targetLon = when (event) {
                        is TimelineEvent.Trip -> event.endLongitude
                        is TimelineEvent.Stay -> event.longitude
                    }
                    val targetLabel = when (event) {
                        is TimelineEvent.Trip -> event.toLabel ?: "Destination"
                        is TimelineEvent.Stay -> event.placeName ?: "Stop"
                    }

                    OutlinedButton(
                        onClick = {
                            val encoded = Uri.encode(targetLabel)
                            val uri = Uri.parse("geo:$targetLat,$targetLon?q=$targetLat,$targetLon($encoded)")
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                .onFailure {
                                    Toast.makeText(context, "No maps app installed", Toast.LENGTH_SHORT).show()
                                }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Navigation, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open in Maps")
                    }

                    Button(
                        enabled = !memberId.isNullOrBlank(),
                        onClick = {
                            onDismiss()
                            memberId?.let(onOpenLiveMap)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Map, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Live Map")
                    }
                }
                if (event is TimelineEvent.Stay && matchedPlace == null && onSaveAsLocalPlace != null) {
                    val suggestedName = event.placeName?.takeIf { it.isNotBlank() }
                        ?: resolvedAddresses[ReverseGeocoderCache.gridKey(event.latitude, event.longitude)]
                        ?: "Saved Stop"
                    OutlinedButton(
                        onClick = {
                            onSaveAsLocalPlace(suggestedName, event.latitude, event.longitude)
                            Toast.makeText(context, "Saved \"$suggestedName\" as local place", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Place, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save as Local Place")
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun routeGeoPoints(trip: TimelineEvent.Trip): List<GeoPoint> =
    if (trip.points.size >= 2) {
        trip.points.map { GeoPoint(it.latitude, it.longitude) }
    } else {
        listOf(
            GeoPoint(trip.startLatitude, trip.startLongitude),
            GeoPoint(trip.endLatitude, trip.endLongitude)
        )
    }

private fun tileSourceForHistory(style: MapStyle): OnlineTileSourceBase = when (style) {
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

private fun createPinDrawable(
    resources: android.content.res.Resources,
    label: String,
    color: Int,
    density: Float
): BitmapDrawable {
    val sizePx = (28f * density).toInt().coerceAtLeast(32)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val r = sizePx / 2f - 2f * density

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = AndroidColor.WHITE
        textSize = 12f * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    canvas.drawCircle(cx, cy, r + 1.5f * density, borderPaint)
    canvas.drawCircle(cx, cy, r - 0.5f * density, fillPaint)
    val bounds = Rect()
    textPaint.getTextBounds(label, 0, label.length, bounds)
    canvas.drawText(label, cx, cy + bounds.height() / 2f, textPaint)
    return BitmapDrawable(resources, bmp)
}
