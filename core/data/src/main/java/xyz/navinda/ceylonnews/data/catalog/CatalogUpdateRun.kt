package xyz.navinda.ceylonnews.data.catalog

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity

/** The catalog and bookkeeping values one check starts from. */
internal data class CatalogUpdateSnapshot(
    val updateUrls: List<String>,
    val highestSeen: Int,
    val checkedAt: Long?,
    val bookkeeping: CatalogUpdateBookkeeping
)

/** A valid higher bundle waiting to be installed, with the address that offered it. */
internal data class CatalogUpdateCandidate(
    val version: Int,
    val sha256: String,
    val bundle: SignedBundle,
    val addressIndex: Int
)

/** Whether a caller owns the shared check or waits for its result. */
internal sealed interface CatalogUpdateClaim {
    data class Owner(val result: CompletableDeferred<CatalogUpdateCompletion>) :
        CatalogUpdateClaim

    data class Follower(val result: CompletableDeferred<CatalogUpdateCompletion>) :
        CatalogUpdateClaim
}

/** How a shared check ended for the callers waiting on it. */
internal sealed interface CatalogUpdateCompletion {
    data class Finished(val result: CatalogUpdateResult) : CatalogUpdateCompletion

    data object Cancelled : CatalogUpdateCompletion
}

/** Whether [candidate] has the same version and bytes as a previously refused bundle. */
internal fun catalogWasRefused(
    refused: List<RefusedCatalogBundle>,
    candidate: CatalogUpdateCandidate
): Boolean = refused.any {
    it.version == candidate.version &&
        it.sha256.equals(candidate.sha256, ignoreCase = true)
}

/** Filters offered addresses through the HTTPS and host policy, noting refused entries. */
internal fun catalogAllowedAddresses(
    raw: List<String>,
    allowLocalHttp: Boolean,
    notes: MutableList<String>
): List<String> {
    val allowed = LinkedHashSet<String>()
    for (value in raw) {
        if (value.isBlank()) continue
        val normalized = normalizedCatalogAddress(value, allowLocalHttp)
        if (normalized == null) {
            notes += "an update address was refused"
        } else {
            allowed += normalized
        }
    }
    return allowed.toList()
}

/** Records that a check attempt started, before any network request or result. */
internal suspend fun catalogRecordAttemptStart(
    store: CatalogStore,
    engineLevel: Int,
    attemptAt: Long
) {
    store.storeMutex.withLock {
        val database = store.storeDatabase
        database.withWriteTransaction {
            val row = database.catalogStateDao().read() ?: CatalogStateEntity()
            val current = CatalogUpdateBookkeepingCodec
                .decode(row.etags)
                .forEngineLevel(engineLevel)
            val updated = current.copy(lastAttemptAt = attemptAt)
            database.catalogStateDao().save(
                row.copy(etags = CatalogUpdateBookkeepingCodec.encode(updated))
            )
        }
    }
}

/** Writes one completed attempt's bookkeeping beside the catalog row. */
internal suspend fun catalogRecordBookkeeping(
    store: CatalogStore,
    engineLevel: Int,
    checkedAt: Long,
    etags: Map<String, String>,
    refused: List<RefusedCatalogBundle>,
    lastSuccessAt: Long?,
    lastFailureAt: Long?,
    lastAttemptAt: Long?,
    lastError: String?
) {
    store.storeMutex.withLock {
        val database = store.storeDatabase
        database.withWriteTransaction {
            val row = database.catalogStateDao().read() ?: CatalogStateEntity()
            val highestSeen = row.highestSeen ?: 0
            val kept = refused
                .filter { it.version > highestSeen }
                .distinctBy { it.version to it.sha256 }
                .sortedBy { it.version }
            val bookkeeping = CatalogUpdateBookkeeping(
                etags = etags,
                refused = kept,
                lastSuccessAt = lastSuccessAt,
                lastFailureAt = lastFailureAt,
                lastAttemptAt = lastAttemptAt,
                engineLevel = engineLevel
            )
            database.catalogStateDao().save(
                row.copy(
                    etags = CatalogUpdateBookkeepingCodec.encode(bookkeeping),
                    checkedAt = checkedAt,
                    lastError = lastError
                )
            )
        }
    }
}
