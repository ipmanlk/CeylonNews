package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading

class SettingsRepositoryTest {
    private lateinit var file: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        file = File.createTempFile("cn-settings", ".preferences_pb")
        file.delete()
        dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        repository = SettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        file.delete()
    }

    @Test
    fun `an empty store uses the web app's defaults`() = runTest {
        val settings = repository.current()

        assertEquals(ThemeChoice.System, settings.theme)
        assertEquals(30, settings.refreshIntervalMinutes)
        assertNull(settings.language)
        assertFalse(settings.customFont)
        assertEquals(ArticleFontSize.Medium, settings.articleFontSize)
        assertFalse(settings.firstRunCompleted)
        assertTrue(settings.recentSearches.isEmpty())
        assertEquals(ImageLoading.Always, settings.imageLoading)
        assertEquals(VideoLoading.WithArticle, settings.videoLoading)
        assertTrue(settings.preloadArticles)
        assertFalse(settings.newStoryAlerts)
        assertEquals(60, settings.alertIntervalMinutes)
        assertEquals(0L, settings.notificationCursorAt)
    }

    @Test
    fun `the script font is changed only by its own choice`() = runTest {
        repository.setLanguage("si")
        assertEquals("si", repository.current().language)
        assertFalse(repository.current().customFont)

        repository.setCustomFont(true)
        repository.setLanguage("en")
        assertTrue(repository.current().customFont)
    }

    @Test
    fun `each simple setting saves its own value and leaves the others alone`() = runTest {
        val rounds = listOf(
            SettingRound("hide read", { setHideRead(true) }, { it.hideRead }, true),
            SettingRound(
                "article font size",
                { setArticleFontSize(ArticleFontSize.Large) },
                { it.articleFontSize },
                ArticleFontSize.Large
            ),
            SettingRound(
                "saved sort",
                { setSavedSort(SavedSort.OldestSaved) },
                { it.savedSort },
                SavedSort.OldestSaved
            ),
            SettingRound(
                "feed density",
                { setFeedDensity(FeedDensity.Compact) },
                { it.feedDensity },
                FeedDensity.Compact
            ),
            SettingRound(
                "refresh interval",
                { setRefreshIntervalMinutes(120) },
                { it.refreshIntervalMinutes },
                120
            ),
            SettingRound("mobile data", { setAllowMobileData(false) }, { it.allowMobileData }, false),
            SettingRound(
                "image loading",
                { setImageLoading(ImageLoading.UnmeteredOnly) },
                { it.imageLoading },
                ImageLoading.UnmeteredOnly
            ),
            SettingRound(
                "video loading",
                { setVideoLoading(VideoLoading.TapToLoad) },
                { it.videoLoading },
                VideoLoading.TapToLoad
            ),
            SettingRound(
                "preload",
                { setPreloadArticles(false) },
                { it.preloadArticles },
                false
            )
        )
        for (round in rounds) round.set(repository)

        val settings = repository.current()
        for (round in rounds) {
            assertEquals(round.name, round.expected, round.read(settings))
        }
    }

    @Test
    fun `new story alerts start at the enable time and clear when disabled`() = runTest {
        repository.setNewStoryAlerts(true, 1_700_000_000_000L)

        val enabled = repository.current()
        assertTrue(enabled.newStoryAlerts)
        assertEquals(1_700_000_000_000L, enabled.notificationCursorAt)
        assertEquals(0L, enabled.lastAlertAt)

        repository.recordNotification(1_700_000_060_000L, 1_700_000_060_000L)
        val recorded = repository.current()
        assertEquals(1_700_000_060_000L, recorded.notificationCursorAt)
        assertEquals(1_700_000_060_000L, recorded.lastAlertAt)

        repository.setNewStoryAlerts(false, 1_700_000_120_000L)
        val disabled = repository.current()
        assertFalse(disabled.newStoryAlerts)
        assertEquals(0L, disabled.notificationCursorAt)
        assertEquals(0L, disabled.lastAlertAt)
    }

    @Test
    fun `unsupported refresh and alert intervals are rejected and keep their defaults`() = runTest {
        assertTrue(runCatching { repository.setRefreshIntervalMinutes(10) }.isFailure)
        assertEquals(30, repository.current().refreshIntervalMinutes)
        assertTrue(runCatching { repository.setAlertIntervalMinutes(30) }.isFailure)
        assertEquals(60, repository.current().alertIntervalMinutes)
    }

    @Test
    fun `recent searches dedupe, cap and drop short queries`() = runTest {
        repository.addRecentSearch("ab")
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("CRICKET")
        repository.addRecentSearch("news")
        repository.addRecentSearch("world")
        repository.addRecentSearch("sport")
        repository.addRecentSearch("business")

        val searches = repository.current().recentSearches
        assertEquals(listOf("business", "sport", "world", "news", "CRICKET"), searches)
    }

    @Test
    fun `a recent search can be removed by name regardless of case`() = runTest {
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("news")

        repository.removeRecentSearch("CRICKET")

        assertEquals(listOf("news"), repository.current().recentSearches)
    }

    @Test
    fun `clear recent searches empties the list`() = runTest {
        repository.addRecentSearch("cricket")
        repository.addRecentSearch("news")

        repository.clearRecentSearches()

        assertTrue(repository.current().recentSearches.isEmpty())
    }

    @Test
    fun `source ids are kept per language`() = runTest {
        repository.setSelectedSourceIds("en", listOf("a", "b"))
        repository.setSelectedSourceIds("si", listOf("c"))

        val settings = repository.current()
        assertEquals(listOf("a", "b"), settings.sourcesFor("en"))
        assertEquals(listOf("c"), settings.sourcesFor("si"))
    }

    @Test
    fun `a renamed or removed source follows in the chosen list`() = runTest {
        repository.setSelectedSourceIds("en", listOf("ada", "beta"))
        val mover = SettingsSourceSelectionMover(repository)

        mover.renamed("ada/en", "gamma/en")
        assertEquals(listOf("gamma", "beta"), repository.current().sourcesFor("en"))

        mover.removed("gamma/en")
        assertEquals(listOf("beta"), repository.current().sourcesFor("en"))

        mover.removed("beta/en")
        assertNull(repository.current().sourcesFor("en"))
    }

    @Test
    fun `a removal in one language leaves another language's selection alone`() = runTest {
        repository.setSelectedSourceIds("si", listOf("c"))
        val mover = SettingsSourceSelectionMover(repository)

        mover.removed("c/ta")
        assertEquals(listOf("c"), repository.current().sourcesFor("si"))
        assertNull(repository.current().sourcesFor("ta"))
    }

    @Test
    fun `reset clears everything`() = runTest {
        repository.setLanguage("ta")
        repository.setFirstRunCompleted(true)

        repository.reset()

        val settings = repository.current()
        assertNull(settings.language)
        assertFalse(settings.firstRunCompleted)
    }

    @Test
    fun `a malformed stored list is ignored and logged`() = runTest {
        val warnings = mutableListOf<String>()
        val logged = SettingsRepository(dataStore, CnLogger { message, _ -> warnings += message })
        dataStore.edit { it[stringPreferencesKey("recent_searches")] = "not json" }

        assertTrue(logged.current().recentSearches.isEmpty())
        assertEquals(1, warnings.size)
    }
}

/** One setting, how to change it, how to read it back, and the value it should read back as. */
private class SettingRound(
    val name: String,
    val set: suspend SettingsRepository.() -> Unit,
    val read: (UserSettings) -> Any?,
    val expected: Any?
)
