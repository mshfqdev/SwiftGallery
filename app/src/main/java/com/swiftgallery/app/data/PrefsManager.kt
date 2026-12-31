package com.swiftgallery.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight offline preferences manager backed by SharedPreferences.
 * Avoids heavy database initialization on cold start.
 */
class PrefsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var albumColumns: Int
        get() = prefs.getInt(KEY_ALBUM_COLUMNS, 2).coerceIn(1, 4)
        set(value) = prefs.edit().putInt(KEY_ALBUM_COLUMNS, value.coerceIn(1, 4)).apply()

    var mediaColumns: Int
        get() = prefs.getInt(KEY_MEDIA_COLUMNS, 3).coerceIn(2, 6)
        set(value) = prefs.edit().putInt(KEY_MEDIA_COLUMNS, value.coerceIn(2, 6)).apply()

    var albumSortOrder: SortOrder
        get() = runCatching {
            SortOrder.valueOf(prefs.getString(KEY_ALBUM_SORT, SortOrder.DATE_DESC.name)!!)
        }.getOrDefault(SortOrder.DATE_DESC)
        set(value) = prefs.edit().putString(KEY_ALBUM_SORT, value.name).apply()

    var mediaSortOrder: SortOrder
        get() = runCatching {
            SortOrder.valueOf(prefs.getString(KEY_MEDIA_SORT, SortOrder.DATE_DESC.name)!!)
        }.getOrDefault(SortOrder.DATE_DESC)
        set(value) = prefs.edit().putString(KEY_MEDIA_SORT, value.name).apply()

    var amoledBlack: Boolean
        get() = prefs.getBoolean(KEY_AMOLED_BLACK, false)
        set(value) = prefs.edit().putBoolean(KEY_AMOLED_BLACK, value).apply()

    var showHiddenAlbums: Boolean
        get() = prefs.getBoolean(KEY_SHOW_HIDDEN, false)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_HIDDEN, value).apply()

    fun getFavoriteIds(): Set<Long> {
        val raw = prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet()
        return raw.mapNotNullTo(HashSet(raw.size)) { it.toLongOrNull() }
    }

    fun isFavorite(mediaId: Long): Boolean {
        val raw = prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: return false
        return raw.contains(mediaId.toString())
    }

    fun toggleFavorite(mediaId: Long): Boolean {
        val current = HashSet(prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet())
        val key = mediaId.toString()
        val nowFav = if (current.contains(key)) {
            current.remove(key)
            false
        } else {
            current.add(key)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        return nowFav
    }

    fun setFavorites(ids: Collection<Long>, favorite: Boolean) {
        val current = HashSet(prefs.getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet())
        if (favorite) {
            ids.forEach { current.add(it.toString()) }
        } else {
            ids.forEach { current.remove(it.toString()) }
        }
        prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
    }

    fun getHiddenBucketIds(): Set<String> {
        return HashSet(prefs.getStringSet(KEY_HIDDEN_BUCKETS, emptySet()) ?: emptySet())
    }

    fun toggleHiddenBucket(bucketId: String): Boolean {
        val current = HashSet(prefs.getStringSet(KEY_HIDDEN_BUCKETS, emptySet()) ?: emptySet())
        val nowHidden = if (current.contains(bucketId)) {
            current.remove(bucketId)
            false
        } else {
            current.add(bucketId)
            true
        }
        prefs.edit().putStringSet(KEY_HIDDEN_BUCKETS, current).apply()
        return nowHidden
    }

    companion object {
        private const val PREFS_NAME = "swift_gallery_prefs"
        private const val KEY_ALBUM_COLUMNS = "album_columns"
        private const val KEY_MEDIA_COLUMNS = "media_columns"
        private const val KEY_ALBUM_SORT = "album_sort"
        private const val KEY_MEDIA_SORT = "media_sort"
        private const val KEY_AMOLED_BLACK = "amoled_black"
        private const val KEY_SHOW_HIDDEN = "show_hidden"
        private const val KEY_FAVORITES = "favorite_ids"
        private const val KEY_HIDDEN_BUCKETS = "hidden_bucket_ids"
    }
}
