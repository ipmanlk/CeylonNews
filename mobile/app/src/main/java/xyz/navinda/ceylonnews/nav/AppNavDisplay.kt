package xyz.navinda.ceylonnews.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay

/** Builds the four per-tab stacks and the state that owns them. */
@Composable
fun rememberNavigationState(startTab: TopLevelRoute = TopLevelRoute.Home): NavigationState {
    val home = rememberNavBackStack(Home)
    val search = rememberNavBackStack(Search)
    val saved = rememberNavBackStack(Saved)
    val settings = rememberNavBackStack(Settings)
    val active = rememberSaveable { mutableStateOf(startTab) }
    return remember(home, search, saved, settings) {
        NavigationState(
            mapOf(
                TopLevelRoute.Home to home,
                TopLevelRoute.Search to search,
                TopLevelRoute.Saved to saved,
                TopLevelRoute.Settings to settings
            ),
            active
        )
    }
}

/**
 * Renders the active tab's stack. Each entry keeps its own saved state and
 * ViewModel store, so switching tabs does not throw away a screen's state.
 */
@Composable
fun AppNavDisplay(
    state: NavigationState,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    screen: @Composable (NavKey) -> Unit
) {
    NavDisplay(
        backStack = state.current,
        modifier = modifier,
        onBack = { state.popOrExit(onExit) },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
            rememberViewModelStoreNavEntryDecorator<NavKey>()
        ),
        entryProvider = entryProvider {
            entry<Home> { screen(it) }
            entry<Search> { screen(it) }
            entry<Saved> { screen(it) }
            entry<Settings> { screen(it) }
            entry<ReadHistory> { screen(it) }
            entry<Licenses> { screen(it) }
            entry<Article> { key -> screen(key) }
            entry<SourceFeed> { key -> screen(key) }
        }
    )
}
