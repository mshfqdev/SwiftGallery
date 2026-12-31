package com.swiftgallery.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.exifinterface.media.ExifInterface
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.swiftgallery.app.R
import com.swiftgallery.app.SwiftGalleryApp
import com.swiftgallery.app.data.FormatUtils
import com.swiftgallery.app.data.MediaItem
import com.swiftgallery.app.databinding.ActivityViewerBinding
import com.swiftgallery.app.databinding.ItemViewerPageBinding
import java.text.DateFormat
import java.util.Date

class ViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityViewerBinding
    private val app by lazy { SwiftGalleryApp.instance }

    private var items: MutableList<MediaItem> = mutableListOf()
    private var externalUri: Uri? = null
    private var chromeVisible = true
    private var pagerAdapter: ViewerPagerAdapter? = null
    private var pendingDeleteItem: MediaItem? = null

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingDeleteItem?.let { removeDeletedItem(it) }
        }
        pendingDeleteItem = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)

        val incomingData = intent.data
        if (intent.action == Intent.ACTION_VIEW && incomingData != null) {
            externalUri = incomingData
            binding.tvFileName.text = incomingData.lastPathSegment ?: "Image"
            binding.tvCounter.text = "1 / 1"
            binding.btnFavorite.visibility = View.GONE
            binding.btnDelete.visibility = View.GONE
            setupSingleExternalViewer(incomingData)
        } else {
            items = ViewerDataHolder.items.toMutableList()
            if (items.isEmpty()) {
                finish()
                return
            }
            val startPos = intent.getIntExtra(EXTRA_POSITION, 0).coerceIn(0, items.lastIndex)
            setupPagerViewer(startPos)
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnShare.setOnClickListener { shareCurrent() }
        binding.btnInfo.setOnClickListener { showInfoDialog() }
        binding.btnFavorite.setOnClickListener { toggleFavoriteCurrent() }
        binding.btnDelete.setOnClickListener { deleteCurrent() }
    }

    private fun setupSingleExternalViewer(uri: Uri) {
        val singleAdapter = object : RecyclerView.Adapter<SingleUriHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SingleUriHolder {
                val pageBinding = ItemViewerPageBinding.inflate(
                    LayoutInflater.from(parent.context), parent, false
                )
                return SingleUriHolder(pageBinding)
            }

            override fun onBindViewHolder(holder: SingleUriHolder, position: Int) {
                holder.binding.ivPhoto.onSingleTap = { toggleChrome() }
                val maxDim = maxScreenDimension()
                holder.signal?.cancel()
                holder.signal = app.thumbLoader.loadFullImage(uri, false, maxDim) { bmp ->
                    holder.binding.ivPhoto.setImageBitmap(bmp)
                }
            }

            override fun onViewRecycled(holder: SingleUriHolder) {
                holder.signal?.cancel()
                holder.binding.ivPhoto.setImageBitmap(null)
            }

            override fun getItemCount(): Int = 1
        }
        binding.viewPager.adapter = singleAdapter
    }

    private fun setupPagerViewer(startPos: Int) {
        pagerAdapter = ViewerPagerAdapter()
        binding.viewPager.apply {
            adapter = pagerAdapter
            offscreenPageLimit = 1
            setCurrentItem(startPos, false)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    updateHeader(position)
                }
            })
        }
        updateHeader(startPos)
    }

    private fun currentItem(): MediaItem? {
        val pos = binding.viewPager.currentItem
        return items.getOrNull(pos)
    }

    private fun updateHeader(position: Int) {
        val item = items.getOrNull(position) ?: return
        binding.tvFileName.text = item.name
        binding.tvCounter.text = "${position + 1} / ${items.size}"
        updateFavoriteIcon(item.id)
    }

    private fun updateFavoriteIcon(id: Long) {
        val fav = app.prefs.isFavorite(id)
        binding.btnFavorite.setImageResource(
            if (fav) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline
        )
    }

    private fun toggleFavoriteCurrent() {
        val item = currentItem() ?: return
        val nowFav = app.prefs.toggleFavorite(item.id)
        updateFavoriteIcon(item.id)
        Toast.makeText(
            this,
            if (nowFav) "Added to favorites" else "Removed from favorites",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun shareCurrent() {
        val uri = currentItem()?.contentUri ?: externalUri ?: return
        val mime = currentItem()?.mimeType ?: "image/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share"))
    }

    private fun deleteCurrent() {
        val item = currentItem() ?: return
        pendingDeleteItem = item
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pi = MediaStore.createDeleteRequest(contentResolver, listOf(item.contentUri))
            deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } else {
            AlertDialog.Builder(this)
                .setTitle("Delete ${item.name}?")
                .setPositiveButton(R.string.delete) { _, _ ->
                    runCatching { contentResolver.delete(item.contentUri, null, null) }
                    removeDeletedItem(item)
                    pendingDeleteItem = null
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun removeDeletedItem(item: MediaItem) {
        app.repository.removeItemsFromMemory(setOf(item.id))
        val idx = items.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            items.removeAt(idx)
            pagerAdapter?.notifyItemRemoved(idx)
            if (items.isEmpty()) {
                finish()
            } else {
                updateHeader(binding.viewPager.currentItem.coerceAtMost(items.lastIndex))
            }
        }
    }

    private fun showInfoDialog() {
        val item = currentItem()
        if (item == null) {
            AlertDialog.Builder(this)
                .setTitle("Details")
                .setMessage(externalUri?.toString() ?: "Unknown")
                .setPositiveButton("Close", null)
                .show()
            return
        }

        val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(item.sortTimestampMs))
        val sb = StringBuilder()
        sb.appendLine("Name: ${item.name}")
        sb.appendLine("Folder: ${item.bucketName}")
        if (item.relativePath.isNotEmpty()) sb.appendLine("Path: ${item.relativePath}")
        sb.appendLine("Size: ${FormatUtils.formatFileSize(item.sizeBytes)}")
        sb.appendLine("Type: ${item.mimeType}")
        if (item.width > 0 && item.height > 0) {
            sb.appendLine("Resolution: ${item.width} × ${item.height}")
        }
        if (item.isVideo && item.formattedDuration.isNotEmpty()) {
            sb.appendLine("Duration: ${item.formattedDuration}")
        }
        sb.appendLine("Date: $dateStr")

        // Read optional EXIF metadata offline
        if (!item.isVideo) {
            runCatching {
                contentResolver.openInputStream(item.contentUri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)
                    val fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
                    val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                    val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                    if (!make.isNullOrBlank() || !model.isNullOrBlank()) {
                        sb.appendLine("Camera: ${listOfNotNull(make, model).joinToString(" ")}")
                    }
                    if (!fNumber.isNullOrBlank()) sb.appendLine("Aperture: f/$fNumber")
                    if (!iso.isNullOrBlank()) sb.appendLine("ISO: $iso")
                    if (!exposure.isNullOrBlank()) sb.appendLine("Exposure: ${exposure}s")
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.info)
            .setMessage(sb.toString().trim())
            .setPositiveButton("Close", null)
            .show()
    }

    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        val vis = if (chromeVisible) View.VISIBLE else View.GONE
        binding.topBar.visibility = vis
        binding.bottomBar.visibility = vis

        val controller = WindowInsetsControllerCompat(window, binding.root)
        if (chromeVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun maxScreenDimension(): Int {
        val dm = resources.displayMetrics
        return maxOf(dm.widthPixels, dm.heightPixels).coerceIn(1080, 2560)
    }

    private inner class ViewerPagerAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val pageBinding = ItemViewerPageBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return PageHolder(pageBinding)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val item = items[position]
            holder.bind(item)
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.recycle()
        }

        override fun getItemCount(): Int = items.size
    }

    private inner class PageHolder(
        val binding: ItemViewerPageBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var loadSignal: CancellationSignal? = null

        fun bind(item: MediaItem) {
            loadSignal?.cancel()
            binding.ivPhoto.onSingleTap = { toggleChrome() }

            // Stage 1: Instant thumbnail from L1 RAM cache if available (zero blank flash)
            val cached = app.thumbLoader.getCachedThumbnail(item, 512)
                ?: app.thumbLoader.getCachedThumbnail(item, 384)
                ?: app.thumbLoader.getCachedThumbnail(item, 256)
            if (cached != null && !cached.isRecycled) {
                binding.ivPhoto.setImageBitmap(cached)
            } else {
                binding.ivPhoto.setImageBitmap(null)
            }

            // Stage 2: High-res screen-fitted decode on IO pool
            loadSignal = app.thumbLoader.loadFullImage(
                uri = item.contentUri,
                isVideo = item.isVideo,
                maxDimensionPx = maxScreenDimension()
            ) { fullBitmap ->
                if (fullBitmap != null && !fullBitmap.isRecycled) {
                    binding.ivPhoto.setImageBitmap(fullBitmap)
                }
            }

            if (item.isVideo) {
                binding.btnPlayVideo.visibility = View.VISIBLE
                binding.btnPlayVideo.setOnClickListener {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(item.contentUri, item.mimeType.ifBlank { "video/*" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { startActivity(intent) }
                        .onFailure {
                            Toast.makeText(
                                this@ViewerActivity,
                                "No video player found",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                }
            } else {
                binding.btnPlayVideo.visibility = View.GONE
            }
        }

        fun recycle() {
            loadSignal?.cancel()
            loadSignal = null
            binding.ivPhoto.setImageBitmap(null)
        }
    }

    private class SingleUriHolder(
        val binding: ItemViewerPageBinding,
        var signal: CancellationSignal? = null
    ) : RecyclerView.ViewHolder(binding.root)

    companion object {
        const val EXTRA_POSITION = "extra_position"
        const val EXTRA_ALBUM_NAME = "extra_album_name"
    }
}
