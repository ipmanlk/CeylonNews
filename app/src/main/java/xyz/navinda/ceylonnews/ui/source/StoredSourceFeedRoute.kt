package xyz.navinda.ceylonnews.ui.source

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi

/** One publisher's stored feed, with older stories loading as the reader scrolls. */
@Composable
fun StoredSourceFeedRoute(
    sourceId: String,
    sourceName: String,
    onBack: () -> Unit,
    onOpenArticle: (id: String, feedId: String) -> Unit,
    onOpenSource: (String, String) -> Unit,
    language: String? = null,
    viewModel: StoredSourceFeedViewModel = hiltViewModel()
) {
    LaunchedEffect(sourceId, language) {
        viewModel.openSource(sourceId, Language.fromCode(language))
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feedState by viewModel.feedState.collectAsStateWithLifecycle()
    val outage by viewModel.outage.collectAsStateWithLifecycle()
    val items = viewModel.feed.collectAsLazyPagingItems()
    val feedback = LocalFeedback.current
    val refreshFailedMessage = stringResource(R.string.feed_refresh_failed)
    LaunchedEffect(feedState.refreshFailed) {
        if (feedState.refreshFailed) {
            feedback.showToast(refreshFailedMessage)
            viewModel.consumeRefreshFailure()
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { viewModel.onPause() }
    }
    SourceFeedScreen(
        state = state.copy(
            sourceId = sourceId,
            sourceName = sourceName,
            outage = outage,
            networkOnline = feedState.network == NetworkState.READY
        ),
        items = items,
        actions = SourceFeedActions(
            onBack = onBack,
            onOpenArticle = { id -> onOpenArticle(id, feedState.slot) },
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource,
            onRefresh = viewModel::refreshSource
        ),
        session = FeedSessionUi(
            state = feedState,
            onScroll = viewModel::onScroll,
            onRetry = viewModel::retryFooter,
            onRefresh = viewModel::refreshSource,
            onKeepLooking = viewModel::keepLooking,
            onReleaseHeld = viewModel::releaseHeld
        ),
        resolvePosition = viewModel::positionOf
    )
    CardMenuDialog(menu = viewModel.menu)
}
