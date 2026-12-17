package com.wallshare.app.wallpaper.lock

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.wallshare.app.MainActivity
import java.util.ArrayDeque

private const val TAG = "WallShareSettingsGuard"

/**
 * Optional parental-control style AccessibilityService.
 *
 * When enabled in WallShare settings, watches system Settings and Package Installer
 * screens for attempts to deactivate an already-active Device Admin, Force-Stop/Uninstall
 * WallShare, or disable this guard — immediately closes Settings via HOME and shows
 * a password overlay (if Display over other apps is granted).
 */
class WallShareSettingsGuardService : AccessibilityService() {

    private enum class ProtectedTarget {
        DEVICE_ADMIN,
        APP_OR_GUARD,
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTriggerElapsed = 0L
    private var overlayView: View? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val vault = WallpaperLockVault.getInstance(applicationContext)
        if (!vault.isSettingsGuardEnabled()) return

        val pkg = event.packageName?.toString()?.lowercase() ?: return
        if (pkg != "com.android.settings" &&
            pkg != "com.google.android.packageinstaller" &&
            pkg != "com.android.packageinstaller"
        ) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastTriggerElapsed < 1200L) return

        val className = event.className?.toString()?.lowercase().orEmpty()
        val target = detectProtectedTarget(pkg, className) ?: return

        lastTriggerElapsed = now
        Log.w(TAG, "Protected screen intercepted ($target, $pkg / $className) — closing Settings")

        performGlobalAction(GLOBAL_ACTION_HOME)

        mainHandler.post {
            if (SettingsGuardHelper.canDrawOverlays(applicationContext)) {
                showProtectionOverlay(target)
            } else {
                Toast.makeText(
                    applicationContext,
                    "Settings locked by WallShare. Open WallShare to manage protection.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onInterrupt() {
        removeOverlay()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun detectProtectedTarget(pkg: String, className: String): ProtectedTarget? {
        val adminActive = DeviceAdminHelper.isAdminActive(applicationContext)

        // Only block Device Admin screens when Device Admin is already enabled,
        // so activating Device Admin for the first time works normally.
        if (className.contains("deviceadmin")) {
            return if (adminActive) ProtectedTarget.DEVICE_ADMIN else null
        }

        val root = rootInActiveWindow ?: return null
        val texts = collectWindowTexts(root, maxNodes = 90)
        if (texts.isEmpty()) return null

        val hasWallShare = texts.any {
            it.contains("wallshare") || it.contains("anti-tamper protection")
        }
        if (!hasWallShare) return null

        if (pkg.contains("packageinstaller")) {
            return if (texts.any { it.contains("uninstall") || it.contains("remove") }) {
                ProtectedTarget.APP_OR_GUARD
            } else {
                null
            }
        }

        // Device Admin screens inside Settings (block only if Device Admin is currently active)
        if (texts.any {
                it.contains("device admin") ||
                    it.contains("deactivate") ||
                    it.contains("remove active admin")
            }
        ) {
            return if (adminActive) ProtectedTarget.DEVICE_ADMIN else null
        }

        // WallShare App Info page inside Settings
        if (texts.any {
                it.contains("force stop") ||
                    it.contains("uninstall") ||
                    it.contains("clear storage") ||
                    it.contains("clear data")
            }
        ) {
            return ProtectedTarget.APP_OR_GUARD
        }

        // WallShare Accessibility page inside Settings
        if (texts.any {
                it.contains("use wallshare") ||
                    it.contains("stop wallshare") ||
                    it.contains("tamper guard") ||
                    it.contains("accessibility")
            }
        ) {
            return ProtectedTarget.APP_OR_GUARD
        }

        return null
    }

    private fun collectWindowTexts(root: AccessibilityNodeInfo, maxNodes: Int): List<String> {
        val result = ArrayList<String>(32)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val node = queue.removeFirst()
                visited++
                node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    result.add(it.lowercase())
                }
                node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    result.add(it.lowercase())
                }
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    node.getChild(i)?.let { queue.addLast(it) }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Node traversal interrupted safely: ${e.message}")
        }
        return result
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun showProtectionOverlay(target: ProtectedTarget) {
        if (overlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val vault = WallpaperLockVault.getInstance(applicationContext)

        val backdrop = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    removeOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(210, 10, 12, 18))
            setPadding(dp(24), dp(24), dp(24), dp(24))
            isFocusableInTouchMode = true
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#181B24"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#2E3446"))
            }
        }

