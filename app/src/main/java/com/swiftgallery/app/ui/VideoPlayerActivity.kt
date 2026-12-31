package com.swiftgallery.app.ui

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.swiftgallery.app.R
import com.swiftgallery.app.data.FormatUtils
import com.swiftgallery.app.databinding.ActivityVideoPlayerBinding

/**
 * Lightweight native in-app video player backed by Android's built-in VideoView.
 * Pure AMOLED darkroom chrome with zero extra library overhead.
 */
class VideoPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoPlayerBinding
    private val handler = Handler(Looper.getMainLooper())
    private var controlsVisible = true
    private var isSeeking = false
    private var resumePositionMs = 0

    private val progressUpdater = object : Runnable {
        override fun run() {
            if (!isSeeking && binding.videoView.isPlaying) {
                val pos = binding.videoView.currentPosition
                binding.seekBar.progress = pos
                binding.tvElapsed.text = FormatUtils.formatDuration(pos.toLong())
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        InsetsHelper.applyOverlayBarInsets(binding.topBar, binding.bottomBar)

        val uriStr = intent.getStringExtra(EXTRA_VIDEO_URI)
        val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: intent.data
        if (uri == null) {
            Toast.makeText(this, "Unable to open video", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.tvVideoTitle.text = intent.getStringExtra(EXTRA_VIDEO_TITLE)
            ?: uri.lastPathSegment
            ?: "Video"

        binding.btnBack.setOnClickListener { finish() }
        binding.tapOverlay.setOnClickListener { toggleControls() }
        binding.btnPlayPause.setOnClickListener { togglePlayPause() }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.tvElapsed.text = FormatUtils.formatDuration(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val target = seekBar?.progress ?: 0
                binding.videoView.seekTo(target)
                isSeeking = false
            }
        })

        binding.videoView.setVideoURI(uri)
        binding.videoView.setOnPreparedListener { mp ->
            mp.isLooping = false
            val duration = binding.videoView.duration.coerceAtLeast(0)
            binding.seekBar.max = duration
            binding.tvTotal.text = FormatUtils.formatDuration(duration.toLong())
            if (resumePositionMs > 0) {
                binding.videoView.seekTo(resumePositionMs)
            }
            binding.videoView.start()
            updatePlayPauseIcon(true)
            handler.post(progressUpdater)
        }

        binding.videoView.setOnCompletionListener {
            updatePlayPauseIcon(false)
            binding.seekBar.progress = binding.seekBar.max
            binding.tvElapsed.text = binding.tvTotal.text
            if (!controlsVisible) toggleControls()
        }

        binding.videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Cannot play this video format", Toast.LENGTH_SHORT).show()
            finish()
            true
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(progressUpdater)
        if (binding.videoView.isPlaying) {
            resumePositionMs = binding.videoView.currentPosition
            binding.videoView.pause()
            updatePlayPauseIcon(false)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressUpdater)
        binding.videoView.stopPlayback()
        super.onDestroy()
    }

    private fun togglePlayPause() {
        if (binding.videoView.isPlaying) {
            binding.videoView.pause()
            updatePlayPauseIcon(false)
        } else {
            binding.videoView.start()
            updatePlayPauseIcon(true)
            handler.post(progressUpdater)
        }
    }

    private fun updatePlayPauseIcon(isPlaying: Boolean) {
        binding.btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_pause_circle else R.drawable.ic_play_circle
        )
    }

    private fun toggleControls() {
        controlsVisible = !controlsVisible
        val vis = if (controlsVisible) View.VISIBLE else View.GONE
        binding.topBar.visibility = vis
        binding.bottomBar.visibility = vis
        binding.btnPlayPause.visibility = vis

        val controller = WindowInsetsControllerCompat(window, binding.root)
        if (controlsVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_VIDEO_TITLE = "extra_video_title"
    }
}
