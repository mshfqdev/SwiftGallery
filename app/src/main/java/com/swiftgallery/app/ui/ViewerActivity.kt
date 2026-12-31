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
import android.widget.LinearLayout
import android.widget.TextView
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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swiftgallery.app.R
import com.swiftgallery.app.SwiftGalleryApp
import com.swiftgallery.app.data.FormatUtils
import com.swiftgallery.app.data.MediaItem
import com.swiftgallery.app.databinding.ActivityViewerBinding
import com.swiftgallery.app.databinding.ItemViewerPageBinding
import java.text.DateFormat
import java.util.Date
import java.util.Locale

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
        InsetsHelper.applyOverlayBarInsets(binding.topBar, binding.bottomBar)

        val incomingData = intent.data
        if (intent.action == Intent.ACTION_VIEW && incomingData != null) {
            externalUri = incomingData
            binding.tvFileName.text = incomingData.lastPathSegment ?: "Image"
            binding.tvCounter.text = "01 / 01"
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
        binding.btnInfo.setOnClickListener { showDetailsSheet() }
        binding.btnFavorite.setOnClickListener { toggleFavoriteCurrent() }
        binding.btnDelete.setOnClickListener { deleteCurrent() }
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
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
                    if (bmp != null && !bmp.isRecycled) {
                        holder.binding.ivPhoto.upgradeBitmap(bmp)
                    }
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
        binding.tvCounter.text = String.format(Locale.US, "%02d / %02d", position + 1, items.size)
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

    /**
     * Pure-AMOLED bottom sheet displaying crisp hairline-separated EXIF & file metadata.
     */
    private fun showDetailsSheet() {
        val sheet = BottomSheetDialog(this, R.style.Theme_SwiftGallery_BottomSheet)
        val view = layoutInflater.inflate(R.layout.dialog_media_details, null)
        sheet.setContentView(view)

        val tvTitle = view.findViewById<TextView>(R.id.tvDetailTitle)
        val tvSubtitle = view.findViewById<TextView>(R.id.tvDetailSubtitle)
        val container = view.findViewById<LinearLayout>(R.id.containerDetailRows)
        view.findViewById<View>(R.id.btnCloseDetails).setOnClickListener { sheet.dismiss() }

        val item = currentItem()
        if (item == null) {
            tvTitle.text = externalUri?.lastPathSegment ?: "Media"
            tvSubtitle.text = "EXTERNAL FILE"
            addDetailRow(container, "URI", externalUri?.toString() ?: "Unknown")
            sheet.show()
            return
        }

        tvTitle.text = item.name
        tvSubtitle.text = "${item.mimeType.uppercase(Locale.US)} · ${FormatUtils.formatFileSize(item.sizeBytes)}"

        val dateStr = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(item.sortTimestampMs))

        addDetailRow(container, "DATE", dateStr)
        addDetailRow(container, "FOLDER", item.bucketName)
        if (item.width > 0 && item.height > 0) {
            addDetailRow(container, "DIMENSIONS", "${item.width} × ${item.height} px")
        }
        if (item.isVideo && item.formattedDuration.isNotEmpty()) {
            addDetailRow(container, "DURATION", item.formattedDuration)
        }
        if (item.relativePath.isNotEmpty()) {
            addDetailRow(container, "PATH", item.relativePath)
        }

        if (!item.isVideo) {
            runCatching {
                contentResolver.openInputStream(item.contentUri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)
                    val fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
                    val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                    val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                    val focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)

                    if (!make.isNullOrBlank() || !model.isNullOrBlank()) {
                        val camera = listOfNotNull(make, model)
                            .distinct()
                            .joinToString(" ")
                        addDetailRow(container, "CAMERA", camera)
                    }

                    val shotParts = ArrayList<String>()
                    if (!fNumber.isNullOrBlank()) shotParts.add("f/$fNumber")
                    if (!exposure.isNullOrBlank()) shotParts.add("${exposure}s")
                    if (!iso.isNullOrBlank()) shotParts.add("ISO $iso")
                    if (!focal.isNullOrBlank()) {
                        val mm = focal.split("/").let {
                            if (it.size == 2) {
                                val num = it[0].toDoubleOrNull()
                                val den = it[1].toDoubleOrNull()
                                if (num != null && den != null && den != 0.0) {
                                    "${(num / den).toInt()}mm"
                                } else null
                            } else focal
                        }
                        if (!mm.isNullOrBlank()) shotParts.add(mm)
                    }
                    if (shotParts.isNotEmpty()) {
                        addDetailRow(container, "EXPOSURE", shotParts.joinToString(" · "))
                    }
                }
            }
        }

        sheet.show()
    }

    private fun addDetailRow(container: LinearLayout, label: String, value: String) {
        val row = layoutInflater.inflate(R.layout.item_detail_row, container, false)
        row.findViewById<TextView>(R.id.tvLabel).text = label
        row.findViewById<TextView>(R.id.tvValue).text = value
        container.addView(row)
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
            holder.bind(items[position])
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

            // Stage 1: Check ALL L1 RAM cache buckets so thumbnail appears immediately (zero flash)
            val cached = app.thumbLoader.getAnyCachedThumbnail(item)
            if (cached != null) {
                binding.ivPhoto.setImageBitmap(cached)
            } else {
                binding.ivPhoto.setImageBitmap(null)
            }

            // Stage 2: Decode full screen-fitted image and upgrade smoothly preserving zoom/pan
            loadSignal = app.thumbLoader.loadFullImage(
                uri = item.contentUri,
                isVideo = item.isVideo,
                maxDimensionPx = maxScreenDimension()
            ) { fullBitmap ->
                if (fullBitmap != null && !fullBitmap.isRecycled) {
                    binding.ivPhoto.upgradeBitmap(fullBitmap)
                }
            }

            if (item.isVideo) {
                binding.btnPlayVideo.visibility = View.VISIBLE
                binding.btnPlayVideo.setOnClickListener {
                    val intent = Intent(this@ViewerActivity, VideoPlayerActivity::class.java).apply {
                        putExtra(VideoPlayerActivity.EXTRA_VIDEO_URI, item.contentUri.toString())
                        putExtra(VideoPlayerActivity.EXTRA_VIDEO_TITLE, item.name)
                    }
                    startActivity(intent)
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
