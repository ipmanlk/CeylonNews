package xyz.navinda.ceylonnews.designsystem.icons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/**
 * A preview of every Phosphor icon in the inventory. Each row shows the regular
 * glyph at 24 dp, the fill glyph when one exists, and the regular glyph again at
 * 20 dp, so the two weights can be compared side by side.
 */
@Composable
fun PhosphorIconSheet(modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        CnText(text = "Phosphor icons", style = CnType.h3, color = palette.textMain)
        PhosphorIcons.all.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { icon ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CnIcon(
                                icon = icon,
                                contentDescription = null,
                                size = 24.dp,
                                tint = palette.textMain
                            )
                            if (icon.hasFill) {
                                CnIcon(
                                    icon = icon,
                                    contentDescription = null,
                                    fill = true,
                                    size = 24.dp,
                                    tint = palette.textMain
                                )
                            }
                            CnIcon(
                                icon = icon,
                                contentDescription = null,
                                size = 20.dp,
                                tint = palette.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}
