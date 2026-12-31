package com.swiftgallery.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.swiftgallery.app.R
import com.swiftgallery.app.SwiftGalleryApp
import com.swiftgallery.app.data.FormatUtils
import com.swiftgallery.app.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val app by lazy { SwiftGalleryApp.instance }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applySystemBarPadding(binding.rootLayout)

        applyThemeBackground()
        binding.btnBack.setOnClickListener { finish() }

        binding.switchAmoled.isChecked = app.prefs.amoledBlack
        binding.switchAmoled.setOnCheckedChangeListener { _, checked ->
            app.prefs.amoledBlack = checked
            applyThemeBackground()
        }

        binding.switchShowHidden.isChecked = app.prefs.showHiddenAlbums
        binding.switchShowHidden.setOnCheckedChangeListener { _, checked ->
            app.prefs.showHiddenAlbums = checked
        }

        binding.btnClearCache.setOnClickListener {
            app.thumbLoader.clearAllCaches()
            Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show()
            updateCacheSize()
        }

        val count = app.repository.allItems.value.size
        val lastMs = app.repository.lastLoadDurationMs.value
        val hiddenCount = app.prefs.getHiddenBucketIds().size
        val favCount = app.prefs.getFavoriteIds().size
        binding.tvStatsSummary.text =
            "Indexed items: $count (last scan: ${lastMs}ms)\n" +
                "Favorites: $favCount • Hidden folders: $hiddenCount"

        updateCacheSize()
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

    private fun updateCacheSize() {
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) { app.thumbLoader.getDiskCacheSizeBytes() }
            binding.tvCacheSize.text =
                "Disk thumbnail cache: ${FormatUtils.formatFileSize(bytes)}"
        }
    }
}
