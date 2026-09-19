package xyz.navinda.ceylonnews

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import dagger.hilt.android.HiltAndroidApp
import okio.Path.Companion.toOkioPath

/**
 * The application object. Hilt builds the dependency graph here, so nothing else
 * constructs app-wide objects by hand. It also owns the image loader and its
 * bounded disk cache, which the Settings screen counts and clears.
 */
@HiltAndroidApp
class CeylonNewsApp :
    Application(),
    SingletonImageLoader.Factory {
    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                .maxSizeBytes(64L * 1024 * 1024)
                .build()
        }
        .build()
}
