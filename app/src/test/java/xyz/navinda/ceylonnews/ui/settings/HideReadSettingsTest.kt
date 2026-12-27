package xyz.navinda.ceylonnews.ui.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.designsystem.CnTheme
import xyz.navinda.ceylonnews.ui.common.FeedbackController
import xyz.navinda.ceylonnews.ui.common.LocalFeedback
import xyz.navinda.ceylonnews.ui.common.feed.FeedSessionUi
import xyz.navinda.ceylonnews.ui.common.feed.FeedUiState
import xyz.navinda.ceylonnews.ui.home.HomeActions
import xyz.navinda.ceylonnews.ui.home.HomeScreen
import xyz.navinda.ceylonnews.ui.home.HomeUiState

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class HideReadSettingsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `home does not show the persistent hide read control`() {
        composeRule.setContent {
            val items = flowOf(PagingData.from(listOf(feedItem()))).collectAsLazyPagingItems()
            HomeScreen(
                state = HomeUiState(hideRead = true),
                items = items,
                actions = homeActions(),
                session = feedSession()
            )
        }

        composeRule.onNodeWithText("Hide read", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun `settings exposes hide read`() {
        val feedback = FeedbackController()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides feedback
                ) {
                    SettingsScreen(
                        state = SettingsUiState(hideRead = true),
                        actions = settingsActions()
                    )
                }
            }
        }

        composeRule.onNodeWithText("Hide read", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Hide read articles").assertIsOn()
    }

    @Test
    fun `settings exposes data saving and notification choices`() {
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(
                            imageLoading = ImageLoading.UnmeteredOnly,
                            videoLoading = VideoLoading.TapToLoad,
                            preloadArticles = false,
                            newStoryAlerts = true,
                            alertIntervalMinutes = 120
                        ),
                        actions = settingsActions()
                    )
                }
            }
        }

        composeRule.onNodeWithText("Wi-Fi only").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Tap to load").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Load articles in advance").performScrollTo().assertIsOff()
        composeRule.onNodeWithText("New story alerts").performScrollTo().assertIsOn()
        composeRule.onNodeWithText("2 hours").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `settings can share diagnostics`() {
        var shared = false
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalFeedback provides FeedbackController()
                ) {
                    SettingsScreen(
                        state = SettingsUiState(),
                        actions = settingsActions(),
                        sources = {
                            SourceSettingsScreen(
                                state = SourceSettingsUiState(),
                                actions = SourceSettingsActions(
                                    onShareDiagnostics = { shared = true }
                                )
                            )
                        }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Share a troubleshooting report")
            .performSemanticsAction(SemanticsActions.OnClick) { click -> click() }

        composeRule.runOnIdle { assertTrue(shared) }
    }

    private fun feedSession() = FeedSessionUi(
        state = FeedUiState(),
        onScroll = {},
        onRetry = {},
        onRefresh = {},
        onKeepLooking = {},
        onReleaseHeld = {}
    )

    private fun homeActions() = HomeActions(
        onToggleSource = {},
        onClearSources = {},
        onRefreshFeed = {},
        onOpenArticle = {},
        onSetHideRead = {},
        onOpenMenu = {},
        onOpenSource = { _, _ -> }
    )

    private fun settingsActions() = SettingsActions(
        onThemeChange = {},
        onLanguageChange = {},
        onCustomFontChange = {},
        onFontSizeChange = {},
        onDensityChange = {},
        onHideReadChange = {},
        onClearCache = {},
        onRefreshIntervalChange = {},
        onMobileDataChange = {},
        onReset = {},
        onOpenSaved = {},
        onOpenHistory = {},
        onOpenLicenses = {}
    )

    private fun feedItem() = FeedItem(
        article = ArticleEntity(
            id = "1",
            sourceId = "source",
            sourceName = "Source",
            title = "Story",
            url = "https://example.test/1",
            language = "en",
            ingestedAt = 1_700_000_000_000,
            excerpt = null,
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = 1_700_000_000_000
        ),
        isRead = false
    )
}
