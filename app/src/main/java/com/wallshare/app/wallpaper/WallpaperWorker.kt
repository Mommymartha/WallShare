package com.wallshare.app.wallpaper

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.wallshare.app.R
import com.wallshare.app.WallShareApplication
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "WallpaperWorker"
private const val WORKER_CHANNEL_ID = "wallshare_worker"
private const val WORKER_NOTIFICATION_ID = 10
private const val RESULT_CHANNEL_ID = "wallshare_result"
private const val RESULT_NOTIFICATION_ID = 11

/**
 * Downloads and applies a wallpaper for the currently signed-in user.
 *
 * The FCM payload that triggers this worker is treated as a hint only - it
 * supplies a request id, nothing more. This worker re-fetches the actual row
 * from Supabase and verifies that it belongs to the current user and is
 * either PENDING or PROCESSING.
 */
class WallpaperWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    /**
     * Required for setExpedited() on Android < 12 (API 31). On those
     * versions WorkManager promotes the worker to a short-lived foreground
     * service so it can run immediately. On Android 12+ the OS handles
     * expedited jobs natively and this method is not called, but it must
     * still be implemented or setExpedited() throws at enqueue time.
     *
     * On API 29+ (Android 10), ForegroundInfo MUST include a foreground
     * service type matching what's declared in the manifest, or Android 14+
     * throws MissingForegroundServiceTypeException. We use DATA_SYNC since
     * this worker downloads an image and applies it.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        createWorkerChannel()
        val notification = NotificationCompat.Builder(applicationContext, WORKER_CHANNEL_ID)
            .setContentTitle("WallShare")
            .setContentText("Applying wallpaper…")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(
                WORKER_NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(WORKER_NOTIFICATION_ID, notification)
        }
    }

    private fun createWorkerChannel() {
        val channel = NotificationChannel(
            WORKER_CHANNEL_ID,
            "WallShare Background Tasks",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows when WallShare is applying a wallpaper"
            setShowBadge(false)
        }
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    /**
     * Creates the notification channel used for the "wallpaper applied"
     * result notification. Separate from the worker channel so users can
     * control visibility independently.
     */
    private fun createResultChannel() {
        val channel = NotificationChannel(
            RESULT_CHANNEL_ID,
            "Wallpaper Applied",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifies when a new wallpaper has been applied"
        }
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    override suspend fun doWork(): Result {
        // Promote to foreground immediately on older Android versions
        try {
            setForeground(getForegroundInfo())
        } catch (e: Exception) {
            Log.w(TAG, "Could not promote to foreground", e)
        }

        val requestId = inputData.getString(KEY_REQUEST_ID)
        if (requestId == null) {
            Log.e(TAG, "No request id in input data - cannot proceed")
            return Result.failure()
        }

        return executeWallpaperRequest(applicationContext, requestId)
    }

    companion object {
        const val KEY_REQUEST_ID = "request_id"
        private const val PREFS_NOTIFICATIONS = "wallshare_notifications"
        private const val KEY_SHOWN_REQUEST_PREFIX = "notif_shown_"
        private const val TOKEN_EXPIRY_BUFFER_MS = 90_000L

        private val authMutex = Mutex()
        private val executionMutex = Mutex()
        private val backgroundPruneScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Ensures the Supabase auth session is initialized from disk and refreshed only when
         * missing or near expiry, preventing unnecessary refresh-token network collisions.
         * Returns the authenticated user ID, or null if no persisted session exists.
         */
        suspend fun ensureAuthenticatedSession(
            supabase: SupabaseClient,
            forceRefresh: Boolean = false
        ): String? {
            val auth = supabase.auth
            if (auth.currentSessionOrNull() == null) {
                try {
                    kotlinx.coroutines.withTimeout(2_000L) {
                        auth.awaitInitialization()
                    }
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    Log.w(TAG, "auth.awaitInitialization() timed out — restoring session from storage")
                }
            }

            return authMutex.withLock {
                var currentSession = auth.currentSessionOrNull()
                if (currentSession == null) {
                    // Fallback to direct loadFromStorage / SessionManager when Auth is stuck in
                    // Initializing or RefreshFailure while the device was backgrounded/dozing.
                    try {
                        auth.loadFromStorage(false)
                        currentSession = auth.currentSessionOrNull()
                    } catch (e: Exception) {
                        Log.w(TAG, "loadFromStorage fallback failed", e)
                    }

                    if (currentSession == null) {
                        val savedSession = try {
                            auth.sessionManager.loadSession()
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to read persisted session from SessionManager", e)
                            null
                        }
                        if (savedSession != null) {
                            val savedExpiresAtMs = savedSession.expiresAt.toEpochMilliseconds()
                            val savedNeedsRefresh = forceRefresh ||
                                savedExpiresAtMs <= (System.currentTimeMillis() + TOKEN_EXPIRY_BUFFER_MS)
                            try {
                                if (!savedNeedsRefresh) {
                                    auth.importSession(savedSession, false)
                                    currentSession = auth.currentSessionOrNull() ?: savedSession
                                    Log.i(TAG, "Restored persisted Supabase session locally for ${currentSession.user?.id}")
                                } else {
                                    val refreshed = kotlinx.coroutines.withTimeout(15_000L) {
                                        auth.refreshSession(savedSession.refreshToken)
                                    }
                                    auth.importSession(refreshed, false)
                                    currentSession = auth.currentSessionOrNull() ?: refreshed
                                    Log.i(TAG, "Refreshed & imported Supabase session from saved refresh token")
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Direct session restore/refresh failed", e)
                            }
                        }
                    }
                }

                val session = currentSession ?: return@withLock null
                val expiresAtMs = session.expiresAt.toEpochMilliseconds()
                val isExpiringSoon = expiresAtMs <= (System.currentTimeMillis() + TOKEN_EXPIRY_BUFFER_MS)
                val shouldRefresh = forceRefresh ||
                    auth.currentUserOrNull() == null ||
                    isExpiringSoon

                if (shouldRefresh) {
                    try {
                        kotlinx.coroutines.withTimeout(15_000L) {
                            auth.refreshCurrentSession()
                        }
                    } catch (e: Exception) {
                        val refreshed = kotlinx.coroutines.withTimeout(15_000L) {
                            auth.refreshSession(session.refreshToken)
                        }
                        auth.importSession(refreshed, false)
                    }
                }
                auth.currentUserOrNull()?.id
                    ?: auth.currentSessionOrNull()?.user?.id
                    ?: session.user?.id
            }
        }

        fun hasNotificationBeenShown(context: Context, requestId: String): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NOTIFICATIONS, Context.MODE_PRIVATE)
            return prefs.getBoolean("$KEY_SHOWN_REQUEST_PREFIX$requestId", false)
        }

        fun markNotificationShown(context: Context, requestId: String) {
            val prefs = context.getSharedPreferences(PREFS_NOTIFICATIONS, Context.MODE_PRIVATE)
            prefs.edit().putBoolean("$KEY_SHOWN_REQUEST_PREFIX$requestId", true).apply()
        }

        private fun createResultChannel(context: Context) {
            val channel = NotificationChannel(
                RESULT_CHANNEL_ID,
                "Wallpaper Applied",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifies when a new wallpaper has been applied"
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        /**
         * Core wallpaper execution routine. Can be invoked directly from background services
         * (like WallShareMessagingService on FCM push) or from WorkManager (WallpaperWorker).
         */
        suspend fun executeWallpaperRequest(applicationContext: Context, requestId: String): Result =
            executionMutex.withLock {
                val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE)
                    as android.os.PowerManager
                val execWakeLock = powerManager.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "WallShare::WallpaperExecution"
                )
                execWakeLock.acquire(60_000L)
                try {
                    val container = (applicationContext as WallShareApplication).container
                    val wallpaperRepository = container.wallpaperRepository

                    // ── Robust auth initialization for cold wakeups ──
                    val currentUserId = try {
                        ensureAuthenticatedSession(container.supabase)
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        Log.w(TAG, "Auth initialization/refresh timed out for request $requestId - retrying")
                        return@withLock Result.retry()
                    } catch (e: Exception) {
                        Log.e(TAG, "Token refresh failed for request $requestId", e)
                        return@withLock Result.retry()
                    }

                    if (currentUserId == null) {
                        Log.e(TAG, "No persisted session found for request $requestId")
                        return@withLock Result.failure()
                    }

                    val request = try {
                        kotlinx.coroutines.withTimeout(15_000L) {
                            wallpaperRepository.fetchActiveRequest(requestId, currentUserId)
                        }
                    } catch (firstError: Exception) {
                        Log.w(TAG, "fetchActiveRequest failed for $requestId — refreshing token & retrying once", firstError)
                        try {
                            val refreshedUserId = ensureAuthenticatedSession(container.supabase, forceRefresh = true)
                                ?: return@withLock Result.failure()
                            kotlinx.coroutines.withTimeout(15_000L) {
                                wallpaperRepository.fetchActiveRequest(requestId, refreshedUserId)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to fetch wallpaper request $requestId", e)
                            return@withLock Result.retry()
                        }
                    }

                    if (request == null) {
                        Log.d(TAG, "Request $requestId is no longer active for this user - skipping")
                        return@withLock Result.success()
                    }

        // Look up who sent this wallpaper so we can display their username in notifications
        val senderProfile = try {
            wallpaperRepository.fetchSenderProfile(request.sender_id)
        } catch (e: Exception) {
            Log.w(TAG, "Could not fetch sender profile for ${request.sender_id}", e)
            null
        }

        val senderHandle = senderProfile?.username?.let { "@$it" }
        val senderDisplayName = senderProfile?.display_name?.takeIf { it.isNotBlank() }
        val senderLabel = when {
            senderDisplayName != null && senderHandle != null -> "$senderDisplayName ($senderHandle)"
            senderHandle != null -> senderHandle
            senderDisplayName != null -> senderDisplayName
            else -> "A friend"
        }

        // 1. Check user preferences for auto-apply on Home and Lock screens
        val settings = container.wallpaperPreferences.getSettings()
        val allowHome = settings.autoApplyHome
        val allowLock = settings.autoApplyLock

        // Determine which screen(s) are allowed to be updated
        val which: Int? = when (request.target) {
            "HOME" -> if (allowHome) WallpaperManager.FLAG_SYSTEM else null
            "LOCK" -> if (allowLock) WallpaperManager.FLAG_LOCK else null
            "BOTH" -> when {
                allowHome && allowLock -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                allowHome -> WallpaperManager.FLAG_SYSTEM
                allowLock -> WallpaperManager.FLAG_LOCK
                else -> null
            }
            else -> null
        }

        if (which == null) {
            Log.d(TAG, "Wallpaper update for request $requestId skipped: blocked by user settings (target=${request.target}, home=$allowHome, lock=$allowLock)")

            // 1. Claim the request so status transition adheres to DB trigger (PENDING -> PROCESSING -> COMPLETED)
            if (request.status == "PENDING") {
                val processingResult = wallpaperRepository.updateStatus(requestId, "PROCESSING")
                if (processingResult.isFailure) {
                    Log.w(TAG, "Could not mark skipped request $requestId as PROCESSING - retrying")
                    return@withLock Result.retry()
                }
            }

            val completedResult = wallpaperRepository.updateStatus(requestId, "COMPLETED")
            if (completedResult.isFailure) {
                Log.w(TAG, "Could not mark skipped request $requestId as COMPLETED - retrying")
                return@withLock Result.retry()
            }

            // 2. Download and cache in local storage so it is available in History and Catch-up
            val targetEnum = when (request.target) {
                "HOME" -> WallpaperTarget.HOME
                "LOCK" -> WallpaperTarget.LOCK
                else -> WallpaperTarget.BOTH
            }
            try {
                val imageBytes = wallpaperRepository.downloadImage(request.image_path)
                val cachedFile = WallpaperStorageHelper.saveToLocalCache(applicationContext, requestId, imageBytes)
                if (cachedFile != null) {
                    container.wallpaperPreferences.recordReceivedWallpaper(
                        target = targetEnum,
                        requestId = requestId,
                        localPath = cachedFile.absolutePath
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not pre-cache skipped wallpaper image (non-fatal)", e)
            }

            // 3. Prune old wallpapers beyond the history limit
            try {
                wallpaperRepository.pruneOldWallpapers(currentUserId, keepCount = WallpaperRepository.MAX_HISTORY_WALLPAPERS)
            } catch (e: Exception) {
                Log.w(TAG, "Storage prune non-fatal error for $requestId", e)
            }

            // 4. Post user-visible notification EXACTLY ONCE
            if (!hasNotificationBeenShown(applicationContext, requestId)) {
                try {
                    createResultChannel(applicationContext)
                    val targetLabel = when (request.target) {
                        "HOME" -> "home screen"
                        "LOCK" -> "lock screen"
                        "BOTH" -> "home & lock screens"
                        else -> "wallpaper"
                    }
                    val skippedTitle = if (senderHandle != null) {
                        "Wallpaper from $senderHandle (Paused)"
                    } else {
                        "Wallpaper received (Paused)"
                    }

                    val launchIntent = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)?.apply {
                        flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    val contentPendingIntent = launchIntent?.let {
                        android.app.PendingIntent.getActivity(
                            applicationContext,
                            requestId.hashCode(),
                            it,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                        )
                    }

                    val skippedNotification = NotificationCompat.Builder(applicationContext, RESULT_CHANNEL_ID)
                        .setContentTitle(skippedTitle)
                        .setContentText("$senderLabel sent you a wallpaper, but auto-apply for $targetLabel is turned off in your settings.")
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setAutoCancel(true)
                        .setContentIntent(contentPendingIntent)
                        .build()
                    applicationContext.getSystemService(NotificationManager::class.java)
                        .notify(requestId.hashCode(), skippedNotification)
                    markNotificationShown(applicationContext, requestId)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not post skipped notification", e)
                }
            } else {
                Log.d(TAG, "Skipped notification already shown for request $requestId - suppressing duplicate")
            }

            return@withLock Result.success()
        }

        // 2. Claim the request if it's new
        if (request.status == "PENDING") {
            val processingResult = wallpaperRepository.updateStatus(requestId, "PROCESSING")
            if (processingResult.isFailure) {
                Log.w(TAG, "Could not mark request $requestId as PROCESSING - retrying")
                return@withLock Result.retry()
            }
        } else if (request.status != "PROCESSING") {
            return@withLock Result.success() // Defensive check
        }

        // 3. Download with retry logic and timeout so sleeping sockets cannot stall executionMutex
        val imageBytes = try {
            kotlinx.coroutines.withTimeout(30_000L) {
                wallpaperRepository.downloadImage(request.image_path)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to download image for request $requestId - retrying", e)
            return@withLock Result.retry()
        }

        // Cache image locally so it is immediately accessible in Wallpaper History
        val localCachedFile = WallpaperStorageHelper.saveToLocalCache(applicationContext, requestId, imageBytes)
        val targetEnum = when (request.target) {
            "HOME" -> WallpaperTarget.HOME
            "LOCK" -> WallpaperTarget.LOCK
            else -> WallpaperTarget.BOTH
        }
        if (localCachedFile != null) {
            container.wallpaperPreferences.recordReceivedWallpaper(
                target = targetEnum,
                requestId = requestId,
                localPath = localCachedFile.absolutePath
            )
        }

        // 4. Decode image (Terminal failure if corrupt)
        val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
        if (bitmap == null) {
            Log.e(TAG, "Could not decode downloaded image for request $requestId")
            wallpaperRepository.updateStatus(requestId, "FAILED")
            return@withLock Result.failure()
        }

        // Pre-stage and apply exclusively against WallpaperLockService so an active
        // enforcer revert can never race and overwrite the new WallShare wallpaper.
        val applyFailureResult: Result? = com.wallshare.app.wallpaper.lock.WallpaperLockService.runWithIncomingWallpaperLock {
            if (localCachedFile != null) {
                com.wallshare.app.wallpaper.lock.WallpaperLockService.prepareForIncomingWallpaper(
                    applicationContext,
                    localCachedFile.absolutePath,
                    which
                )
            } else {
                com.wallshare.app.wallpaper.lock.WallpaperLockService.prepareForIncomingWallpaperBitmap(
                    applicationContext,
                    bitmap,
                    which
                )
            }

            // 5. Apply Wallpaper
            // Some devices/OEMs silently drop setBitmap() when the screen is off
            // or the process is in the background. Acquiring a partial wake lock
            // for the duration of the call ensures the CPU stays awake long enough
            // for the wallpaper to actually be written to disk by the OS.
            val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE)
                as android.os.PowerManager
            val wakeLock = powerManager.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "WallShare::WallpaperApply"
            )

            try {
                wakeLock.acquire(30_000L) // 30 second timeout safety net

                val wallpaperManager = WallpaperManager.getInstance(applicationContext)

                // Retry up to 3 times with a short delay — some devices need a
                // moment after a cold wake before the wallpaper service is ready.
                var applied = false
                for (attempt in 1..3) {
                    try {
                        wallpaperManager.setBitmap(bitmap, null, true, which)
                        applied = true
                        break
                    } catch (e: Exception) {
                        Log.w(TAG, "setBitmap attempt $attempt failed for request $requestId", e)
                        if (attempt < 3) kotlinx.coroutines.delay(1000L * attempt)
                    }
                }

                if (!applied) {
                    Log.e(TAG, "All setBitmap attempts failed for request $requestId")
                    wallpaperRepository.updateStatus(requestId, "FAILED")
                    return@runWithIncomingWallpaperLock Result.failure()
                }

                // Sync with Forced Wallpaper Lock service so our own update is preserved & debounced
                com.wallshare.app.wallpaper.lock.WallpaperLockService.notifySelfWallpaperApplied(
                    applicationContext,
                    localCachedFile?.absolutePath,
                    which
                )

                // Mark wallpaper applied for target screen(s)
                container.wallpaperPreferences.recordAppliedWallpaper(
                    target = targetEnum,
                    requestId = requestId
                )
                null
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
        if (applyFailureResult != null) {
            return@withLock applyFailureResult
        }

        // 6. Final Status Update
        val completedResult = wallpaperRepository.updateStatus(requestId, "COMPLETED")
        if (completedResult.isFailure) {
            Log.w(TAG, "Wallpaper applied but failed to mark request as COMPLETED - retrying")
            return@withLock Result.retry()
        }

        // 7. Post user-visible notification confirming the wallpaper was applied (EXACTLY ONCE)
        if (!hasNotificationBeenShown(applicationContext, requestId)) {
            try {
                createResultChannel(applicationContext)
                val targetLabel = when {
                    request.target == "BOTH" && !allowLock -> "home screen (lock screen paused)"
                    request.target == "BOTH" && !allowHome -> "lock screen (home screen paused)"
                    which == (WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK) -> "home & lock screens"
                    which == WallpaperManager.FLAG_SYSTEM -> "home screen"
                    which == WallpaperManager.FLAG_LOCK -> "lock screen"
                    else -> "wallpaper"
                }
                val title = if (senderHandle != null) {
                    "New wallpaper from $senderHandle! \uD83C\uDF1F"
                } else {
                    "New wallpaper applied! \uD83C\uDF1F"
                }
                val contentText = "$senderLabel just updated your $targetLabel."

                val launchIntent = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)?.apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val contentPendingIntent = launchIntent?.let {
                    android.app.PendingIntent.getActivity(
                        applicationContext,
                        requestId.hashCode(),
                        it,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                    )
                }

                val resultNotification = NotificationCompat.Builder(applicationContext, RESULT_CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(contentText)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setAutoCancel(true)
                    .setContentIntent(contentPendingIntent)
                    .build()
                applicationContext.getSystemService(NotificationManager::class.java)
                    .notify(requestId.hashCode(), resultNotification)
                markNotificationShown(applicationContext, requestId)
            } catch (e: Exception) {
                // Non-fatal: the wallpaper was applied, this is just a courtesy notification
                Log.w(TAG, "Could not post result notification", e)
            }
        } else {
            Log.d(TAG, "Result notification already shown for request $requestId - suppressing duplicate")
        }

        // 8. Prune old wallpapers in the background after notification/apply completes
        // so slow cleanup never holds executionMutex or delays notification delivery.
        backgroundPruneScope.launch {
            try {
                wallpaperRepository.pruneOldWallpapers(
                    currentUserId,
                    keepCount = WallpaperRepository.MAX_HISTORY_WALLPAPERS
                )
            } catch (e: Exception) {
                Log.w(TAG, "Background pruning old wallpapers failed (non-fatal)", e)
            }
        }

        Log.d(TAG, "Wallpaper request $requestId completed successfully")
        return@withLock Result.success()
                } finally {
                    if (execWakeLock.isHeld) {
                        execWakeLock.release()
                    }
                }
            }
    }
}