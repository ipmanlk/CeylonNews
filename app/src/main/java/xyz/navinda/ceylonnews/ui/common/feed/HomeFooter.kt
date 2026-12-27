package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnEmptyState
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType

/** The feed footer while the next page loads or fails. */
@Composable
internal fun HomeFooter(
    loadState: androidx.paging.CombinedLoadStates,
    onRetry: () -> Unit
) {
    val append = loadState.append
    Column(modifier = Modifier.fillMaxWidth()) {
        when (append) {
            is LoadState.Loading -> LoadingMoreRow()

            is LoadState.Error -> AppendErrorRow(onRetry = onRetry)

            else -> Unit
        }
    }
}

@Composable
private fun LoadingMoreRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = CnSpacing.lg),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnSpinner(size = 24.dp)
        Spacer(
            modifier = Modifier
                .width(CnSpacing.md)
        )
        CnText(
            text = stringResource(R.string.home_loading_more),
            style = CnType.textSm,
            color = LocalCnColors.current.textSecondary
        )
    }
}

@Composable
private fun AppendErrorRow(onRetry: () -> Unit) {
    val palette = LocalCnColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CnText(
            text = stringResource(R.string.home_error_more),
            style = CnType.textSm,
            color = palette.textSecondary,
            modifier = Modifier.weight(1f)
        )
        CnButton(
            text = stringResource(R.string.home_retry),
            onClick = onRetry,
            variant = CnButtonVariant.Outline,
            autoWidth = true
        )
    }
}

@Composable
internal fun HomeError(onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.home_error_title),
            icon = PhosphorIcons.warningCircle,
            subMessage = stringResource(R.string.home_error_body),
            actionLabel = stringResource(R.string.home_try_again),
            onAction = onRetry
        )
    }
}

@Composable
internal fun NoStoriesFromSources(onShowAll: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.home_no_source_stories_title),
            icon = PhosphorIcons.newspaperClipping,
            subMessage = stringResource(R.string.home_no_source_stories_body),
            actionLabel = stringResource(R.string.home_show_all_sources),
            onAction = onShowAll
        )
    }
}

@Composable
internal fun FeedEmptyState(
    isSourceFeed: Boolean = false,
    onRefresh: (() -> Unit)? = null
) {
    val subtitle = if (isSourceFeed) {
        R.string.source_feed_empty_body
    } else {
        R.string.feed_empty_body
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        CnEmptyState(
            message = stringResource(R.string.source_feed_empty_title),
            icon = PhosphorIcons.newspaperClipping,
            subMessage = stringResource(subtitle),
            actionLabel = onRefresh?.let { stringResource(R.string.feed_empty_refresh) },
            onAction = onRefresh
        )
    }
}
