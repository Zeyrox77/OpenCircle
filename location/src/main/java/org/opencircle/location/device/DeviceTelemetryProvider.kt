package org.opencircle.location.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.opencircle.core.model.DeviceTelemetry
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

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

    fun locationToTelemetry(location: Location, locationMode: String = "fore"): DeviceTelemetry {
        val (battery, charging) = readBatteryState()
        val wifi = isWifiConnected()
        return DeviceTelemetry(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else 15f,
            altitudeMeters = if (location.hasAltitude()) location.altitude else 0.0,
            speedMetersPerSecond = if (location.hasSpeed()) location.speed.coerceAtLeast(0f) else 0f,
            bearingDegrees = if (location.hasBearing()) location.bearing else -1f,
            batteryPercent = battery,
            isCharging = charging,
            isWifiConnected = wifi,
            timestampMillis = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            locationMode = locationMode
        )
    }

    @SuppressLint("MissingPermission")
    suspend fun captureCurrentTelemetry(locationMode: String = "fore"): DeviceTelemetry? {
        if (!hasLocationPermission()) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        val candidateProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                add(LocationManager.FUSED_PROVIDER to 4_000L)
            }
            if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.NETWORK_PROVIDER to 3_000L)
            }
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.GPS_PROVIDER to 4_000L)
            }
        }

        // 1. Try a fresh single location fix on API 30+ (fast indoor + outdoor fallback order)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for ((provider, timeoutMs) in candidateProviders) {
                val fresh = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching {
                            lm.getCurrentLocation(
                                provider,
                                signal,
                                context.mainExecutor
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
                if (fresh != null && !(fresh.latitude == 0.0 && fresh.longitude == 0.0)) {
                    return locationToTelemetry(fresh, locationMode)
                }
            }
        }

        // 2. Fallback to the freshest valid lastKnownLocation across all enabled providers
        val allProviders = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val bestLastKnown = allProviders
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .filter { !(it.latitude == 0.0 && it.longitude == 0.0) }
            .maxByOrNull { it.time }

        return bestLastKnown?.let { locationToTelemetry(it, locationMode) }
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
}
