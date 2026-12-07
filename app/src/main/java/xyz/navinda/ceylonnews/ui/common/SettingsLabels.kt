package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleFontSize

@Composable
internal fun fontSizeName(size: ArticleFontSize): String = stringResource(
    when (size) {
        ArticleFontSize.Small -> R.string.settings_text_size_small
        ArticleFontSize.Medium -> R.string.settings_text_size_medium
        ArticleFontSize.Large -> R.string.settings_text_size_large
        ArticleFontSize.ExtraLarge -> R.string.settings_text_size_extra_large
    }
)
