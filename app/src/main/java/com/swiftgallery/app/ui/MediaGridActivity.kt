package com.swiftgallery.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.swiftgallery.app.R
import com.swiftgallery.app.SwiftGalleryApp
import com.swiftgallery.app.data.MediaFilter
import com.swiftgallery.app.data.MediaItem
import com.swiftgallery.app.data.SortOrder
import com.swiftgallery.app.data.VirtualAlbums
import com.swiftgallery.app.databinding.ActivityMediaGridBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MediaGridActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMediaGridBinding
    private val app by lazy { SwiftGalleryApp.instance }
    private lateinit var adapter: MediaAdapter

    private var albumId: String = VirtualAlbums.ALL_MEDIA
    private var albumName: String = "All Media"
    private var currentFilter: MediaFilter = MediaFilter.ALL
    private var currentQuery: String = ""
    private var currentItems: List<MediaItem> = emptyList()
    private val selectedIds = LinkedHashSet<Long>()
    private var pendingDeleteIds: Set<Long> = emptySet()
    private var filterJob: Job? = null

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            app.repository.removeItemsFromMemory(pendingDeleteIds)
            clearSelection()
            Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
        }
        pendingDeleteIds = emptySet()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMediaGridBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applySystemBarPadding(binding.rootLayout)

        albumId = intent.getStringExtra(EXTRA_ALBUM_ID) ?: VirtualAlbums.ALL_MEDIA
        albumName = intent.getStringExtra(EXTRA_ALBUM_NAME) ?: "All Media"
        binding.tvTitle.text = albumName

        applyThemeBackground()
        setupRecyclerView()
        setupControls()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.allItems.collect {
                    renderMedia(scrollToTop = false)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyThemeBackground()
        adapter.favoriteIds = app.prefs.getFavoriteIds()
        renderMedia(scrollToTop = false)
    }

    private fun applyThemeBackground() {
        val bgColor = ContextCompat.getColor(
            this,
            if (app.prefs.amoledBlack) R.color.sg_bg_amoled else R.color.sg_bg_graphite
        )
        binding.rootLayout.setBackgroundColor(bgColor)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor
    }

    private fun setupRecyclerView() {
        adapter = MediaAdapter(
            thumbLoader = app.thumbLoader,
            onClick = { item, pos ->
                if (selectedIds.isNotEmpty()) {
                    toggleSelection(item.id)
                } else {
                    openViewer(pos)
                }
            },
            onLongClick = { item, _ ->
                toggleSelection(item.id)
            }
        )

        val cols = app.prefs.mediaColumns
        adapter.thumbTargetPx = computeThumbPx(cols)
        adapter.favoriteIds = app.prefs.getFavoriteIds()

        val layoutManager = GridLayoutManager(this, cols)
        binding.rvMedia.apply {
            this.layoutManager = layoutManager
            this.adapter = this@MediaGridActivity.adapter
            setHasFixedSize(true)
            setItemViewCacheSize(24)
            recycledViewPool.setMaxRecycledViews(0, 48)
            itemAnimator = null

            // Scroll-aware decoding: skip expensive decodes during high-velocity settling flings
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    val flinging = newState == RecyclerView.SCROLL_STATE_SETTLING
                    if (this@MediaGridActivity.adapter.isFlinging != flinging) {
                        this@MediaGridActivity.adapter.isFlinging = flinging
                        if (!flinging) {
                            val first = layoutManager.findFirstVisibleItemPosition()
                            val last = layoutManager.findLastVisibleItemPosition()
                            if (first != RecyclerView.NO_POSITION && last != RecyclerView.NO_POSITION) {
                                this@MediaGridActivity.adapter.notifyItemRangeChanged(
                                    first,
                                    (last - first + 1).coerceAtLeast(0)
                                )
                            }
                        }
                    }
                }
            })
        }
    }

    private fun setupControls() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnSearch.setOnClickListener {
            val visible = binding.etSearch.visibility == View.VISIBLE
            if (visible) {
                binding.etSearch.setText("")
                binding.etSearch.visibility = View.GONE
                currentQuery = ""
                renderMedia(scrollToTop = true)
            } else {
                binding.etSearch.visibility = View.VISIBLE
                binding.etSearch.requestFocus()
            }
        }

        binding.etSearch.doAfterTextChanged { editable ->
            currentQuery = editable?.toString().orEmpty()
            renderMedia(scrollToTop = true)
        }

        binding.btnSort.setOnClickListener { showSortDialog() }
        binding.btnColumns.setOnClickListener { showColumnsDialog() }

        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val newFilter = when (checkedIds.firstOrNull()) {
                R.id.chipPhotos -> MediaFilter.PHOTOS
                R.id.chipVideos -> MediaFilter.VIDEOS
                R.id.chipFavorites -> MediaFilter.FAVORITES
                else -> MediaFilter.ALL
            }
            if (newFilter != currentFilter) {
                currentFilter = newFilter
                renderMedia(scrollToTop = true)
            }
        }

        binding.btnCancelSelect.setOnClickListener { clearSelection() }

        binding.btnSelectFavorite.setOnClickListener {
            val favs = app.prefs.getFavoriteIds()
            val allAlreadyFav = selectedIds.all { favs.contains(it) }
            app.prefs.setFavorites(selectedIds, !allAlreadyFav)
            adapter.favoriteIds = app.prefs.getFavoriteIds()
            Toast.makeText(
                this,
                if (allAlreadyFav) "Removed from favorites" else "Added to favorites",
                Toast.LENGTH_SHORT
            ).show()
            clearSelection()
            renderMedia(scrollToTop = false)
        }

        binding.btnSelectShare.setOnClickListener { shareSelected() }
        binding.btnSelectDelete.setOnClickListener { deleteSelected() }
    }

    @Suppress("DEPRECATION")
    private fun openViewer(startPosition: Int) {
        ViewerDataHolder.items = currentItems
        val intent = Intent(this, ViewerActivity::class.java).apply {
            putExtra(ViewerActivity.EXTRA_POSITION, startPosition)
            putExtra(ViewerActivity.EXTRA_ALBUM_NAME, albumName)
        }
        startActivity(intent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun toggleSelection(id: Long) {
        if (!selectedIds.add(id)) {
            selectedIds.remove(id)
        }
        adapter.selectedIds = HashSet(selectedIds)
        updateSelectionUi()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selectedIds.clear()
        adapter.selectedIds = emptySet()
        updateSelectionUi()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionUi() {
        if (selectedIds.isEmpty()) {
            binding.toolbarNormal.visibility = View.VISIBLE
            binding.toolbarSelection.visibility = View.GONE
        } else {
            binding.toolbarNormal.visibility = View.GONE
            binding.toolbarSelection.visibility = View.VISIBLE
            binding.tvSelectionCount.text = "${selectedIds.size} SELECTED"
        }
    }

    private fun shareSelected() {
        val uris = ArrayList<Uri>(selectedIds.size)
        for (item in currentItems) {
            if (selectedIds.contains(item.id)) {
                uris.add(item.contentUri)
            }
        }
        if (uris.isEmpty()) return

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(Intent.createChooser(intent, "Share media"))
    }

    private fun deleteSelected() {
        val itemsToDelete = currentItems.filter { selectedIds.contains(it.id) }
        if (itemsToDelete.isEmpty()) return

        pendingDeleteIds = itemsToDelete.map { it.id }.toSet()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pi = MediaStore.createDeleteRequest(
                contentResolver,
                itemsToDelete.map { it.contentUri }
            )
            deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } else {
            AlertDialog.Builder(this)
                .setTitle("Delete ${itemsToDelete.size} item(s)?")
                .setMessage("This removes the selected files from your device.")
                .setPositiveButton(R.string.delete) { _, _ ->
                    itemsToDelete.forEach { item ->
                        runCatching { contentResolver.delete(item.contentUri, null, null) }
                    }
                    app.repository.removeItemsFromMemory(pendingDeleteIds)
                    pendingDeleteIds = emptySet()
                    clearSelection()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun showSortDialog() {
        val options = arrayOf(
            "Date (Newest first)",
            "Date (Oldest first)",
            "Name (A → Z)",
            "Name (Z → A)",
            "Size (Largest first)"
        )
        val orders = arrayOf(
            SortOrder.DATE_DESC,
            SortOrder.DATE_ASC,
            SortOrder.NAME_ASC,
            SortOrder.NAME_DESC,
            SortOrder.SIZE_DESC
        )
        val currentIdx = orders.indexOf(app.prefs.mediaSortOrder).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Sort media")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                app.prefs.mediaSortOrder = orders[which]
                renderMedia(scrollToTop = true)
                dialog.dismiss()
            }
            .show()
    }

    private fun showColumnsDialog() {
        val options = arrayOf("2 columns", "3 columns", "4 columns", "5 columns", "6 columns")
        val currentIdx = (app.prefs.mediaColumns - 2).coerceIn(0, 4)

        AlertDialog.Builder(this)
            .setTitle("Grid columns")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                val cols = which + 2
                app.prefs.mediaColumns = cols
                adapter.thumbTargetPx = computeThumbPx(cols)
                (binding.rvMedia.layoutManager as? GridLayoutManager)?.spanCount = cols
                adapter.notifyDataSetChanged()
                dialog.dismiss()
            }
            .show()
    }

    private fun renderMedia(scrollToTop: Boolean) {
        val activeAlbumId = albumId
        val activeFilter = currentFilter
        val activeQuery = currentQuery
        val favIds = app.prefs.getFavoriteIds()

        filterJob?.cancel()
        filterJob = lifecycleScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                app.repository.getMediaForAlbum(
                    albumId = activeAlbumId,
                    filter = activeFilter,
                    query = activeQuery
                )
            }
            currentItems = filtered
            adapter.favoriteIds = favIds
            adapter.replaceItems(filtered)
            if (scrollToTop) {
                binding.rvMedia.scrollToPosition(0)
            }
            binding.tvSubtitle.text =
                if (filtered.size == 1) "1 ITEM" else "${filtered.size} ITEMS"

            if (filtered.isEmpty()) {
                binding.rvMedia.visibility = View.GONE
                binding.tvEmpty.visibility = View.VISIBLE
            } else {
                binding.rvMedia.visibility = View.VISIBLE
                binding.tvEmpty.visibility = View.GONE
            }
        }
    }

    private fun computeThumbPx(columns: Int): Int {
        val width = resources.displayMetrics.widthPixels
        return (width / columns).coerceIn(160, 512)
    }

    companion object {
        const val EXTRA_ALBUM_ID = "extra_album_id"
        const val EXTRA_ALBUM_NAME = "extra_album_name"
    }
}
