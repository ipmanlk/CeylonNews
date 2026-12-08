package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.staticCompositionLocalOf
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.VideoLoading

/**
 * The current media policy shared by image and video composables. Until the
 * stored settings and the network state arrive, [ready] stays false so no
 * composable starts a network load the user may have turned off.
 */
data class DataPolicy(
    val images: ImageLoading = ImageLoading.Always,
    val video: VideoLoading = VideoLoading.WithArticle,
    val preloadArticles: Boolean = true,
    val metered: Boolean = false,
    val ready: Boolean = true
) {
    val canLoadImages: Boolean
        get() = ready && when (images) {
            ImageLoading.Always -> true
            ImageLoading.UnmeteredOnly -> !metered
            ImageLoading.Never -> false
        }

    val videoNeedsTap: Boolean
        get() = !ready || video == VideoLoading.TapToLoad
}

val LocalDataPolicy = staticCompositionLocalOf { DataPolicy() }
