package xyz.navinda.ceylonnews.ui.article

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.article.ArticleFailure
import xyz.navinda.ceylonnews.data.article.FailureReason
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonSize
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnIcon
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The message shown for each stored-reader failure reason. */
internal fun failureMessageRes(reason: FailureReason): Int = when (reason) {
    FailureReason.OFFLINE -> R.string.article_failure_offline
    FailureReason.TIMEOUT -> R.string.article_failure_timeout
    FailureReason.NETWORK -> R.string.article_failure_network
    FailureReason.RATE_LIMITED -> R.string.article_failure_rate_limited
    FailureReason.ROBOTS -> R.string.article_failure_robots
    FailureReason.BOT_CHECK -> R.string.article_failure_bot_check
    FailureReason.NEEDS_FOREGROUND -> R.string.article_failure_needs_foreground
    FailureReason.TOO_LARGE -> R.string.article_failure_too_large
    FailureReason.OTHER_DOMAIN -> R.string.article_failure_other_domain
    FailureReason.WRONG_TYPE -> R.string.article_failure_wrong_type
    FailureReason.NO_ITEMS -> R.string.article_failure_no_items
    FailureReason.NO_BODY -> R.string.article_failure_no_body
    FailureReason.CHECKS_FAILED -> R.string.article_failure_checks_failed
    FailureReason.REFETCH -> R.string.article_failure_refetch
    FailureReason.REMOVED_BY_PUBLISHER -> R.string.article_failure_removed_by_publisher
    FailureReason.PUBLISHER_ERROR -> R.string.article_failure_publisher_error
    FailureReason.RECIPE_MISSING -> R.string.article_failure_recipe_missing
    FailureReason.UNKNOWN -> R.string.article_failure_unknown
}

/** Whether the reader may ask for another download for this failure. */
internal fun failureAllowsRetry(reason: FailureReason): Boolean = when (reason) {
    FailureReason.REMOVED_BY_PUBLISHER, FailureReason.RECIPE_MISSING -> false
    else -> true
}

/** The failure reason with its retry and publisher actions. */
@Composable
internal fun ArticleFailureNotice(
    failure: ArticleFailure,
    actions: ArticleActions,
    modifier: Modifier = Modifier
) {
    val palette = LocalCnColors.current
    val canRetry = failureAllowsRetry(failure.reason)
    val publisherUrl = failure.publisherUrl
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CnSpacing.md)
    ) {
        CnText(
            text = stringResource(failureMessageRes(failure.reason)),
            style = CnType.textSm,
            color = palette.textSecondary,
            textAlign = TextAlign.Center
        )
        if (canRetry) {
            CnButton(
                text = stringResource(R.string.article_retry),
                onClick = actions.onRetry,
                variant = CnButtonVariant.Primary,
                size = CnButtonSize.Normal,
                autoWidth = true
            )
            CnButton(
                text = stringResource(R.string.article_open_publisher),
                onClick = { actions.onReadOriginal(publisherUrl) },
                variant = CnButtonVariant.Outline,
                size = CnButtonSize.Normal,
                autoWidth = true,
                enabled = publisherUrl.isNotBlank()
            )
        } else {
            CnButton(
                text = stringResource(R.string.article_open_publisher),
                onClick = { actions.onReadOriginal(publisherUrl) },
                variant = CnButtonVariant.Primary,
                size = CnButtonSize.Normal,
                autoWidth = true,
                enabled = publisherUrl.isNotBlank()
            )
        }
    }
}

/** The whole-screen failure state for a story without a stored header. */
@Composable
internal fun ArticleFailureEmpty(
    failure: ArticleFailure?,
    actions: ArticleActions,
    modifier: Modifier = Modifier
) {
    if (failure == null) {
        ArticleMessage(
            message = stringResource(R.string.article_failed),
            actionLabel = stringResource(R.string.article_retry),
            onAction = actions.onRetry,
            modifier = modifier
        )
        return
    }
    val palette = LocalCnColors.current
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(horizontal = CnSpacing.containerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CnSpacing.lg)
        ) {
            CnIcon(
                icon = PhosphorIcons.warningCircle,
                contentDescription = null,
                size = 32.dp,
                tint = palette.textMuted
            )
            ArticleFailureNotice(failure = failure, actions = actions)
        }
    }
}

/** The fixed chip shown while an open story is checked for an update. */
@Composable
internal fun ArticleCheckingBadge(modifier: Modifier = Modifier) {
    val palette = LocalCnColors.current
    val label = stringResource(R.string.article_checking)
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .testTag("article-checking")
            .clip(shape)
            .background(palette.glassBackground)
            .border(1.dp, palette.glassBorder, shape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CnSpacing.sm)
    ) {
        CnSpinner(size = 14.dp)
        CnText(
            text = label,
            style = CnType.textSm,
            color = palette.textMain,
            maxLines = 1
        )
    }
}
