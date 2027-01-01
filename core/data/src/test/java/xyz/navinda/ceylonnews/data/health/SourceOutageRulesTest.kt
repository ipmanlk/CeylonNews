package xyz.navinda.ceylonnews.data.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision

class SourceOutageRulesTest {
    private val now = 10_000_000_000L

    @Test
    fun `no failures is not an outage even when the last success is old`() {
        assertNull(
            SourceOutageRules.of(
                pipeline = pipeline(),
                row = row(lastOk = now - 3 * DAY, failures = 0),
                nowMillis = now
            )
        )
        assertNull(SourceOutageRules.of(pipeline(), null, now))
    }

    @Test
    fun `phone failures are not an outage`() {
        for (kind in listOf("offline", "timeout", "network")) {
            assertNull(
                kind,
                SourceOutageRules.of(
                    pipeline = pipeline(),
                    row = row(lastOk = now - 3 * DAY, failures = 4, failureKind = kind),
                    nowMillis = now
                )
            )
        }
    }

    @Test
    fun `a failing source with an old success is an outage since that success`() {
        val lastOk = now - 25 * HOUR

        assertEquals(
            SourceOutage.Since(lastOk),
            SourceOutageRules.of(
                pipeline = pipeline(),
                row = row(lastOk = lastOk, failures = 1, failureKind = "http"),
                nowMillis = now
            )
        )
    }

    @Test
    fun `a failing source with a recent success is not an outage`() {
        assertNull(
            SourceOutageRules.of(
                pipeline = pipeline(),
                row = row(lastOk = now - 23 * HOUR, failures = 2, failureKind = "http"),
                nowMillis = now
            )
        )
    }

    @Test
    fun `a paused source with an old success is an outage since that success`() {
        val lastOk = now - 25 * HOUR

        assertEquals(
            SourceOutage.Since(lastOk),
            SourceOutageRules.of(
                pipeline = pipeline(status = CatalogStatus.PAUSED),
                row = row(lastOk = lastOk, failures = 0),
                nowMillis = now
            )
        )
    }

    @Test
    fun `a paused source with a recent success is not an outage`() {
        assertNull(
            SourceOutageRules.of(
                pipeline = pipeline(status = CatalogStatus.PAUSED),
                row = row(lastOk = now - HOUR, failures = 0),
                nowMillis = now
            )
        )
    }

    @Test
    fun `a missing success is an outage after two failures`() {
        assertEquals(
            SourceOutage.NeverWorked,
            SourceOutageRules.of(
                pipeline = pipeline(),
                row = row(lastOk = null, failures = 2, failureKind = "http"),
                nowMillis = now
            )
        )
        assertNull(
            SourceOutageRules.of(
                pipeline = pipeline(),
                row = row(lastOk = null, failures = 1, failureKind = "http"),
                nowMillis = now
            )
        )
    }

    @Test
    fun `a paused source with no success has never worked`() {
        assertEquals(
            SourceOutage.NeverWorked,
            SourceOutageRules.of(
                pipeline = pipeline(status = CatalogStatus.PAUSED),
                row = null,
                nowMillis = now
            )
        )
    }

    private fun pipeline(status: CatalogStatus = CatalogStatus.ACTIVE): CatalogPipeline =
        CatalogPipeline(
            id = "ada/en",
            sourceId = "ada",
            sourceName = "Ada",
            homepage = null,
            language = "en",
            status = status,
            revision = RecipeRevision(minEngine = 0, hashes = catalogHashes(), recipe = recipe()),
            supplyVersion = 1,
            goodVersion = null,
            detail = null
        )

    private fun recipe(): Recipe = catalogRecipe()

    private fun row(
        lastOk: Long? = null,
        failures: Int = 0,
        failureKind: String? = null
    ): PipelineEntity = PipelineEntity(
        id = "ada/en",
        lastOkAt = lastOk,
        failures = failures,
        failureKind = failureKind
    )

    private companion object {
        const val HOUR = 60 * 60 * 1000L
        const val DAY = 24 * HOUR
    }
}
