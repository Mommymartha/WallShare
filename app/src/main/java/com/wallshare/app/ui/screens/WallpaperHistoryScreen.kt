package com.wallshare.app.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.wallshare.app.ui.theme.*
import com.wallshare.app.wallpaper.HistoryTab
import com.wallshare.app.wallpaper.WallpaperHistoryItem
import com.wallshare.app.wallpaper.WallpaperHistoryViewModel
import com.wallshare.app.wallpaper.WallpaperTarget
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperHistoryScreen(
    viewModel: WallpaperHistoryViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedApplyItem by remember { mutableStateOf<WallpaperHistoryItem?>(null) }

    LaunchedEffect(state.userMessage) {
        state.userMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissUserMessage()
        }
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.dismissErrorMessage()
        }
    }

    Scaffold(
        containerColor = DarkBackground,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    containerColor = DarkSurfaceVariant,
                    contentColor = TextPrimary,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    Text(data.visuals.message, fontWeight = FontWeight.Medium)
                }
            }
        },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Wallpaper History",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (state.selectedTab == HistoryTab.RECEIVED) {
                                "Your latest received wallpapers"
                            } else {
                                "Sent wallpapers & delivery status"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }

                    IconButton(
                        onClick = { viewModel.refresh() },
                        modifier = Modifier
                            .size(40.dp)
                            .background(DarkSurfaceVariant, CircleShape)
                    ) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(
                                color = AccentPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh",
                                tint = AccentPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Received / Sent Tab Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DarkSurface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HistoryTabButton(
                        label = "Received (${state.receivedItems.size})",
                        selected = state.selectedTab == HistoryTab.RECEIVED,
                        onClick = { viewModel.onTabSelected(HistoryTab.RECEIVED) },
                        modifier = Modifier.weight(1f)
                    )
                    HistoryTabButton(
                        label = "Sent (${state.sentItems.size})",
                        selected = state.selectedTab == HistoryTab.SENT,
                        onClick = { viewModel.onTabSelected(HistoryTab.SENT) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        modifier = modifier.fillMaxSize(),
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                state.isLoading && state.items.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = AccentPrimary,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Loading history...",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                state.items.isEmpty() -> {
                    EmptyHistoryView(
                        tab = state.selectedTab,
                        onRefresh = { viewModel.refresh() }
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = state.items,
                            key = { it.id }
                        ) { item ->
                            WallpaperHistoryCard(
                                item = item,
                                isDownloading = state.downloadingIds.contains(item.id),
                                isSaved = state.savedIds.contains(item.id),
                                isApplying = state.applyingIds.contains(item.id),
                                onPreview = { viewModel.onPreviewItem(item) },
                                onDownload = { viewModel.downloadWallpaper(item) },
                                onApplyClick = { selectedApplyItem = item }
                            )
                        }
                    }
                }
            }
        }
    }

    // Apply Target Selector Bottom Sheet / Dialog
    selectedApplyItem?.let { item ->
        ApplyTargetDialog(
            item = item,
            onDismiss = { selectedApplyItem = null },
            onApply = { target ->
                viewModel.applyWallpaper(item, target)
                selectedApplyItem = null
            }
        )
    }

    // Full-Screen Preview Dialog
    state.previewItem?.let { item ->
        WallpaperPreviewDialog(
            item = item,
            isDownloading = state.downloadingIds.contains(item.id),
            isSaved = state.savedIds.contains(item.id),
            onDismiss = { viewModel.onPreviewItem(null) },
            onDownload = { viewModel.downloadWallpaper(item) },
            onApply = { target ->
                viewModel.applyWallpaper(item, target)
            }
        )
    }
}

