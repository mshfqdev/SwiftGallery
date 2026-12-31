package com.swiftgallery.app.media

import android.content.ComponentCallbacks2
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import androidx.exifinterface.media.ExifInterface
import com.swiftgallery.app.data.MediaItem
import java.io.File
import java.io.FileOutputStream
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zero-dependency, two-tier high-speed thumbnail and image loader.
 *
 * Optimizations:
 * - L1 RAM cache (LruCache, 1/4 of max heap) storing RGB_565 bitmaps (50% RAM savings).
 * - L2 disk cache in cacheDir/thumbs keyed by media id + dateModified + size bucket.
 * - Uses ContentResolver.loadThumbnail (API 29+) which hits the OS pre-built thumbnail cache.
 * - Cancels in-flight tasks & CancellationSignals instantly when ImageViews are recycled.
 * - Bounded thread pool prevents CPU/IO thrashing during fast 120Hz flings.
 */
class FastThumbLoader(context: Context) {

    private val appContext = context.applicationContext
    private val contentResolver: ContentResolver = appContext.contentResolver
    private val mainHandler = Handler(Looper.getMainLooper())
    private val diskCacheDir = File(appContext.cacheDir, "thumbs").apply { mkdirs() }

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    private val cacheSizeKb = max(16 * 1024, maxMemoryKb / 4)

