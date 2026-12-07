package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.GlassHeader

@Composable
internal fun HomeHeader(scrolled: Boolean, date: String, onHeight: (Int) -> Unit) {
    val palette = LocalCnColors.current
    GlassHeader(scrolled = scrolled, onHeight = onHeight) {
        CnText(
            text = date,
            style = CnType.headerSubtitle,
            color = palette.textSecondary
        )
        CnText(
            text = stringResource(R.string.app_name),
            style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
            color = palette.textMain,
            heading = true
        )
    }
}
