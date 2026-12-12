package xyz.navinda.ceylonnews.designsystem

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.designsystem.tokens.CnInsets
import xyz.navinda.ceylonnews.designsystem.tokens.CnSpacing

/**
 * The inset contract: a page clears the real navigation surface, an overlay,
 * and the keyboard when it is told to, while a rail page only clears the
 * gesture area.
 */
class CnInsetsTest {
    @Test
    fun `the bottom bar and an overlay are both cleared`() {
        val insets = CnInsets(navigationBarBottom = 24.dp)
        assertEquals(
            CnSpacing.navHeight + 24.dp + CnSpacing.lg + 40.dp,
            insets.contentBottom(overlayHeight = 40.dp)
        )
    }

    @Test
    fun `the rail keeps only the gesture inset`() {
        val insets = CnInsets(navigationBarBottom = 24.dp, railNavigation = true)
        assertEquals(24.dp + CnSpacing.lg, insets.bodyBottom)
    }

    @Test
    fun `an open keyboard replaces the navigation surface`() {
        val insets = CnInsets(navigationBarBottom = 24.dp, imeBottom = 300.dp)
        assertEquals(300.dp + CnSpacing.lg, insets.contentBottom(imeVisible = true))
        assertEquals(300.dp + CnSpacing.lg, insets.feedbackBottom)
    }

    @Test
    fun `side insets do not move the article buttons inside the content padding`() {
        val insets = CnInsets(safeEnd = 8.dp)
        assertEquals(CnSpacing.containerPadding, insets.articleButtonSide)
        assertEquals(48.dp, insets.copy(safeEnd = 48.dp).articleButtonSide)
    }
}
