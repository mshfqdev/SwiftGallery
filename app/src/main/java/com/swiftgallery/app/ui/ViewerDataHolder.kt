package com.swiftgallery.app.ui

import com.swiftgallery.app.data.MediaItem

/**
 * In-memory handoff between MediaGridActivity and ViewerActivity.
 * Prevents TransactionTooLargeException when opening albums with 10,000+ photos.
 */
object ViewerDataHolder {
    @Volatile
    var items: List<MediaItem> = emptyList()
}
