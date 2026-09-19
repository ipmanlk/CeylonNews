package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.PlaceholderImage

/**
 * An article image. It shows a light panel while the image is arriving, and the
 * placeholder artwork only when the article has no image or the load fails, so
 * the "Image unavailable" art never flashes during an ordinary load.
 */
@Composable
fun ArticleImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderCaption: String? = null
) {
    if (url.isNullOrBlank()) {
        PlaceholderImage(
            modifier = modifier,
            contentDescription = contentDescription,
            caption = placeholderCaption
        )
        return
    }
    SubcomposeAsyncImage(
        model = url,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale
    ) {
        val imageState by painter.state.collectAsState()
        when (imageState) {
            is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent()

            is AsyncImagePainter.State.Error -> PlaceholderImage(
                modifier = Modifier.fillMaxSize(),
                caption = placeholderCaption
            )

            else -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LocalCnColors.current.borderLight)
            )
        }
    }
}
