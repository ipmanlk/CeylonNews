package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.components.CnCardCompact
import xyz.navinda.ceylonnews.designsystem.components.CnSectionTitle
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.ui.common.ArticleImage
import xyz.navinda.ceylonnews.ui.common.ReadingProgressBar

/** The resume card belongs to the current filter, and never to an empty one. */
internal fun resumeForFilter(
    resume: ResumeEntry?,
    selectedIds: Set<String>,
    noSourcesSelected: Boolean
): ResumeEntry? = resume?.takeIf { entry ->
    !noSourcesSelected &&
        (selectedIds.isEmpty() || entry.article.sourceId in selectedIds)
}

/**
 * The continue-reading card above the feed: the newest unfinished article
 * with how far the reader got. Opening it restores the saved position, and
 * finishing the article dismisses the card.
 */
@Composable
internal fun ResumeRow(entry: ResumeEntry, now: Long, onOpen: () -> Unit) {
    val article = entry.article
    val percent = (entry.scroll * 100).toInt().coerceIn(1, 99)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = CnSpacing.xl)
            .testTag("continueReadingSection")
    ) {
        CnSectionTitle(
            text = stringResource(R.string.home_continue_reading),
            modifier = Modifier.padding(horizontal = CnSpacing.containerPadding)
        )
        Column(
            modifier = Modifier.padding(horizontal = CnSpacing.containerPadding)
        ) {
            CnCardCompact(
                title = article.title,
                meta = "${article.sourceName} • " +
                    pluralStringResource(R.plurals.home_percent_read, percent, percent),
                image = {
                    ArticleImage(
                        article.imageUrl,
                        null,
                        Modifier.fillMaxSize(),
                        referer = article.imageReferer
                    )
                },
                onClick = onOpen
            )
            ReadingProgressBar(
                progress = entry.scroll,
                modifier = Modifier.padding(top = CnSpacing.xs)
            )
        }
    }
}
