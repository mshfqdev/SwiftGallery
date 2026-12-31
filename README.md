# SwiftGallery

A fast, lightweight, **100% offline** native Android gallery app built to replace sluggish official gallery apps.

## Highlights
- **Strictly Offline**: Zero `INTERNET` or `ACCESS_NETWORK_STATE` permissions. No ads, no telemetry, no cloud sync stalls.
- **Single-Query `MediaStore` Indexing**: Queries images and videos in one projected cursor with debounced `ContentObserver` updates.
- **Two-Tier Thumbnail Engine (`FastThumbLoader`)**:
  - L1 RAM cache (`LruCache`, 1/4 max heap, `RGB_565` bitmaps for 50% lower RAM usage).
  - L2 disk cache (`cacheDir/thumbs`) keyed by `id_dateModified_sizeBucket`.
  - Android 10+ native `ContentResolver.loadThumbnail` API + `CancellationSignal` cancellation on view recycle.
  - Scroll-aware throttling skips transient decodes during high-velocity flings.
- **Instant Full-Screen Viewer**: In-memory list handoff (prevents `TransactionTooLargeException` on large libraries), two-stage progressive loading, pinch/double-tap zoom, offline EXIF details, and Scoped Storage delete.
- **Simple Gallery Essentials**: Albums & virtual folders (All Media, Favorites, Videos), filter chips, instant search, sort options, configurable grid columns, hidden folders, multi-select batch actions, and AMOLED pure-black mode.

## Build & Test
```bash
gradle testDebugUnitTest assembleDebug assembleRelease
```

APK builds are also automated via GitHub Actions in `.github/workflows/build-release.yml`.
