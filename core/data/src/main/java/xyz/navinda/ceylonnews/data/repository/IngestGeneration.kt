package xyz.navinda.ceylonnews.data.repository

import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fences writes that started before a reset or a catalog activation. A worker
 * captures the token when it begins and checks it before committing, so an
 * in-flight page cannot repopulate data the user just cleared.
 */
@Singleton
class IngestGeneration @Inject constructor() {
    private val database = AtomicLong(0)
    private val catalog = AtomicLong(0)

    fun databaseToken(): Long = database.get()

    fun catalogToken(): Long = catalog.get()

    fun invalidateDatabase() {
        database.incrementAndGet()
    }

    fun invalidateCatalog() {
        catalog.incrementAndGet()
    }
}
