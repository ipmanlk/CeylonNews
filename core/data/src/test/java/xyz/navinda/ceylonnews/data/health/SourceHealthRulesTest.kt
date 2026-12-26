package xyz.navinda.ceylonnews.data.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.FillField
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs
import xyz.navinda.ceylonnews.ingest.recipe.Prepare
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.recipe.Via

class SourceHealthRulesTest {
    private val now = 10_000_000_000L
    private val user = 60
    private val policy = 30

    @Test
    fun `a recent success with no failures is healthy`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - 10 * MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a success older than the stale window is stale`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - 7 * HOUR),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.STALE, state)
    }

    @Test
    fun `a success inside three intervals is healthy`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - 3 * HOUR),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a source never checked yet is healthy`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = null,
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a source never checked but long overdue is stale`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(nextDue = now - 7 * HOUR),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.STALE, state)
    }

    @Test
    fun `one recorded failure is not failing`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, failures = 1, failureKind = "http"),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `two recorded failures are failing`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, failures = 2, failureKind = "http"),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.FAILING, state)
    }

    @Test
    fun `one recipe failure is failing`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, failures = 1, failureKind = "no_items"),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.FAILING, state)
    }

    @Test
    fun `phone failures never make a source failing`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, failures = 5, failureKind = "offline"),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a later success clears the failing state`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, failures = 0),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a pipeline paused by the row is paused`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE, pausedUntil = now + MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.PAUSED, state)
    }

    @Test
    fun `a pipeline paused by the bundle is paused`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(status = CatalogStatus.PAUSED),
            row = row(lastOk = now - MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.PAUSED, state)
    }

    @Test
    fun `a pipeline paused by its host is paused`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(),
            row = row(lastOk = now - MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy,
            hostPaused = true
        )

        assertEquals(SourceHealthState.PAUSED, state)
    }

    @Test
    fun `a pipeline with no recipe for this app needs an update`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(status = CatalogStatus.NEEDS_UPDATE),
            row = row(lastOk = now - MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.NEEDS_APP_UPDATE, state)
    }

    @Test
    fun `a browser pipeline that is due while the app is closed needs the app open`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(recipe = browserLatestRecipe()),
            row = row(lastOk = now - MINUTE, nextDue = now),
            nowMillis = now,
            appOpen = false,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.NEEDS_APP_OPEN, state)
    }

    @Test
    fun `an open app checks a due browser pipeline instead of waiting`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(recipe = browserLatestRecipe()),
            row = row(lastOk = now - MINUTE, nextDue = now),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a browser pipeline that is not due yet is healthy while closed`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(recipe = browserLatestRecipe()),
            row = row(lastOk = now - MINUTE, nextDue = now + 10 * MINUTE),
            nowMillis = now,
            appOpen = false,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a waiting browser pipeline with a failure still reads as failing`() {
        val state = SourceHealthRules.state(
            pipeline = pipeline(recipe = browserLatestRecipe()),
            row = row(lastOk = now - MINUTE, failures = 2, nextDue = now),
            nowMillis = now,
            appOpen = false,
            userIntervalMinutes = user,
            policyMinutes = policy
        )

        assertEquals(SourceHealthState.FAILING, state)
    }

    @Test
    fun `a recipe interval longer than the user choice decides staleness`() {
        val recipe = ownRecipe(everyMinutes = 180)
        val state = SourceHealthRules.state(
            pipeline = pipeline(recipe = recipe),
            row = row(lastOk = now - 120 * MINUTE),
            nowMillis = now,
            appOpen = true,
            userIntervalMinutes = 60,
            policyMinutes = 30
        )

        assertEquals(SourceHealthState.HEALTHY, state)
    }

    @Test
    fun `a browser latest fetch needs the browser`() {
        assertTrue(SourceHealthRules.needsBrowser(browserLatestRecipe()))
    }

    @Test
    fun `a browser prepare request needs the browser`() {
        val prepared = ownRecipe().let { recipe ->
            val listing = recipe.latest as Listing.Own
            recipe.copy(
                latest = listing.copy(
                    fetch = listing.fetch.copy(
                        prepare = Prepare(
                            fetch = listing.fetch.copy(via = listOf(Via.BROWSER)),
                            take = emptyMap()
                        )
                    )
                )
            )
        }

        assertTrue(SourceHealthRules.needsBrowser(prepared))
    }

    @Test
    fun `a browser history page needs the browser`() {
        val recipe = ownRecipe().copy(
            history = History.Pages(
                fetch = Fetch(url = "https://ada.example/older", via = listOf(Via.BROWSER)),
                parse = HistoryParse.Latest,
                lists = emptyList(),
                pager = Pager.None()
            )
        )

        assertTrue(SourceHealthRules.needsBrowser(recipe))
    }

    @Test
    fun `a browser fill listing needs the browser`() {
        val recipe = ownRecipe().let { recipe ->
            val listing = recipe.latest as Listing.Own
            recipe.copy(
                latest = listing.copy(
                    fill = listOf(
                        Fill.FromListing(
                            fields = listOf(FillField.TITLE),
                            fetch = Fetch(
                                url = "https://ada.example/extra",
                                via = listOf(Via.BROWSER)
                            ),
                            parse = Parse(kind = ParseAs.HTML, items = "article")
                        )
                    )
                )
            )
        }

        assertTrue(SourceHealthRules.needsBrowser(recipe))
    }

    @Test
    fun `a browser article source needs the browser`() {
        val recipe = ownRecipe().copy(
            article = ownRecipe().article.copy(
                from = listOf(
                    ArticleSource(
                        kind = ArticleAs.PAGE,
                        fetch = Fetch(
                            url = "{url}",
                            via = listOf(Via.BROWSER)
                        )
                    )
                )
            )
        )

        assertTrue(SourceHealthRules.needsBrowser(recipe))
    }

    @Test
    fun `a plain HTTP recipe does not need the browser`() {
        assertFalse(SourceHealthRules.needsBrowser(ownRecipe()))
    }

    @Test
    fun `a publisher domain matches a paused subdomain`() {
        assertTrue(SourceHealthRules.isHostPaused(ownRecipe(), listOf("www.ada.example")))
    }

    @Test
    fun `a lookalike suffix is not a paused host`() {
        assertFalse(SourceHealthRules.isHostPaused(ownRecipe(), listOf("notada.example")))
    }

    private fun ownRecipe(everyMinutes: Int = 30): Recipe {
        val base = catalogRecipe()
        val listing = base.latest as Listing.Own
        return base.copy(latest = listing.copy(everyMinutes = everyMinutes))
    }

    private fun browserLatestRecipe(): Recipe {
        val recipe = ownRecipe()
        val listing = recipe.latest as Listing.Own
        return recipe.copy(
            latest = listing.copy(
                fetch = listing.fetch.copy(via = listOf(Via.BROWSER))
            )
        )
    }

    private fun pipeline(
        status: CatalogStatus = CatalogStatus.ACTIVE,
        recipe: Recipe = ownRecipe()
    ): CatalogPipeline = CatalogPipeline(
        id = "ada/en",
        sourceId = "ada",
        sourceName = "Ada",
        homepage = null,
        language = "en",
        status = status,
        revision = RecipeRevision(minEngine = 0, hashes = catalogHashes(), recipe = recipe),
        supplyVersion = 1,
        goodVersion = null,
        detail = null
    )

    private fun row(
        lastOk: Long? = null,
        failures: Int = 0,
        failureKind: String? = null,
        pausedUntil: Long? = null,
        nextDue: Long? = null
    ): PipelineEntity = PipelineEntity(
        id = "ada/en",
        lastOkAt = lastOk,
        failures = failures,
        failureKind = failureKind,
        pausedUntil = pausedUntil,
        nextDueAt = nextDue
    )

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
