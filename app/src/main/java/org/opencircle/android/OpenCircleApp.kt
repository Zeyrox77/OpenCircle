package org.opencircle.android

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.opencircle.location.sharing.BackgroundReadinessHelper
import org.opencircle.location.sharing.LocationSharingService
import org.opencircle.location.sync.CircleSyncWorker
import org.opencircle.network.update.AppUpdateManager
import org.opencircle.notifications.NotificationChannels
import org.opencircle.storage.prefs.UserPreferencesRepository
import org.osmdroid.config.Configuration as OsmConfiguration
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class OpenCircleApp : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var preferencesRepository: UserPreferencesRepository

    @Inject
    lateinit var updateManager: AppUpdateManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(): ImageLoader {
        // Dedicated image client with an OSM-compliant User-Agent and NO Accept: application/json header
        val imageHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "OpenCircle-Android/0.1.7 (+https://opencircle.org)")
                    .build()
                chain.proceed(req)
            }
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_cache"))
                    .maxSizeBytes(50L * 1024 * 1024)
                    .build()
            }
            .crossfade(false)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        val osmConfig = OsmConfiguration.getInstance()
        osmConfig.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        osmConfig.userAgentValue = "OpenCircle-Android/0.1.7 ($packageName)"
        osmConfig.osmdroidTileCache = cacheDir.resolve("osmdroid")
        NotificationChannels.ensureCreated(this)

        appScope.launch {
            updateManager.cleanupCachedApks()
            val prefs = preferencesRepository.current()
            CircleSyncWorker.schedule(this@OpenCircleApp, prefs.syncIntervalMinutes)
            if (prefs.shareOwnLocation && BackgroundReadinessHelper.check(this@OpenCircleApp).hasForegroundLocation) {
                runCatching { LocationSharingService.start(this@OpenCircleApp) }
            }
        }
    }
}
