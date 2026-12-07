package xyz.navinda.ceylonnews.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.model.SourceEntity
import xyz.navinda.ceylonnews.data.source.BundledSourceBundleProvider
import xyz.navinda.ceylonnews.data.source.SourceBundleProvider
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.config.SourceBundle
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage

/** The cached source list that fills the filter row and validates saved filters. */
@Singleton
class SourceRepository @Inject internal constructor(
    private val clock: Clock,
    private val bundleProvider: SourceBundleProvider
) {
    constructor(clock: Clock) : this(clock, BundledSourceBundleProvider())

    private val refreshMutex = Mutex()
    private var loaded = false
    private var cachedBundle: SourceBundle? = null
    private val sources = MutableStateFlow<List<SourceEntity>>(emptyList())
    private val catalog = MutableStateFlow<SourceCatalogStatus?>(null)

    fun observeAll(): Flow<List<SourceEntity>> = sources

    fun observeCatalogStatus(): Flow<SourceCatalogStatus?> = catalog

    suspend fun bundle(): SourceBundle {
        refresh().getOrThrow()
        return checkNotNull(cachedBundle) { "Bundled source catalog is missing" }
    }

    suspend fun sourceLanguage(
        sourceId: String,
        language: String
    ): Pair<SourceConfig, SourceLanguage>? = bundle().sources
        .firstOrNull { it.id == sourceId }
        ?.let { source ->
            source.languages.firstOrNull { it.language == language }?.let { source to it }
        }

    /** Loads the active verified catalog into the in-memory source list. */
    suspend fun refresh(force: Boolean = false): Result<Unit> = refreshMutex.withLock {
        if (loaded && !force) return@withLock Result.success(Unit)
        try {
            publish(bundleProvider.active())
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Checks for a signed update and publishes it only after atomic activation. */
    suspend fun checkForUpdates(force: Boolean = false): Result<Boolean> = try {
        val updated = bundleProvider.update(force).getOrThrow()
        if (updated) refresh(force = true).getOrThrow()
        Result.success(updated)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    /** Restores the signed catalog shipped in the application. */
    suspend fun resetToBundled(): Result<Unit> = try {
        publish(bundleProvider.reset().getOrThrow())
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun publish(bundle: SourceBundle) {
        val fetchedAt = clock.nowMillis()
        cachedBundle = bundle
        catalog.value = SourceCatalogStatus(
            version = bundle.bundleVersion,
            sourceCount = bundle.sources.size,
            publishedAt = bundle.publishedAt
        )
        sources.value = bundle.sources.map { source ->
            SourceEntity(
                id = source.id,
                name = source.name,
                languages = source.languages.map { it.language }
                    .distinct()
                    .sorted()
                    .joinToString(","),
                homepage = source.homepage,
                fetchedAt = fetchedAt
            )
        }
        loaded = true
    }
}

data class SourceCatalogStatus(val version: Long, val sourceCount: Int, val publishedAt: String)
