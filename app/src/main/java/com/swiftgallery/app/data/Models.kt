package com.swiftgallery.app.data

import android.net.Uri
import android.provider.MediaStore
import java.util.Locale

data class MediaItem(
    val id: Long,
    val name: String,
    val bucketId: String,
    val bucketName: String,
    val dateTakenMs: Long,
    val dateModifiedSec: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val isVideo: Boolean,
    val relativePath: String = ""
) {
    val contentUri: Uri
        get() = if (isVideo) {
            Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
        } else {
            Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
        }

    /** Timestamp in milliseconds used for unified sorting. */
    val sortTimestampMs: Long
        get() = if (dateTakenMs > 0L) dateTakenMs else dateModifiedSec * 1000L

    /** Stable cache key incorporating modification time so edited photos bust cache immediately. */
    val cacheKey: String
        get() = "${id}_${dateModifiedSec}"

    /** Pre-formatted duration badge string (empty for images). */
    val formattedDuration: String = if (isVideo && durationMs > 0L) {
        FormatUtils.formatDuration(durationMs)
    } else {
        ""
    }
}

data class Album(
    val id: String,
    val name: String,
    val count: Int,
    val coverItem: MediaItem,
    val latestTimestampMs: Long,
    val isVirtual: Boolean = false
)

enum class SortOrder {
    DATE_DESC,
    DATE_ASC,
    NAME_ASC,
    NAME_DESC,
    SIZE_DESC,
    COUNT_DESC
}

enum class MediaFilter {
    ALL,
    PHOTOS,
    VIDEOS,
    FAVORITES
}

object VirtualAlbums {
    const val ALL_MEDIA = "__all_media__"
    const val FAVORITES = "__favorites__"
    const val VIDEOS = "__videos__"
}

object FormatUtils {
    fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
