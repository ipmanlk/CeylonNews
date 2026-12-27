package xyz.navinda.ceylonnews.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.components.cnClickable
import xyz.navinda.ceylonnews.designsystem.tokens.CnShadows
import xyz.navinda.ceylonnews.designsystem.tokens.CnShape
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.designsystem.tokens.cnShadow

/** The small undo bar a library screen shows after a reversible change. */
@Composable
fun CnUndoBar(
    message: String,
    undoLabel: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    Row(
        modifier = modifier
            .cnShadow(CnShadows.md, CnShape.full)
            .clip(CnShape.full)
            .background(palette.textMain)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CnText(
            text = message,
            style = CnType.pill,
            color = palette.card
        )
        CnText(
            text = undoLabel,
            style = CnType.pill,
            color = palette.card,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .cnClickable(onClick = onUndo, role = Role.Button)
                .padding(horizontal = 12.dp)
                .wrapContentHeight(),
            textAlign = TextAlign.Center
        )
    }
}
