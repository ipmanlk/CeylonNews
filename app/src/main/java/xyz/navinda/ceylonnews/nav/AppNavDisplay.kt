package xyz.navinda.ceylonnews.nav

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.get
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import kotlin.math.roundToInt
import xyz.navinda.ceylonnews.designsystem.tokens.CnMotion

/** Marks the four destinations the bottom bar switches between. */
private object TopLevelDestinationKey : NavMetadataKey<Boolean>

private val TopLevelMetadata: Map<String, Any> =
    metadata { put(TopLevelDestinationKey, true) }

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
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    NavDisplay(
        backStack = state.current,
        modifier = modifier,
        onBack = { state.popOrExit(onExit) },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
            rememberViewModelStoreNavEntryDecorator<NavKey>()
        ),
        transitionSpec = {
            if (initialState.isTopLevel() && targetState.isTopLevel()) {
                topLevelFade()
            } else {
                forwardScreen(rtl)
            }
        },
        popTransitionSpec = {
            if (initialState.isTopLevel() && targetState.isTopLevel()) {
                topLevelFade()
            } else {
                backwardScreen(rtl)
            }
        },
        predictivePopTransitionSpec = { _ -> predictiveBack() },
        entryProvider = entryProvider {
            entry<Home>(metadata = TopLevelMetadata) { screen(it) }
            entry<Search>(metadata = TopLevelMetadata) { screen(it) }
            entry<Saved>(metadata = TopLevelMetadata) { screen(it) }
            entry<Settings>(metadata = TopLevelMetadata) { screen(it) }
            entry<ReadHistory> { screen(it) }
            entry<Licenses> { screen(it) }
            entry<Troubleshooting> { screen(it) }
            entry<Article> { key -> screen(key) }
            entry<SourceFeed> { key -> screen(key) }
        }
    )
}

private fun Scene<NavKey>.isTopLevel(): Boolean =
    entries.lastOrNull()?.metadata?.get(TopLevelDestinationKey) == true

/** Platform-like push: a short drift in from the edge over the current feed. */
private fun forwardScreen(rtl: Boolean): ContentTransform {
    val enterDirection = if (rtl) -1f else 1f
    val exitDirection = -enterDirection
    val entering = slideInHorizontally(
        animationSpec = tween(CnMotion.navEnterMs, easing = CnMotion.decelerate),
        initialOffsetX = { (it * CnMotion.navSlideFraction * enterDirection).roundToInt() }
    ) + fadeIn(
        animationSpec = tween(CnMotion.navFadeInMs, easing = CnMotion.decelerate),
        initialAlpha = 0.92f
    )
    val leaving = slideOutHorizontally(
        animationSpec = tween(CnMotion.navExitMs, easing = CnMotion.accelerate),
        targetOffsetX = { (it * CnMotion.navSlideFraction * exitDirection).roundToInt() }
    )
    return entering togetherWith leaving
}

/** The reverse of [forwardScreen], with a slightly shorter exit. */
private fun backwardScreen(rtl: Boolean): ContentTransform {
    val enterDirection = if (rtl) 1f else -1f
    val exitDirection = -enterDirection
    val entering = slideInHorizontally(
        animationSpec = tween(CnMotion.navEnterMs, easing = CnMotion.decelerate),
        initialOffsetX = { (it * CnMotion.navSlideFraction * enterDirection).roundToInt() }
    ) + fadeIn(
        animationSpec = tween(CnMotion.navFadeInMs, easing = CnMotion.decelerate),
        initialAlpha = 0.92f
    )
    val leaving = slideOutHorizontally(
        animationSpec = tween(CnMotion.navExitMs, easing = CnMotion.accelerate),
        targetOffsetX = { (it * CnMotion.navSlideFraction * exitDirection).roundToInt() }
    )
    return entering togetherWith leaving
}

/** Tabs are unrelated destinations: fade out, then fade in without a slide. */
private fun topLevelFade(): ContentTransform =
    fadeIn(
        animationSpec = tween(
            CnMotion.topLevelFadeMs,
            delayMillis = CnMotion.navFadeDelayMs,
            easing = CnMotion.decelerate
        )
    ) togetherWith fadeOut(
        animationSpec = tween(CnMotion.navFadeOutMs, easing = CnMotion.accelerate)
    )

/**
 * Predictive back previews the destination with the platform's scale/fade
 * pattern, so a cancelled gesture returns cleanly to the article.
 */
private fun predictiveBack(): ContentTransform =
    (
        scaleIn(
            initialScale = CnMotion.predictiveEnterScale,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        ) + fadeIn(
            animationSpec = tween(
                CnMotion.navFadeInMs,
                delayMillis = CnMotion.navFadeDelayMs,
                easing = CnMotion.decelerate
            )
        )
        ) togetherWith (
        scaleOut(
            targetScale = CnMotion.predictiveExitScale,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        ) + fadeOut(
            animationSpec = tween(CnMotion.navFadeOutMs, easing = CnMotion.accelerate)
        )
        )
