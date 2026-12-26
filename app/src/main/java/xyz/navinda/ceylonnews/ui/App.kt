package xyz.navinda.ceylonnews.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.library.StoredLinkTarget
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.designsystem.LocalCnHazeState
import xyz.navinda.ceylonnews.designsystem.components.CnBottomBar
import xyz.navinda.ceylonnews.designsystem.components.CnNavItem
import xyz.navinda.ceylonnews.designsystem.components.CnNavRail
import xyz.navinda.ceylonnews.designsystem.components.CnOfflineBanner
import xyz.navinda.ceylonnews.designsystem.icons.PhosphorIcons
import xyz.navinda.ceylonnews.designsystem.tokens.CnContentText
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing
import xyz.navinda.ceylonnews.designsystem.tokens.LocalCnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.cnSystemInsets
import xyz.navinda.ceylonnews.nav.AppNavDisplay
import xyz.navinda.ceylonnews.nav.Article
import xyz.navinda.ceylonnews.nav.DeepLink
import xyz.navinda.ceylonnews.nav.Home
import xyz.navinda.ceylonnews.nav.Licenses
import xyz.navinda.ceylonnews.nav.NavigationState
import xyz.navinda.ceylonnews.nav.ReadHistory
import xyz.navinda.ceylonnews.nav.Saved
import xyz.navinda.ceylonnews.nav.Search
import xyz.navinda.ceylonnews.nav.Settings
import xyz.navinda.ceylonnews.nav.SourceFeed
import xyz.navinda.ceylonnews.nav.TopLevelRoute
import xyz.navinda.ceylonnews.nav.rememberNavigationState
import xyz.navinda.ceylonnews.platform.work.FeedScreenCutover
import xyz.navinda.ceylonnews.ui.article.ArticleRoute
import xyz.navinda.ceylonnews.ui.common.FeedbackController
import xyz.navinda.ceylonnews.ui.common.FeedbackHost
import xyz.navinda.ceylonnews.ui.common.LibraryCutover
import xyz.navinda.ceylonnews.ui.common.LocalDataPolicy
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.LocalPlatformActions
import xyz.navinda.ceylonnews.ui.common.rememberPlatformActions
import xyz.navinda.ceylonnews.ui.history.HistoryRoute
import xyz.navinda.ceylonnews.ui.home.HomeRoute
import xyz.navinda.ceylonnews.ui.home.StoredHomeRoute
import xyz.navinda.ceylonnews.ui.language.LanguageRoute
import xyz.navinda.ceylonnews.ui.licenses.LicensesRoute
import xyz.navinda.ceylonnews.ui.saved.SavedRoute
import xyz.navinda.ceylonnews.ui.search.SearchRoute
import xyz.navinda.ceylonnews.ui.settings.SettingsRoute
import xyz.navinda.ceylonnews.ui.source.SourceFeedRoute
import xyz.navinda.ceylonnews.ui.source.StoredSourceFeedRoute

/**
 * The app root. It applies the stored theme and content text rules, sends a
 * first-run user to the language choice, and otherwise shows the tab shell.
 */
@Composable
fun CeylonNewsRoot(
    state: AppUiState,
    darkTheme: Boolean,
    startTab: TopLevelRoute = TopLevelRoute.Home,
    deepLink: DeepLink? = null,
    onConsumeDeepLink: () -> Unit = {}
) {
    val contentText = CnContentText.of(state.contentLanguage, state.customFont)
    CnTheme(
        darkTheme = darkTheme,
        amoled = state.theme == ThemeChoice.Black,
        contentText = contentText
    ) {
        if (state.showLanguage) {
            LanguageRoute()
        } else {
            MainScaffold(
                startTab = startTab,
                deepLink = deepLink,
                onConsumeDeepLink = onConsumeDeepLink
            )
        }
    }
}

