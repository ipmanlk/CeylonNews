package xyz.navinda.ceylonnews.ui.article

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.CnToast
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.ArticleImage

/** One photo the viewer can show, with its spoken description if it has one. */
data class ViewerImage(val url: String?, val description: String?, val imageReferer: String? = null)

/**
 * Every viewable photo in reading order: the hero first, then each body image
 * including ones nested in lists and quotes. Blank alts become null so the
 * viewer falls back to the place label.
 */
fun viewerImages(
    heroUrl: String?,
    heroAlt: String?,
    blocks: List<ContentBlock>,
    imageReferer: String? = null
): List<ViewerImage> {
    val hero = heroUrl?.takeIf { it.isNotBlank() }?.let { url ->
        ViewerImage(url, heroAlt?.takeIf { it.isNotBlank() }, imageReferer)
    }
    return (listOfNotNull(hero) + blocks.flatMap { block -> blockImages(block, imageReferer) })
        .distinctBy(ViewerImage::url)
}

private fun blockImages(
    block: ContentBlock,
    imageReferer: String?
): List<ViewerImage> = when (block) {
    is ContentBlock.Image -> listOf(
        ViewerImage(block.url, block.alt.takeIf { it.isNotBlank() }, imageReferer)
    )

    is ContentBlock.ListBlock -> block.items.flatten().flatMap { child ->
        blockImages(child, imageReferer)
    }

    is ContentBlock.Quote -> block.blocks.flatMap { child -> blockImages(child, imageReferer) }

    else -> emptyList()
}

/**
 * The full-screen viewer: swipe between the article's photos, pinch or
 * double-tap to zoom, captions under each photo, and a close control. The
 * dialog owns back handling, and the manifest's back-callback flag gives it
 * the predictive-back animation; swiping pages pauses while zoomed.
 */
@Composable
fun ImageViewerDialog(
    images: List<ViewerImage>,
    startIndex: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(initialPage = startIndex) { images.size }
    var zoomed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pagerState.currentPage) { zoomed = false }
    val insets = LocalCnInsets.current
    val palette = LocalCnColors.current
    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(status) {
        if (status != null) {
            delay(2_500)
            status = null
        }
    }
    val scope = rememberCoroutineScope()
    val saver = remember(context) { GallerySaver(context) }
    val savedToast = stringResource(R.string.toast_gallery_saved)
    val failedToast = stringResource(R.string.toast_gallery_failed)
    val deniedToast = stringResource(R.string.toast_gallery_denied)
    fun storeCurrent() {
        val url = images.getOrNull(pagerState.currentPage)?.url ?: return
        scope.launch {
            val ok = saver.save(url)
            status = if (ok) savedToast else failedToast
        }
    }
    // API 28 still needs the legacy write permission; newer releases save
    // through MediaStore without one.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            storeCurrent()
        } else {
            status = deniedToast
        }
    }
    fun onSaveClick() {
        if (!needsGalleryPermission(Build.VERSION.SDK_INT)) {
            storeCurrent()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            storeCurrent()
        } else {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(CnColors.ViewerBackground)
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !zoomed,
                modifier = Modifier.fillMaxSize(),
                key = { index -> images[index].url ?: "image-$index" }
            ) { page ->
                val image = images[page]
                Column(modifier = Modifier.fillMaxSize()) {
                    ZoomableImage(
                        image = image,
                        place = stringResource(
                            R.string.viewer_place,
                            page + 1,
                            images.size
                        ),
                        onZoomedChange = { zoomed = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    ViewerCaption(
                        image = image,
                        page = page,
                        total = images.size
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(CnSpacing.md),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = insets.statusBarTop + CnSpacing.md,
                        end = insets.articleButtonSide
                    )
            ) {
                CnIconButton(
                    icon = PhosphorIcons.downloadSimple,
                    contentDescription = stringResource(R.string.viewer_save),
                    onClick = ::onSaveClick,
                    tint = palette.textMain,
                    background = palette.glassBackground,
                    borderColor = palette.glassBorder
                )
                CnIconButton(
                    icon = PhosphorIcons.x,
                    contentDescription = stringResource(R.string.viewer_close),
                    onClick = onDismiss,
                    tint = palette.textMain,
                    background = palette.glassBackground,
                    borderColor = palette.glassBorder
                )
            }
            CnToast(
                message = status.orEmpty(),
                visible = status != null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = insets.feedbackBottom)
            )
        }
    }
}

@Composable
private fun ViewerCaption(image: ViewerImage, page: Int, total: Int) {
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = CnSpacing.containerPadding,
                end = CnSpacing.containerPadding,
                bottom = insets.bodyBottom + CnSpacing.lg
            )
    ) {
        CnText(
            text = stringResource(R.string.viewer_place, page + 1, total),
            style = CnType.textSm,
            color = palette.heroMeta
        )
        image.description?.let { description ->
            Spacer(modifier = Modifier.height(CnSpacing.sm))
            CnText(
                text = description,
                style = CnType.body,
                color = palette.onAccent
            )
        }
    }
}

@Composable
private fun ZoomableImage(
    image: ViewerImage,
    place: String,
    onZoomedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { panChange, zoomChange, _, _ ->
        scale = (scale * zoomChange).coerceIn(1f, MAX_ZOOM)
        offset = if (scale > 1f) offset + panChange else Offset.Zero
        onZoomedChange(scale > 1f)
    }
    ArticleImage(
        url = image.url,
        contentDescription = image.description ?: place,
        referer = image.imageReferer,
        crossfadeOnLoad = true,
        allowManualLoad = true,
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else DOUBLE_TAP_ZOOM
                        offset = Offset.Zero
                        onZoomedChange(scale > 1f)
                    }
                )
            }
            .transformable(transform)
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            ),
        contentScale = ContentScale.Fit
    )
}

private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f
