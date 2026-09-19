package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.log.NoopLogger
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.network.CnJson

/**
 * Reads and writes the small set of user choices. The custom-font value has
 * three states: unset, off and on, so the first language choice can turn the
 * custom font on without overwriting a user who turned it off.
 *
 * The DataStore is injected rather than taken from the context so a test can use
 * an isolated store.
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val logger: CnLogger,
    private val themeLaunchStore: ThemeLaunchStore
) {
    constructor(dataStore: DataStore<Preferences>) :
        this(dataStore, NoopLogger, NoopThemeLaunchStore)

    constructor(dataStore: DataStore<Preferences>, logger: CnLogger) :
        this(dataStore, logger, NoopThemeLaunchStore)

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val contentLanguage = stringPreferencesKey("content_language")
        val customFont = stringPreferencesKey("custom_font")
        val recentSearches = stringPreferencesKey("recent_searches")
        val articleFontSize = stringPreferencesKey("article_font_size")
        val firstRunCompleted = booleanPreferencesKey("first_run_completed")
        val hideRead = booleanPreferencesKey("hide_read")
        val savedSort = stringPreferencesKey("saved_sort")
        val feedDensity = stringPreferencesKey("feed_density")

        fun sourceIds(language: String) = stringPreferencesKey("selected_source_ids_$language")
    }

    val settings: Flow<UserSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::toUserSettings)
        .distinctUntilChanged()

    suspend fun setTheme(theme: ThemeChoice) {
        dataStore.edit { it[Keys.theme] = theme.value }
        themeLaunchStore.write(theme)
    }

    /**
     * Stores the language. The first time a language is chosen the custom font
     * turns on, matching the behaviour the old app had.
     */
    suspend fun setLanguage(language: String) = dataStore.edit { preferences ->
        preferences[Keys.contentLanguage] = language
        if (preferences[Keys.customFont] == null) {
            preferences[Keys.customFont] = "true"
        }
    }

    suspend fun setCustomFont(enabled: Boolean) =
        dataStore.edit { it[Keys.customFont] = enabled.toString() }

    suspend fun setSelectedSourceIds(language: String, sourceIds: List<String>) =
        dataStore.edit { preferences ->
            preferences[Keys.sourceIds(language)] = CnJson.encodeToString(sourceIds)
        }

    suspend fun setArticleFontSize(size: ArticleFontSize) =
        dataStore.edit { it[Keys.articleFontSize] = size.value }

    suspend fun setFirstRunCompleted(completed: Boolean) =
        dataStore.edit { it[Keys.firstRunCompleted] = completed }

    suspend fun setHideRead(hide: Boolean) =
        dataStore.edit { it[Keys.hideRead] = hide }

    suspend fun setSavedSort(sort: SavedSort) =
        dataStore.edit { it[Keys.savedSort] = sort.value }

    suspend fun setFeedDensity(density: FeedDensity) =
        dataStore.edit { it[Keys.feedDensity] = density.value }

    /** Adds a search term to the front, de-duplicated and capped at five. */
    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 3) return
        dataStore.edit { preferences ->
            val current = decodeList(preferences[Keys.recentSearches])
            val updated = (
                listOf(trimmed) +
                    current.filterNot { it.equals(trimmed, ignoreCase = true) }
                ).take(5)
            preferences[Keys.recentSearches] = CnJson.encodeToString(updated)
        }
    }

    suspend fun clearRecentSearches() = dataStore.edit { it.remove(Keys.recentSearches) }

    /** Removes one recent search, ignoring case, and keeps the rest in order. */
    suspend fun removeRecentSearch(query: String) {
        val trimmed = query.trim()
        dataStore.edit { preferences ->
            val current = decodeList(preferences[Keys.recentSearches])
            val updated = current.filterNot { it.equals(trimmed, ignoreCase = true) }
            preferences[Keys.recentSearches] = CnJson.encodeToString(updated)
        }
    }

    suspend fun reset() {
        dataStore.edit { it.clear() }
    }

    suspend fun current(): UserSettings = settings.first()

    private fun toUserSettings(preferences: Preferences): UserSettings {
        val languages = Language.entries.map { it.code }.filter { it.isNotEmpty() }
        val sourceIds = languages.associateWith { code ->
            decodeList(preferences[Keys.sourceIds(code)])
        }.filterValues { it.isNotEmpty() }

        return UserSettings(
            theme = ThemeChoice.fromValue(preferences[Keys.theme]),
            language = preferences[Keys.contentLanguage],
            customFont = preferences[Keys.customFont]?.toBooleanStrictOrNull(),
            selectedSourceIds = sourceIds,
            recentSearches = decodeList(preferences[Keys.recentSearches]),
            articleFontSize = ArticleFontSize.fromValue(preferences[Keys.articleFontSize]),
            firstRunCompleted = preferences[Keys.firstRunCompleted] ?: false,
            hideRead = preferences[Keys.hideRead] ?: false,
            savedSort = SavedSort.fromValue(preferences[Keys.savedSort]),
            feedDensity = FeedDensity.fromValue(preferences[Keys.feedDensity])
        )
    }

    private fun decodeList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { CnJson.decodeFromString<List<String>>(raw) }
            .getOrElse { error ->
                logger.warn("ignoring a malformed stored list", error)
                emptyList()
            }
    }
}
