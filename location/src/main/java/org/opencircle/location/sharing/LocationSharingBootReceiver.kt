package org.opencircle.location.sharing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject

/**
 * Automatically resumes the foreground location sharing service after device reboot
 * or app update if the user opted into live sharing and granted background permission.
 */
@AndroidEntryPoint
class LocationSharingBootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var preferencesRepository: UserPreferencesRepository

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = preferencesRepository.current()
                val readiness = BackgroundReadinessHelper.check(context)
                if (prefs.shareOwnLocation && readiness.hasBackgroundLocation) {
                    runCatching { LocationSharingService.start(context) }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