    private val memoryCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
            return bitmap.allocationByteCount / 1024
        }
    }

    private val threadCount = min(4, max(2, Runtime.getRuntime().availableProcessors() - 1))
    private val executor = Executors.newFixedThreadPool(threadCount)

    private class PendingRequest(
        val key: String,
        val signal: CancellationSignal,
        var future: Future<*>? = null
    )

    private val activeRequests = WeakHashMap<ImageView, PendingRequest>()

    /** Immediately returns cached thumbnail bitmap if present in L1 RAM cache. */
    fun getCachedThumbnail(item: MediaItem, targetPx: Int): Bitmap? {
        val bucketPx = bucketSize(targetPx)
        return memoryCache.get(thumbKey(item, bucketPx))
    }

    /** Checks all thumbnail size buckets in L1 RAM cache (largest first) to prevent blank flashes. */
    fun getAnyCachedThumbnail(item: MediaItem): Bitmap? {
        val buckets = intArrayOf(640, 512, 384, 256)
        for (b in buckets) {
            val hit = memoryCache.get(thumbKey(item, b))
            if (hit != null && !hit.isRecycled) return hit
        }
        return null
    }

    /**
     * Loads a thumbnail into [imageView]. Returns immediately on L1 hit with zero allocations.
     */
    fun loadThumbnail(
        item: MediaItem,
        imageView: ImageView,
        targetPx: Int,
        deferDecode: Boolean = false
    ) {
        val bucketPx = bucketSize(targetPx)
        val key = thumbKey(item, bucketPx)

        // Cancel any previous request attached to this recycled ImageView
        cancel(imageView)
        imageView.tag = key

        // Fast path: L1 memory hit
        val memHit = memoryCache.get(key)
        if (memHit != null && !memHit.isRecycled) {
            imageView.setImageBitmap(memHit)
            return
        }

        // Clear stale image when recycled
        imageView.setImageBitmap(null)

        if (deferDecode) return

        val signal = CancellationSignal()
        val request = PendingRequest(key = key, signal = signal)
        synchronized(activeRequests) {
            activeRequests[imageView] = request
        }

        val future = executor.submit {
            if (signal.isCanceled || imageView.tag != key) return@submit

            // L2 disk cache check
            val bitmap = readFromDisk(key) ?: decodeThumbnail(item, bucketPx, signal)?.also {
                writeToDisk(key, it)
            }

            if (bitmap != null && !signal.isCanceled) {
                memoryCache.put(key, bitmap)
                mainHandler.post {
                    if (imageView.tag == key && !bitmap.isRecycled) {
                        imageView.setImageBitmap(bitmap)
                    }
                    synchronized(activeRequests) {
                        if (activeRequests[imageView] === request) {
                            activeRequests.remove(imageView)
                        }
                    }
                }
            }
        }
        request.future = future
    }

    /**
     * Loads a screen-fitted full image for the viewer, calling [onReady] on the main thread.
     * Supports EXIF rotation and avoids OOM even on huge 100MP+ photos.
     */
    fun loadFullImage(
        uri: Uri,
        isVideo: Boolean,
        maxDimensionPx: Int,
        onReady: (Bitmap?) -> Unit
    ): CancellationSignal {
        val signal = CancellationSignal()
        executor.submit {
            if (signal.isCanceled) return@submit
            val bitmap = if (isVideo) {
                decodeVideoPreview(uri, maxDimensionPx, signal)
            } else {
                decodeFullImage(uri, maxDimensionPx, signal)
            }
            if (!signal.isCanceled) {
                mainHandler.post {
                    if (!signal.isCanceled) {
                        onReady(bitmap)
                    }
                }
            }
        }
        return signal
    }

    fun cancel(imageView: ImageView) {
        val req = synchronized(activeRequests) { activeRequests.remove(imageView) }
        if (req != null) {
            req.signal.cancel()
            req.future?.cancel(false)
        }
    }

    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> memoryCache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> memoryCache.trimToSize(cacheSizeKb / 2)
        }
    }

    fun clearAllCaches() {
        memoryCache.evictAll()
        executor.submit {
            diskCacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun getDiskCacheSizeBytes(): Long {
        val files = diskCacheDir.listFiles() ?: return 0L
        var total = 0L
        for (f in files) {
            total += f.length()
        }
        return total
    }

    private fun decodeThumbnail(item: MediaItem, sizePx: Int, signal: CancellationSignal): Bitmap? {
        // Primary fast path: Android 10+ native thumbnail API (hits OS cache & hardware decoders)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = runCatching {
                contentResolver.loadThumbnail(item.contentUri, Size(sizePx, sizePx), signal)
            }.getOrNull()
            if (loaded != null) {
                return toRgb565IfOpaque(loaded)
            }
        }

        if (signal.isCanceled) return null

        // Legacy fallback (API 24-28)
        @Suppress("DEPRECATION")
        val legacy = runCatching {
            if (item.isVideo) {
                MediaStore.Video.Thumbnails.getThumbnail(
                    contentResolver,
                    item.id,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                )
            } else {
                MediaStore.Images.Thumbnails.getThumbnail(
                    contentResolver,
                    item.id,
                    MediaStore.Images.Thumbnails.MINI_KIND,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                )
            }
        }.getOrNull()

        return legacy?.let { toRgb565IfOpaque(it) }
    }

    private fun decodeVideoPreview(
        uri: Uri,
        maxDimensionPx: Int,
        signal: CancellationSignal
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return runCatching {
                val target = maxDimensionPx.coerceAtMost(1280)
                contentResolver.loadThumbnail(uri, Size(target, target), signal)
            }.getOrNull()
        }
        return null
    }

    private fun decodeFullImage(
        uri: Uri,
        maxDimensionPx: Int,
        signal: CancellationSignal
    ): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (signal.isCanceled || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@runCatching null
            }

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decoded = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return@runCatching null

            if (signal.isCanceled) {
                decoded.recycle()
                return@runCatching null
            }

            val orientation = runCatching {
                contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            applyExifOrientation(decoded, orientation)
        }.getOrNull()
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }

    private fun toRgb565IfOpaque(src: Bitmap): Bitmap {
        if (src.config == Bitmap.Config.RGB_565 || src.hasAlpha()) return src
        return runCatching {
            val copy = src.copy(Bitmap.Config.RGB_565, false)
            if (copy != null) {
                if (copy !== src) src.recycle()
                copy
            } else {
                src
            }
        }.getOrDefault(src)
    }

    private fun readFromDisk(key: String): Bitmap? {
        val file = File(diskCacheDir, "$key.jpg")
        if (!file.exists()) return null
        return runCatching {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            )
        }.getOrNull()
    }

    private fun writeToDisk(key: String, bitmap: Bitmap) {
        val file = File(diskCacheDir, "$key.jpg")
        runCatching {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
        }
    }

    private fun bucketSize(px: Int): Int {
        return when {
            px <= 256 -> 256
            px <= 384 -> 384
            px <= 512 -> 512
            else -> 640
        }
    }

    private fun thumbKey(item: MediaItem, bucketPx: Int): String = "${item.cacheKey}_$bucketPx"

    companion object {
        fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
            var inSampleSize = 1
            val largest = max(width, height)
            if (largest > maxDim) {
                val half = largest / 2
                while (half / inSampleSize >= maxDim) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize.coerceAtLeast(1)
        }
    }
}
