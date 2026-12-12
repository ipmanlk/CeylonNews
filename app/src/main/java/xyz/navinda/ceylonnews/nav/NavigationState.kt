package xyz.navinda.ceylonnews.nav

import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The four stacks the bottom bar switches between. */
enum class TopLevelRoute(val startKey: NavKey) {
    Home(xyz.navinda.ceylonnews.nav.Home),
    Search(xyz.navinda.ceylonnews.nav.Search),
    Saved(xyz.navinda.ceylonnews.nav.Saved),
    Settings(xyz.navinda.ceylonnews.nav.Settings)
}

/**
 * Holds one back stack per tab and which tab is showing. Navigation is plain
 * state, so the back behaviour can be tested without a device. The selected tab
 * is held in the passed state so it survives process death.
 */
@Stable
class NavigationState internal constructor(
    private val stacks: Map<TopLevelRoute, NavBackStack<NavKey>>,
    private val activeState: MutableState<TopLevelRoute> = mutableStateOf(TopLevelRoute.Home)
) {
    var active: TopLevelRoute
        get() = activeState.value
        private set(value) {
            activeState.value = value
        }

    val current: List<NavKey>
        get() = stack(active)

    fun stack(route: TopLevelRoute): NavBackStack<NavKey> = stacks.getValue(route)

    private val scrollRequestsMutable = MutableStateFlow(emptyMap<TopLevelRoute, Int>())

    /**
     * One counter per tab, bumped when its tab is re-selected. Screens watch
     * their own counter and animate their list to the top on each bump.
     */
    val scrollRequests: StateFlow<Map<TopLevelRoute, Int>> = scrollRequestsMutable.asStateFlow()

    fun select(route: TopLevelRoute) {
        if (route == active) {
            // Re-selecting the current tab returns it to its root, which is the
            // behaviour the platform's bottom bar follows, and asks its list to
            // scroll to the top.
            popToRoot(route)
            requestScrollToTop(route)
        } else {
            active = route
        }
    }

    /** Selects a tab and returns its stack to the root, for a "go to feed" action. */
    fun selectRoot(route: TopLevelRoute) {
        popToRoot(route)
        active = route
    }

    private fun popToRoot(route: TopLevelRoute) {
        val stack = stack(route)
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun push(key: NavKey) {
        stack(active).add(key)
    }

    /**
     * Pushes unless the key is already open on top, so tapping the badge of the
     * feed on screen does not stack the same screen twice.
     */
    fun pushDistinct(key: NavKey) {
        if (stack(active).lastOrNull() != key) push(key)
    }

    /**
     * Routes a deep link: tabs select, articles push onto the active tab so
     * back returns to where the reader was. A repeated article link keeps one
     * entry, and a Home link asks the front page to show its top.
     */
    fun openDeepLink(link: DeepLink) {
        when (link) {
            is DeepLink.Tab -> {
                selectRoot(link.route)
                if (link.route == TopLevelRoute.Home) requestScrollToTop(link.route)
            }

            is DeepLink.Article -> pushDistinct(Article(link.id))

            is DeepLink.ArticleUrl -> pushDistinct(Article(id = "", url = link.url))
        }
    }

    private fun requestScrollToTop(route: TopLevelRoute) {
        scrollRequestsMutable.value =
            scrollRequestsMutable.value +
            (route to ((scrollRequestsMutable.value[route] ?: 0) + 1))
    }

    /** Pops the active stack. Returns false when it is already at its root. */
    fun pop(): Boolean {
        val activeStack = stack(active)
        return if (activeStack.size > 1) {
            activeStack.removeAt(activeStack.lastIndex)
            true
        } else {
            false
        }
    }

    /**
     * True while the active tab shows its root. There the NavDisplay stops
     * handling back — its stack cannot pop — so the shell must take the press
     * and move the user to Home instead of letting the activity close.
     */
    fun atRoot(): Boolean = stack(active).size <= 1

    /**
     * Back from a tab root goes to Home; back from Home's root leaves the app.
     * This is the Android convention the app follows instead of the browser's.
     */
    fun popOrExit(onExit: () -> Unit) {
        if (pop()) return
        if (active != TopLevelRoute.Home) {
            active = TopLevelRoute.Home
        } else {
            onExit()
        }
    }

    /** Used by Reset: every stack returns to its own root and Home is selected. */
    fun resetToHome() {
        stacks.forEach { (route, stack) ->
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            if (stack.isEmpty()) stack.add(route.startKey)
        }
        active = TopLevelRoute.Home
    }

    /** The bottom-bar index for the current top, or null when it is a pushed screen. */
    fun activeTabIndex(): Int? {
        val top = current.lastOrNull()
        return TopLevelRoute.entries.firstOrNull { it.startKey == top }?.ordinal
    }
}

/**
 * Resolves the launch link once. A saved state with no pending link means the
 * intent data was already consumed; a saved pending link, or a fresh launch,
 * still reads the intent data.
 */
internal fun pendingDeepLinkOnCreate(savedPending: Boolean?, launchData: Uri?): DeepLink? =
    if (savedPending == false) null else parseDeepLink(launchData)
