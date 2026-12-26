package xyz.navinda.ceylonnews.data.catalog

import java.time.Duration
import kotlinx.coroutines.CancellationException
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.CatalogReset
import xyz.navinda.ceylonnews.data.store.ListedPipelines
import xyz.navinda.ceylonnews.data.store.SettingsReset
import xyz.navinda.ceylonnews.ingest.recipe.History

/**
 * Every pipeline the catalog in use lists, whatever its status, so a paused source and one
 * waiting for an app update keep their stories. A catalog that fails to load returns null,
 * and cleanup then removes nothing rather than guessing an empty list: a state with no bundle
 * version at all means no recipe list could be read.
 */
suspend fun CatalogStore.listedPipelineIds(): Set<String>? = try {
    val state = load()
    if (state.version == 0) null else state.pipelines.map { it.id }.toSet()
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    null
}

/**
 * How far a list's stories may sit out of order, from the recipe this device runs. Cleanup
 * widens a shortened coverage range by this much, so the range never hides a neighbour the
 * publisher placed out of order. A time or date list has no slack.
 */
suspend fun CatalogStore.orderSlack(pipelineId: String): Duration {
    val history = try {
        load().pipeline(pipelineId)?.recipe?.history
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        return Duration.ZERO
    }
    if (history !is History.Pages) return Duration.ZERO
    return Duration.ofMinutes(history.orderSlackMinutes.toLong().coerceAtLeast(0))
}

/** The cleanup seams built on the catalog in use, ready for the app to pass in. */
class CatalogCleanupScope(private val catalog: CatalogStore) {
    val listed: ListedPipelines = ListedPipelines { catalog.listedPipelineIds() }

    val orderSlack: suspend (String) -> Duration = { catalog.orderSlack(it) }
}

/** Drops every stored bundle and returns to the one packaged in the app. */
class CatalogResetAction(private val catalog: CatalogStore) : CatalogReset {
    override suspend fun reset() {
        catalog.reset()
    }
}

/** Clears stored preferences, returning the app to its language choice. */
class SettingsResetAction(private val settings: SettingsRepository) : SettingsReset {
    override suspend fun reset() {
        settings.reset()
    }
}
