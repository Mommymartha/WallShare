package com.wallshare.app.wallpaper

import kotlinx.serialization.Serializable

/** Mirrors a row in the `wallpaper_requests` table (Step 2 migration). */
@Serializable
data class WallpaperRequestRow(
    val id: String,
    val sender_id: String,
    val receiver_id: String,
    val image_path: String,
    val target: String,
    val status: String,
    val created_at: String,
    val expires_at: String? = null,
)

enum class WallpaperTarget { HOME, LOCK, BOTH }

/** Per-recipient delivery status for a (possibly multi-friend) Sent wallpaper entry. */
@Serializable
data class SentRecipientStatus(
    val receiverId: String,
    val username: String? = null,
    val displayName: String? = null,
    val status: String,
) {
    val label: String
        get() = username?.let { "@$it" }
            ?: displayName?.takeIf { it.isNotBlank() }
            ?: "Friend"
}

/** Represents an entry in the user's wallpaper history (received or sent) with peer profile info. */
@Serializable
data class WallpaperHistoryItem(
    val id: String,
    val senderId: String,
    val receiverId: String,
    val imagePath: String,
    val target: String,
    val status: String,
    val createdAt: String,
    val senderUsername: String? = null,
    val senderDisplayName: String? = null,
    val receiverUsername: String? = null,
    val receiverDisplayName: String? = null,
    val isSent: Boolean = false,
    val localFilePath: String? = null,
    val recipients: List<SentRecipientStatus> = emptyList(),
) {
    val peerUsername: String?
        get() = if (isSent) receiverUsername else senderUsername

    val peerDisplayName: String?
        get() = if (isSent) receiverDisplayName else senderDisplayName

    val sentRecipientsCommaList: String
        get() = if (recipients.isNotEmpty()) {
            recipients.joinToString(", ") { it.label }
        } else {
            receiverUsername?.let { "@$it" }
                ?: receiverDisplayName?.takeIf { it.isNotBlank() }
                ?: "Friend"
        }
}
