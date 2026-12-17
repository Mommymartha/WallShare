package com.wallshare.app.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wallshare.app.WallShareApplication
import com.wallshare.app.ui.theme.*
import com.wallshare.app.wallpaper.WallpaperCatchupHelper
import com.wallshare.app.wallpaper.WallpaperPreferences
import com.wallshare.app.wallpaper.WallpaperTarget
import com.wallshare.app.wallpaper.lock.DeviceAdminHelper
import com.wallshare.app.wallpaper.lock.SettingsGuardHelper
import com.wallshare.app.wallpaper.lock.WallpaperLockService
import com.wallshare.app.wallpaper.lock.WallpaperLockVault
import com.wallshare.app.wallpaper.lock.ui.PasswordCreateDialog
import com.wallshare.app.wallpaper.lock.ui.PasswordVerifyDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperSettingsSheet(
    preferences: WallpaperPreferences,
    lockVault: WallpaperLockVault = (LocalContext.current.applicationContext as WallShareApplication).container.wallpaperLockVault,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val settings by preferences.settings.collectAsStateWithLifecycle()
    val isLockActive by lockVault.isLockActiveFlow.collectAsStateWithLifecycle()
    val isSettingsGuardEnabled by lockVault.isSettingsGuardEnabledFlow.collectAsStateWithLifecycle()

    var showLockPasswordCreateDialog by remember { mutableStateOf(false) }
    var showLockPasswordVerifyDialog by remember { mutableStateOf(false) }
    var showAdminPasswordVerifyDialog by remember { mutableStateOf(false) }
    var showGuardPermissionDialog by remember { mutableStateOf(false) }
    var showGuardPasswordCreateDialog by remember { mutableStateOf(false) }
    var showGuardPasswordVerifyDialog by remember { mutableStateOf(false) }
    var showEnableAllPasswordCreateDialog by remember { mutableStateOf(false) }
    var showDisableAllPasswordVerifyDialog by remember { mutableStateOf(false) }
    var awaitingAccessibilityEnable by remember { mutableStateOf(false) }

    var isDeviceAdminActive by remember { mutableStateOf(DeviceAdminHelper.isAdminActive(context)) }
    var isAccessibilityGranted by remember { mutableStateOf(SettingsGuardHelper.isAccessibilityEnabled(context)) }
    var isOverlayGranted by remember { mutableStateOf(SettingsGuardHelper.canDrawOverlays(context)) }

    // Re-synchronize Device Admin & optional Settings Guard permission states whenever sheet resumes
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val activeAdmin = DeviceAdminHelper.isAdminActive(context)
        isDeviceAdminActive = activeAdmin
        lockVault.setDeviceAdminEnabled(activeAdmin)

        val accessibilityNow = SettingsGuardHelper.isAccessibilityEnabled(context)
        isAccessibilityGranted = accessibilityNow
        isOverlayGranted = SettingsGuardHelper.canDrawOverlays(context)

        if (!accessibilityNow && isSettingsGuardEnabled) {
            lockVault.setSettingsGuardEnabled(false)
        } else if (awaitingAccessibilityEnable && accessibilityNow) {
            awaitingAccessibilityEnable = false
            if (lockVault.hasPassword()) {
                lockVault.setSettingsGuardEnabled(true)
            } else {
                showGuardPasswordCreateDialog = true
            }
        }
    }

    val adminLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val active = DeviceAdminHelper.isAdminActive(context)
        isDeviceAdminActive = active
        lockVault.setDeviceAdminEnabled(active)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val effectiveGuardActive = isSettingsGuardEnabled && isAccessibilityGranted
    val anyProtectionActive = isLockActive || isDeviceAdminActive || effectiveGuardActive
    val allProtectionsActive = isLockActive && isDeviceAdminActive && effectiveGuardActive

    fun activateAllAvailableProtections() {
        if (!isLockActive) {
            lockVault.clearLockedIds()
            lockVault.setLockActive(true)
            WallpaperLockService.start(context, applyLatestFriendWallpapers = true)
        }
        if (isAccessibilityGranted && !isSettingsGuardEnabled) {
            lockVault.setSettingsGuardEnabled(true)
        }
        if (!isDeviceAdminActive) {
            adminLauncher.launch(DeviceAdminHelper.createAdminPromptIntent(context))
        }
        if (!isAccessibilityGranted) {
            showGuardPermissionDialog = true
        }
    }

    fun disableAllProtections() {
        lockVault.setLockActive(false)
        lockVault.setSettingsGuardEnabled(false)
        lockVault.clearPassword()
        lockVault.clearLockedIds()
        WallpaperLockService.stop(context)
        if (DeviceAdminHelper.isAdminActive(context)) {
            DeviceAdminHelper.removeAdmin(context)
        }
        lockVault.setDeviceAdminEnabled(false)
        isDeviceAdminActive = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DarkSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = DarkSurfaceVariant)
        },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 36.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(AccentPrimary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = AccentPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column {
                    Text(
                        text = "Safety & Wallpaper Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        text = "Control how friends can update your device",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Safety Status Card
            val statusColor = when {
                settings.autoApplyHome && settings.autoApplyLock -> AccentPrimary
                settings.isAnyAutoApplyEnabled -> Color(0xFFF59E0B)
                else -> ErrorRed
            }
            val statusTitle = when {
                settings.autoApplyHome && settings.autoApplyLock -> "Auto-Apply Active"
                settings.autoApplyHome -> "Home Screen Only"
                settings.autoApplyLock -> "Lock Screen Only"
                else -> "Safe Mode: All Updates Paused"
            }
            val statusDesc = when {
                settings.autoApplyHome && settings.autoApplyLock ->
                    "Incoming wallpapers from friends will be applied automatically."
                settings.isAnyAutoApplyEnabled ->
                    "Only the selected screen will be updated. The other screen is protected."
                else ->
                    "No wallpapers will be applied. Your device is completely protected."
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = statusColor.copy(alpha = 0.1f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Column {
                        Text(
                            text = statusTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = statusColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = statusDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Home Screen Switch Row
            SettingToggleItem(
                title = "Home Screen",
                description = "Allow friends to change your home screen wallpaper",
                icon = Icons.Rounded.Wallpaper,
                checked = settings.autoApplyHome,
                onCheckedChange = { enabled ->
                    preferences.setAutoApplyHome(enabled)
                    if (enabled) {
                        coroutineScope.launch {
                            WallpaperCatchupHelper.catchUpWallpapers(
                                context,
                                WallpaperTarget.HOME
                            )
                        }
                    }
                }
            )

            HorizontalDivider(
                color = DarkSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // Lock Screen Switch Row
            SettingToggleItem(
                title = "Lock Screen",
                description = "Allow friends to change your lock screen wallpaper",
                icon = Icons.Rounded.Lock,
                checked = settings.autoApplyLock,
                onCheckedChange = { enabled ->
                    preferences.setAutoApplyLock(enabled)
                    if (enabled) {
                        coroutineScope.launch {
                            WallpaperCatchupHelper.catchUpWallpapers(
                                context,
                                WallpaperTarget.LOCK
                            )
                        }
                    }
                }
            )

            HorizontalDivider(
                color = DarkSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // One-Tap Full Protection Master Switch (Enable/Disable all with a single password)
            SettingToggleItem(
                title = "All Protections (One-Tap)",
                description = when {
                    allProtectionsActive ->
                        "All active: enter password once to turn off Lock, Admin & Guard"
                    anyProtectionActive ->
                        "Active: tap to disable all with one password"
                    else ->
                        "Enable Wallpaper Lock, Device Admin & Settings Guard together"
                },
                icon = Icons.Rounded.VerifiedUser,
                checked = anyProtectionActive,
                onCheckedChange = { desiredState ->
                    if (desiredState) {
                        if (lockVault.hasPassword()) {
                            activateAllAvailableProtections()
                        } else {
                            showEnableAllPasswordCreateDialog = true
                        }
                    } else {
                        if (lockVault.hasPassword()) {
                            showDisableAllPasswordVerifyDialog = true
                        } else {
                            disableAllProtections()
                        }
                    }
                }
            )

            if (anyProtectionActive && !allProtectionsActive) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            if (lockVault.hasPassword()) {
                                activateAllAvailableProtections()
                            } else {
                                showEnableAllPasswordCreateDialog = true
                            }
                        }
                    ) {
                        Text(
                            text = "Enable remaining protections",
                            color = AccentPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            HorizontalDivider(
                color = DarkSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // Forced Wallpaper Lock (Anti-Tamper Enforcer)
            SettingToggleItem(
                title = "Forced Wallpaper Lock",
                description = if (isLockActive)
                    "Active: manual wallpaper changes are instantly reverted"
                else
                    "Password-protected: prevent any manual changes to your wallpaper",
                icon = Icons.Rounded.Shield,
                checked = isLockActive,
                onCheckedChange = { desiredState ->
                    if (desiredState) {
                        if (lockVault.hasPassword()) {
                            lockVault.clearLockedIds()
                            lockVault.setLockActive(true)
                            WallpaperLockService.start(context, applyLatestFriendWallpapers = true)
                        } else {
                            showLockPasswordCreateDialog = true
                        }
                    } else {
                        showLockPasswordVerifyDialog = true
                    }
                }
            )

            HorizontalDivider(
                color = DarkSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // Optional Device Admin Option (Uninstall & Force-Stop Protection)
            SettingToggleItem(
                title = "Device Admin Protection",
                description = if (isDeviceAdminActive)
                    "Active: prevents app uninstallation and force-stopping"
                else
                    "Optional: prevent uninstall & force-stop from device settings",
                icon = Icons.Rounded.AdminPanelSettings,
                checked = isDeviceAdminActive,
                onCheckedChange = { desiredState ->
                    if (desiredState) {
                        adminLauncher.launch(DeviceAdminHelper.createAdminPromptIntent(context))
                    } else {
                        // Turning OFF -> Require password when Wallpaper Lock or Settings Guard has a password set
                        if ((isLockActive || effectiveGuardActive) && lockVault.hasPassword()) {
                            showAdminPasswordVerifyDialog = true
                        } else {
                            DeviceAdminHelper.removeAdmin(context)
                            lockVault.setDeviceAdminEnabled(false)
                            isDeviceAdminActive = false
                        }
                    }
                }
            )

            HorizontalDivider(
                color = DarkSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 12.dp)
            )

            // Optional Parental-Control Style Settings Guard
            SettingToggleItem(
                title = "Settings Tamper Guard",
                description = if (effectiveGuardActive)
                    "Active: blocks Device Admin & WallShare settings outside the app"
                else
                    "Optional: block disabling Device Admin from Android Settings",
                icon = Icons.Rounded.GppGood,
                checked = effectiveGuardActive,
                onCheckedChange = { desiredState ->
                    if (desiredState) {
                        if (!isAccessibilityGranted) {
                            showGuardPermissionDialog = true
                        } else if (!lockVault.hasPassword()) {
                            showGuardPasswordCreateDialog = true
                        } else {
                            lockVault.setSettingsGuardEnabled(true)
                        }
                    } else {
                        if (lockVault.hasPassword()) {
                            showGuardPasswordVerifyDialog = true
                        } else {
                            lockVault.setSettingsGuardEnabled(false)
                        }
                    }
                }
            )

            if (effectiveGuardActive && !isOverlayGranted) {
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Optional: Allow Display over other apps to show a password overlay when blocking Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        TextButton(
                            onClick = {
                                context.startActivity(SettingsGuardHelper.createOverlayPermissionIntent(context))
                            }
                        ) {
                            Text("Allow", color = AccentPrimary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Status summary notice
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = when {
                        isLockActive && isDeviceAdminActive && effectiveGuardActive ->
                            "🛡️ Full Protection ON: Wallpaper Lock, Device Admin, and Settings Tamper Guard are active. Manage or disable them inside WallShare with your password."
                        isLockActive && isDeviceAdminActive ->
                            "🛡️ Wallpaper Lock & Device Admin are ON: WallShare is guarding your wallpaper and protected against uninstallation or force-stopping. Enter your password to disable."
                        isLockActive ->
                            "🛡️ Wallpaper Lock is ON: A background enforcer service is guarding your wallpaper. To disable or change wallpapers manually, turn off the toggle and enter your password."
                        effectiveGuardActive ->
                            "🛡️ Settings Tamper Guard is ON: Android Settings pages for Device Admin and WallShare are blocked unless managed inside WallShare with your password."
                        isDeviceAdminActive ->
                            "🛡️ Device Admin Protection is ON: WallShare is protected against accidental uninstallation or force-stopping even while Wallpaper Lock is off."
                        else ->
                            "🔒 Privacy note: Wallpapers are applied directly via Android's wallpaper service and automatically cleaned up from cloud storage after delivery."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isLockActive || isDeviceAdminActive || effectiveGuardActive) AccentPrimary else TextSecondary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }

    if (showLockPasswordCreateDialog) {
        PasswordCreateDialog(
            title = "Create Security Password",
            description = "Choose a password (at least 4 characters) to lock your wallpaper. You'll need it to unlock later.",
            confirmButtonText = "Lock",
            onDismiss = { showLockPasswordCreateDialog = false },
            onPasswordCreated = { password ->
                lockVault.savePassword(password)
                lockVault.clearLockedIds()
                lockVault.setLockActive(true)
                WallpaperLockService.start(context, applyLatestFriendWallpapers = true)
                showLockPasswordCreateDialog = false
            }
        )
    }

    if (showLockPasswordVerifyDialog) {
        PasswordVerifyDialog(
            title = "Unlock Wallpaper",
            description = "Enter your security password to turn off the forced wallpaper lock.",
            confirmButtonText = "Unlock",
            onDismiss = { showLockPasswordVerifyDialog = false },
            onVerifyPassword = { password -> lockVault.verifyPassword(password) },
            onSuccess = {
                lockVault.setLockActive(false)
                if (!lockVault.isSettingsGuardEnabled()) {
                    lockVault.clearPassword()
                }
                lockVault.clearLockedIds()
                WallpaperLockService.stop(context)
                showLockPasswordVerifyDialog = false
            }
        )
    }

    if (showAdminPasswordVerifyDialog) {
        PasswordVerifyDialog(
            title = "Disable Device Admin",
            description = "Enter your security password to remove Device Admin protection.",
            confirmButtonText = "Disable",
            onDismiss = { showAdminPasswordVerifyDialog = false },
            onVerifyPassword = { password -> lockVault.verifyPassword(password) },
            onSuccess = {
                DeviceAdminHelper.removeAdmin(context)
                lockVault.setDeviceAdminEnabled(false)
                isDeviceAdminActive = false
                showAdminPasswordVerifyDialog = false
            }
        )
    }

    if (showGuardPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showGuardPermissionDialog = false },
            containerColor = DarkSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Enable Optional Settings Guard", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "To block Device Admin deactivation in Android Settings, enable the WallShare service under Accessibility.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Tip (Android 13+): If WallShare is greyed out in Accessibility, open App Info → ⋮ menu → Allow restricted settings first. You can also optionally allow Display over other apps for the password overlay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary.copy(alpha = 0.85f)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showGuardPermissionDialog = false
                        awaitingAccessibilityEnable = true
                        context.startActivity(SettingsGuardHelper.createAccessibilitySettingsIntent())
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentPrimary,
                        contentColor = DarkBackground
                    )
                ) {
                    Text("Open Accessibility", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            context.startActivity(SettingsGuardHelper.createAppInfoIntent(context))
                        }
                    ) {
                        Text("App Info", color = TextSecondary)
                    }
                    TextButton(
                        onClick = { showGuardPermissionDialog = false }
                    ) {
                        Text("Cancel", color = TextSecondary)
                    }
                }
            }
        )
    }

    if (showGuardPasswordCreateDialog) {
        PasswordCreateDialog(
            title = "Set Guard Password",
            description = "Choose a password (at least 4 characters) to protect Device Admin and Settings Tamper Guard.",
            confirmButtonText = "Enable Guard",
            onDismiss = { showGuardPasswordCreateDialog = false },
            onPasswordCreated = { password ->
                lockVault.savePassword(password)
                lockVault.setSettingsGuardEnabled(true)
                showGuardPasswordCreateDialog = false
            }
        )
    }

    if (showGuardPasswordVerifyDialog) {
        PasswordVerifyDialog(
            title = "Disable Settings Guard",
            description = "Enter your security password to turn off Settings Tamper Guard.",
            confirmButtonText = "Disable",
            onDismiss = { showGuardPasswordVerifyDialog = false },
            onVerifyPassword = { password -> lockVault.verifyPassword(password) },
            onSuccess = {
                lockVault.setSettingsGuardEnabled(false)
                if (!lockVault.isLockActive()) {
                    lockVault.clearPassword()
                }
                showGuardPasswordVerifyDialog = false
            }
        )
    }

    if (showEnableAllPasswordCreateDialog) {
        PasswordCreateDialog(
            title = "Enable All Protections",
            description = "Set one security password to turn on Wallpaper Lock, Device Admin, and Settings Guard together.",
            confirmButtonText = "Enable All",
            onDismiss = { showEnableAllPasswordCreateDialog = false },
            onPasswordCreated = { password ->
                lockVault.savePassword(password)
                showEnableAllPasswordCreateDialog = false
                activateAllAvailableProtections()
            }
        )
    }

    if (showDisableAllPasswordVerifyDialog) {
        PasswordVerifyDialog(
            title = "Disable All Protections",
            description = "Enter your security password once to turn off Wallpaper Lock, Device Admin, and Settings Guard.",
            confirmButtonText = "Disable All",
            onDismiss = { showDisableAllPasswordVerifyDialog = false },
            onVerifyPassword = { password -> lockVault.verifyPassword(password) },
            onSuccess = {
                disableAllProtections()
                showDisableAllPasswordVerifyDialog = false
            }
        )
    }
}

@Composable
private fun SettingToggleItem(
    title: String,
    description: String,
    icon: ImageVector,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    if (!enabled) DarkSurfaceVariant.copy(alpha = 0.5f)
                    else if (checked) AccentPrimary.copy(alpha = 0.15f)
                    else DarkSurfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (!enabled) TextSecondary.copy(alpha = 0.4f)
                else if (checked) AccentPrimary
                else TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.6f),
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) TextSecondary else TextSecondary.copy(alpha = 0.4f)
            )
        }

        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = DarkBackground,
                checkedTrackColor = AccentPrimary,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = DarkSurfaceVariant,
                uncheckedBorderColor = Color.Transparent,
                disabledCheckedThumbColor = DarkBackground.copy(alpha = 0.5f),
                disabledCheckedTrackColor = AccentPrimary.copy(alpha = 0.5f),
                disabledUncheckedThumbColor = TextSecondary.copy(alpha = 0.3f),
                disabledUncheckedTrackColor = DarkSurfaceVariant.copy(alpha = 0.3f),
            )
        )
    }
}
