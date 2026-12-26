package xyz.navinda.ceylonnews.ui.common.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.designsystem.LocalCnColors
import xyz.navinda.ceylonnews.designsystem.components.CnButton
import xyz.navinda.ceylonnews.designsystem.components.CnButtonVariant
import xyz.navinda.ceylonnews.designsystem.components.CnSpinner
import xyz.navinda.ceylonnews.designsystem.components.CnText
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.CnType
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** Footer copy and actions for a new feed session. */
@Composable
internal fun SessionFooter(
    footer: FooterState,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onKeepLooking: () -> Unit,
    modifier: Modifier = Modifier
) {
    val message = when (footer) {
        FooterState.None -> return

        FooterState.Loading -> R.string.feed_session_loading

        is FooterState.SomeSetAside ->
            R.string.feed_session_set_aside

        is FooterState.Blocked -> when (footer.network) {
            NetworkState.OFFLINE -> R.string.feed_session_offline
            NetworkState.MOBILE_DATA_OFF -> R.string.feed_session_mobile_off
            NetworkState.DATA_SAVER -> R.string.feed_session_data_saver
            NetworkState.READY -> return
        }

        FooterState.BackOnline -> R.string.feed_session_back_online

        is FooterState.Failed -> R.string.feed_session_failed

        FooterState.DailyLimit -> R.string.feed_session_daily_limit

        FooterState.NothingUnread -> R.string.feed_session_nothing_unread

        is FooterState.End ->
            if (footer.withoutHistory.isEmpty()) {
                R.string.feed_session_end
            } else {
                R.string.feed_session_end_without_history
            }
    }
    val action = when (footer) {
        is FooterState.SomeSetAside, is FooterState.Failed -> onRetry
        FooterState.BackOnline -> onRefresh
        FooterState.NothingUnread -> onKeepLooking
        else -> null
    }
    val sourceNames = when (footer) {
        is FooterState.SomeSetAside -> footer.sources.joinToString()
        is FooterState.End -> footer.withoutHistory.joinToString()
        else -> ""
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CnSpacing.containerPadding, vertical = CnSpacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (footer == FooterState.Loading) {
            CnSpinner(size = 22.dp)
        }
        CnText(
            text = if (sourceNames.isEmpty()) {
                stringResource(message)
            } else {
                stringResource(message, sourceNames)
            },
            style = CnType.textSm,
            color = LocalCnColors.current.textSecondary,
            modifier = Modifier.weight(1f)
        )
        if (action != null) {
            CnButton(
                text = stringResource(
                    when (footer) {
                        FooterState.BackOnline -> R.string.feed_empty_refresh
                        FooterState.NothingUnread -> R.string.feed_session_keep_looking
                        else -> R.string.home_retry
                    }
                ),
                onClick = action,
                variant = CnButtonVariant.Outline,
                autoWidth = true
            )
        }
    }
}

/** The list footer: the session's own state, or the paging footer without a session. */
@Composable
internal fun FeedFooter(
    items: LazyPagingItems<FeedItem>,
    session: FeedSessionUi?,
    onLoadOlder: () -> Unit,
    archiveLoading: Boolean,
    archiveExhausted: Boolean
) {
    val append = items.loadState.append
    if (session == null || append is LoadState.Loading || append is LoadState.Error) {
        HomeFooter(
            loadState = items.loadState,
            itemCount = items.itemCount,
            onRetry = items::retry,
            onLoadOlder = onLoadOlder.takeIf { session == null },
            archiveLoading = archiveLoading,
            archiveExhausted = archiveExhausted,
            autoLoadOlder = session == null
        )
    } else if (items.itemCount > 0 || session.state.footer == FooterState.NothingUnread) {
        SessionFooter(
            footer = session.state.footer,
            onRetry = session.onRetry,
            onRefresh = session.onRefresh,
            onKeepLooking = session.onKeepLooking
        )
    }
}
