package xyz.navinda.ceylonnews.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.designsystem.components.CnCardHero
import xyz.navinda.ceylonnews.designsystem.components.CnCardStandard
import xyz.navinda.ceylonnews.designsystem.components.PlaceholderImage

/**
 * The excerpt contract of the two large feed cards: a real excerpt is rendered,
 * and a missing or blank one claims no space, so a card without a summary keeps
 * the layout it had before excerpts existed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class CnCardExcerptTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val excerpt =
        "Heavy rain is expected across the western province as the monsoon strengthens."

    @Test
    fun `hero card renders the excerpt`() {
        composeRule.setContent {
            CnCardHero(
                title = "Coastal protection plan approved",
                source = "Daily News",
                meta = "2h ago",
                excerpt = excerpt,
                image = { PlaceholderImage(Modifier.fillMaxSize()) },
                onClick = {}
            )
        }

        composeRule.onNodeWithText(excerpt, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `standard card renders the excerpt`() {
        composeRule.setContent {
            CnCardStandard(
                title = "Budget passes after a long debate",
                source = "The Island",
                meta = "4h ago",
                excerpt = excerpt,
                image = { PlaceholderImage(Modifier.fillMaxSize()) },
                onClick = {}
            )
        }

        composeRule.onNodeWithText(excerpt, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `standard card keeps source and metadata in its content column`() {
        composeRule.setContent {
            CnCardStandard(
                title = "Budget passes after a long debate",
                source = "A long source name that must stay available",
                meta = "2h ago",
                metaSecondary = "3 min read",
                excerpt = excerpt,
                image = { PlaceholderImage(Modifier.fillMaxSize()) },
                onClick = {}
            )
        }

        composeRule.onNodeWithTag("standardCardByline", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "A long source name that must stay available",
            useUnmergedTree = true
        )
            .assertIsDisplayed()
        composeRule.onNodeWithText("2h ago • 3 min read", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `standard card gives a long source its own accessible line`() {
        val source = "A long source name that stays readable across the card"
        var sourceOpened = false
        composeRule.setContent {
            CnCardStandard(
                title = "Budget passes after a long debate",
                source = source,
                meta = "2h ago",
                metaSecondary = "3 min read",
                image = { PlaceholderImage(Modifier.fillMaxSize()) },
                onClick = {},
                onSourceClick = { sourceOpened = true },
                sourceClickLabel = "Open source feed"
            )
        }

        val sourceNode = composeRule.onNodeWithTag(
            "standardCardByline",
            useUnmergedTree = true
        )
        sourceNode.assertIsDisplayed()
        assertTrue(
            "the source line should expose its feed action",
            sourceNode.fetchSemanticsNode().config.contains(SemanticsActions.OnClick)
        )
        val description = sourceNode.fetchSemanticsNode().config[
            SemanticsProperties.ContentDescription
        ]
        val announcement = description.joinToString()
        assertTrue("the full source should be announced", announcement.contains(source))
        assertTrue("the full read time should be announced", announcement.contains("3 min read"))
        sourceNode.performClick()
        assertTrue("the source line should open its feed", sourceOpened)
        composeRule.onNodeWithText(source, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2h ago • 3 min read", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `standard card renders no excerpt node when it is missing or blank`() {
        composeRule.setContent {
            Column {
                StandardCard(summary = null)
                StandardCard(summary = "   ")
                StandardCard(summary = excerpt)
            }
        }

        composeRule.onNodeWithText("   ", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(excerpt, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `hero card treats a blank excerpt as absent`() {
        composeRule.setContent {
            Box(modifier = Modifier.testTag("hero-blank")) {
                CnCardHero(
                    title = "Coastal protection plan approved",
                    source = "Daily News",
                    meta = "2h ago",
                    excerpt = "   ",
                    image = { PlaceholderImage(Modifier.fillMaxSize()) },
                    onClick = {}
                )
            }
        }

        // The hero keeps its fixed height, so the proof is that nothing renders
        // for the blank summary.
        composeRule.onNodeWithText("   ", useUnmergedTree = true).assertDoesNotExist()
    }

    @androidx.compose.runtime.Composable
    private fun StandardCard(summary: String?) {
        CnCardStandard(
            title = "Budget passes after a long debate",
            source = "The Island",
            meta = "4h ago",
            excerpt = summary,
            image = { PlaceholderImage(Modifier.fillMaxSize()) },
            onClick = {}
        )
    }
}
