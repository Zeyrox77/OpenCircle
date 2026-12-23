package org.opencircle.location.sharing

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

data class LocationReadiness(
    val hasForegroundLocation: Boolean,
    val hasBackgroundLocation: Boolean,
    val hasNotificationPermission: Boolean,
    val isBatteryUnrestricted: Boolean,
    val hasActivityRecognition: Boolean = false
) {
    val isFullyReady: Boolean
        get() = hasForegroundLocation && hasBackgroundLocation && hasNotificationPermission && isBatteryUnrestricted
}

object BackgroundReadinessHelper {
    fun check(context: Context): LocationReadiness {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasForeground = fine || coarse

        val hasBackground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            hasForeground
        }

        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

        val hasActivityRecognition = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED

        return LocationReadiness(
            hasForegroundLocation = hasForeground,
            hasBackgroundLocation = hasBackground,
            hasNotificationPermission = hasNotifications,
            isBatteryUnrestricted = unrestricted,
            hasActivityRecognition = hasActivityRecognition
        )
    }

    /**
     * Primary runtime permissions requested together in a single prompt.
     * Note: ACCESS_BACKGROUND_LOCATION is intentionally excluded because Android 11+
     * silently rejects requests that combine foreground and background location.
     */
    fun primaryRuntimePermissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACTIVITY_RECOGNITION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    /**
     * Creates an Intent suitable for ActivityResultContracts.StartActivityForResult()
     * (without FLAG_ACTIVITY_NEW_TASK, which would return RESULT_CANCELED immediately).
     */
    fun createBatteryOptimizationIntent(context: Context): Intent {
        val pm = context.packageManager
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        if (directIntent.resolveActivity(pm) != null) return directIntent

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (listIntent.resolveActivity(pm) != null) return listIntent

        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    }

    /**
     * Bounded re-check burst (~2s max) after returning from the Battery Optimization dialog
     * or Settings, covering Android DeviceIdleController's asynchronous commit latency so the
     * UI flips to "Unrestricted" immediately on the very first return.
     */
    suspend fun refreshReadinessBurst(
        context: Context,
        onUpdate: (LocationReadiness) -> Unit
    ) {
        val initial = check(context)
        var last = initial
        onUpdate(initial)
        val delays = listOf(150L, 300L, 500L, 800L, 1200L)
        for (waitMs in delays) {
            delay(waitMs)
            val current = check(context)
            if (current != last) {
                last = current
                onUpdate(current)
            }
            if (!initial.isBatteryUnrestricted && current.isBatteryUnrestricted) {
                break
            }
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val started = runCatching { context.startActivity(directIntent) }.isSuccess ||
            runCatching { context.startActivity(listIntent) }.isSuccess
        if (!started) {
            openAppSettings(context)
        }
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
