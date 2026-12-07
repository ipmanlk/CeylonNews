package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.ReadingProgressBar
import xyz.navinda.ceylonnews.ui.common.progressFraction

/** The share of an article that counts as read to the end. */
internal const val FINISHED_FRACTION = 0.98f

/** The loaded article: hero, body panel, the original link and the related list. */
@Composable
fun ArticleContent(
    state: ArticleUiState,
    actions: ArticleActions,
    now: Long,
    modifier: Modifier = Modifier,
    articleId: String = "",
    startFraction: Float? = null,
    onProgress: (Float?) -> Unit = {}
) {
    val insets = LocalCnInsets.current
    var textSizeOpen by remember { mutableStateOf(false) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    val images = remember(state.article, state.blocks) {
        viewerImages(
            heroUrl = state.article?.imageUrl,
            heroAlt = state.article?.title,
            blocks = state.blocks,
            imageReferer = state.article?.imageReferer
        )
    }
    val openImage: (Int) -> Unit = { index ->
        if (index in images.indices) viewerIndex = index
    }
    // The hero leads the viewer list, so it opens the first photo; a missing
    // hero stays inert rather than opening an unrelated body photo.
    val heroClick: (() -> Unit)? = if (!state.article?.imageUrl.isNullOrBlank()) {
        { openImage(0) }
    } else {
        null
    }
    val scroller = rememberScrollState()
    val progress by remember {
        derivedStateOf { progressFraction(scroller.value, scroller.maxValue) }
    }
    // Restores the saved position once the body has laid out, then never
    // again, so rotation keeps the reader's live position instead of jumping.
    var restored by remember(articleId) { mutableStateOf(false) }
    LaunchedEffect(articleId, state.blocks.isNotEmpty(), startFraction) {
        if (!restored && startFraction != null && state.blocks.isNotEmpty() &&
            scroller.maxValue > 0
        ) {
            scroller.scrollTo((startFraction * scroller.maxValue).toInt())
            restored = true
        }
    }
    // Persists progress on leave; a finished read clears it and dismisses
    // the resume card. A short article with nothing to scroll counts finished.
    DisposableEffect(articleId) {
        onDispose {
            val fraction = if (scroller.maxValue > 0) {
                progressFraction(scroller.value, scroller.maxValue)
            } else {
                1f
            }
            onProgress(fraction.takeUnless { it >= FINISHED_FRACTION })
        }
    }
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .cnHazeSource()
                .verticalScroll(scroller)
        ) {
            ArticleHero(state, onImageClick = heroClick)
            ArticlePanel(state = state, actions = actions, now = now, onImageClick = { block ->
                openImage(images.indexOfFirst { it.url == block.url })
            })
        }
        ReadingProgressBar(
            progress = progress,
            modifier = Modifier.padding(top = insets.statusBarTop)
        )
        ArticleFloatingButtons(
            state = state,
            actions = actions,
            onTextSizeClick = { textSizeOpen = true },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    top = insets.articleButtonTop,
                    start = insets.articleButtonSide,
                    end = insets.articleButtonSide
                )
        )
        if (textSizeOpen) {
            val current = ArticleFontSize.entries.firstOrNull { it.sizeSp == state.fontSizeSp }
                ?: ArticleFontSize.Medium
            TextSizeSheet(
                current = current,
                onSelect = {
                    actions.onFontSizeChange(it)
                    textSizeOpen = false
                },
                onDismiss = { textSizeOpen = false }
            )
        }
        viewerIndex?.let { index ->
            ImageViewerDialog(
                images = images,
                startIndex = index,
                onDismiss = { viewerIndex = null }
            )
        }
    }
}
