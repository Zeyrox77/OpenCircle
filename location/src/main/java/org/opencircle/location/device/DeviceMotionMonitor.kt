package org.opencircle.location.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure Android SDK (zero Google Play Services) low-power motion & connectivity monitor.
 * Uses hardware TYPE_SIGNIFICANT_MOTION (zero permissions), optional batched
 * TYPE_STEP_DETECTOR (only when ACTIVITY_RECOGNITION is granted), and Wi-Fi state
 * transitions to wake location tracking out of Stationary Eco mode immediately.
 */
@Singleton
class DeviceMotionMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val running = AtomicBoolean(false)
    private val significantMotionArmed = AtomicBoolean(false)
    private var startedAtElapsedMs: Long = 0L
    private var wakeCallback: ((String) -> Unit)? = null

    private var stepWindowStartMs: Long = 0L
    private var stepCountInWindow: Int = 0
    private var stepListenerRegistered = false
    private var networkCallbackRegistered = false

    private val triggerListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            significantMotionArmed.set(false)
            if (running.get()) {
                wakeCallback?.invoke("significant_motion")
            }
        }
    }

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (!running.get()) return
            val now = SystemClock.elapsedRealtime()
            if (stepWindowStartMs == 0L || (now - stepWindowStartMs) > STEP_WINDOW_MS) {
                stepWindowStartMs = now
                stepCountInWindow = 1
            } else {
                stepCountInWindow++
            }
            if (stepCountInWindow >= STEP_THRESHOLD) {
                stepCountInWindow = 0
                stepWindowStartMs = now
                wakeCallback?.invoke("steps")
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (running.get() && (SystemClock.elapsedRealtime() - startedAtElapsedMs) > WIFI_INITIAL_GRACE_MS) {
                wakeCallback?.invoke("wifi")
            }
        }

        override fun onLost(network: Network) {
            if (running.get() && (SystemClock.elapsedRealtime() - startedAtElapsedMs) > WIFI_INITIAL_GRACE_MS) {
                wakeCallback?.invoke("wifi")
            }
        }
    }

    fun start(onWake: (reason: String) -> Unit) {
        if (!running.compareAndSet(false, true)) {
            wakeCallback = onWake
            armSignificantMotion()
            registerStepDetectorIfPermitted()
            return
        }
        wakeCallback = onWake
        startedAtElapsedMs = SystemClock.elapsedRealtime()
        stepWindowStartMs = 0L
        stepCountInWindow = 0

        armSignificantMotion()
        registerStepDetectorIfPermitted()
        registerWifiCallback()
    }

    fun armSignificantMotion() {
        val sm = sensorManager ?: return
        if (!running.get()) return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
        if (significantMotionArmed.compareAndSet(false, true)) {
            val ok = runCatching { sm.requestTriggerSensor(triggerListener, sensor) }.getOrDefault(false)
            if (!ok) significantMotionArmed.set(false)
        }
    }

    private fun registerStepDetectorIfPermitted() {
        val sm = sensorManager ?: return
        if (stepListenerRegistered) return
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) ?: return
        val ok = runCatching {
            // 5-second FIFO hardware batching avoids waking the CPU on every individual footstep
            sm.registerListener(stepListener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL, STEP_BATCH_LATENCY_US)
        }.getOrDefault(false)
        stepListenerRegistered = ok
    }

    private fun registerWifiCallback() {
        val cm = connectivityManager ?: return
        if (networkCallbackRegistered) return
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val ok = runCatching { cm.registerNetworkCallback(req, networkCallback) }.isSuccess
        networkCallbackRegistered = ok
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        wakeCallback = null
        val sm = sensorManager
        if (sm != null) {
            if (significantMotionArmed.compareAndSet(true, false)) {
                sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sensor ->
                    runCatching { sm.cancelTriggerSensor(triggerListener, sensor) }
                }
            }
            if (stepListenerRegistered) {
                runCatching { sm.unregisterListener(stepListener) }
                stepListenerRegistered = false
            }
        }
        if (networkCallbackRegistered) {
            connectivityManager?.let { cm ->
                runCatching { cm.unregisterNetworkCallback(networkCallback) }
            }
            networkCallbackRegistered = false
        }
    }

    companion object {
        private const val STEP_WINDOW_MS = 15_000L
        private const val STEP_THRESHOLD = 3
        private const val STEP_BATCH_LATENCY_US = 5_000_000 // 5s hardware FIFO batching
        private const val WIFI_INITIAL_GRACE_MS = 3_000L
    }
}
