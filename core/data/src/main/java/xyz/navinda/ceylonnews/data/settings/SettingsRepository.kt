package xyz.navinda.ceylonnews.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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
import xyz.navinda.ceylonnews.data.model.ImageLoading
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.model.ThemeChoice
import xyz.navinda.ceylonnews.data.model.VideoLoading
import xyz.navinda.ceylonnews.data.serialization.CnJson

/**
 * Reads and writes the small set of user choices. The script-font setting
 * starts off; turning it on opts the content into the bundled script faces.
 *
 * The DataStore is injected rather than taken from the context so a test can use
 * an isolated store.
 */
@Singleton
class SettingsRepository @Inject internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val logger: CnLogger,
    private val themeLaunchStore: ThemeLaunchStore
) {
    constructor(dataStore: DataStore<Preferences>) :
        this(dataStore, NoopLogger, NoopThemeLaunchStore)

    internal constructor(dataStore: DataStore<Preferences>, logger: CnLogger) :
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
        val refreshIntervalMinutes = intPreferencesKey("refresh_interval_minutes")
        val allowMobileData = booleanPreferencesKey("allow_mobile_data")
        val imageLoading = stringPreferencesKey("image_loading")
        val videoLoading = stringPreferencesKey("video_loading")
        val preloadArticles = booleanPreferencesKey("preload_articles")
        val newStoryAlerts = booleanPreferencesKey("new_story_alerts")
        val alertIntervalMinutes = intPreferencesKey("alert_interval_minutes")
        val notificationCursorAt = longPreferencesKey("notification_cursor_at")
        val lastAlertAt = longPreferencesKey("last_alert_at")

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

    /** Stores the language. The script-font setting is left as the user set it. */
    suspend fun setLanguage(language: String) =
        dataStore.edit { it[Keys.contentLanguage] = language }

    suspend fun setCustomFont(enabled: Boolean) =
        dataStore.edit { it[Keys.customFont] = enabled.toString() }

    suspend fun setSelectedSourceIds(language: String, sourceIds: List<String>?) =
        dataStore.edit { preferences ->
            if (sourceIds == null) {
                preferences.remove(Keys.sourceIds(language))
            } else {
                preferences[Keys.sourceIds(language)] = CnJson.encodeToString(sourceIds)
            }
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

    suspend fun setRefreshIntervalMinutes(minutes: Int) {
        require(minutes in REFRESH_INTERVALS) { "unsupported_refresh_interval" }
        dataStore.edit { it[Keys.refreshIntervalMinutes] = minutes }
    }

    suspend fun setAllowMobileData(allow: Boolean) =
        dataStore.edit { it[Keys.allowMobileData] = allow }

    suspend fun setImageLoading(mode: ImageLoading) =
        dataStore.edit { it[Keys.imageLoading] = mode.value }

    suspend fun setVideoLoading(mode: VideoLoading) =
        dataStore.edit { it[Keys.videoLoading] = mode.value }

    suspend fun setPreloadArticles(enabled: Boolean) =
        dataStore.edit { it[Keys.preloadArticles] = enabled }

    suspend fun setAlertIntervalMinutes(minutes: Int) {
        require(minutes in ALERT_INTERVALS) { "unsupported_alert_interval" }
        dataStore.edit { it[Keys.alertIntervalMinutes] = minutes }
    }

    /**
     * Enabling starts the notification cursor at [nowMillis], so existing
     * stories are not delivered as a burst. Disabling clears the cursor and the
     * last-alert time.
     */
    suspend fun setNewStoryAlerts(enabled: Boolean, nowMillis: Long) =
        dataStore.edit { preferences ->
            preferences[Keys.newStoryAlerts] = enabled
            if (enabled) {
                preferences[Keys.notificationCursorAt] = nowMillis
                preferences[Keys.lastAlertAt] = 0L
            } else {
                preferences[Keys.notificationCursorAt] = 0L
                preferences[Keys.lastAlertAt] = 0L
            }
        }

    suspend fun recordNotification(cursorAt: Long, alertedAt: Long) =
        dataStore.edit { preferences ->
            preferences[Keys.notificationCursorAt] = cursorAt
            preferences[Keys.lastAlertAt] = alertedAt
        }

    /** Records when an alert was posted, without moving the old feed cursor. */
    suspend fun recordAlert(alertedAt: Long) =
        dataStore.edit { preferences ->
            preferences[Keys.lastAlertAt] = alertedAt
        }

    suspend fun advanceNotificationCursor(cursorAt: Long) =
        dataStore.edit { it[Keys.notificationCursorAt] = cursorAt }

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

    /**
     * Moves a renamed publisher in the chosen sources of one language. A language that
     * has never stored a selection still means all sources and is left alone.
     */
    suspend fun renameSelectedSource(language: String, from: String, to: String) {
        if (from == to) return
        dataStore.edit { preferences ->
            val key = Keys.sourceIds(language)
            if (!preferences.contains(key)) return@edit
            val current = decodeList(preferences[key])
            val moved = current.map { if (it == from) to else it }.distinct()
            if (moved.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] =
                    CnJson.encodeToString(moved)
            }
        }
    }

    /** Drops a removed publisher from one language's chosen sources. */
    suspend fun removeSelectedSource(language: String, sourceId: String) {
        dataStore.edit { preferences ->
            val key = Keys.sourceIds(language)
            if (!preferences.contains(key)) return@edit
            val kept = decodeList(preferences[key]).filterNot { it == sourceId }
            if (kept.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] =
                    CnJson.encodeToString(kept)
            }
        }
    }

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
        themeLaunchStore.write(ThemeChoice.System)
    }

    suspend fun current(): UserSettings = settings.first()

    private fun toUserSettings(preferences: Preferences): UserSettings {
        val languages = Language.entries.map { it.code }.filter { it.isNotEmpty() }
        val sourceIds = languages.mapNotNull { code ->
            val raw = preferences[Keys.sourceIds(code)] ?: return@mapNotNull null
            code to decodeList(raw)
        }.toMap()

        return UserSettings(
            theme = ThemeChoice.fromValue(preferences[Keys.theme]),
            language = preferences[Keys.contentLanguage],
            customFont = preferences[Keys.customFont]?.toBooleanStrictOrNull() ?: false,
            selectedSourceIds = sourceIds,
            recentSearches = decodeList(preferences[Keys.recentSearches]),
            articleFontSize = ArticleFontSize.fromValue(preferences[Keys.articleFontSize]),
            firstRunCompleted = preferences[Keys.firstRunCompleted] ?: false,
            hideRead = preferences[Keys.hideRead] ?: false,
            savedSort = SavedSort.fromValue(preferences[Keys.savedSort]),
            feedDensity = FeedDensity.fromValue(preferences[Keys.feedDensity]),
            refreshIntervalMinutes = preferences[Keys.refreshIntervalMinutes]
                ?.takeIf { it in REFRESH_INTERVALS } ?: DEFAULT_REFRESH_INTERVAL_MINUTES,
            allowMobileData = preferences[Keys.allowMobileData] ?: true,
            imageLoading = ImageLoading.fromValue(preferences[Keys.imageLoading]),
            videoLoading = VideoLoading.fromValue(preferences[Keys.videoLoading]),
            preloadArticles = preferences[Keys.preloadArticles] ?: true,
            newStoryAlerts = preferences[Keys.newStoryAlerts] ?: false,
            alertIntervalMinutes = preferences[Keys.alertIntervalMinutes]
                ?.takeIf { it in ALERT_INTERVALS } ?: DEFAULT_ALERT_INTERVAL,
            notificationCursorAt = preferences[Keys.notificationCursorAt] ?: 0L,
            lastAlertAt = preferences[Keys.lastAlertAt] ?: 0L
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

    private companion object {
        val REFRESH_INTERVALS = setOf(30, 60, 120, 180)
        val ALERT_INTERVALS = setOf(0, 60, 120, 240)
        const val DEFAULT_ALERT_INTERVAL = 60
    }
}
