package xyz.navinda.ceylonnews.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * An uppercase section heading with an optional trailing action, used above
 * each settings card and above the related-articles list. The stylesheet spaces
 * a heading with a top margin on the heading itself plus a bottom margin that
 * separates it from the card below, so the heading carries both as padding.
 */
@Composable
fun CnSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.padding(top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        CnText(
            text = text.uppercase(Locale.ROOT),
            style = CnType.sectionTitle,
            color = LocalCnColors.current.textMuted,
            modifier = Modifier.weight(1f),
            heading = true
        )
        if (action != null) {
            action()
        }
    }
}
