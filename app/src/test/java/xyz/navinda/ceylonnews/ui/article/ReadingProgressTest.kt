package xyz.navinda.ceylonnews.ui.article

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ui.common.ReadingProgressBar
import xyz.navinda.ceylonnews.ui.common.progressFraction
import xyz.navinda.ceylonnews.ui.common.progressTransformOrigin

/**
 * The reading-progress contract: the fraction follows the scroll position, and
 * the bar reports it through progress semantics while hiding at zero.
 */
class ReadingProgressTest {
    @Test
    fun `no scroll range means no progress`() {
        assertEquals(0f, progressFraction(value = 0, max = 0))
        assertEquals(0f, progressFraction(value = 100, max = 0))
    }

    @Test
    fun `the fraction follows the scroll position`() {
        assertEquals(0f, progressFraction(value = 0, max = 1_000))
        assertEquals(0.5f, progressFraction(value = 500, max = 1_000))
        assertEquals(1f, progressFraction(value = 1_000, max = 1_000))
    }

    @Test
    fun `overscroll clamps to full`() {
        assertEquals(1f, progressFraction(value = 1_500, max = 1_000))
    }

    @Test
    fun `progress grows from the reading direction`() {
        assertEquals(
            androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f),
            progressTransformOrigin(LayoutDirection.Ltr)
        )
        assertEquals(
            androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f),
            progressTransformOrigin(LayoutDirection.Rtl)
        )
    }

    @RunWith(AndroidJUnit4::class)
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
    class Bar {
        @get:Rule
        val composeRule = createComposeRule()

        @Test
        fun `zero progress hides the bar`() {
            composeRule.setContent { ReadingProgressBar(progress = 0f) }

            assertEquals(
                0,
                composeRule.onAllNodesWithTag("readingProgress", useUnmergedTree = true)
                    .fetchSemanticsNodes().size
            )
        }

        @Test
        fun `partial progress reports its range`() {
            composeRule.setContent { ReadingProgressBar(progress = 0.5f) }

            val info = composeRule.onNodeWithTag("readingProgress", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

            assertEquals(ProgressBarRangeInfo(current = 0.5f, range = 0f..1f), info)
        }

        @Test
        fun `full progress reports complete`() {
            composeRule.setContent { ReadingProgressBar(progress = 1f) }

            val info = composeRule.onNodeWithTag("readingProgress", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

            assertEquals(ProgressBarRangeInfo(current = 1f, range = 0f..1f), info)
        }
    }
}
