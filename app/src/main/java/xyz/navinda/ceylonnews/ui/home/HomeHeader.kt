package xyz.navinda.ceylonnews.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ui.common.GlassHeader

/**
 * The date line above the title. While a quiet refresh runs over a list with stories, or the
 * first stories are still loading, the same line reports it so the header never changes size.
 */
@Composable
internal fun HomeHeader(
    scrolled: Boolean,
    date: String,
    checking: Boolean,
    loading: Boolean,
    onHeight: (Int) -> Unit
) {
    val palette = LocalCnColors.current
    val line = when {
        checking -> stringResource(R.string.home_checking_new_stories)
        loading -> stringResource(R.string.home_getting_latest_news)
        else -> date
    }
    GlassHeader(scrolled = scrolled, onHeight = onHeight) {
        Box(modifier = Modifier.fillMaxWidth()) {
            CnText(
                text = line,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag("home.headerLine"),
                style = CnType.headerSubtitle,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        CnText(
            text = stringResource(R.string.app_name),
            style = CnType.h1.copy(fontWeight = FontWeight.ExtraBold),
            color = palette.textMain,
            heading = true
        )
    }
}
