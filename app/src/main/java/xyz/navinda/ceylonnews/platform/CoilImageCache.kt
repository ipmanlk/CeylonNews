package xyz.navinda.ceylonnews.platform

import android.content.Context
import coil3.SingletonImageLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.cache.ImageCache

/** The image loader's bounded disk cache, seen through the data layer's seam. */
@Singleton
class CoilImageCache @Inject constructor(@ApplicationContext private val context: Context) :
    ImageCache {
    companion object {
        const val SOFT_BUDGET_BYTES = 55L * 1024 * 1024
        const val HARD_BUDGET_BYTES = 75L * 1024 * 1024
    }

    override suspend fun sizeBytes(): Long =
        SingletonImageLoader.get(context).diskCache?.size ?: 0L

    override suspend fun clear() {
        SingletonImageLoader.get(context).diskCache?.clear()
    }
}
