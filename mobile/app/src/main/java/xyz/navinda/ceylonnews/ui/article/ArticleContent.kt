package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnBadge
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonSize
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.components.cnHazeSource
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.readMinutes
import xyz.navinda.ceylonnews.ui.common.timeDisplay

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

@Composable
private fun ArticleHero(state: ArticleUiState, onImageClick: (() -> Unit)? = null) {
    val article = state.article ?: return
    val openLabel = stringResource(R.string.viewer_open)
    var imageModifier = Modifier.fillMaxSize()
    if (onImageClick != null) {
        imageModifier = imageModifier.cnClickable(
            onClick = onImageClick,
            role = Role.Button,
            onClickLabel = openLabel,
            pressedScale = 1f
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(320.dp)
    ) {
        ArticleImage(
            url = article.imageUrl,
            contentDescription = null,
            modifier = imageModifier,
            contentScale = ContentScale.Crop,
            referer = article.imageReferer,
            crossfadeOnLoad = true
        )
    }
}

@Composable
private fun ArticlePanel(
    state: ArticleUiState,
    actions: ArticleActions,
    now: Long,
    onImageClick: (ContentBlock.Image) -> Unit = {}
) {
    val article = state.article ?: return
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    val content = CnContentText.of(state.contentLanguage, state.customFont)
    val bodyStyle = CnType.articleBodyStyle(state.fontSizeSp).withContentFont(content)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = -CnSpacing.articlePanelBottom)
            .background(palette.background, CnShape.articlePanel)
            .padding(
                start = CnSpacing.containerPadding,
                end = CnSpacing.containerPadding,
                top = 32.dp,
                bottom = insets.bodyBottom
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = CnSpacing.containerMaxWidth)
                .fillMaxWidth()
        ) {
            SourceBadgeRow(sourceName = article.sourceName)
            CnText(
                text = article.title,
                style = CnType.articleTitle.withContentFont(content),
                color = palette.textMain,
                modifier = Modifier.padding(bottom = CnSpacing.lg)
            )
            ArticleMetaRow(
                article = article,
                now = now,
                readMinutes = readMinutes(
                    article.language,
                    article.wordCount,
                    article.excerpt
                )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp)
                    .height(1.dp)
                    .background(palette.border)
            )
            when {
                state.blocks.isNotEmpty() -> ArticleBody(
                    blocks = state.blocks,
                    bodyStyle = bodyStyle,
                    language = state.contentLanguage,
                    onImageClick = onImageClick,
                    imageReferer = article.imageReferer
                )

                state.failed -> ArticleBodyError(onRetry = actions.onRetry)

                else -> ArticleBodyLoading()
            }
            ReadOriginalButton(
                sourceName = article.sourceName,
                url = article.url,
                onOpen = actions.onReadOriginal
            )
            RelatedSection(related = state.related, now = now, onClick = actions.onOpenArticle)
        }
    }
}

@Composable
private fun SourceBadgeRow(sourceName: String) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier.padding(bottom = CnSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CnIcon(
            icon = PhosphorIcons.newspaper,
            contentDescription = null,
            fill = true,
            size = 20.dp,
            tint = palette.accent
        )
        CnBadge(text = sourceName, solid = true)
    }
}

@Composable
private fun ArticleMetaRow(
    article: ArticleEntity,
    now: Long,
    readMinutes: Int?
) {
    val palette = LocalCnColors.current
    val timeLabel = articleTimeLabel(article.timeDisplay(), now)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CnSpacing.lg)
    ) {
        CnIcon(
            icon = PhosphorIcons.calendarBlank,
            contentDescription = null,
            size = 20.dp,
            tint = palette.textSecondary
        )
        CnText(
            text = timeLabel,
            style = CnType.articleMeta,
            color = palette.textSecondary,
            modifier = Modifier.semantics {
                contentDescription = timeLabel
            }
        )
        if (readMinutes != null) {
            CnIcon(
                icon = PhosphorIcons.clockCounterClockwise,
                contentDescription = null,
                size = 20.dp,
                tint = palette.textSecondary
            )
            CnText(
                text = pluralStringResource(R.plurals.read_time_minutes, readMinutes, readMinutes),
                style = CnType.articleMeta,
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun ReadOriginalButton(sourceName: String, url: String, onOpen: (String) -> Unit) {
    val palette = LocalCnColors.current
    val label = stringResource(R.string.article_read_original, sourceName)
    CnButton(
        onClick = { onOpen(url) },
        variant = CnButtonVariant.Outline,
        size = CnButtonSize.Large,
        enabled = url.isNotBlank(),
        modifier = Modifier.padding(top = CnSpacing.xl)
    ) {
        CnText(text = label, style = CnType.buttonLarge, color = palette.textMain)
        CnIcon(
            icon = PhosphorIcons.arrowSquareOut,
            contentDescription = null,
            size = 20.dp,
            tint = palette.textMain
        )
    }
}

@Composable
private fun RelatedSection(related: List<ArticleSummary>, now: Long, onClick: (String) -> Unit) {
    if (related.isEmpty()) return
    val palette = LocalCnColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.border)
        )
        CnSectionTitle(
            text = stringResource(R.string.article_related),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CnSpacing.xl, bottom = CnSpacing.lg)
        )
        related.forEach { summary ->
            val recency = articleTimeLabel(summary.timeDisplay(), now)
            CnCardCompact(
                title = summary.title,
                meta = "${summary.sourceName} • $recency",
                image = {
                    ArticleImage(
                        summary.imageUrl,
                        null,
                        Modifier.fillMaxSize(),
                        referer = summary.imageReferer,
                        crossfadeOnLoad = true
                    )
                },
                onClick = { onClick(summary.id) },
                modifier = Modifier.padding(bottom = CnSpacing.md)
            )
        }
    }
}
