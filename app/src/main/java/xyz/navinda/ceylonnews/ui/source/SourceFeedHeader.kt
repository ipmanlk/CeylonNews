package xyz.navinda.ceylonnews.ui.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIconButton
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.GlassHeader

/** The publisher's name, a plain note when it has gone quiet, and the way back. */
@Composable
internal fun SourceFeedHeader(
    sourceName: String,
    note: String?,
    scrolled: Boolean,
    onBack: () -> Unit,
    onHeight: (Int) -> Unit
) {
    val palette = LocalCnColors.current
    GlassHeader(scrolled = scrolled, onHeight = onHeight) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm)
        ) {
            CnIconButton(
                icon = PhosphorIcons.arrowLeft,
                contentDescription = stringResource(R.string.article_back),
                onClick = onBack,
                tint = palette.textMain,
                autoMirror = true
            )
            Column(modifier = Modifier.weight(1f)) {
                CnText(
                    text = sourceName,
                    style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
                    color = palette.textMain,
                    heading = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (note != null) {
                    CnText(
                        text = note,
                        style = CnType.textSm,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
