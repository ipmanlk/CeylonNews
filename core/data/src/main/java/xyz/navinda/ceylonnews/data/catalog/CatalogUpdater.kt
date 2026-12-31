package xyz.navinda.ceylonnews.data.catalog

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel

/** The outcome of one catalog update check. */
sealed interface CatalogUpdateResult {
    /** A verified higher bundle is stored and active. */
    data class Updated(val version: Int) : CatalogUpdateResult

    /** The addresses have nothing above the highest version this device has seen. */
    data class UpToDate(val version: Int) : CatalogUpdateResult

    /** The addresses only offered versions below the one this device has seen. */
    data class OlderIgnored(val offeredVersion: Int, val highestSeen: Int) : CatalogUpdateResult

    /** No usable answer arrived; [retryable] says whether trying later may help. */
    data class Failed(val retryable: Boolean) : CatalogUpdateResult

    /** This trigger was not due yet or updates are not configured. */
    data object Skipped : CatalogUpdateResult
}

/**
 * Asks every configured update address for a signed newer bundle, then activates the
 * highest valid one. Calls share one in-flight check, requests never follow redirects,
 * and response bodies are bounded before they are read.
 */
class CatalogUpdater(
    private val store: CatalogStore,
    private val reader: BundleReader,
    addresses: List<String>,
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val allowLocalHttp: Boolean = false,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val engineLevel: Int = EngineLevel.CURRENT
) {
    private val configuredAddresses = addresses.map { it.trim() }.filter { it.isNotEmpty() }

    private val fetcher = CatalogBundleFetcher(catalogHttpClient(allowLocalHttp))

    private val gate = Mutex()

    private var activeCheck: CompletableDeferred<CatalogUpdateCompletion>? = null

    /** Whether [trigger] would run now, without starting a check. */
    suspend fun isDue(trigger: CatalogUpdateTrigger): Boolean {
        val snapshot = snapshot()
        return CatalogUpdateTiming.isDue(
            trigger,
            clock.nowMillis(),
            snapshot.checkedAt,
            snapshot.bookkeeping.lastSuccessAt
        )
    }

    /** Whether the bundle or the app supplies at least one allowed update address. */
    suspend fun hasAnyAddress(): Boolean {
        val snapshot = snapshot()
        val notes = mutableListOf<String>()
        return catalogAllowedAddresses(
            snapshot.updateUrls + configuredAddresses,
            allowLocalHttp,
            notes
        ).isNotEmpty()
    }

    /**
     * Runs a check, or joins the check already running. [retry] skips the trigger's
     * minimum spacing when WorkManager retries a failed check with backoff.
     */
    suspend fun check(
        trigger: CatalogUpdateTrigger = CatalogUpdateTrigger.ON_DEMAND,
        retry: Boolean = false
    ): CatalogUpdateResult {
        while (true) {
            val claim = gate.withLock {
                val running = activeCheck
                if (running != null) {
                    CatalogUpdateClaim.Follower(running)
                } else {
                    val created = CompletableDeferred<CatalogUpdateCompletion>()
                    activeCheck = created
                    CatalogUpdateClaim.Owner(created)
                }
            }
            when (claim) {
                is CatalogUpdateClaim.Owner -> return runOwned(trigger, retry, claim.result)

                is CatalogUpdateClaim.Follower -> {
                    when (val finished = claim.result.await()) {
                        CatalogUpdateCompletion.Cancelled -> Unit

                        is CatalogUpdateCompletion.Finished -> {
                            if (finished.result != CatalogUpdateResult.Skipped) {
                                return finished.result
                            }
                            if (!retry && !isDue(trigger)) {
                                return CatalogUpdateResult.Skipped
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun runOwned(
        trigger: CatalogUpdateTrigger,
        retry: Boolean,
        result: CompletableDeferred<CatalogUpdateCompletion>
    ): CatalogUpdateResult {
        try {
            val outcome = try {
                runCheck(trigger, retry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                CatalogUpdateResult.Failed(retryable = true)
            }
            finish(result, CatalogUpdateCompletion.Finished(outcome))
            return outcome
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                finish(result, CatalogUpdateCompletion.Cancelled)
            }
            throw cancelled
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                gate.withLock {
                    if (activeCheck === result) activeCheck = null
                }
                result.completeExceptionally(error)
            }
            throw error
        }
    }

    private suspend fun finish(
        result: CompletableDeferred<CatalogUpdateCompletion>,
        completion: CatalogUpdateCompletion
    ) {
        gate.withLock {
            if (activeCheck === result) activeCheck = null
        }
        result.complete(completion)
    }

    private suspend fun runCheck(
        trigger: CatalogUpdateTrigger,
        retry: Boolean
    ): CatalogUpdateResult =
        withContext(dispatcher) {
            val now = clock.nowMillis()
            val snapshot = snapshot()
            val bookkeeping = snapshot.bookkeeping
            if (retry && successSinceLastTry(bookkeeping)) {
                return@withContext CatalogUpdateResult.Skipped
            }
            if (
                !retry &&
                !CatalogUpdateTiming.isDue(
                    trigger,
                    now,
                    snapshot.checkedAt,
                    bookkeeping.lastSuccessAt
                )
            ) {
                return@withContext CatalogUpdateResult.Skipped
            }
            val notes = mutableListOf<String>()
            val addresses = catalogAllowedAddresses(
                snapshot.updateUrls + configuredAddresses,
                allowLocalHttp,
                notes
            )
            val requested = (snapshot.updateUrls + configuredAddresses).any { it.isNotBlank() }
            if (addresses.isEmpty()) {
                if (!requested) return@withContext CatalogUpdateResult.Skipped
                catalogRecordBookkeeping(
                    store = store,
                    engineLevel = engineLevel,
                    checkedAt = now,
                    etags = bookkeeping.etags,
                    refused = bookkeeping.refused,
                    lastSuccessAt = bookkeeping.lastSuccessAt,
                    lastFailureAt = now,
                    lastAttemptAt = now,
                    lastError = notes.joinToString("; ")
                        .ifBlank { "no update address was allowed" }
                )
                return@withContext CatalogUpdateResult.Failed(retryable = false)
            }
            catalogRecordAttemptStart(store, engineLevel, now)

            val etags = bookkeeping.etags.toMutableMap()
            val refused = bookkeeping.refused.toMutableList()
            val candidates = mutableListOf<CatalogUpdateCandidate>()
            val olderVersions = mutableListOf<Int>()
            var sameVersion = false
            var notModified = false
            var anyRetryable = false
            var refusalSeen = false
            var storageRetryable = false
            var activated: Int? = null
            var skippedHighest: Int? = null

            for ((index, address) in addresses.withIndex()) {
                val label = index + 1
                val fetched = try {
                    fetcher.fetch(address, bookkeeping.etags[address])
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    CatalogFetchOutcome.Failed("the address could not be checked", retryable = true)
                }
                when (val outcome = fetched) {
                    is CatalogFetchOutcome.NotModified -> {
                        notModified = true
                        val etag = outcome.etag
                        if (etag != null) etags[address] = etag
                    }

                    is CatalogFetchOutcome.Fetched -> {
                        when (val read = reader.read(outcome.bytes, outcome.signature)) {
                            is BundleRead.Rejected -> {
                                notes += "update address $label offered a damaged bundle"
                            }

                            is BundleRead.Accepted -> {
                                val version = read.envelope.version
                                val etag = outcome.etag
                                if (etag == null) etags.remove(address) else etags[address] = etag
                                when {
                                    version > snapshot.highestSeen -> {
                                        candidates += CatalogUpdateCandidate(
                                            version = version,
                                            sha256 = outcome.sha256,
                                            bundle = SignedBundle(outcome.bytes, outcome.signature),
                                            addressIndex = index
                                        )
                                    }

                                    version == snapshot.highestSeen -> sameVersion = true

                                    else -> {
                                        olderVersions += version
                                        notes += "address $label offered older version $version"
                                    }
                                }
                            }
                        }
                    }

                    is CatalogFetchOutcome.Failed -> {
                        anyRetryable = anyRetryable || outcome.retryable
                        notes += "update address $label: ${outcome.note}"
                    }
                }
            }

            val ordered = candidates.sortedWith(
                compareByDescending<CatalogUpdateCandidate> {
                    it.version
                }.thenBy { it.addressIndex }
            )
            for (candidate in ordered) {
                if (catalogWasRefused(refused, candidate)) {
                    refusalSeen = true
                    notes += "version ${candidate.version} was refused before"
                    continue
                }
                when (val install = store.install(candidate.bundle)) {
                    is CatalogInstall.Activated -> {
                        activated = install.version
                        break
                    }

                    is CatalogInstall.Skipped -> {
                        skippedHighest = install.highestSeen
                        break
                    }

                    is CatalogInstall.Refused -> {
                        refusalSeen = true
                        notes += "version ${candidate.version} could not be installed"
                        when (install.reason) {
                            is CatalogInstallFailure.Storage -> {
                                storageRetryable = true
                                etags.remove(addresses[candidate.addressIndex])
                            }

                            is CatalogInstallFailure.InvalidBundle,
                            is CatalogInstallFailure.Activation ->
                                refused +=
                                    RefusedCatalogBundle(candidate.version, candidate.sha256)
                        }
                    }
                }
            }

            val highest = activated ?: skippedHighest ?: snapshot.highestSeen
            val outcome = when {
                activated != null -> CatalogUpdateResult.Updated(activated)

                skippedHighest != null -> CatalogUpdateResult.UpToDate(skippedHighest)

                notModified || sameVersion -> CatalogUpdateResult.UpToDate(highest)

                refusalSeen || storageRetryable -> CatalogUpdateResult.Failed(
                    retryable = storageRetryable || anyRetryable
                )

                olderVersions.isNotEmpty() -> CatalogUpdateResult.OlderIgnored(
                    offeredVersion = olderVersions.max(),
                    highestSeen = snapshot.highestSeen
                )

                else -> CatalogUpdateResult.Failed(retryable = anyRetryable)
            }
            val failed = outcome is CatalogUpdateResult.Failed
            catalogRecordBookkeeping(
                store = store,
                engineLevel = engineLevel,
                checkedAt = now,
                etags = etags,
                refused = refused,
                lastSuccessAt = if (failed) bookkeeping.lastSuccessAt else now,
                lastFailureAt = if (failed) now else null,
                lastAttemptAt = now,
                lastError = notes.joinToString("; ").ifEmpty { null }
            )
            outcome
        }

    private fun successSinceLastTry(bookkeeping: CatalogUpdateBookkeeping): Boolean {
        val success = bookkeeping.lastSuccessAt ?: return false
        val attempt = bookkeeping.lastAttemptAt
        if (attempt != null) return success >= attempt
        val failure = bookkeeping.lastFailureAt ?: return false
        return success > failure
    }

    private suspend fun snapshot(): CatalogUpdateSnapshot = store.storeMutex.withLock {
        val state = store.currentStateLocked()
        val row = store.storeDatabase.catalogStateDao().read()
        val bookkeeping = CatalogUpdateBookkeepingCodec
            .decode(row?.etags)
            .forEngineLevel(engineLevel)
        CatalogUpdateSnapshot(
            updateUrls = state.updateUrls,
            highestSeen = maxOf(state.highestSeen, row?.highestSeen ?: 0),
            checkedAt = row?.checkedAt,
            bookkeeping = bookkeeping
        )
    }
}
