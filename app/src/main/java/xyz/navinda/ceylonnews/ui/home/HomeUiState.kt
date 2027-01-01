package xyz.navinda.ceylonnews.ui.home

import xyz.navinda.ceylonnews.data.health.SourceOutage
import xyz.navinda.ceylonnews.data.model.FeedDensity
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ui.common.SourcePill

/** The home feed state shown by the filter row and article list. */
data class HomeUiState(
    val language: Language = Language.En,
    val sources: List<SourcePill> = emptyList(),
    val allSources: List<SourcePill> = emptyList(),
    val outages: Map<String, SourceOutage> = emptyMap(),
    val sourceChoice: SourceChoice = SourceChoice.Recommended,
    val recommendedIds: Set<String> = emptySet(),
    val selectedIds: Set<String> = emptySet(),
    val feedSourceIds: Set<String>? = null,
    val hideRead: Boolean = false,
    val hasReadStories: Boolean = false,
    val density: FeedDensity = FeedDensity.Comfortable,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val syncing: Boolean = false,
    val archiveLoading: Boolean = false,
    val archiveExhausted: Boolean = false
)
