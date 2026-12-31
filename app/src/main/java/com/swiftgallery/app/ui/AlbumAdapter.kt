package com.swiftgallery.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.swiftgallery.app.data.Album
import com.swiftgallery.app.databinding.ItemAlbumBinding
import com.swiftgallery.app.media.FastThumbLoader

class AlbumAdapter(
    private val thumbLoader: FastThumbLoader,
    private val onClick: (Album) -> Unit,
    private val onLongClick: (Album) -> Unit
) : ListAdapter<Album, AlbumAdapter.AlbumViewHolder>(DIFF_CALLBACK) {

    var thumbTargetPx: Int = 384

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
        val binding = ItemAlbumBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return AlbumViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: AlbumViewHolder) {
        super.onViewRecycled(holder)
        thumbLoader.cancel(holder.binding.ivCover)
    }

    inner class AlbumViewHolder(
        val binding: ItemAlbumBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundAlbum: Album? = null

        init {
            binding.root.setOnClickListener {
                boundAlbum?.let(onClick)
            }
            binding.root.setOnLongClickListener {
                boundAlbum?.let(onLongClick)
                true
            }
        }

        fun bind(album: Album) {
            boundAlbum = album
            binding.tvAlbumName.text = album.name
            binding.tvAlbumCount.text = if (album.count == 1) "1 item" else "${album.count} items"
            thumbLoader.loadThumbnail(album.coverItem, binding.ivCover, thumbTargetPx)
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<Album>() {
            override fun areItemsTheSame(oldItem: Album, newItem: Album): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: Album, newItem: Album): Boolean {
                return oldItem == newItem
            }
        }
    }
}
