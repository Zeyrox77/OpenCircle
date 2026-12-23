package org.opencircle.storage.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.opencircle.core.model.AlertSettings
import org.opencircle.core.model.DashboardConfig
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.MapStyle
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.ThemeMode
import org.opencircle.core.model.UserPreferences
import javax.inject.Inject
import javax.inject.Singleton

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "opencircle_preferences"
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val PROVIDER_MODE = stringPreferencesKey("provider_mode")
        val CUSTOM_BASE_URL = stringPreferencesKey("custom_base_url")
        val ACTIVE_CIRCLE_ID = stringPreferencesKey("active_circle_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLORS = booleanPreferencesKey("dynamic_colors")
        val DISTANCE_UNIT = stringPreferencesKey("distance_unit")
        val MAP_STYLE = stringPreferencesKey("map_style")
        val SYNC_INTERVAL_MINUTES = intPreferencesKey("sync_interval_minutes")
        val FOREGROUND_SYNC_INTERVAL_SEC = intPreferencesKey("foreground_sync_interval_sec")
        val ADAPTIVE_MOTION_TRACKING = booleanPreferencesKey("adaptive_motion_tracking")
        val SMART_REALTIME_WAKE = booleanPreferencesKey("smart_realtime_wake")
        val HISTORY_RETENTION_DAYS = intPreferencesKey("history_retention_days")

        val PLACE_ALERTS = booleanPreferencesKey("place_alerts")
        val LOW_BATTERY_ALERTS = booleanPreferencesKey("low_battery_alerts")
        val LOW_BATTERY_THRESHOLD = intPreferencesKey("low_battery_threshold")
        val SPEED_ALERTS = booleanPreferencesKey("speed_alerts")
        val SPEED_THRESHOLD_KMH = intPreferencesKey("speed_threshold_kmh")

        val DASH_KPI = booleanPreferencesKey("dash_kpi")
        val DASH_MEMBERS = booleanPreferencesKey("dash_members")
        val DASH_ALERTS = booleanPreferencesKey("dash_alerts")
        val DASH_QUICK_ACTIONS = booleanPreferencesKey("dash_quick_actions")

        val DEMO_SIMULATION = booleanPreferencesKey("demo_simulation")
        val PRIVACY_CONSENT = booleanPreferencesKey("privacy_consent_accepted")
        val SHARE_OWN_LOCATION = booleanPreferencesKey("share_own_location")
        val LOCATION_PUBLISH_INTERVAL_SEC = intPreferencesKey("location_publish_interval_sec")
        val INSTALL_DEVICE_ID = stringPreferencesKey("install_device_id")
        val SIGNED_IN_USER_ID = stringPreferencesKey("signed_in_user_id")
        val REGISTERED_DEVICE_MARKER = stringPreferencesKey("registered_device_marker")
        val PERMISSIONS_PROMPTED = booleanPreferencesKey("permissions_prompted")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MILLIS = longPreferencesKey("last_update_check_millis")
        val DISMISSED_UPDATE_VERSION = stringPreferencesKey("dismissed_update_version")
    }

    val preferencesFlow: Flow<UserPreferences> = context.userPreferencesDataStore.data.map { prefs ->
        UserPreferences(
            providerMode = prefs[Keys.PROVIDER_MODE]
                ?.let { runCatching { ProviderMode.valueOf(it) }.getOrNull() }
                ?: ProviderMode.DEMO,
            customBaseUrl = prefs[Keys.CUSTOM_BASE_URL] ?: "",
            activeCircleId = prefs[Keys.ACTIVE_CIRCLE_ID],
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            dynamicColors = prefs[Keys.DYNAMIC_COLORS] ?: true,
            distanceUnit = prefs[Keys.DISTANCE_UNIT]
                ?.let { runCatching { DistanceUnit.valueOf(it) }.getOrNull() }
                ?: DistanceUnit.METRIC,
            mapStyle = prefs[Keys.MAP_STYLE]
                ?.let { runCatching { MapStyle.valueOf(it) }.getOrNull() }
                ?: MapStyle.OSM_AUTO,
            syncIntervalMinutes = (prefs[Keys.SYNC_INTERVAL_MINUTES] ?: 15).coerceIn(15, 120),
            foregroundSyncIntervalSeconds = (prefs[Keys.FOREGROUND_SYNC_INTERVAL_SEC] ?: 15).coerceIn(10, 60),
            adaptiveMotionTracking = prefs[Keys.ADAPTIVE_MOTION_TRACKING] ?: true,
            smartRealTimeWakeEnabled = prefs[Keys.SMART_REALTIME_WAKE] ?: true,
            localHistoryRetentionDays = prefs[Keys.HISTORY_RETENTION_DAYS] ?: 0,
            alertSettings = AlertSettings(
                placeAlertsEnabled = prefs[Keys.PLACE_ALERTS] ?: true,
                lowBatteryEnabled = prefs[Keys.LOW_BATTERY_ALERTS] ?: true,
                lowBatteryThresholdPercent = (prefs[Keys.LOW_BATTERY_THRESHOLD] ?: 20).coerceIn(5, 50),
                speedAlertEnabled = prefs[Keys.SPEED_ALERTS] ?: true,
                speedThresholdKmh = (prefs[Keys.SPEED_THRESHOLD_KMH] ?: 120).coerceIn(60, 200)
            ),
            dashboardConfig = DashboardConfig(
                showKpiRow = prefs[Keys.DASH_KPI] ?: true,
                showMemberHighlights = prefs[Keys.DASH_MEMBERS] ?: true,
                showRecentAlerts = prefs[Keys.DASH_ALERTS] ?: true,
                showQuickActions = prefs[Keys.DASH_QUICK_ACTIONS] ?: true
            ),
            demoSimulationEnabled = prefs[Keys.DEMO_SIMULATION] ?: true,
            privacyConsentAccepted = prefs[Keys.PRIVACY_CONSENT] ?: false,
            shareOwnLocation = prefs[Keys.SHARE_OWN_LOCATION] ?: false,
            locationPublishIntervalSeconds = (prefs[Keys.LOCATION_PUBLISH_INTERVAL_SEC] ?: 60).coerceIn(30, 300),
            permissionsPrompted = prefs[Keys.PERMISSIONS_PROMPTED] ?: false,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true
        )
    }

    suspend fun current(): UserPreferences = preferencesFlow.first()

    suspend fun setProviderMode(mode: ProviderMode, customBaseUrl: String? = null) {
        context.userPreferencesDataStore.edit {
            it[Keys.PROVIDER_MODE] = mode.name
            if (customBaseUrl != null) it[Keys.CUSTOM_BASE_URL] = customBaseUrl.trim()
        }
    }

    suspend fun setActiveCircleId(circleId: String) {
        context.userPreferencesDataStore.edit { it[Keys.ACTIVE_CIRCLE_ID] = circleId }
    }

    suspend fun clearActiveCircleId() {
        context.userPreferencesDataStore.edit { it.remove(Keys.ACTIVE_CIRCLE_ID) }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.userPreferencesDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.DYNAMIC_COLORS] = enabled }
    }

    suspend fun setDistanceUnit(unit: DistanceUnit) {
        context.userPreferencesDataStore.edit { it[Keys.DISTANCE_UNIT] = unit.name }
    }

    suspend fun setMapStyle(style: MapStyle) {
        context.userPreferencesDataStore.edit { it[Keys.MAP_STYLE] = style.name }
    }

    suspend fun setSyncIntervalMinutes(minutes: Int) {
        context.userPreferencesDataStore.edit { it[Keys.SYNC_INTERVAL_MINUTES] = minutes.coerceIn(15, 120) }
    }

    suspend fun setForegroundSyncIntervalSeconds(seconds: Int) {
        context.userPreferencesDataStore.edit { it[Keys.FOREGROUND_SYNC_INTERVAL_SEC] = seconds.coerceIn(10, 60) }
    }

    suspend fun setAdaptiveMotionTracking(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.ADAPTIVE_MOTION_TRACKING] = enabled }
    }

    suspend fun setSmartRealTimeWakeEnabled(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.SMART_REALTIME_WAKE] = enabled }
    }

    suspend fun setHistoryRetentionDays(days: Int) {
        context.userPreferencesDataStore.edit { it[Keys.HISTORY_RETENTION_DAYS] = days.coerceAtLeast(0) }
    }

    suspend fun updateAlertSettings(settings: AlertSettings) {
        context.userPreferencesDataStore.edit {
            it[Keys.PLACE_ALERTS] = settings.placeAlertsEnabled
            it[Keys.LOW_BATTERY_ALERTS] = settings.lowBatteryEnabled
            it[Keys.LOW_BATTERY_THRESHOLD] = settings.lowBatteryThresholdPercent.coerceIn(5, 50)
            it[Keys.SPEED_ALERTS] = settings.speedAlertEnabled
            it[Keys.SPEED_THRESHOLD_KMH] = settings.speedThresholdKmh.coerceIn(60, 200)
        }
    }

    suspend fun updateDashboardConfig(config: DashboardConfig) {
        context.userPreferencesDataStore.edit {
            it[Keys.DASH_KPI] = config.showKpiRow
            it[Keys.DASH_MEMBERS] = config.showMemberHighlights
            it[Keys.DASH_ALERTS] = config.showRecentAlerts
            it[Keys.DASH_QUICK_ACTIONS] = config.showQuickActions
        }
    }

    suspend fun setDemoSimulationEnabled(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.DEMO_SIMULATION] = enabled }
    }

    suspend fun setPrivacyConsentAccepted(accepted: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.PRIVACY_CONSENT] = accepted }
    }

    suspend fun setShareOwnLocation(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.SHARE_OWN_LOCATION] = enabled }
    }

    suspend fun setLocationPublishIntervalSeconds(seconds: Int) {
        context.userPreferencesDataStore.edit {
            it[Keys.LOCATION_PUBLISH_INTERVAL_SEC] = seconds.coerceIn(30, 300)
        }
    }

    suspend fun getOrCreateDeviceId(): String {
        val existing = context.userPreferencesDataStore.data.first()[Keys.INSTALL_DEVICE_ID]
        if (!existing.isNullOrBlank()) return existing
        var generated = ""
        context.userPreferencesDataStore.edit { prefs ->
            val current = prefs[Keys.INSTALL_DEVICE_ID]
            if (!current.isNullOrBlank()) {
                generated = current
            } else {
                generated = java.util.UUID.randomUUID().toString()
                prefs[Keys.INSTALL_DEVICE_ID] = generated
            }
        }
        return generated
    }

    suspend fun getSignedInUserId(): String? =
        context.userPreferencesDataStore.data.first()[Keys.SIGNED_IN_USER_ID]?.takeIf { it.isNotBlank() }

    suspend fun setSignedInUserId(userId: String) {
        context.userPreferencesDataStore.edit { it[Keys.SIGNED_IN_USER_ID] = userId.trim() }
    }

    suspend fun clearSignedInUserId() {
        context.userPreferencesDataStore.edit { it.remove(Keys.SIGNED_IN_USER_ID) }
    }

    suspend fun getRegisteredDeviceMarker(): String? =
        context.userPreferencesDataStore.data.first()[Keys.REGISTERED_DEVICE_MARKER]?.takeIf { it.isNotBlank() }

    suspend fun setRegisteredDeviceMarker(marker: String) {
        context.userPreferencesDataStore.edit { it[Keys.REGISTERED_DEVICE_MARKER] = marker.trim() }
    }

    suspend fun clearRegisteredDeviceMarker() {
        context.userPreferencesDataStore.edit { it.remove(Keys.REGISTERED_DEVICE_MARKER) }
    }

    suspend fun setPermissionsPrompted(prompted: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.PERMISSIONS_PROMPTED] = prompted }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.userPreferencesDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun getLastUpdateCheckMillis(): Long =
        context.userPreferencesDataStore.data.first()[Keys.LAST_UPDATE_CHECK_MILLIS] ?: 0L

    suspend fun setLastUpdateCheckMillis(millis: Long) {
        context.userPreferencesDataStore.edit { it[Keys.LAST_UPDATE_CHECK_MILLIS] = millis }
    }

    suspend fun getDismissedUpdateVersion(): String? =
        context.userPreferencesDataStore.data.first()[Keys.DISMISSED_UPDATE_VERSION]?.takeIf { it.isNotBlank() }

    suspend fun setDismissedUpdateVersion(tagName: String) {
        context.userPreferencesDataStore.edit { it[Keys.DISMISSED_UPDATE_VERSION] = tagName.trim() }
    }

    suspend fun clearDismissedUpdateVersion() {
        context.userPreferencesDataStore.edit { it.remove(Keys.DISMISSED_UPDATE_VERSION) }
    }
}