        val titleView = TextView(this).apply {
            text = when (target) {
                ProtectedTarget.DEVICE_ADMIN -> "Device Admin Protected"
                ProtectedTarget.APP_OR_GUARD -> "Protected by WallShare"
            }
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val subtitleView = TextView(this).apply {
            text = when (target) {
                ProtectedTarget.DEVICE_ADMIN ->
                    "Deactivating Device Admin from Settings is locked. Enter your password to disable Device Admin directly, or open WallShare."
                ProtectedTarget.APP_OR_GUARD ->
                    "WallShare App Info and Accessibility controls are locked. Enter your password to turn off Settings Guard directly, or open WallShare."
            }
            setTextColor(Color.parseColor("#A7B0C0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(16))
        }

        val passwordInput = EditText(this).apply {
            hint = "Enter security password"
            setHintTextColor(Color.parseColor("#6E7789"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#10131A"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#3B4258"))
            }
        }

        val errorView = TextView(this).apply {
            setTextColor(Color.parseColor("#F87171"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }

        fun attemptDisableTarget() {
            val entered = passwordInput.text?.toString().orEmpty()
            if (vault.hasPassword() && !vault.verifyPassword(entered)) {
                errorView.text = "Incorrect password. Try again."
                errorView.visibility = View.VISIBLE
                passwordInput.text?.clear()
                return
            }

            when (target) {
                ProtectedTarget.DEVICE_ADMIN -> {
                    DeviceAdminHelper.removeAdmin(applicationContext)
                    vault.setDeviceAdminEnabled(false)
                    Toast.makeText(applicationContext, "Device Admin disabled.", Toast.LENGTH_SHORT).show()
                }
                ProtectedTarget.APP_OR_GUARD -> {
                    vault.setSettingsGuardEnabled(false)
                    if (!vault.isLockActive()) {
                        vault.clearPassword()
                    }
                    Toast.makeText(applicationContext, "Settings Tamper Guard disabled.", Toast.LENGTH_SHORT).show()
                }
            }
            removeOverlay()
        }

        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptDisableTarget()
                true
            } else {
                false
            }
        }

        val disableButton = Button(this).apply {
            text = when (target) {
                ProtectedTarget.DEVICE_ADMIN -> "Disable Device Admin"
                ProtectedTarget.APP_OR_GUARD -> "Disable Settings Guard"
            }
            isAllCaps = false
            setTextColor(Color.parseColor("#0B0E14"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#5EEAD4"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { attemptDisableTarget() }
        }

        val secondaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        val dismissButton = Button(this).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.parseColor("#CBD5E1"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#252A38"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                removeOverlay()
            }
        }

        val openAppButton = Button(this).apply {
            text = "Open WallShare"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2E3446"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                removeOverlay()
                val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(launchIntent)
            }
        }

        val disableParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(16)
        }
        val dismissParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        }
        val openAppParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)

        secondaryRow.addView(dismissButton, dismissParams)
        secondaryRow.addView(openAppButton, openAppParams)

        card.addView(titleView)
        card.addView(subtitleView)
        card.addView(passwordInput)
        card.addView(errorView)
        card.addView(disableButton, disableParams)
        card.addView(secondaryRow)

        val cardParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        backdrop.addView(card, cardParams)

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            dimAmount = 0.65f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        try {
            wm.addView(backdrop, layoutParams)
            overlayView = backdrop
            backdrop.requestFocus()
            passwordInput.requestFocus()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to display Settings Guard overlay", e)
            overlayView = null
        }
    }

    private fun removeOverlay() {
        mainHandler.post {
            val view = overlayView ?: return@post
            overlayView = null
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeViewImmediate(view)
            } catch (e: Exception) {
                Log.d(TAG, "Overlay already removed: ${e.message}")
            }
        }
    }
}
