package com.swiftgallery.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.swiftgallery.app.data.MediaItem
import com.swiftgallery.app.databinding.ItemMediaBinding
import com.swiftgallery.app.media.FastThumbLoader

class MediaAdapter(
    private val thumbLoader: FastThumbLoader,
    private val onClick: (MediaItem, Int) -> Unit,
    private val onLongClick: (MediaItem, Int) -> Unit
) : ListAdapter<MediaItem, MediaAdapter.MediaViewHolder>(DIFF_CALLBACK) {

    var thumbTargetPx: Int = 320
    var favoriteIds: Set<Long> = emptySet()
    var selectedIds: Set<Long> = emptySet()
    var isFlinging: Boolean = false

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
        val binding = ItemMediaBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MediaViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: MediaViewHolder) {
        super.onViewRecycled(holder)
        thumbLoader.cancel(holder.binding.ivThumb)
    }

    inner class MediaViewHolder(
        val binding: ItemMediaBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundItem: MediaItem? = null

        init {
            binding.root.setOnClickListener {
                val item = boundItem ?: return@setOnClickListener
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(item, pos)
            }
            binding.root.setOnLongClickListener {
                val item = boundItem ?: return@setOnLongClickListener false
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onLongClick(item, pos)
                true
            }
        }

        fun bind(item: MediaItem) {
            boundItem = item
            thumbLoader.loadThumbnail(
                item = item,
                imageView = binding.ivThumb,
                targetPx = thumbTargetPx,
                deferDecode = isFlinging
            )

            if (item.isVideo && item.formattedDuration.isNotEmpty()) {
                binding.tvDuration.text = item.formattedDuration
                binding.tvDuration.visibility = View.VISIBLE
            } else {
                binding.tvDuration.visibility = View.GONE
            }

            binding.ivFavorite.visibility =
                if (favoriteIds.contains(item.id)) View.VISIBLE else View.GONE

            val selected = selectedIds.contains(item.id)
            binding.viewSelectedOverlay.visibility = if (selected) View.VISIBLE else View.GONE
            binding.ivSelectedCheck.visibility = if (selected) View.VISIBLE else View.GONE
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<MediaItem>() {
            override fun areItemsTheSame(oldItem: MediaItem, newItem: MediaItem): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: MediaItem, newItem: MediaItem): Boolean {
                return oldItem.dateModifiedSec == newItem.dateModifiedSec &&
                    oldItem.sizeBytes == newItem.sizeBytes
            }
        }
    }
}
