package org.opencircle.location.device

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Lightweight, dependency-free Android Geocoder cache keyed by a ~110m lat/lon grid cell
 * so Timeline History shows crisp street/city labels instead of raw coordinates without
 * spamming network reverse-geocoding lookups.
 */
@Singleton
class ReverseGeocoderCache @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val positiveCache = ConcurrentHashMap<String, String>()
    private val failedCooldownUntil = ConcurrentHashMap<String, Long>()

    fun getCached(lat: Double, lon: Double): String? = positiveCache[gridKey(lat, lon)]

    suspend fun resolve(lat: Double, lon: Double): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        val key = gridKey(lat, lon)
        positiveCache[key]?.let { return it }

        val now = System.currentTimeMillis()
        val cooldown = failedCooldownUntil[key]
        if (cooldown != null && now < cooldown) return null

        if (!Geocoder.isPresent()) {
            failedCooldownUntil[key] = now + FAILURE_COOLDOWN_MS
            return null
        }

        val geocoder = Geocoder(context, Locale.getDefault())
        val address = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                resolveApi33(geocoder, lat, lon)
            } else {
                resolveLegacy(geocoder, lat, lon)
            }
        }.getOrNull()

        val label = address?.let(::formatAddress)?.takeIf { it.isNotBlank() }
        if (label != null) {
            positiveCache[key] = label
            failedCooldownUntil.remove(key)
        } else {
            failedCooldownUntil[key] = now + FAILURE_COOLDOWN_MS
        }
        return label
    }

    private suspend fun resolveApi33(geocoder: Geocoder, lat: Double, lon: Double): Address? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(
                        lat,
                        lon,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) cont.resume(addresses.firstOrNull())
                            }

                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                }
            }
        } else null

    @Suppress("DEPRECATION")
    private suspend fun resolveLegacy(geocoder: Geocoder, lat: Double, lon: Double): Address? =
        withContext(Dispatchers.IO) {
            geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
        }

    private fun formatAddress(addr: Address): String {
        val street = listOfNotNull(
            addr.thoroughfare?.takeIf { it.isNotBlank() },
            addr.subThoroughfare?.takeIf { it.isNotBlank() }
        ).joinToString(" ").ifBlank { null }
        val city = addr.locality?.takeIf { it.isNotBlank() }
            ?: addr.subAdminArea?.takeIf { it.isNotBlank() }
        return when {
            street != null && city != null -> "$street, $city"
            street != null -> street
            city != null -> city
            !addr.featureName.isNullOrBlank() -> addr.featureName
            else -> addr.getAddressLine(0)?.substringBeforeLast(",")?.trim().orEmpty()
        }
    }

    companion object {
        private const val LOOKUP_TIMEOUT_MS = 3_000L
        private const val FAILURE_COOLDOWN_MS = 5 * 60_000L

        fun gridKey(lat: Double, lon: Double): String =
            String.format(Locale.US, "%.3f,%.3f", lat, lon)
    }
}
