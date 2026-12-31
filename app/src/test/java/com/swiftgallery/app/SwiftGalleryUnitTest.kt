package com.swiftgallery.app

import com.swiftgallery.app.data.FormatUtils
import com.swiftgallery.app.media.FastThumbLoader
import org.junit.Assert.assertEquals
import org.junit.Test

class SwiftGalleryUnitTest {

    @Test
    fun formatDuration_formatsMinutesAndSeconds() {
        assertEquals("0:05", FormatUtils.formatDuration(5_000L))
        assertEquals("2:15", FormatUtils.formatDuration(135_000L))
    }

    @Test
    fun formatDuration_formatsHours() {
        assertEquals("1:05:09", FormatUtils.formatDuration(3_909_000L))
    }

    @Test
    fun formatFileSize_formatsUnits() {
        assertEquals("512 B", FormatUtils.formatFileSize(512L))
        assertEquals("2.0 KB", FormatUtils.formatFileSize(2048L))
        assertEquals("1.50 MB", FormatUtils.formatFileSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.00 GB", FormatUtils.formatFileSize(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun calculateInSampleSize_downsamplesLargeImages() {
        assertEquals(1, FastThumbLoader.calculateInSampleSize(1080, 1920, 2048))
        assertEquals(2, FastThumbLoader.calculateInSampleSize(4000, 3000, 1920))
        assertEquals(4, FastThumbLoader.calculateInSampleSize(12000, 9000, 1920))
    }
}
