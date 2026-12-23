package org.opencircle.android

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencircle.location.sharing.BackgroundReadinessHelper
import org.opencircle.location.sharing.LocationSharingService
import org.opencircle.location.sync.CircleSyncWorker
import org.opencircle.notifications.NotificationChannels
import org.opencircle.storage.prefs.UserPreferencesRepository
import org.osmdroid.config.Configuration as OsmConfiguration
import javax.inject.Inject

@HiltAndroidApp
class OpenCircleApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var preferencesRepository: UserPreferencesRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        val osmConfig = OsmConfiguration.getInstance()
        osmConfig.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        osmConfig.userAgentValue = "OpenCircle-Android/0.1.3 ($packageName)"
        osmConfig.osmdroidTileCache = cacheDir.resolve("osmdroid")
        NotificationChannels.ensureCreated(this)

        appScope.launch {
            val prefs = preferencesRepository.current()
            CircleSyncWorker.schedule(this@OpenCircleApp, prefs.syncIntervalMinutes)
            if (prefs.shareOwnLocation && BackgroundReadinessHelper.check(this@OpenCircleApp).hasForegroundLocation) {
                runCatching { LocationSharingService.start(this@OpenCircleApp) }
            }
        }
    }
}
