package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * The corner radii used across the app. A component picks a name rather than a
 * number so a radius change lands everywhere at once.
 */
object CnShape {
    /** Small thumbnails, setting icons and the language badge. */
    val sm = RoundedCornerShape(8.dp)

    /** Standard thumbnails, buttons and article-body images. */
    val md = RoundedCornerShape(12.dp)

    /** Cards, dialogs and large buttons. */
    val lg = RoundedCornerShape(16.dp)

    /** The hero card and the article's floating buttons. */
    val xl = RoundedCornerShape(24.dp)

    /** The 6 dp source badge. */
    val badge = RoundedCornerShape(6.dp)

    /** Fully rounded pills, switches, nav items, the search box and toasts. */
    val full = RoundedCornerShape(9999.dp)

    /** The 20 dp language icon box on the language screen. */
    val langIconBox = RoundedCornerShape(20.dp)

    /** The 12 dp language badge on a language card. */
    val langBadge = RoundedCornerShape(12.dp)

    /** The 4 dp skeleton bars. */
    val skeletonBar = RoundedCornerShape(4.dp)

    /** The article content panel, rounded only where it rises over the hero. */
    val articlePanel = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
}