@Composable
private fun WallpaperHistoryCard(
    item: WallpaperHistoryItem,
    isDownloading: Boolean,
    isSaved: Boolean,
    isApplying: Boolean,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
    onApplyClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp)
            .border(1.dp, AccentPrimary.copy(alpha = 0.15f), RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onPreview),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Wallpaper Image
            val imageModel = item.localFilePath?.let { File(it) }
            if (imageModel != null && imageModel.exists()) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = if (item.isSent) {
                        "Wallpaper sent to @${item.peerUsername}"
                    } else {
                        "Wallpaper from @${item.peerUsername}"
                    },
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(DarkSurfaceVariant, DarkSurface)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = AccentPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Dark gradient overlay for bottom details & buttons
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.35f),
                            0.4f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.85f),
                        )
                    )
            )

            // Top Badges: Target tag & relative time
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Target Pill
                val targetLabel = when (item.target) {
                    "HOME" -> "Home"
                    "LOCK" -> "Lock"
                    else -> "Both"
                }
                Box(
                    modifier = Modifier
                        .background(
                            Color.Black.copy(alpha = 0.65f),
                            RoundedCornerShape(8.dp)
                        )
                        .border(
                            0.5.dp,
                            AccentPrimary.copy(alpha = 0.4f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = targetLabel,
                        color = AccentPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Time Badge
                Text(
                    text = formatRelativeTime(item.createdAt),
                    color = TextPrimary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            // Bottom Content: Peer info, delivery status (when sent), and action buttons
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                if (item.isSent) {
                    GroupedDeliveryStatusBadge(item = item)
                    Spacer(modifier = Modifier.height(6.dp))
                }

                // Peer handle(s)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val avatarInitial = if (item.isSent) {
                        (item.recipients.firstOrNull()?.username?.firstOrNull()
                            ?: item.peerUsername?.firstOrNull()
                            ?: 'T')
                    } else {
                        (item.peerUsername?.firstOrNull() ?: 'U')
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .background(
                                Brush.linearGradient(listOf(AccentPrimary, AccentSecondary)),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = avatarInitial.uppercase(),
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    val handleLabel = if (item.isSent) {
                        "To ${item.sentRecipientsCommaList}"
                    } else {
                        item.peerUsername?.let { "@$it" } ?: "Friend"
                    }

                    Text(
                        text = handleLabel,
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = if (item.isSent) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Action buttons: Download + Apply
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Download to Gallery button
                    Button(
                        onClick = onDownload,
                        enabled = !isDownloading,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSaved) SuccessGreen.copy(alpha = 0.25f) else DarkSurfaceVariant,
                            contentColor = if (isSaved) SuccessGreen else TextPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(34.dp),
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(
                                color = AccentPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        } else if (isSaved) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Saved",
                                modifier = Modifier.size(15.dp),
                                tint = SuccessGreen
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Saved", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Download",
                                modifier = Modifier.size(15.dp),
                                tint = AccentPrimary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Set Wallpaper button
                    IconButton(
                        onClick = onApplyClick,
                        enabled = !isApplying,
                        modifier = Modifier
                            .size(34.dp)
                            .background(AccentPrimary.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                color = AccentPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Wallpaper,
                                contentDescription = "Apply as wallpaper",
                                tint = AccentPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) AccentPrimary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) DarkBackground else TextSecondary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun statusLabelAndColor(status: String): Pair<String, Color> {
    return when (status.uppercase()) {
        "COMPLETED" -> "Applied" to SuccessGreen
        "PROCESSING" -> "Applying..." to AccentPrimary
        "PENDING" -> "Sent" to AccentSecondary
        "FAILED" -> "Failed" to ErrorRed
        else -> status.lowercase().replaceFirstChar { it.uppercase() } to TextSecondary
    }
}

@Composable
private fun GroupedDeliveryStatusBadge(item: com.wallshare.app.wallpaper.WallpaperHistoryItem) {
    val recipients = item.recipients
    if (recipients.size <= 1) {
        DeliveryStatusBadge(status = recipients.firstOrNull()?.status ?: item.status)
        return
    }

    val total = recipients.size
    val appliedCount = recipients.count { it.status.equals("COMPLETED", ignoreCase = true) }
    val processingCount = recipients.count { it.status.equals("PROCESSING", ignoreCase = true) }
    val pendingCount = recipients.count { it.status.equals("PENDING", ignoreCase = true) }
    val failedCount = recipients.count { it.status.equals("FAILED", ignoreCase = true) }

    val (label, badgeColor) = when {
        appliedCount == total -> "Applied ($total/$total)" to SuccessGreen
        appliedCount > 0 -> "$appliedCount/$total Applied" to SuccessGreen
        processingCount > 0 -> "Applying ($processingCount/$total)" to AccentPrimary
        pendingCount == total -> "Sent ($total)" to AccentSecondary
        failedCount == total -> "Failed ($total)" to ErrorRed
        else -> statusLabelAndColor(recipients.first().status).let { (lbl, col) -> "$lbl ($total)" to col }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .border(0.5.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(badgeColor)
        )
        Text(
            text = label,
            color = badgeColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DeliveryStatusBadge(status: String) {
    val (label, badgeColor) = statusLabelAndColor(status)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .border(0.5.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(badgeColor)
        )
        Text(
            text = label,
            color = badgeColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun EmptyHistoryView(
    tab: HistoryTab,
    onRefresh: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkSurface, RoundedCornerShape(24.dp))
                .border(1.dp, AccentPrimary.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                .padding(32.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(AccentPrimary.copy(alpha = 0.25f), Color.Transparent)
                        ),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    tint = AccentPrimary,
                    modifier = Modifier.size(36.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = if (tab == HistoryTab.RECEIVED) {
                    "No Received Wallpapers Yet"
                } else {
                    "No Sent Wallpapers Yet"
                },
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (tab == HistoryTab.RECEIVED) {
                    "When your friends send you wallpapers, your last 16 will appear here ready to view, re-apply, and download!"
                } else {
                    "Wallpapers you send to friends (that haven't been pruned yet) will appear here with their live delivery status."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                lineHeight = 18.sp,
            )

            Spacer(modifier = Modifier.height(20.dp))

            OutlinedButton(
                onClick = onRefresh,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPrimary),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    Brush.horizontalGradient(listOf(AccentPrimary, AccentSecondary))
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Check for Updates")
            }
        }
    }
}

@Composable
private fun ApplyTargetDialog(
    item: WallpaperHistoryItem,
    onDismiss: () -> Unit,
    onApply: (WallpaperTarget) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(
                text = "Set as Wallpaper",
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (item.isSent) {
                        "Choose which screen to apply this wallpaper sent to ${item.sentRecipientsCommaList}:"
                    } else {
                        "Choose which screen to apply this wallpaper from @${item.peerUsername ?: "friend"}:"
                    },
                    color = TextSecondary,
                    fontSize = 14.sp
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = { onApply(WallpaperTarget.HOME) },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Home, contentDescription = null, tint = AccentPrimary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Home Screen", color = TextPrimary)
                }

                Button(
                    onClick = { onApply(WallpaperTarget.LOCK) },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = AccentSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Lock Screen", color = TextPrimary)
                }

                Button(
                    onClick = { onApply(WallpaperTarget.BOTH) },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary.copy(alpha = 0.2f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = AccentPrimary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Both Home & Lock", color = AccentPrimary, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun WallpaperPreviewDialog(
    item: WallpaperHistoryItem,
    isDownloading: Boolean,
    isSaved: Boolean,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onApply: (WallpaperTarget) -> Unit,
) {
    var showTargetPicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // Full Screen Image
            val imageModel = item.localFilePath?.let { File(it) }
            if (imageModel != null && imageModel.exists()) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = "Full Wallpaper",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }

            // Top Bar with Close button & recipient details
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.85f),
                                Color.Black.copy(alpha = 0.55f),
                                Color.Transparent,
                            )
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = if (item.isSent) {
                                "Sent to ${item.sentRecipientsCommaList}"
                            } else {
                                item.peerUsername?.let { "@$it" } ?: "Wallpaper"
                            },
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            lineHeight = 20.sp
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = formatRelativeTime(item.createdAt),
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                            if (item.isSent) {
                                GroupedDeliveryStatusBadge(item = item)
                            }
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = TextPrimary
                        )
                    }
                }

                if (item.isSent && item.recipients.size > 1) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState())
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                            .border(0.5.dp, DarkSurfaceVariant, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        item.recipients.forEach { recipient ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = recipient.label,
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                DeliveryStatusBadge(status = recipient.status)
                            }
                        }
                    }
                }
            }

            // Bottom Actions Bar (elevated cleanly above 3-button or gesture navigation bar)
            val density = LocalDensity.current
            val navBottomPx = WindowInsets.navigationBars.getBottom(density)
            val navBarClearance = if (navBottomPx > 0) {
                with(density) { navBottomPx.toDp() }
            } else {
                56.dp
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.75f),
                                Color.Black.copy(alpha = 0.95f),
                            )
                        )
                    )
                    .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = navBarClearance + 28.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Download to Gallery button
                    Button(
                        onClick = onDownload,
                        enabled = !isDownloading,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSaved) SuccessGreen.copy(alpha = 0.25f) else DarkSurfaceVariant,
                            contentColor = if (isSaved) SuccessGreen else TextPrimary,
                        ),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(
                                color = AccentPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else if (isSaved) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SuccessGreen)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Saved to Gallery", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.Download, contentDescription = null, tint = AccentPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Download", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Set Wallpaper button
                    Button(
                        onClick = { showTargetPicker = true },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Wallpaper, contentDescription = null, tint = Color.Black)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Apply", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showTargetPicker) {
        ApplyTargetDialog(
            item = item,
            onDismiss = { showTargetPicker = false },
            onApply = { target ->
                onApply(target)
                showTargetPicker = false
            }
        )
    }
}

/** Formats ISO-8601 created_at timestamp into user-friendly relative time */
private fun formatRelativeTime(isoString: String): String {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val instant = java.time.OffsetDateTime.parse(isoString).toInstant()
            val diffMs = System.currentTimeMillis() - instant.toEpochMilli()
            val diffSec = diffMs / 1000
            val diffMin = diffSec / 60
            val diffHours = diffMin / 60
            val diffDays = diffHours / 24

            when {
                diffMin < 1 -> "Just now"
                diffMin < 60 -> "${diffMin}m ago"
                diffHours < 24 -> "${diffHours}h ago"
                diffDays == 1L -> "Yesterday"
                diffDays < 7 -> "${diffDays}d ago"
                else -> {
                    val formatter = java.time.format.DateTimeFormatter.ofPattern("MMM d")
                        .withZone(java.time.ZoneId.systemDefault())
                    formatter.format(instant)
                }
            }
        } else {
            isoString.take(10)
        }
    } catch (e: Exception) {
        isoString.take(10)
    }
}
