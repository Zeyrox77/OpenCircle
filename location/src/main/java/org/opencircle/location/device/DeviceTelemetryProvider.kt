package org.opencircle.location.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.opencircle.core.model.DeviceTelemetry
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.abs

@Singleton
class DeviceTelemetryProvider @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun toCandidate(location: Location, isFreshActive: Boolean): LocationCandidate {
        return LocationCandidate(
            provider = location.provider?.lowercase()?.ifBlank { "unknown" } ?: "unknown",
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = if (location.hasAccuracy() && location.accuracy.isFinite() && location.accuracy > 0f) {
                location.accuracy
            } else {
                10f
            },
            altitudeMeters = if (location.hasAltitude() && location.altitude.isFinite()) location.altitude else 0.0,
            speedMetersPerSecond = if (location.hasSpeed() && location.speed.isFinite()) {
                location.speed.coerceAtLeast(0f)
            } else {
                0f
            },
            bearingDegrees = if (location.hasBearing() && location.bearing.isFinite()) location.bearing else -1f,
            timeMillis = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            elapsedRealtimeNanos = location.elapsedRealtimeNanos,
            isMock = LocationCompat.isMock(location),
            isFreshActive = isFreshActive
        )
    }

    fun candidateToTelemetry(candidate: LocationCandidate, locationMode: String = "fore"): DeviceTelemetry {
        val (battery, charging) = readBatteryState()
        val wifi = isWifiConnected()
        val now = System.currentTimeMillis()
        // Never emit stale or far-future mock timestamps; keep within ±5s of wall clock
        val safeTimestamp = if (candidate.timeMillis > 0L && abs(candidate.timeMillis - now) <= 5_000L) {
            maxOf(candidate.timeMillis, now)
        } else {
            now
        }
        val safeAccuracy = candidate.accuracyMeters
            .takeIf { it.isFinite() && it > 0f }
            ?.coerceAtLeast(1f)
            ?: 10f
        return DeviceTelemetry(
            latitude = candidate.latitude,
            longitude = candidate.longitude,
            accuracyMeters = safeAccuracy,
            altitudeMeters = candidate.altitudeMeters.takeIf { it.isFinite() } ?: 0.0,
            speedMetersPerSecond = candidate.speedMetersPerSecond.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f,
            bearingDegrees = candidate.bearingDegrees.takeIf { it.isFinite() } ?: -1f,
            batteryPercent = battery,
            isCharging = charging,
            isWifiConnected = wifi,
            timestampMillis = safeTimestamp,
            locationMode = locationMode,
            provider = candidate.provider,
            isMock = candidate.isMock,
            deviceModel = Build.MODEL.orEmpty().ifBlank { "Android" },
            osVersion = Build.VERSION.RELEASE.orEmpty().ifBlank { "14" }
        )
    }

    fun locationToTelemetry(location: Location, locationMode: String = "fore"): DeviceTelemetry =
        candidateToTelemetry(toCandidate(location, isFreshActive = true), locationMode)

    @SuppressLint("MissingPermission")
    suspend fun captureCurrentTelemetry(locationMode: String = "fore"): DeviceTelemetry? {
        if (!hasLocationPermission()) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        val candidates = mutableListOf<LocationCandidate>()
        val knownProviders = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
        }

        // 1. Snapshot lastKnownLocation from GPS, Fused, and Network (captures one-shot Fake GPS fixes too)
        for (provider in knownProviders) {
            val enabled = runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
            if (!enabled) continue
            val last = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            candidates += toCandidate(last, isFreshActive = false)
        }

        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val fusedEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
        val networkEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)

        // 2. Actively query GPS and Fused in parallel so GPS/Fake-GPS is never blocked behind Network
        coroutineScope {
            val gpsDeferred = if (gpsEnabled) {
                async { requestFreshFix(lm, LocationManager.GPS_PROVIDER, ACTIVE_TIMEOUT_MS) }
            } else null
            val fusedDeferred = if (fusedEnabled) {
                async { requestFreshFix(lm, LocationManager.FUSED_PROVIDER, ACTIVE_TIMEOUT_MS) }
            } else null

            gpsDeferred?.await()?.let { candidates += toCandidate(it, isFreshActive = true) }
            fusedDeferred?.await()?.let { candidates += toCandidate(it, isFreshActive = true) }
        }

        val nowElapsed = SystemClock.elapsedRealtimeNanos()
        val nowWall = System.currentTimeMillis()
        val hasFreshHighOrMock = candidates.any { c ->
            if (!LocationFixSelector.isValidCoordinates(c.latitude, c.longitude)) return@any false
            val age = LocationFixSelector.ageMillis(c, nowElapsed, nowWall)
            (c.isMock && age <= LocationFixSelector.MOCK_MAX_AGE_MS) ||
                ((c.provider == "gps" || c.provider == "fused") && age <= LocationFixSelector.FRESH_MAX_AGE_MS)
        }

        // 3. Only query NETWORK_PROVIDER actively if no fresh GPS/Fused/Mock fix is available
        if (!hasFreshHighOrMock && networkEnabled) {
            requestFreshFix(lm, LocationManager.NETWORK_PROVIDER, ACTIVE_TIMEOUT_MS)?.let {
                candidates += toCandidate(it, isFreshActive = true)
            }
        }

        val best = LocationFixSelector.selectBestFix(
            candidates = candidates,
            nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
            nowWallMillis = System.currentTimeMillis()
        ) ?: return null

        return candidateToTelemetry(best, locationMode)
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestFreshFix(
        lm: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    lm.getCurrentLocation(provider, signal, context.mainExecutor) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Deprecated in Android API 29")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(null)
                    }
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
                runCatching {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun readBatteryState(): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = when {
            level >= 0 && scale > 0 -> ((level * 100f) / scale).toInt().coerceIn(0, 100)
            bm != null -> bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
            else -> 100
        }
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            (bm?.isCharging == true)
        return percent to charging
    }

    private fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    companion object {
        private const val ACTIVE_TIMEOUT_MS = 2_500L
    }
}
