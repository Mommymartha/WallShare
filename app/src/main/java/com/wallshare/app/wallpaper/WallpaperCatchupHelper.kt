package com.wallshare.app.wallpaper

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.wallshare.app.WallShareApplication
import com.wallshare.app.wallpaper.lock.WallpaperLockService
import com.wallshare.app.wallpaper.lock.WallpaperLockVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val TAG = "WallpaperCatchupHelper"

/**
 * Handles catching up on the latest received wallpapers when auto-apply is re-enabled.
 * Ensures both the last lockscreen and homescreen wallpapers get set on their respective screens.
 */
object WallpaperCatchupHelper {

    suspend fun catchUpWallpapers(
        context: Context,
        targetScreen: WallpaperTarget? = null
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? WallShareApplication ?: return@withContext
        val container = app.container
        val prefs = container.wallpaperPreferences
        val settings = prefs.getSettings()

        val checkHome = (targetScreen == null || targetScreen == WallpaperTarget.HOME || targetScreen == WallpaperTarget.BOTH) && settings.autoApplyHome
        val checkLock = (targetScreen == null || targetScreen == WallpaperTarget.LOCK || targetScreen == WallpaperTarget.BOTH) && settings.autoApplyLock

        if (!checkHome && !checkLock) return@withContext

        // 1. Catch up HOME screen
        if (checkHome && prefs.hasUnappliedHomeWallpaper()) {
            val reqId = prefs.getLatestReceivedHomeRequestId()
            var file = prefs.getLatestReceivedHomeWallpaperPath()?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (file == null && reqId != null) {
                file = WallpaperStorageHelper.getLocalWallpaperFile(context, reqId).takeIf { it.exists() && it.length() > 0L }
            }

            if (file != null) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                if (bitmap != null) {
                    val applied = WallpaperStorageHelper.applyWallpaper(context, bitmap, WallpaperTarget.HOME)
                    if (applied && reqId != null) {
                        prefs.recordAppliedWallpaper(WallpaperTarget.HOME, reqId)
                        Log.i(TAG, "Successfully applied latest caught-up HOME wallpaper ($reqId)")
                    }
                }
            }
        }

