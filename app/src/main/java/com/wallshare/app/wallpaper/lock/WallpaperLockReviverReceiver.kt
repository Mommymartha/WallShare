package com.wallshare.app.wallpaper.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.wallshare.app.wallpaper.WallpaperPollWorker

private const val TAG = "WallpaperLockReviver"

/**
 * Watchdog / Reviver Receiver: Ensures WallpaperLockService is immediately restarted
 * if it was terminated, swiped, or if the user unlocks their device while lock is active.
 */
class WallpaperLockReviverReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_REVIVE_LOCK = "com.wallshare.app.REVIVE_WALLPAPER_LOCK"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.d(TAG, "Reviver received broadcast action: $action")

        try {
            val vault = WallpaperLockVault.getInstance(context)
            if (vault.isLockActive()) {
                if (WallpaperLockService.isSelfUpdateActive()) {
                    Log.d(TAG, "Self-update active, ignoring reviver trigger")
                    return
                }
                Log.i(TAG, "Lock is active — ensuring WallpaperLockService is running")
                val started = WallpaperLockService.start(context)
                if (!started) {
                    // Android 12+ blocked background FGS start — enqueue expedited poll fallback
                    val fallbackWork = OneTimeWorkRequestBuilder<WallpaperPollWorker>()
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build()
                        )
                        .build()
                    WorkManager.getInstance(context).enqueueUniqueWork(
                        "wallshare-reviver-poll",
                        ExistingWorkPolicy.REPLACE,
                        fallbackWork
                    )
                }
            } else {
                Log.d(TAG, "Lock is not active, ignoring reviver trigger")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in WallpaperLockReviverReceiver", e)
        }
    }
}
