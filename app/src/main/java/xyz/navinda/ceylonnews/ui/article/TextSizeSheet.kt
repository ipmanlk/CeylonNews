package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSheet
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.fontSizeName

/**
 * The in-article text-size sheet. The preview line renders at the current size
 * so a choice is visible before it is made, and every row previews its own
 * size next to its name.
 */
@Composable
fun TextSizeSheet(
    current: ArticleFontSize,
    onSelect: (ArticleFontSize) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    CnSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            CnText(
                text = stringResource(R.string.article_text_size),
                style = CnType.modalTitle,
                color = palette.textMain,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
            CnText(
                text = stringResource(R.string.text_size_preview),
                style = CnType.body.copy(fontSize = current.sizeSp.sp),
                color = palette.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
            ArticleFontSize.entries.forEach { size ->
                val isSelected = size == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { selected = isSelected }
                        .cnClickable(
                            onClick = { onSelect(size) },
                            role = Role.RadioButton,
                            onClickLabel = fontSizeName(size),
                            pressedScale = 1f
                        )
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CnText(
                        text = fontSizeName(size),
                        style = CnType.settingLabel.copy(fontSize = size.sizeSp.sp),
                        color = if (isSelected) palette.accent else palette.textMain,
                        modifier = Modifier.weight(1f)
                    )
                    if (isSelected) {
                        CnIcon(
                            icon = PhosphorIcons.checkCircle,
                            contentDescription = null,
                            size = 20.dp,
                            tint = palette.accent
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(CnSpacing.sm))
        }
    }
}
