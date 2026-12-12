package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.ui.unit.dp

/**
 * The spacing scale and the fixed measurements the layout depends on. The scale
 * names follow the utility classes in the current stylesheet.
 */
object CnSpacing {
    /** 4 dp. */
    val xs = 4.dp

    /** 8 dp. */
    val sm = 8.dp

    /** 12 dp. */
    val md = 12.dp

    /** 16 dp. */
    val lg = 16.dp

    /** 24 dp. */
    val xl = 24.dp

    /** The side padding of the centred content column. */
    val containerPadding = 20.dp

    /** The widest the content column ever grows, matching the browser layout. */
    val containerMaxWidth = 600.dp

    /** The reading measure for article prose, kept below the full column width. */
    val articleMaxWidth = 560.dp

    /** The bottom bar's height. */
    val navHeight = 80.dp

    /** The navigation rail's width. */
    val railWidth = 96.dp

    /** The window width where the destinations move from the bar into the rail. */
    val railBreakpoint = 600.dp

    /** The least bottom padding the bottom bar keeps above the gesture bar. */
    val navBottomPaddingMin = 10.dp

    /** The space a scrolling page leaves for the bottom bar. */
    val bodyBottomPadding = 110.dp

    /** The gap between a page's content and the bar on the article screen. */
    val articlePanelBottom = 40.dp

    /** The padding inside a bordered card. */
    val cardPadding = 16.dp

    /** The minimum height of an interactive control. */
    val touchTarget = 48.dp

    /** The empty space used when a card does not need a bottom inset. */
    val none = 0.dp

    /** The minimum and maximum heights of a featured pager. */
    val featuredPagerMinHeight = 260.dp
    val featuredPagerMaxHeight = 430.dp

    /** The additional featured-pager height available to larger text scales. */
    val featuredPagerScaleGrowth = 140.dp

    /** The visual sizes for inactive and selected featured indicators. */
    val featuredIndicatorDotSize = 8.dp
    val featuredIndicatorSelectedWidth = 24.dp

    /** The gap between a compact card's image and its text. */
    val compactGap = 12.dp

    /** The gap between a standard card's image and its text. */
    val standardGap = 14.dp

    /** The padding of a settings card's rows. */
    val settingsCardPaddingVertical = 12.dp

    /** The point where a scroll gesture can become a refresh. */
    val pullToRefreshThreshold = 70.dp
}
