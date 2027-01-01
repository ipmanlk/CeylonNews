package xyz.navinda.ceylonnews.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.ui.common.CardMenuDialog
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.OnScrollRequest
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi

/** Home on the stored feed. Articles open with this feed's slot so "next" follows it. */
@Composable
fun StoredHomeRoute(
    onOpenArticle: (id: String, feedId: String) -> Unit,
    onOpenSource: (String, String) -> Unit,
    onNewStories: (Int) -> Unit = {},
    scrollTick: Int = 0,
    viewModel: StoredHomeViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val feedState by viewModel.feedState.collectAsStateWithLifecycle()
    val items = viewModel.feed.collectAsLazyPagingItems()
    val resume by viewModel.resume.collectAsStateWithLifecycle()
    val feedback = LocalFeedback.current
    val refreshFailedMessage = stringResource(R.string.feed_refresh_failed)
    LaunchedEffect(state.refreshFailed) {
        if (state.refreshFailed) {
            feedback.showToast(refreshFailedMessage)
            viewModel.consumeRefreshFailure()
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { viewModel.onPause() }
    }
    // Asking for the top, from the tab, a shortcut or an alert, also shows held stories.
    OnScrollRequest(scrollTick) { viewModel.releaseHeld() }
    HomeScreen(
        state = state,
        items = items,
        refreshProgress = viewModel.progress,
        resume = resume,
        actions = HomeActions(
            onToggleSource = viewModel::toggleSource,
            onClearSources = viewModel::clearSources,
            onRefreshFeed = viewModel::refreshFeed,
            onOpenArticle = { id -> onOpenArticle(id, FeedRequest.DEFAULT_SLOT) },
            onSetHideRead = viewModel::setHideRead,
            onOpenMenu = viewModel::openMenu,
            onOpenSource = onOpenSource,
            onSaveSourceChoice = viewModel::setSourceChoice
        ),
        session = FeedSessionUi(
            state = feedState,
            onScroll = viewModel::onScroll,
            onRetry = viewModel::retryFooter,
            onRefresh = viewModel::refreshFeed,
            onKeepLooking = viewModel::keepLooking,
            onReleaseHeld = viewModel::releaseHeld
        ),
        scrollTick = scrollTick,
        onNewStories = onNewStories,
        resolvePosition = viewModel::positionOf
    )
    CardMenuDialog(menu = viewModel.menu)
}