@Composable
private fun MainScaffold(
    startTab: TopLevelRoute = TopLevelRoute.Home,
    deepLink: DeepLink? = null,
    onConsumeDeepLink: () -> Unit = {},
    connectivityViewModel: ConnectivityViewModel = hiltViewModel(),
    dataPolicyViewModel: DataPolicyViewModel = hiltViewModel()
) {
    val navigation = rememberNavigationState(startTab)
    val feedback = remember { FeedbackController() }
    val platformActions = rememberPlatformActions()
    val linkViewModel: LinkViewModel = hiltViewModel()
    val noBrowser = stringResource(R.string.toast_no_browser)
    // Routes each link once, cold or warm; consuming stops a recomposition
    // from pushing the article again.
    LaunchedEffect(deepLink) {
        if (deepLink != null) {
            if (deepLink is DeepLink.ArticleUrl && LibraryCutover.ENABLED) {
                when (val target = linkViewModel.resolveWebLink(deepLink.url)) {
                    is StoredLinkTarget.Story ->
                        navigation.openDeepLink(DeepLink.Article(target.articleId))

                    is StoredLinkTarget.Browser -> {
                        if (!platformActions.links.open(target.url)) {
                            feedback.showToast(noBrowser)
                        }
                    }

                    null -> Unit
                }
            } else {
                navigation.openDeepLink(deepLink)
            }
            onConsumeDeepLink()
        }
    }
    val isOnline by connectivityViewModel.isOnline.collectAsStateWithLifecycle()
    val dataPolicy by dataPolicyViewModel.policy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val systemInsets = cnSystemInsets()
    val hazeState = rememberHazeState()
    val exit: () -> Unit = { (context as? Activity)?.finish() }
    // Back from a tab root belongs to the shell: the NavDisplay only handles
    // back once its stack can pop, so without this the press would fall
    // through and close the app instead of moving to Home.
    BackHandler(
        enabled = navigation.active != TopLevelRoute.Home && navigation.atRoot(),
        onBack = { navigation.popOrExit(exit) }
    )
    val rail = useRailNavigation()
    val articleOpen = navigation.current.lastOrNull() is Article
    val insets = if (rail) systemInsets.copy(railNavigation = true) else systemInsets
    val tabs = navItems()
    val activeTab = navigation.activeTabIndex()
    var homeNewCount by rememberSaveable { mutableIntStateOf(0) }
    val selectTab: (Int) -> Unit = { index -> navigation.select(TopLevelRoute.entries[index]) }
    val homeBadge = homeNewCount > 0 && navigation.active != TopLevelRoute.Home
    val badgeIndices = if (homeBadge) setOf(TopLevelRoute.Home.ordinal) else emptySet()

    CompositionLocalProvider(
        LocalCnInsets provides insets,
        LocalFeedback provides feedback,
        LocalDataPolicy provides dataPolicy,
        LocalPlatformActions provides platformActions,
        LocalCnHazeState provides hazeState
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (rail) {
                    CnNavRail(
                        items = tabs,
                        activeIndex = activeTab,
                        onSelect = selectTab,
                        badgeIndices = badgeIndices
                    )
                }
                NavigationHost(
                    navigation = navigation,
                    onExit = exit,
                    onNewStories = { homeNewCount = it },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
            if (!rail && !articleOpen) {
                CnBottomBar(
                    items = tabs,
                    activeIndex = activeTab,
                    onSelect = selectTab,
                    badgeIndices = badgeIndices,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
            CnOfflineBanner(
                visible = !isOnline,
                message = stringResource(R.string.offline_banner),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = CnSpacing.containerPadding)
                    .padding(bottom = insets.feedbackBottom)
            )
            FeedbackHost(feedback)
        }
    }
}

/** Renders the active tab's stack and the destinations the shell knows about. */
@Composable
private fun NavigationHost(
    navigation: NavigationState,
    onExit: () -> Unit,
    onNewStories: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    AppNavDisplay(
        state = navigation,
        onExit = onExit,
        modifier = modifier,
        screen = { key ->
            val openArticle: (String) -> Unit = { id -> navigation.push(Article(id)) }
            val openFeedArticle: (String, String) -> Unit = { id, feedId ->
                navigation.push(Article(id, feedId = feedId))
            }
            val openSource: (String, String) -> Unit = { id, name ->
                navigation.pushDistinct(SourceFeed(id, name))
            }
            val openSourceFromSearch: (String, String, String?) -> Unit = { id, name, language ->
                navigation.pushDistinct(SourceFeed(id, name, language))
            }
            val browseArticles: () -> Unit = {
                navigation.selectRoot(TopLevelRoute.Home)
            }
            val scrollTicks by navigation.scrollRequests.collectAsStateWithLifecycle()
            when (key) {
                Home -> if (FeedScreenCutover.ENABLED) {
                    StoredHomeRoute(
                        onOpenArticle = openFeedArticle,
                        onOpenSource = openSource,
                        onNewStories = onNewStories,
                        scrollTick = scrollTicks[TopLevelRoute.Home] ?: 0
                    )
                } else {
                    HomeRoute(
                        onOpenArticle = openArticle,
                        onOpenSource = openSource,
                        onNewStories = onNewStories,
                        scrollTick = scrollTicks[TopLevelRoute.Home] ?: 0
                    )
                }

                Search -> SearchRoute(
                    onOpenArticle = openArticle,
                    onOpenSource = openSourceFromSearch,
                    scrollTick = scrollTicks[TopLevelRoute.Search] ?: 0
                )

                Saved -> SavedRoute(
                    onOpenArticle = openArticle,
                    onBrowseArticles = browseArticles,
                    scrollTick = scrollTicks[TopLevelRoute.Saved] ?: 0
                )

                Settings -> SettingsRoute(
                    onOpenSaved = { navigation.select(TopLevelRoute.Saved) },
                    onOpenHistory = { navigation.push(ReadHistory) },
                    onOpenLicenses = { navigation.push(Licenses) }
                )

                ReadHistory -> HistoryRoute(
                    onOpenArticle = openArticle,
                    onBrowseArticles = browseArticles,
                    onBack = { navigation.popOrExit(onExit) }
                )

                Licenses -> LicensesRoute(
                    onBack = { navigation.popOrExit(onExit) }
                )

                is Article -> ArticleRoute(
                    id = key.id,
                    url = key.url,
                    feedId = key.feedId,
                    onOpenArticle = openArticle,
                    onBack = { navigation.popOrExit(onExit) }
                )

                is SourceFeed -> if (FeedScreenCutover.ENABLED) {
                    StoredSourceFeedRoute(
                        sourceId = key.sourceId,
                        sourceName = key.sourceName,
                        language = key.language,
                        onBack = { navigation.popOrExit(onExit) },
                        onOpenArticle = openFeedArticle,
                        onOpenSource = openSource
                    )
                } else {
                    SourceFeedRoute(
                        sourceId = key.sourceId,
                        sourceName = key.sourceName,
                        language = key.language,
                        onBack = { navigation.popOrExit(onExit) },
                        onOpenArticle = openArticle,
                        onOpenSource = openSource
                    )
                }
            }
        }
    )
}

/**
 * True while the window is wide enough to move the destinations into the side
 * rail. The window size follows rotation, resizing and multi-window, so the
 * layout changes with the space the app actually has.
 */
@Composable
private fun useRailNavigation(): Boolean {
    val containerSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { containerSize.width.toDp() } >= CnSpacing.railBreakpoint
}

@Composable
private fun navItems(): List<CnNavItem> = listOf(
    CnNavItem(PhosphorIcons.newspaper, stringResource(R.string.tab_home)),
    CnNavItem(PhosphorIcons.magnifyingGlass, stringResource(R.string.tab_search)),
    CnNavItem(PhosphorIcons.bookmarkSimple, stringResource(R.string.tab_saved)),
    CnNavItem(PhosphorIcons.gearSix, stringResource(R.string.tab_settings))
)