        // 2. Catch up LOCK screen
        if (checkLock && prefs.hasUnappliedLockWallpaper()) {
            val reqId = prefs.getLatestReceivedLockRequestId()
            var file = prefs.getLatestReceivedLockWallpaperPath()?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (file == null && reqId != null) {
                file = WallpaperStorageHelper.getLocalWallpaperFile(context, reqId).takeIf { it.exists() && it.length() > 0L }
            }

            if (file != null) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                if (bitmap != null) {
                    val applied = WallpaperStorageHelper.applyWallpaper(context, bitmap, WallpaperTarget.LOCK)
                    if (applied && reqId != null) {
                        prefs.recordAppliedWallpaper(WallpaperTarget.LOCK, reqId)
                        Log.i(TAG, "Successfully applied latest caught-up LOCK wallpaper ($reqId)")
                    }
                }
            }
        }

        // 3. Fallback: Check Wallpaper History from repository if local tracking had no recorded entry
        val homeStillNeeded = checkHome && prefs.getLatestAppliedHomeId() == null
        val lockStillNeeded = checkLock && prefs.getLatestAppliedLockId() == null

        if (homeStillNeeded || lockStillNeeded) {
            try {
                val history = container.wallpaperRepository.getWallpaperHistory(context, limit = 16)
                if (history.isNotEmpty()) {
                    if (homeStillNeeded) {
                        val latestHome = history.firstOrNull { it.target == "HOME" || it.target == "BOTH" }
                        if (latestHome != null && latestHome.id != prefs.getLatestAppliedHomeId()) {
                            val cachedFile = container.wallpaperRepository.downloadAndCacheWallpaper(context, latestHome.id, latestHome.imagePath)
                            if (cachedFile != null && cachedFile.exists() && cachedFile.length() > 0L) {
                                val bitmap = BitmapFactory.decodeFile(cachedFile.absolutePath)
                                if (bitmap != null && WallpaperStorageHelper.applyWallpaper(context, bitmap, WallpaperTarget.HOME)) {
                                    prefs.recordAppliedWallpaper(WallpaperTarget.HOME, latestHome.id)
                                    Log.i(TAG, "Applied latest HOME wallpaper from history fallback: ${latestHome.id}")
                                }
                            }
                        }
                    }

                    if (lockStillNeeded) {
                        val latestLock = history.firstOrNull { it.target == "LOCK" || it.target == "BOTH" }
                        if (latestLock != null && latestLock.id != prefs.getLatestAppliedLockId()) {
                            val cachedFile = container.wallpaperRepository.downloadAndCacheWallpaper(context, latestLock.id, latestLock.imagePath)
                            if (cachedFile != null && cachedFile.exists() && cachedFile.length() > 0L) {
                                val bitmap = BitmapFactory.decodeFile(cachedFile.absolutePath)
                                if (bitmap != null && WallpaperStorageHelper.applyWallpaper(context, bitmap, WallpaperTarget.LOCK)) {
                                    prefs.recordAppliedWallpaper(WallpaperTarget.LOCK, latestLock.id)
                                    Log.i(TAG, "Applied latest LOCK wallpaper from history fallback: ${latestLock.id}")
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "History fallback catch-up encountered non-fatal error", e)
            }
        }
    }

    /**
     * Immediately fetches/resolves the latest wallpapers sent by friends (Home & Lock)
     * and applies + locks them onto the device when Forced Wallpaper Lock is activated.
     */
    suspend fun applyLatestFriendWallpapersForLock(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? WallShareApplication ?: return@withContext
        val container = app.container
        val prefs = container.wallpaperPreferences
        val vault = WallpaperLockVault.getInstance(context)

        // 1. Apply any pending friend wallpaper requests first
        try {
            val pending = withTimeoutOrNull(8_000L) {
                container.wallpaperRepository.getPendingRequests()
            }.orEmpty()
            for (request in pending) {
                WallpaperWorker.executeWallpaperRequest(context.applicationContext, request.id)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Pending request check on lock activation failed (non-fatal)", e)
        }

        // 2. Resolve latest friend-sent Home & Lock wallpaper files (preferring remote history, falling back to local prefs/cache)
        var homeReqId: String? = prefs.getLatestReceivedHomeRequestId()
        var homeFile: File? = resolveLocalWallpaperFile(context, prefs.getLatestReceivedHomeWallpaperPath(), homeReqId)

        var lockReqId: String? = prefs.getLatestReceivedLockRequestId()
        var lockFile: File? = resolveLocalWallpaperFile(context, prefs.getLatestReceivedLockWallpaperPath(), lockReqId)

        try {
            val history = withTimeoutOrNull(8_000L) {
                container.wallpaperRepository.getWallpaperHistory(context, limit = 16)
            }.orEmpty()

            if (history.isNotEmpty()) {
                val latestHome = history.firstOrNull { it.target == "HOME" || it.target == "BOTH" }
                if (latestHome != null) {
                    val downloaded = container.wallpaperRepository.downloadAndCacheWallpaper(
                        context,
                        latestHome.id,
                        latestHome.imagePath
                    )
                    if (downloaded != null && downloaded.exists() && downloaded.length() > 0L) {
                        homeReqId = latestHome.id
                        homeFile = downloaded
                        prefs.recordReceivedWallpaper(WallpaperTarget.HOME, latestHome.id, downloaded.absolutePath)
                    }
                }

                val latestLock = history.firstOrNull { it.target == "LOCK" || it.target == "BOTH" }
                if (latestLock != null) {
                    val downloaded = container.wallpaperRepository.downloadAndCacheWallpaper(
                        context,
                        latestLock.id,
                        latestLock.imagePath
                    )
                    if (downloaded != null && downloaded.exists() && downloaded.length() > 0L) {
                        lockReqId = latestLock.id
                        lockFile = downloaded
                        prefs.recordReceivedWallpaper(WallpaperTarget.LOCK, latestLock.id, downloaded.absolutePath)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "History fetch on lock activation failed — using local cache", e)
        }

        // Last-resort local cache fallback if preferences were empty
        if (homeFile == null && lockFile == null) {
            val wallpapersDir = File(context.applicationContext.filesDir, "wallpapers")
            val latestCached = wallpapersDir.listFiles()
                ?.filter { it.isFile && it.length() > 0L }
                ?.maxByOrNull { it.lastModified() }
            if (latestCached != null) {
                homeFile = latestCached
                lockFile = latestCached
            }
        }

        if (homeFile == null && lockFile == null) {
            // User has never received any wallpaper from friends yet — lock current screen wallpapers
            vault.ensureLockedWallpapersReady(forceRecaptureLive = true)
            Log.i(TAG, "No friend wallpapers found on lock activation — locked current device wallpapers")
            return@withContext
        }

        // 3. Apply friend wallpapers and lock them under the incoming-wallpaper mutex
        WallpaperLockService.runWithIncomingWallpaperLock {
            if (homeFile != null && lockFile != null && homeFile.absolutePath == lockFile.absolutePath) {
                val bitmap = BitmapFactory.decodeFile(homeFile.absolutePath)
                if (bitmap != null && WallpaperStorageHelper.applyWallpaper(context, bitmap, WallpaperTarget.BOTH)) {
                    homeReqId?.let { prefs.recordAppliedWallpaper(WallpaperTarget.HOME, it) }
                    lockReqId?.let { prefs.recordAppliedWallpaper(WallpaperTarget.LOCK, it) }
                    Log.i(TAG, "Applied & locked latest friend wallpaper on BOTH screens ($homeReqId)")
                }
            } else {
                if (homeFile != null) {
                    val homeBitmap = BitmapFactory.decodeFile(homeFile.absolutePath)
                    if (homeBitmap != null && WallpaperStorageHelper.applyWallpaper(context, homeBitmap, WallpaperTarget.HOME)) {
                        homeReqId?.let { prefs.recordAppliedWallpaper(WallpaperTarget.HOME, it) }
                        Log.i(TAG, "Applied & locked latest friend HOME wallpaper ($homeReqId)")
                    }
                }
                if (lockFile != null) {
                    val lockBitmap = BitmapFactory.decodeFile(lockFile.absolutePath)
                    if (lockBitmap != null && WallpaperStorageHelper.applyWallpaper(context, lockBitmap, WallpaperTarget.LOCK)) {
                        lockReqId?.let { prefs.recordAppliedWallpaper(WallpaperTarget.LOCK, it) }
                        Log.i(TAG, "Applied & locked latest friend LOCK wallpaper ($lockReqId)")
                    }
                }
            }
        }
    }

    private fun resolveLocalWallpaperFile(context: Context, savedPath: String?, reqId: String?): File? {
        val fromPath = savedPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        if (fromPath != null) return fromPath
        return reqId?.let { WallpaperStorageHelper.getLocalWallpaperFile(context, it) }
            ?.takeIf { it.exists() && it.length() > 0L }
    }
}

