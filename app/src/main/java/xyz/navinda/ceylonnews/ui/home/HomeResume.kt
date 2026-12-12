package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.ReadingProgressBar

/** The smallest progress worth offering a resume for. */
private const val MIN_RESUME_PROGRESS = 0.05f

/** The resume strip belongs to the current filter, and never to an empty one. */
internal fun resumeForFilter(
    resume: ResumeEntry?,
    selectedIds: Set<String>
): ResumeEntry? = resume?.takeIf { entry ->
    entry.scroll >= MIN_RESUME_PROGRESS &&
        (selectedIds.isEmpty() || entry.article.sourceId in selectedIds)
}

/**
 * The compact continue-reading strip after the opening package. It keeps the
 * unfinished story one tap away without putting it ahead of today's news.
 */
@Composable
internal fun ResumeStrip(entry: ResumeEntry, onOpen: () -> Unit) {
    val palette = LocalCnColors.current
    val article = entry.article
    val percent = (entry.scroll * 100).toInt().coerceIn(1, 99)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = CnSpacing.containerPadding,
                end = CnSpacing.containerPadding,
                top = 24.dp
            )
            .clip(CnShape.md)
            .background(palette.accentLight)
            .cnClickable(
                onClick = onOpen,
                role = Role.Button,
                pressedScale = 0.995f
            )
            .padding(start = 16.dp, end = 16.dp, top = 14.dp)
            .testTag("continueReadingSection")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CnText(
                text = stringResource(R.string.home_continue_reading),
                style = CnType.textSm,
                color = palette.accent,
                modifier = Modifier.weight(1f)
            )
            CnText(
                text = pluralStringResource(R.plurals.home_percent_read, percent, percent),
                style = CnType.textSm,
                color = palette.accent
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        CnText(
            text = article.title,
            style = CnType.latestTitle,
            color = palette.textMain,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        CnText(
            text = article.sourceName,
            style = CnType.textSm,
            color = palette.textSecondary,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(12.dp))
        ReadingProgressBar(
            progress = entry.scroll,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
