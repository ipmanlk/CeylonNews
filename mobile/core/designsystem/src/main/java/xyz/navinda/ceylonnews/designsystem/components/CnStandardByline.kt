package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * The standard card's byline: a clickable source line with the recency and
 * reading time gathered on one left-aligned line beneath it. The read state is
 * carried in the description rather than as a visible word, so it can never sit
 * next to the reading time and read as "4 min read Read".
 */
@Composable
internal fun CnStandardByline(
    source: String,
    meta: String,
    metaSecondary: String?,
    isRead: Boolean,
    readLabel: String?,
    onSourceClick: (() -> Unit)?,
    sourceClickLabel: String?
) {
    val palette = LocalCnColors.current
    val sourceActionModifier = if (onSourceClick != null) {
        Modifier.cnClickable(
            onClick = onSourceClick,
            role = Role.Button,
            onClickLabel = sourceClickLabel,
            pressedScale = 1f
        )
    } else {
        Modifier
    }
    val bylineDescription = listOfNotNull(
        source.takeIf { it.isNotBlank() },
        meta.takeIf { it.isNotBlank() },
        metaSecondary?.takeIf { it.isNotBlank() }
    ).joinToString(", ")
    val metadata = listOfNotNull(
        meta.takeIf { it.isNotBlank() },
        metaSecondary?.takeIf { it.isNotBlank() }
    ).joinToString(" • ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CnSpacing.touchTarget)
            .semantics(mergeDescendants = true) {
                contentDescription = bylineDescription
            }
            .testTag("standardCardByline")
            .then(sourceActionModifier),
        verticalArrangement = Arrangement.Center
    ) {
        CnText(
            text = source,
            style = CnType.sourceLabel,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        if (metadata.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CnText(
                    text = metadata,
                    style = CnType.textSm,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isRead && !readLabel.isNullOrBlank()) {
                    CnReadMark(readLabel = readLabel, tint = palette.textSecondary)
                }
            }
        }
    }
}
