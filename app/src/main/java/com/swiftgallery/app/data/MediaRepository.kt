package com.swiftgallery.app.data

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * High-speed, offline-only MediaStore repository.
 *
 * Performance choices:
 * - Single projected query on MediaStore.Files (no slow recursive directory walking).
 * - Pre-sized array collections and primitive column lookups outside the cursor loop.
 * - Debounced ContentObserver keeps the in-memory index fresh without hammering IO.
 * - Zero network code, zero third-party ORM overhead.
 */
class MediaRepository(
    context: Context,
    private val prefs: PrefsManager
) {
    private val contentResolver: ContentResolver = context.applicationContext.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _allItems = MutableStateFlow<List<MediaItem>>(emptyList())
    val allItems: StateFlow<List<MediaItem>> = _allItems.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastLoadDurationMs = MutableStateFlow(0L)
    val lastLoadDurationMs: StateFlow<Long> = _lastLoadDurationMs.asStateFlow()

    private var refreshJob: Job? = null
    private var observerRegistered = false

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scheduleDebouncedRefresh()
        }
    }

    fun registerObserver() {
        if (observerRegistered) return
        observerRegistered = true
        runCatching {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaObserver
            )
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaObserver
            )
        }
    }

    private fun scheduleDebouncedRefresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(350L)
            refreshNow()
        }
    }

    suspend fun refreshNow(): List<MediaItem> = withContext(Dispatchers.IO) {
        _isLoading.value = true
        val start = System.nanoTime()
        val items = queryAllMedia()
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        _allItems.value = items
        _lastLoadDurationMs.value = elapsedMs
        _isLoading.value = false
        items
    }

    /**
     * Queries images and videos via a single MediaStore.Files cursor projection
     * so we avoid two separate IPC round-trips and cross-query merge sorting.
     */
    private fun queryAllMedia(): List<MediaItem> {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }

        val projection = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.DISPLAY_NAME)
            add(MediaStore.Files.FileColumns.BUCKET_ID)
            add(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.Files.FileColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.DATE_MODIFIED)
            add(MediaStore.Files.FileColumns.SIZE)
            add(MediaStore.Files.FileColumns.MIME_TYPE)
            add(MediaStore.Files.FileColumns.WIDTH)
            add(MediaStore.Files.FileColumns.HEIGHT)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.Video.Media.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Files.FileColumns.RELATIVE_PATH)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR " +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        val results = ArrayList<MediaItem>(512)

        runCatching {
            contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
                val bucketNameCol =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val dateTakenCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
                val dateModifiedCol =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val widthCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.HEIGHT)
                val mediaTypeCol =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
                } else {
                    -1
                }

                results.ensureCapacity(cursor.count.coerceAtLeast(16))

                while (cursor.moveToNext()) {
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue

                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Media_$id"
                    val bucketId = cursor.getString(bucketIdCol) ?: "0"
                    val bucketName = cursor.getString(bucketNameCol) ?: "Other"
                    val dateTaken = if (dateTakenCol >= 0) cursor.getLong(dateTakenCol) else 0L
                    val dateModified = cursor.getLong(dateModifiedCol)
                    val mimeType = cursor.getString(mimeCol) ?: "image/*"
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val isVideo = cursor.getInt(mediaTypeCol) ==
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val duration = if (isVideo && durationCol >= 0) cursor.getLong(durationCol) else 0L
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""

                    results.add(
                        MediaItem(
                            id = id,
                            name = name,
                            bucketId = bucketId,
                            bucketName = bucketName,
                            dateTakenMs = dateTaken,
                            dateModifiedSec = dateModified,
                            sizeBytes = size,
                            mimeType = mimeType,
                            width = width,
                            height = height,
                            durationMs = duration,
                            isVideo = isVideo,
                            relativePath = relPath
                        )
                    )
                }
            }
        }

        return results
    }

    /**
     * Groups the indexed items into albums in a single O(n) pass.
     */
    fun buildAlbums(
        items: List<MediaItem> = _allItems.value,
        sortOrder: SortOrder = prefs.albumSortOrder,
        includeHidden: Boolean = prefs.showHiddenAlbums,
        query: String = ""
    ): List<Album> {
        if (items.isEmpty()) return emptyList()

        val hiddenBuckets = if (includeHidden) emptySet() else prefs.getHiddenBucketIds()
        val favoriteIds = prefs.getFavoriteIds()
        val normalizedQuery = query.trim().lowercase()

        val bucketCounts = HashMap<String, Int>(32)
        val bucketCovers = HashMap<String, MediaItem>(32)
        val bucketLatest = HashMap<String, Long>(32)
        val bucketNames = HashMap<String, String>(32)

        var allCover: MediaItem? = null
        var allLatest = 0L
        var allCount = 0

        var favCover: MediaItem? = null
        var favLatest = 0L
        var favCount = 0

        var videoCover: MediaItem? = null
        var videoLatest = 0L
        var videoCount = 0

        for (item in items) {
            val isHidden = hiddenBuckets.contains(item.bucketId)
            val ts = item.sortTimestampMs

            if (!isHidden) {
                allCount++
                if (allCover == null || ts > allLatest) {
                    allCover = item
                    allLatest = ts
                }

                if (favoriteIds.contains(item.id)) {
                    favCount++
                    if (favCover == null || ts > favLatest) {
                        favCover = item
                        favLatest = ts
                    }
                }

                if (item.isVideo) {
                    videoCount++
                    if (videoCover == null || ts > videoLatest) {
                        videoCover = item
                        videoLatest = ts
                    }
                }

                val bId = item.bucketId
                bucketCounts[bId] = (bucketCounts[bId] ?: 0) + 1
                val prevLatest = bucketLatest[bId] ?: -1L
                if (ts > prevLatest) {
                    bucketLatest[bId] = ts
                    bucketCovers[bId] = item
                }
                if (!bucketNames.containsKey(bId)) {
                    bucketNames[bId] = item.bucketName
                }
            }
        }

        val albums = ArrayList<Album>(bucketCounts.size + 3)

        // Add virtual shortcut albums at the top when no search query narrows them out
        if (allCover != null && matchesQuery("All Media", normalizedQuery)) {
            albums.add(
                Album(
                    id = VirtualAlbums.ALL_MEDIA,
                    name = "All Media",
                    count = allCount,
                    coverItem = allCover,
                    latestTimestampMs = allLatest,
                    isVirtual = true
                )
            )
        }
        if (favCover != null && matchesQuery("Favorites", normalizedQuery)) {
            albums.add(
                Album(
                    id = VirtualAlbums.FAVORITES,
                    name = "Favorites",
                    count = favCount,
                    coverItem = favCover,
                    latestTimestampMs = favLatest,
                    isVirtual = true
                )
            )
        }
        if (videoCover != null && matchesQuery("Videos", normalizedQuery)) {
            albums.add(
                Album(
                    id = VirtualAlbums.VIDEOS,
                    name = "Videos",
                    count = videoCount,
                    coverItem = videoCover,
                    latestTimestampMs = videoLatest,
                    isVirtual = true
                )
            )
        }

        val realAlbums = ArrayList<Album>(bucketCounts.size)
        for ((bucketId, count) in bucketCounts) {
            val cover = bucketCovers[bucketId] ?: continue
            val name = bucketNames[bucketId] ?: "Other"
            if (!matchesQuery(name, normalizedQuery)) continue
            realAlbums.add(
                Album(
                    id = bucketId,
                    name = name,
                    count = count,
                    coverItem = cover,
                    latestTimestampMs = bucketLatest[bucketId] ?: 0L,
                    isVirtual = false
                )
            )
        }

        when (sortOrder) {
            SortOrder.DATE_DESC -> realAlbums.sortByDescending { it.latestTimestampMs }
            SortOrder.DATE_ASC -> realAlbums.sortBy { it.latestTimestampMs }
            SortOrder.NAME_ASC -> realAlbums.sortBy { it.name.lowercase() }
            SortOrder.NAME_DESC -> realAlbums.sortByDescending { it.name.lowercase() }
            SortOrder.COUNT_DESC -> realAlbums.sortByDescending { it.count }
            SortOrder.SIZE_DESC -> realAlbums.sortByDescending { it.count }
        }

        albums.addAll(realAlbums)
        return albums
    }

    /**
     * Filters and sorts media items for a given album (real or virtual).
     */
    fun getMediaForAlbum(
        albumId: String,
        items: List<MediaItem> = _allItems.value,
        sortOrder: SortOrder = prefs.mediaSortOrder,
        filter: MediaFilter = MediaFilter.ALL,
        query: String = ""
    ): List<MediaItem> {
        val favoriteIds = if (albumId == VirtualAlbums.FAVORITES || filter == MediaFilter.FAVORITES) {
            prefs.getFavoriteIds()
        } else {
            emptySet()
        }
        val hiddenBuckets = if (albumId == VirtualAlbums.ALL_MEDIA && !prefs.showHiddenAlbums) {
            prefs.getHiddenBucketIds()
        } else {
            emptySet()
        }
        val normalizedQuery = query.trim().lowercase()

        val filtered = ArrayList<MediaItem>()
        for (item in items) {
            val inAlbum = when (albumId) {
                VirtualAlbums.ALL_MEDIA -> !hiddenBuckets.contains(item.bucketId)
                VirtualAlbums.FAVORITES -> favoriteIds.contains(item.id)
                VirtualAlbums.VIDEOS -> item.isVideo
                else -> item.bucketId == albumId
            }
            if (!inAlbum) continue

            val passesFilter = when (filter) {
                MediaFilter.ALL -> true
                MediaFilter.PHOTOS -> !item.isVideo
                MediaFilter.VIDEOS -> item.isVideo
                MediaFilter.FAVORITES -> favoriteIds.contains(item.id)
            }
            if (!passesFilter) continue

            if (normalizedQuery.isNotEmpty() && !item.name.lowercase().contains(normalizedQuery)) {
                continue
            }

            filtered.add(item)
        }

        when (sortOrder) {
            SortOrder.DATE_DESC -> filtered.sortByDescending { it.sortTimestampMs }
            SortOrder.DATE_ASC -> filtered.sortBy { it.sortTimestampMs }
            SortOrder.NAME_ASC -> filtered.sortBy { it.name.lowercase() }
            SortOrder.NAME_DESC -> filtered.sortByDescending { it.name.lowercase() }
            SortOrder.SIZE_DESC -> filtered.sortByDescending { it.sizeBytes }
            SortOrder.COUNT_DESC -> filtered.sortByDescending { it.sortTimestampMs }
        }

        return filtered
    }

    fun removeItemsFromMemory(ids: Set<Long>) {
        if (ids.isEmpty()) return
        _allItems.value = _allItems.value.filterNot { ids.contains(it.id) }
    }

    private fun matchesQuery(text: String, normalizedQuery: String): Boolean {
        return normalizedQuery.isEmpty() || text.lowercase().contains(normalizedQuery)
    }
}
