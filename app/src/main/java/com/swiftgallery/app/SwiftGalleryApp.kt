package com.swiftgallery.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.swiftgallery.app.data.MediaRepository
import com.swiftgallery.app.data.PrefsManager
import com.swiftgallery.app.media.FastThumbLoader

class SwiftGalleryApp : Application() {

    lateinit var prefs: PrefsManager
        private set

    lateinit var repository: MediaRepository
        private set

    lateinit var thumbLoader: FastThumbLoader
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

        prefs = PrefsManager(this)
        repository = MediaRepository(this, prefs)
        thumbLoader = FastThumbLoader(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        thumbLoader.onTrimMemory(level)
    }

    companion object {
        @Volatile
        lateinit var instance: SwiftGalleryApp
            private set
    }
}
