package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.withContentFont
import xyz.navinda.ceylonnews.ui.common.feed.HomeRule

/** The smallest progress worth offering a resume for. */
private const val MIN_RESUME_PROGRESS = 0.05f

/** The resume row belongs to the current filter, and never to an empty one. */
internal fun resumeForFilter(
    resume: ResumeEntry?,
    sourceIds: Set<String>?
): ResumeEntry? = resume?.takeIf { entry ->
    entry.scroll >= MIN_RESUME_PROGRESS &&
        (sourceIds == null || entry.article.sourceId in sourceIds)
}

/**
 * The quiet continue-reading row after the opening package. It reads as a
 * return invitation on the page itself, not a second news card.
 */
@Composable
internal fun ResumeStrip(entry: ResumeEntry, onOpen: () -> Unit) {
    val palette = LocalCnColors.current
    val article = entry.article
    val percent = (entry.scroll * 100).toInt().coerceIn(1, 99)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding)
            .testTag("continueReadingSection")
    ) {
        HomeRule()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .cnClickable(
                    onClick = onOpen,
                    role = Role.Button,
                    onClickLabel = article.title,
                    pressedScale = 0.995f
                )
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CnText(
                    text = stringResource(R.string.home_continue_reading),
                    style = CnType.textSm.copy(fontWeight = FontWeight.Medium),
                    color = palette.accent
                )
                Spacer(modifier = Modifier.height(4.dp))
                CnText(
                    text = article.title,
                    style = CnType.latestTitle.withContentFont(LocalCnContentText.current),
                    color = palette.textMain,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                CnText(
                    text = article.sourceName + " · " +
                        pluralStringResource(R.plurals.home_percent_read, percent, percent),
                    style = CnType.textSm,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(CnSpacing.md))
            CnIcon(
                icon = PhosphorIcons.caretRight,
                contentDescription = null,
                size = 20.dp,
                tint = palette.textMuted,
                autoMirror = true
            )
        }
    }
}
