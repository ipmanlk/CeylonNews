package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnGlassEdge
import xyz.navinda.ceylonnews.designsystem.components.CnGlassSurface
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.ui.common.ReadingProgressBar

/** The share of an article that counts as read to the end. */
internal const val FINISHED_FRACTION = 0.98f

/** How often the reader stores its position while the article stays open. */
private const val PROGRESS_SAVE_MILLIS = 3_000L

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
    val palette = LocalCnColors.current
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
    val scroller = rememberScrollState()
    val layoutMetrics = remember(articleId) { ArticleLayoutMetrics() }
    var viewportHeight by remember(articleId) { mutableIntStateOf(0) }
    val progressFraction: () -> Float = {
        if (layoutMetrics.measured) {
            bodyProgressFraction(
                scroll = scroller.value,
                bodyTop = layoutMetrics.bodyTop,
                bodyHeight = layoutMetrics.bodyHeight,
                viewportHeight = viewportHeight
            )
        } else {
            0f
        }
    }
    val scrollThreshold = with(LocalDensity.current) { 12.dp.roundToPx() }
    val scrolled by remember(scrollThreshold) {
        derivedStateOf { scroller.value > scrollThreshold }
    }
    val showHero = !state.article?.imageUrl.isNullOrBlank()
    // The hero leads the viewer list, so it opens the first photo; a hidden
    // hero stays inert rather than opening an unrelated body photo.
    val heroClick: (() -> Unit)? = if (showHero) {
        { openImage(0) }
    } else {
        null
    }
    val bodyLoaded = state.article != null &&
        (state.blocks.isNotEmpty() || !state.text.isNullOrBlank())
    // Restores the saved position once the body has laid out, then never
    // again, so rotation keeps the reader's live position instead of jumping.
    var restored by remember(articleId) { mutableStateOf(false) }
    LaunchedEffect(
        articleId,
        bodyLoaded,
        layoutMetrics.measured,
        startFraction,
        scroller.maxValue
    ) {
        if (!restored && bodyLoaded && layoutMetrics.measured && startFraction != null) {
            if (scroller.maxValue > 0) {
                scroller.scrollTo(
                    bodyRestoreScroll(
                        fraction = startFraction,
                        bodyTop = layoutMetrics.bodyTop,
                        bodyHeight = layoutMetrics.bodyHeight,
                        viewportHeight = viewportHeight,
                        maxScroll = scroller.maxValue
                    )
                )
            }
            restored = true
        }
    }
    // A loaded body keeps its own progress. Loading and error states never
    // overwrite a saved position, and an unrestored row is left untouched.
    val canSaveProgress = bodyLoaded && layoutMetrics.measured &&
        (startFraction == null || restored)
    val progressSnapshot = remember(articleId) { ArticleProgressSnapshot() }
    SideEffect {
        progressSnapshot.canSave = canSaveProgress
        progressSnapshot.callback = onProgress
    }
    LaunchedEffect(articleId, canSaveProgress, layoutMetrics.measured) {
        if (!canSaveProgress) return@LaunchedEffect
        snapshotFlow {
            bodyProgressFraction(
                scroll = scroller.value,
                bodyTop = layoutMetrics.bodyTop,
                bodyHeight = layoutMetrics.bodyHeight,
                viewportHeight = viewportHeight
            )
        }.collect { fraction ->
            progressSnapshot.fraction = fraction.takeUnless { it >= FINISHED_FRACTION }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, articleId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) progressSnapshot.persist()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // A periodic save covers process death, and the disposal save keeps the
    // position when the reader moves to another screen inside the app.
    LaunchedEffect(articleId, canSaveProgress) {
        if (!canSaveProgress) return@LaunchedEffect
        while (true) {
            delay(PROGRESS_SAVE_MILLIS)
            progressSnapshot.persist()
        }
    }
    DisposableEffect(articleId) {
        val snapshot = progressSnapshot
        onDispose { snapshot.persist() }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                viewportHeight = coordinates.size.height
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("article-scroll")
                .cnHazeSource()
                .onGloballyPositioned { coordinates ->
                    layoutMetrics.content = coordinates
                    layoutMetrics.update()
                }
                .verticalScroll(scroller)
        ) {
            if (showHero) {
                ArticleHero(state = state, onImageClick = heroClick)
            }
            ArticlePanel(
                state = state,
                actions = actions,
                now = now,
                hasHero = showHero,
                modifier = Modifier.onGloballyPositioned { coordinates ->
                    layoutMetrics.body = coordinates
                    layoutMetrics.update()
                },
                onImageClick = { block ->
                    openImage(images.indexOfFirst { it.url == block.url })
                }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(insets.statusBarTop + 12.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            palette.background.copy(alpha = 0.94f),
                            Color.Transparent
                        )
                    )
                )
        )
        if (scrolled) {
            CnGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(insets.articleButtonTop + 64.dp),
                edge = CnGlassEdge.Bottom
            )
        }
        ReadingProgressBar(
            progress = progressFraction,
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

/** The body's position inside the scrolling content, kept between layout passes. */
private class ArticleLayoutMetrics {
    var content: LayoutCoordinates? = null
    var body: LayoutCoordinates? = null
    var bodyTop by mutableIntStateOf(0)
    var bodyHeight by mutableIntStateOf(0)
    var measured by mutableStateOf(false)

    fun update() {
        val contentCoordinates = content ?: return
        val bodyCoordinates = body ?: return
        if (!contentCoordinates.isAttached || !bodyCoordinates.isAttached) return
        bodyTop = contentCoordinates
            .localPositionOf(bodyCoordinates, Offset.Zero)
            .y
            .toInt()
        bodyHeight = bodyCoordinates.size.height
        measured = true
    }
}

/** The latest loaded progress, saved by the lifecycle and disposal hooks. */
private class ArticleProgressSnapshot {
    var canSave: Boolean = false
    var fraction: Float? = null
    var callback: (Float?) -> Unit = {}

    fun persist() {
        if (canSave) callback(fraction)
    }
}

/**
 * The read share of the article body: zero at its top and full once its bottom
 * reaches the viewport bottom. A body shorter than the viewport counts as read
 * when it is fully visible.
 */
internal fun bodyProgressFraction(
    scroll: Int,
    bodyTop: Int,
    bodyHeight: Int,
    viewportHeight: Int
): Float {
    if (bodyHeight <= 0) return 0f
    val travel = bodyHeight - viewportHeight
    if (travel <= 0) {
        return if (scroll + viewportHeight >= bodyTop + bodyHeight) 1f else 0f
    }
    return ((scroll - bodyTop).toFloat() / travel).coerceIn(0f, 1f)
}

/** The scroll offset that restores a stored body share, clamped to the article. */
internal fun bodyRestoreScroll(
    fraction: Float,
    bodyTop: Int,
    bodyHeight: Int,
    viewportHeight: Int,
    maxScroll: Int
): Int {
    if (maxScroll <= 0) return 0
    val clamped = fraction.coerceIn(0f, 1f)
    if (clamped <= 0f) return 0
    val travel = bodyHeight - viewportHeight
    val target = if (travel > 0) {
        bodyTop + (clamped * travel).toInt()
    } else {
        (clamped * maxScroll).toInt()
    }
    return target.coerceIn(0, maxScroll)
}
