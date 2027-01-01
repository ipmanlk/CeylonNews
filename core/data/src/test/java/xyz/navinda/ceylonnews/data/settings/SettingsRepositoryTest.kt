package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.flow.first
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
    private val recommended = RecommendedSources(
        mapOf(
            "en" to setOf("daily"),
            "si" to setOf("sinhala"),
            "ta" to setOf("tamil")
        )
    )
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
            SettingRound("mobile data", {
                setAllowMobileData(false)
            }, { it.allowMobileData }, false),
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
    fun `turning alerts on or off forgets the last alert`() = runTest {
        repository.setNewStoryAlerts(true)

        val enabled = repository.current()
        assertTrue(enabled.newStoryAlerts)
        assertEquals(0L, enabled.lastAlertAt)

        repository.recordAlert(1_700_000_060_000L)
        val recorded = repository.current()
        assertEquals(1_700_000_060_000L, recorded.lastAlertAt)

        repository.setNewStoryAlerts(false)
        val disabled = repository.current()
        assertFalse(disabled.newStoryAlerts)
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
    fun `source choices round trip per language`() = runTest {
        repository.setSourceChoice("en", SourceChoice.Only(setOf("a", "b")))
        repository.setSourceChoice("si", SourceChoice.Only(setOf("c")))
        repository.setSourceChoice("ta", SourceChoice.Recommended)

        val settings = repository.current()
        assertEquals(SourceChoice.Only(setOf("a", "b")), settings.choiceFor("en"))
        assertEquals(setOf("a", "b"), settings.sourcesFor("en", recommended))
        assertEquals(SourceChoice.Only(setOf("c")), settings.choiceFor("si"))
        assertEquals(SourceChoice.Recommended, settings.choiceFor("ta"))
        assertEquals(setOf("tamil"), settings.sourcesFor("ta", recommended))
    }

    @Test
    fun `an explicit All choice persists across a new repository`() = runTest {
        repository.setSourceChoice("en", SourceChoice.All)

        val reopened = SettingsRepository(dataStore)

        assertEquals(SourceChoice.All, reopened.current().choiceFor("en"))
        assertNull(reopened.current().sourcesFor("en", recommended))
        assertEquals(
            "all",
            dataStore.data.first()[stringPreferencesKey("source_choice_en")]
        )
    }

    @Test
    fun `old custom choices migrate atomically and only once`() = runTest {
        dataStore.edit { preferences ->
            preferences[stringPreferencesKey("selected_source_ids_en")] =
                "[\" ada \", \"\", \"beta\"]"
            preferences[stringPreferencesKey("selected_source_ids_si")] = "[]"
            preferences[stringPreferencesKey("selected_source_ids_ta")] = "not json"
            preferences[stringPreferencesKey("selected_source_ids_si")] = "[\"old\"]"
            preferences[stringPreferencesKey("source_choice_si")] = "all"
        }
        dataStore.updateData { SourceChoiceMigration().migrate(it) }

        val settings = repository.current()

        assertEquals(SourceChoice.Only(setOf(" ada ", "beta")), settings.choiceFor("en"))
        assertEquals(SourceChoice.All, settings.choiceFor("si"))
        assertEquals(SourceChoice.Recommended, settings.choiceFor("ta"))
        assertEquals(
            "only:[\" ada \",\"beta\"]",
            dataStore.data.first()[stringPreferencesKey("source_choice_en")]
        )
        assertEquals("all", dataStore.data.first()[stringPreferencesKey("source_choice_si")])
        val remaining = dataStore.data.first().asMap().keys
            .filter { it.name.startsWith("selected_source_ids_") }
        assertTrue(remaining.isEmpty())

        val migrated = dataStore.data.first()
        SourceChoiceMigration().migrate(migrated)
        assertEquals(migrated, dataStore.data.first())
    }

    @Test
    fun `a renamed or removed source follows in a custom choice`() = runTest {
        repository.setSourceChoice("en", SourceChoice.Only(setOf("ada", "beta")))
        val mover = SettingsSourceSelectionMover(repository)

        mover.renamed("ada/en", "gamma/en")
        assertEquals(
            SourceChoice.Only(setOf("gamma", "beta")),
            repository.current().choiceFor("en")
        )

        mover.removed("gamma/en")
        assertEquals(
            SourceChoice.Only(setOf("beta")),
            repository.current().choiceFor("en")
        )

        mover.removed("beta/en")
        assertEquals(SourceChoice.Recommended, repository.current().choiceFor("en"))
        assertEquals(
            setOf("daily"),
            repository.current().sourcesFor("en", recommended)
        )
    }

    @Test
    fun `renaming or removing leaves All and Recommended alone`() = runTest {
        repository.setSourceChoice("en", SourceChoice.All)
        repository.setSourceChoice("si", SourceChoice.Recommended)
        val mover = SettingsSourceSelectionMover(repository)

        mover.renamed("ada/en", "gamma/en")
        mover.removed("ada/en")
        mover.renamed("ada/si", "gamma/si")
        mover.removed("ada/si")

        assertEquals(SourceChoice.All, repository.current().choiceFor("en"))
        assertEquals(SourceChoice.Recommended, repository.current().choiceFor("si"))
    }

    @Test
    fun `a removal in one language leaves another language's choice alone`() = runTest {
        repository.setSourceChoice("si", SourceChoice.Only(setOf("c")))
        val mover = SettingsSourceSelectionMover(repository)

        mover.removed("c/ta")
        assertEquals(SourceChoice.Only(setOf("c")), repository.current().choiceFor("si"))
        assertEquals(SourceChoice.Recommended, repository.current().choiceFor("ta"))
    }

    @Test
    fun `settings reset returns the source choice to Recommended`() = runTest {
        repository.setSourceChoice("en", SourceChoice.Only(setOf("ada")))
        repository.setSourceChoice("si", SourceChoice.All)

        repository.reset()

        assertEquals(SourceChoice.Recommended, repository.current().choiceFor("en"))
        assertEquals(SourceChoice.Recommended, repository.current().choiceFor("si"))
        assertEquals(
            setOf("daily"),
            repository.current().sourcesFor("en", recommended)
        )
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
