package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.repository.CardMenuController
import xyz.navinda.ceylonnews.data.repository.MenuArticle
import xyz.navinda.ceylonnews.designsystem.CnTheme

/**
 * The shared menu composables depend on the menu contract, not on one store's
 * implementation, so both the old and the stored screens can drive them.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class CardMenuInterfaceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the contract driven menu shows the open article and saved state`() {
        val menu = FakeMenu(article(read = false), saved = false)
        val dismissed = arrayOf(false)
        val savedTaps = arrayOf(0)
        composeRule.setContent {
            CardMenu(
                menu = menu,
                onDismiss = { dismissed[0] = true },
                onToggleSave = { savedTaps[0] += 1 },
                onShare = {},
                onToggleRead = {}
            )
        }

        composeRule.onNodeWithText("Coastal protection plan approved").assertIsDisplayed()
        composeRule.onNodeWithText(SAVE, useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithText(SAVE).performClick()
        composeRule.runOnIdle {
            assertEquals(1, savedTaps[0])
            assertFalse(dismissed[0])
        }
    }

    @Test
    fun `the dialog drives save and dismiss through the contract`() {
        val menu = FakeMenu(article(read = false), saved = false)
        val feedback = FeedbackController()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CompositionLocalProvider(LocalFeedback provides feedback) {
                    CardMenuDialog(menu = menu)
                }
            }
        }

        composeRule.onNodeWithText(SAVE).performClick()
        composeRule.waitForIdle()

        assertEquals(1, menu.saveCalls)
        assertEquals(1, menu.dismissCalls)
        assertNull(menu.article.value)
        assertEquals("Saved", feedback.toastMessage)
    }

    @Test
    fun `the dialog drives the read toggle through the contract`() {
        val menu = FakeMenu(article(read = false), saved = false)
        val feedback = FeedbackController()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CompositionLocalProvider(LocalFeedback provides feedback) {
                    CardMenuDialog(menu = menu)
                }
            }
        }

        composeRule.onNodeWithText(MARK_READ).performClick()
        composeRule.waitForIdle()

        assertEquals(1, menu.readCalls)
        assertEquals(1, menu.dismissCalls)
        assertEquals("Marked as read", feedback.toastMessage)
    }

    private fun article(read: Boolean) = MenuArticle(
        id = "1",
        title = "Coastal protection plan approved",
        url = "https://example.test/1",
        sourceName = "Daily News",
        isRead = read
    )

    private class FakeMenu(article: MenuArticle?, saved: Boolean) : CardMenuController {
        override val article = MutableStateFlow(article)
        override val saved = MutableStateFlow(saved)
        var saveCalls = 0
        var readCalls = 0
        var dismissCalls = 0
        var opened: Pair<MenuArticle, ArticleEntity?>? = null

        override fun open(article: MenuArticle, entity: ArticleEntity?) {
            opened = article to entity
            this.article.value = article
        }

        override fun dismiss() {
            dismissCalls += 1
            article.value = null
        }

        override suspend fun toggleSave(): Boolean {
            saveCalls += 1
            saved.value = !saved.value
            return saved.value
        }

        override suspend fun toggleRead(): Boolean {
            readCalls += 1
            val current = article.value ?: return false
            val next = !current.isRead
            article.value = current.copy(isRead = next)
            return next
        }
    }

    private companion object {
        const val SAVE = "Save"
        const val MARK_READ = "Mark as read"
    }
}
