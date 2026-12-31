package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.article.ArticleFailure
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonSize
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The body area while its first page is being fetched. */
@Composable
internal fun ArticleBodyLoading() {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(
            CnSpacing.md,
            Alignment.CenterHorizontally
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnSpinner(size = 24.dp)
        CnText(
            text = stringResource(R.string.article_loading),
            style = CnType.textSm,
            color = palette.textMuted
        )
    }
}

/** Inline failure in the body, while the article header stays readable. */
@Composable
internal fun ArticleBodyError(
    actions: ArticleActions,
    failure: ArticleFailure? = null,
    excerpt: String? = null
) {
    val palette = LocalCnColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CnSpacing.lg)
    ) {
        excerpt?.takeIf { it.isNotBlank() }?.let { text ->
            CnText(
                text = text,
                style = CnType.textSm,
                color = palette.textSecondary,
                textAlign = TextAlign.Center
            )
        }
        if (failure != null) {
            ArticleFailureNotice(failure = failure, actions = actions)
        } else {
            CnText(
                text = stringResource(R.string.article_failed),
                style = CnType.textSm,
                color = palette.textMuted,
                textAlign = TextAlign.Center
            )
            CnButton(
                onClick = actions.onRetry,
                variant = CnButtonVariant.Outline,
                size = CnButtonSize.Normal,
                autoWidth = true
            ) {
                CnText(text = stringResource(R.string.article_retry), style = CnType.textSm)
            }
        }
    }
}
