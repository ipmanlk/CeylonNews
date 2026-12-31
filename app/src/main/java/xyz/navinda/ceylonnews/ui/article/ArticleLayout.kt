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
import androidx.compose.runtime.Composable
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
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonSize
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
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

@Composable
internal fun ArticleHero(
    state: ArticleUiState,
    onImageClick: (() -> Unit)? = null
) {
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
            crossfadeOnLoad = true,
            allowManualLoad = true
        )
    }
}

@Composable
internal fun ArticlePanel(
    state: ArticleUiState,
    actions: ArticleActions,
    now: Long,
    modifier: Modifier = Modifier,
    hasHero: Boolean = true,
    onImageClick: (ContentBlock.Image) -> Unit = {}
) {
    val article = state.article ?: return
    val palette = LocalCnColors.current
    val insets = LocalCnInsets.current
    val content = CnContentText.of(state.contentLanguage, state.customFont)
    val bodyStyle = CnType.articleBodyStyle(state.fontSizeSp).withContentFont(content)
    val topPadding = if (hasHero) 32.dp else insets.articleButtonTop + 56.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = if (hasHero) -CnSpacing.articlePanelBottom else 0.dp)
            .background(palette.background, CnShape.articlePanel)
            .padding(
                start = CnSpacing.containerPadding,
                end = CnSpacing.containerPadding,
                top = topPadding,
                bottom = maxOf(
                    insets.bodyBottom,
                    insets.articleControlBottom + CnSpacing.touchTarget + CnSpacing.sm
                )
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = CnSpacing.articleMaxWidth)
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
                    .padding(vertical = 20.dp)
                    .height(1.dp)
                    .background(palette.border)
            )
            val fallbackText = state.text?.takeIf { it.isNotBlank() }
            when {
                state.blocks.isNotEmpty() -> {
                    ArticleBody(
                        blocks = state.blocks,
                        bodyStyle = bodyStyle,
                        language = state.contentLanguage,
                        modifier = modifier,
                        onImageClick = onImageClick,
                        imageReferer = article.imageReferer
                    )
                    state.failure?.let { failure ->
                        ArticleFailureNotice(
                            failure = failure,
                            actions = actions,
                            modifier = Modifier.padding(top = CnSpacing.lg)
                        )
                    }
                }

                fallbackText != null -> {
                    CnText(
                        text = fallbackText,
                        style = bodyStyle,
                        color = palette.textSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    state.failure?.let { failure ->
                        ArticleFailureNotice(
                            failure = failure,
                            actions = actions,
                            modifier = Modifier.padding(top = CnSpacing.lg)
                        )
                    }
                }

                state.failed -> ArticleBodyError(
                    actions = actions,
                    failure = state.failure,
                    excerpt = article.excerpt
                )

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
            size = 18.dp,
            tint = palette.textSecondary
        )
        CnText(
            text = sourceName,
            style = CnType.sourceLabel,
            color = palette.textSecondary,
            maxLines = 1
        )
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
                icon = PhosphorIcons.bookOpen,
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
