package com.swiftgallery.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.swiftgallery.app.R
import com.swiftgallery.app.SwiftGalleryApp
import com.swiftgallery.app.data.Album
import com.swiftgallery.app.data.SortOrder
import com.swiftgallery.app.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val app by lazy { SwiftGalleryApp.instance }
    private lateinit var adapter: AlbumAdapter
    private var currentQuery: String = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasMediaPermission()) {
            onPermissionGranted()
        } else {
            showPermissionState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applySystemBarPadding(binding.rootLayout)

        setupRecyclerView()
        setupToolbar()
        applyThemeBackground()

        binding.btnGrantPermission.setOnClickListener {
            requestMediaPermissions()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.repository.allItems.collect {
                        renderAlbums()
                    }
                }
                launch {
                    app.repository.lastLoadDurationMs.collect { ms ->
                        val count = app.repository.allItems.value.size
                        if (count > 0) {
                            binding.tvStats.text = "$count ITEMS · ${ms}MS"
                            binding.tvStats.visibility = View.VISIBLE
                        } else {
                            binding.tvStats.visibility = View.GONE
                        }
                    }
                }
            }
        }

        if (hasMediaPermission()) {
            onPermissionGranted()
        } else {
            showPermissionState()
            requestMediaPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        applyThemeBackground()
        if (hasMediaPermission()) {
            renderAlbums()
        }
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
        adapter = AlbumAdapter(
            thumbLoader = app.thumbLoader,
            onClick = { album ->
                val intent = Intent(this, MediaGridActivity::class.java).apply {
                    putExtra(MediaGridActivity.EXTRA_ALBUM_ID, album.id)
                    putExtra(MediaGridActivity.EXTRA_ALBUM_NAME, album.name)
                }
                startActivity(intent)
            },
            onLongClick = { album ->
                if (!album.isVirtual) {
                    showAlbumOptions(album)
                }
            }
        )

        val cols = app.prefs.albumColumns
        adapter.thumbTargetPx = computeThumbPx(cols)

        binding.rvAlbums.apply {
            layoutManager = GridLayoutManager(this@MainActivity, cols)
            adapter = this@MainActivity.adapter
            setHasFixedSize(true)
            setItemViewCacheSize(16)
            itemAnimator = null
        }
    }

    private fun setupToolbar() {
        binding.btnSearch.setOnClickListener {
            val visible = binding.etSearch.visibility == View.VISIBLE
            if (visible) {
                binding.etSearch.setText("")
                binding.etSearch.visibility = View.GONE
                currentQuery = ""
                renderAlbums()
            } else {
                binding.etSearch.visibility = View.VISIBLE
                binding.etSearch.requestFocus()
            }
        }

        binding.etSearch.doAfterTextChanged { editable ->
            currentQuery = editable?.toString().orEmpty()
            renderAlbums()
        }

        binding.btnSort.setOnClickListener { showSortDialog() }
        binding.btnColumns.setOnClickListener { showColumnsDialog() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun showSortDialog() {
        val options = arrayOf(
            "Date (Newest first)",
            "Date (Oldest first)",
            "Name (A → Z)",
            "Name (Z → A)",
            "Item count (Most first)"
        )
        val orders = arrayOf(
            SortOrder.DATE_DESC,
            SortOrder.DATE_ASC,
            SortOrder.NAME_ASC,
            SortOrder.NAME_DESC,
            SortOrder.COUNT_DESC
        )
        val currentIdx = orders.indexOf(app.prefs.albumSortOrder).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Sort folders")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                app.prefs.albumSortOrder = orders[which]
                renderAlbums()
                dialog.dismiss()
            }
            .show()
    }

    private fun showColumnsDialog() {
        val options = arrayOf("1 column", "2 columns", "3 columns", "4 columns")
        val currentIdx = (app.prefs.albumColumns - 1).coerceIn(0, 3)

        AlertDialog.Builder(this)
            .setTitle("Folder columns")
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                val cols = which + 1
                app.prefs.albumColumns = cols
                adapter.thumbTargetPx = computeThumbPx(cols)
                (binding.rvAlbums.layoutManager as? GridLayoutManager)?.spanCount = cols
                adapter.notifyDataSetChanged()
                dialog.dismiss()
            }
            .show()
    }

    private fun showAlbumOptions(album: Album) {
        val isHidden = app.prefs.getHiddenBucketIds().contains(album.id)
        val label = if (isHidden) getString(R.string.unhide_folder) else getString(R.string.hide_folder)

        AlertDialog.Builder(this)
            .setTitle(album.name)
            .setItems(arrayOf(label)) { _, _ ->
                val nowHidden = app.prefs.toggleHiddenBucket(album.id)
                Toast.makeText(
                    this,
                    if (nowHidden) "Folder hidden from main view" else "Folder restored",
                    Toast.LENGTH_SHORT
                ).show()
                renderAlbums()
            }
            .show()
    }

    private fun renderAlbums() {
        val albums = app.repository.buildAlbums(query = currentQuery)
        adapter.submitList(albums)
        binding.tvEmpty.visibility =
            if (albums.isEmpty() && binding.layoutPermission.visibility == View.GONE) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun onPermissionGranted() {
        binding.layoutPermission.visibility = View.GONE
        binding.rvAlbums.visibility = View.VISIBLE
        app.repository.registerObserver()
        lifecycleScope.launch {
            app.repository.refreshNow()
        }
    }

    private fun showPermissionState() {
        binding.layoutPermission.visibility = View.VISIBLE
        binding.rvAlbums.visibility = View.GONE
        binding.tvEmpty.visibility = View.GONE
    }

    private fun hasMediaPermission(): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                val images = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_IMAGES
                ) == PackageManager.PERMISSION_GRANTED
                val videos = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
                val selected = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
                images || videos || selected
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                val images = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_IMAGES
                ) == PackageManager.PERMISSION_GRANTED
                val videos = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
                images || videos
            }
            else -> {
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private fun requestMediaPermissions() {
        val perms = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms)
    }

    private fun computeThumbPx(columns: Int): Int {
        val width = resources.displayMetrics.widthPixels
        return (width / columns).coerceIn(200, 640)
    }
}
