package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.log.CnLogger
import xyz.navinda.ceylonnews.data.log.NoopLogger
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.OutputVersion
import xyz.navinda.ceylonnews.ingest.recipe.RecipeProblem

/**
 * Keeps the recipe bundle on the device and decides the recipe every pipeline runs.
 *
 * The packaged bundle and the stored higher bundle are compared by version; a pipeline
 * that is present but unsupported falls back to its last working recipe and then the
 * packaged one. Files are written and flushed before the database records them, and
 * every activation is one transaction, so a killed app starts with a complete old or
 * new catalog. Reading and activating happen off the main thread and are shared by
 * every caller.
 */
class CatalogStore internal constructor(
    private val database: NewsDatabase,
    private val directory: File,
    private val packaged: PackagedBundle,
    private val reader: BundleReader,
    private val selection: SourceSelectionMover,
    private val recipeChanges: RecipeChangeApplier,
    private val clock: Clock,
    private val dispatcher: CoroutineDispatcher,
    private val logger: CnLogger,
    private val step: CatalogStepListener,
    private val outputVersion: Int = OutputVersion.CURRENT,
    private val cardBudgetMillis: Long = CARD_CLEANING_BUDGET_MILLIS,
    /** Told when a pipeline's recipe has failed often enough that a newer bundle may fix it. */
    internal val onRecipeFailing: () -> Unit = {}
) {
    /** Builds a store for an app or a test that supplies its own seams. */
    constructor(
        database: NewsDatabase,
        directory: File,
        packaged: PackagedBundle,
        reader: BundleReader = BundleReader(),
        selection: SourceSelectionMover = SourceSelectionMover.None,
        recipeChanges: RecipeChangeApplier? = null,
        clock: Clock = Clock { System.currentTimeMillis() },
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        outputVersion: Int = OutputVersion.CURRENT,
        cardBudgetMillis: Long = CARD_CLEANING_BUDGET_MILLIS,
        onRecipeFailing: () -> Unit = {}
    ) : this(
        database,
        directory,
        packaged,
        reader,
        selection,
        recipeChanges ?: RecipeActivation(database, clock, cardBudgetMillis),
        clock,
        dispatcher,
        NoopLogger,
        NoCatalogStep,
        outputVersion,
        cardBudgetMillis,
        onRecipeFailing
    )

    private val bundles = BundleFiles(directory)
    private val applier = CatalogApplier(database, selection, recipeChanges, clock, logger)
    private val cardCleaner = RecipeActivation(database, clock, cardBudgetMillis)
    private val mutex = Mutex()
    private val published = MutableStateFlow<CatalogState?>(null)

    @Volatile
    internal var activeTables: CatalogWordTables = CatalogWordTables.Empty
    private var packagedLoaded = false
    private var packagedValue: VerifiedBundle? = null
    private val stored = mutableMapOf<Int, VerifiedBundle>()

    /** The catalog in use, or null until [load] finishes. */
    val state: StateFlow<CatalogState?> = published.asStateFlow()

    /** Loads, activates and publishes the catalog once; later callers share the result. */
    suspend fun load(): CatalogState = withContext(dispatcher) {
        mutex.withLock { loadLocked() }
    }

    /**
     * Verifies and stores an offered bundle. Only a bundle above every version this
     * device has activated is written and activated; the same or a lower version is
     * skipped, and a bad signature or envelope is refused without touching the files.
     */
    suspend fun install(bundle: SignedBundle): CatalogInstall = withContext(dispatcher) {
        mutex.withLock {
            val current = loadLocked()
            val read = read(bundle)
            if (read is BundleRead.Rejected) {
                return@withLock CatalogInstall.Refused(
                    CatalogInstallFailure.InvalidBundle(read.reason)
                )
            }
            val accepted = read as BundleRead.Accepted
            val version = accepted.envelope.version
            if (version <= current.highestSeen) {
                return@withLock CatalogInstall.Skipped(version, current.highestSeen)
            }
            try {
                bundles.save(version, bundle)
            } catch (error: IOException) {
                logger.warn("the bundle $version could not be stored", error)
                return@withLock CatalogInstall.Refused(
                    CatalogInstallFailure.Storage(error.message)
                )
            }
            val previousDownloaded = current.downloadedVersion
            val verified = VerifiedBundle(bundle.bytes, accepted)
            stored[version] = verified
            step.reached(CatalogStep.BUNDLE_WRITTEN)
            applier.recordDownloaded(version)
            step.reached(CatalogStep.DOWNLOAD_RECORDED)
            val next = try {
                activate(verified, packagedValue, version, announceStart = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logger.warn("the bundle $version could not be activated", error)
                stored.remove(version)
                applier.restoreDownloaded(previousDownloaded)
                return@withLock CatalogInstall.Refused(
                    CatalogInstallFailure.Activation(error.message)
                )
            }
            step.reached(CatalogStep.ACTIVATION_COMMITTED)
            activeTables = verified.wordTables
            published.value = next
            CatalogInstall.Activated(version)
        }
    }

    /** Drops every stored bundle and returns to the bundle packaged in the app. */
    suspend fun reset(): CatalogState = withContext(dispatcher) {
        mutex.withLock {
            bundles.deleteAll()
            stored.clear()
            val packagedVersion = packaged()?.version ?: 0
            val bumped = database.recipeStateDao().all().map { state ->
                state.copy(
                    activeBundle = null,
                    goodBundle = null,
                    recipeFailures = 0,
                    undoneIn = null,
                    generation = state.generation + 1,
                    recheckPages = 0
                )
            }
            database.withWriteTransaction {
                database.recipeStateDao().saveAll(bumped)
                database.catalogStateDao().save(
                    CatalogStateEntity(highestSeen = packagedVersion)
                )
            }
            activeTables = CatalogWordTables.Empty
            published.value = null
            loadLocked()
        }
    }

    internal val storeDatabase get() = database
    internal val storeDispatcher get() = dispatcher
    internal val storeMutex get() = mutex
    internal val storePublished get() = published
    internal val storeCards get() = cardCleaner
    internal val storeCardBudget get() = cardBudgetMillis

    /** The state now in use, loading it while the caller holds [storeMutex]. */
    internal suspend fun currentStateLocked(): CatalogState =
        published.value ?: loadLocked()

    private suspend fun loadLocked(): CatalogState {
        published.value?.let { return it }
        activeTables = CatalogWordTables.Empty
        val packagedBundle = packaged()
        val row = database.catalogStateDao().read()
        var downloaded = row?.downloaded
        val storedBase = downloaded?.let { version ->
            val verified = storedBundle(version)
            if (verified == null || verified.version != version) {
                logger.warn("the stored bundle $version could not be used", null)
                null
            } else {
                verified
            }
        }
        if (storedBase == null) downloaded = null
        val base = when {
            storedBase == null -> packagedBundle
            packagedBundle == null -> storedBase
            packagedBundle.version >= storedBase.version -> packagedBundle
            else -> storedBase
        }
        var chosen = base
        var state = activateSafely(base, packagedBundle, downloaded)
        if (state == null) {
            val alternative = alternativeBase(base, packagedBundle)
            if (alternative != null) {
                logger.warn(
                    "the bundle ${base?.version} could not be activated; " +
                        "using ${alternative.bundle.version}",
                    null
                )
                chosen = alternative.bundle
                state = activateSafely(
                    alternative.bundle,
                    packagedBundle,
                    alternative.downloaded
                )
            }
        }
        if (state == null) {
            logger.warn("the catalog could not be applied; publishing its state", null)
            chosen = base
            state = plannedState(base, packagedBundle, downloaded)
        }
        activeTables = chosen?.wordTables ?: CatalogWordTables.Empty
        published.value = state
        return state
    }

    /** The bundle to activate when [base] failed: the packaged one or a stored one. */
    private suspend fun alternativeBase(
        base: VerifiedBundle?,
        packaged: VerifiedBundle?
    ): BundleChoice? {
        if (base == null) return null
        if (packaged != null && packaged.version != base.version) {
            return BundleChoice(packaged, null)
        }
        val versions = database.recipeStateDao().all()
            .flatMap { listOfNotNull(it.activeBundle, it.goodBundle) }
            .filter { it != base.version }
            .sortedDescending()
        for (version in versions) {
            val verified = storedBundle(version) ?: continue
            if (verified.version == version) return BundleChoice(verified, version)
        }
        return null
    }

    private suspend fun activateSafely(
        base: VerifiedBundle?,
        packaged: VerifiedBundle?,
        downloadedVersion: Int?
    ): CatalogState? = try {
        activate(base, packaged, downloadedVersion)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        logger.warn("the bundle ${base?.version} could not be activated", error)
        null
    }

    /** Reads the catalog a bundle would give without writing any of it. */
    private suspend fun plannedState(
        base: VerifiedBundle?,
        packaged: VerifiedBundle?,
        downloadedVersion: Int?
    ): CatalogState {
        if (base == null) return emptyCatalog(database, packagedValue?.version)
        val row = database.catalogStateDao().read() ?: CatalogStateEntity()
        val built = planCatalog(
            CatalogPlanInput(
                base = base,
                packaged = packaged,
                bundle = ::bundleFor,
                pipelines = database.pipelineDao().all(),
                recipeStates = database.recipeStateDao().all(),
                highestSeen = row.highestSeen,
                downloadedVersion = downloadedVersion,
                outputVersion = outputVersion
            )
        )
        return built.toState()
    }

    private suspend fun packaged(): VerifiedBundle? {
        if (!packagedLoaded) {
            packagedLoaded = true
            packagedValue = try {
                packaged.read()?.let { verify(it, "the packaged bundle") }
            } catch (error: Exception) {
                logger.warn("the packaged bundle could not be read", error)
                null
            }
        }
        return packagedValue
    }

    private fun storedBundle(version: Int): VerifiedBundle? {
        stored[version]?.let { return it }
        val payload = try {
            bundles.read(version)
        } catch (error: Exception) {
            logger.warn("the stored bundle $version could not be read", error)
            null
        } ?: return null
        val verified = verify(payload, "the stored bundle $version") ?: return null
        if (verified.version != version) {
            logger.warn("the stored file names version ${verified.version}, not $version", null)
            return null
        }
        stored[version] = verified
        return verified
    }

    private fun bundleFor(version: Int): VerifiedBundle? {
        packagedValue?.takeIf { it.version == version }?.let { return it }
        return storedBundle(version)
    }

    private fun verify(payload: SignedBundle, label: String): VerifiedBundle? {
        val read = read(payload)
        return when (read) {
            is BundleRead.Accepted -> VerifiedBundle(payload.bytes, read)

            is BundleRead.Rejected -> {
                logger.warn("$label refused: ${read.reason}", null)
                null
            }
        }
    }

    private fun read(payload: SignedBundle): BundleRead = try {
        reader.read(payload.bytes, payload.signature)
    } catch (error: Exception) {
        BundleRead.Rejected(
            listOf(
                RecipeProblem(
                    "bundle",
                    "",
                    "the bundle could not be read: ${error.message ?: "unknown error"}"
                )
            )
        )
    }

    private suspend fun activate(
        base: VerifiedBundle?,
        packaged: VerifiedBundle?,
        downloadedVersion: Int?,
        announceStart: Boolean = false
    ): CatalogState {
        if (base == null) return emptyCatalog(database, packagedValue?.version)
        val referenced = database.recipeStateDao().all()
            .flatMap { listOfNotNull(it.activeBundle, it.goodBundle) }
        (referenced + listOfNotNull(downloadedVersion, packaged?.version)).forEach { bundleFor(it) }

        var plan: CatalogPlan? = null
        var next: CatalogState? = null
        database.withWriteTransaction {
            if (announceStart) step.reached(CatalogStep.ACTIVATION_STARTED)
            val row = database.catalogStateDao().read() ?: CatalogStateEntity()
            val built = planCatalog(
                CatalogPlanInput(
                    base = base,
                    packaged = packaged,
                    bundle = ::bundleFor,
                    pipelines = database.pipelineDao().all(),
                    recipeStates = database.recipeStateDao().all(),
                    highestSeen = row.highestSeen,
                    downloadedVersion = downloadedVersion,
                    outputVersion = outputVersion
                )
            )
            applier.apply(built, row)
            applier.moveSelection(built)
            plan = built
            next = built.toState()
        }
        val built = plan
        val state = next
        if (built == null || state == null) return emptyCatalog(database, packagedValue?.version)
        val removed = bundles.prune(built.keepVersions)
        stored.keys.removeAll(removed)
        return state
    }
}
