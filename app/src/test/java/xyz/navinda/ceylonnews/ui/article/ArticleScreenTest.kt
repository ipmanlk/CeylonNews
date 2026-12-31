package xyz.navinda.ceylonnews.ui.article

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleFailure
import xyz.navinda.ceylonnews.data.article.FailureReason
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.designsystem.CnTheme

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class ArticleScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `retryable failure shows the reason retry and open on publisher`() {
        val retries = AtomicInteger()
        val opened = mutableListOf<String>()
        val failure = failure(FailureReason.NETWORK, "https://ada.example/story")
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(),
                        failed = true,
                        failure = failure
                    ),
                    actions = actions(onRetry = { retries.incrementAndGet() }, opened = opened)
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Could not reach the publisher.").assertExists()
        composeRule.onNodeWithText("Try Again").assertIsDisplayed().assertHasClickAction()
            .performClick()
        composeRule.onNodeWithText("Open on publisher").assertIsDisplayed()
            .assertHasClickAction().performClick()
        composeRule.waitForIdle()

        assertEquals(1, retries.get())
        assertEquals(listOf("https://ada.example/story"), opened)
    }

    @Test
    fun `non-retryable failures hide retry and keep the publisher action`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(),
                        failed = true,
                        failure = failure(FailureReason.REMOVED_BY_PUBLISHER)
                    ),
                    actions = actions()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("The publisher removed this story.").assertExists()
        composeRule.onNodeWithText("Try Again").assertDoesNotExist()
        composeRule.onNodeWithText("Open on publisher").assertIsDisplayed()
            .assertHasClickAction()
        assertFalse(failureAllowsRetry(FailureReason.RECIPE_MISSING))
        assertTrue(failureAllowsRetry(FailureReason.CHECKS_FAILED))
        assertEquals(
            FailureReason.entries.size,
            FailureReason.entries.map(::failureMessageRes).distinct().size
        )
    }

    @Test
    fun `failure with stored blocks keeps the body and adds the notice`() {
        val failure = failure(FailureReason.NO_BODY)
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(),
                        blocks = listOf(
                            ContentBlock.Paragraph(listOf(Span("The stored body text.")))
                        ),
                        failed = true,
                        failure = failure
                    ),
                    actions = actions()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("The stored body text.").assertExists()
        composeRule.onNodeWithText("The publisher page has no readable article body.")
            .assertExists()
        composeRule.onNodeWithText("Open on publisher").assertExists()
    }

    @Test
    fun `failure without a body keeps the excerpt and the reason`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(excerpt = "A short stored excerpt."),
                        failed = true,
                        failure = failure(FailureReason.TIMEOUT)
                    ),
                    actions = actions()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("A short stored excerpt.").assertExists()
        composeRule.onNodeWithText("The publisher took too long to respond.").assertExists()
        composeRule.onNodeWithText("Open on publisher").assertExists()
    }

    @Test
    fun `missing story shows the unavailable message and back action`() {
        val backs = AtomicInteger()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(notFound = true),
                    actions = actions(onBack = { backs.incrementAndGet() })
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("This article is no longer available").assertIsDisplayed()
        composeRule.onNodeWithText("Go Back").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, backs.get())
        composeRule.onNodeWithText("Open on publisher").assertDoesNotExist()
    }

    @Test
    fun `checking badge is a single announced status outside the article panel`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(),
                        blocks = listOf(ContentBlock.Paragraph(listOf(Span("Body")))),
                        checking = true
                    ),
                    actions = actions()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("article-checking").assertExists()
        composeRule.onNodeWithText("Checking for updates").assertIsDisplayed()
        composeRule.onNodeWithText("Try Again").assertDoesNotExist()
    }

    @Test
    fun `failure buttons report the button role to accessibility services`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = ArticleUiState(
                        article = article(),
                        failed = true,
                        failure = failure(FailureReason.RATE_LIMITED)
                    ),
                    actions = actions()
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Try Again")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        composeRule.onNodeWithText("Open on publisher")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun `a quiet update while reading keeps the scroll position`() {
        val body = (1..30).map { index ->
            ContentBlock.Paragraph(listOf(Span("Paragraph $index of the stored article body.")))
        }
        var state by mutableStateOf(
            ArticleUiState(article = article(), blocks = body, text = "Old text")
        )
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                ArticleScreen(
                    state = state,
                    actions = actions(),
                    articleId = "story-1"
                )
            }
        }
        composeRule.waitForIdle()

        val scroller = composeRule.onNodeWithTag("article-scroll")
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 600f) }
        composeRule.waitForIdle()
        val before = scrollOffset()

        assertTrue("the test scrolled the story", before > 0f)

        state = state.copy(
            article = article(excerpt = "Updated excerpt"),
            blocks = body + ContentBlock.Paragraph(listOf(Span("A newly fetched paragraph."))),
            text = "New text",
            checking = false
        )
        composeRule.waitForIdle()

        assertEquals(before, scrollOffset())
    }

    private fun scrollOffset(): Float {
        val config = composeRule.onNodeWithTag("article-scroll")
            .fetchSemanticsNode().config
        return config[SemanticsProperties.VerticalScrollAxisRange].value()
    }

    private fun article(excerpt: String = "Excerpt") = ArticleEntity(
        id = "story-1",
        sourceId = "ada",
        sourceName = "Publisher",
        title = "Headline story",
        url = "https://ada.example/story-1",
        language = "en",
        ingestedAt = 1_700_000_000_000L,
        excerpt = excerpt,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_700_000_000_000L
    )

    private fun failure(reason: FailureReason, url: String = "https://ada.example/story-1") =
        ArticleFailure(kind = null, reason = reason, detail = null, publisherUrl = url)

    private fun actions(
        onBack: () -> Unit = {},
        onRetry: () -> Unit = {},
        opened: MutableList<String> = mutableListOf()
    ) = ArticleActions(
        onBack = onBack,
        onRetry = onRetry,
        onToggleSaved = {},
        onShare = {},
        onOpenArticle = {},
        onReadOriginal = { opened += it },
        onFontSizeChange = { _: ArticleFontSize -> },
        onCopyLink = {}
    )
}
