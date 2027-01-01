package xyz.navinda.ceylonnews.data.health

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.settings.RecommendedSources
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision

class EnabledPipelinesTest {
    @Test
    fun `no choice for the current language enables its recommended pipelines`() {
        val stored = UserSettings(language = "en")

        assertEquals(setOf("derana/en"), EnabledPipelines.ids(state(), stored))
    }

    @Test
    fun `All enables every pipeline in the current language`() {
        val stored = UserSettings(
            language = "en",
            sourceChoices = mapOf("en" to SourceChoice.All)
        )

        assertEquals(
            setOf("ada/en", "beta/en", "derana/en"),
            EnabledPipelines.ids(state(), stored)
        )
    }

    @Test
    fun `a chosen source enables only that source in the current language`() {
        val stored = UserSettings(
            language = "en",
            sourceChoices = mapOf("en" to SourceChoice.Only(setOf("ada")))
        )

        assertEquals(setOf("ada/en"), EnabledPipelines.ids(state(), stored))
    }

    @Test
    fun `another language and an unknown language fall back the same way`() {
        val stored = UserSettings(
            language = "si",
            sourceChoices = mapOf("si" to SourceChoice.Only(setOf("gamma")))
        )

        assertEquals(setOf("gamma/si"), EnabledPipelines.ids(state(), stored))

        val unknown = UserSettings(language = "xx")
        assertEquals(setOf("derana/en"), EnabledPipelines.ids(state(), unknown))
    }

    private fun state(): CatalogState = CatalogState(
        version = 1,
        packagedVersion = 1,
        downloadedVersion = null,
        highestSeen = 1,
        policy = BundlePolicy(minRefreshMinutes = 30, prefetch = true, historyPerDay = 2),
        updateUrls = emptyList(),
        pipelines = listOf(
            pipeline("ada/en"),
            pipeline("beta/en"),
            pipeline("derana/en"),
            pipeline("gamma/si")
        ),
        recommended = RecommendedSources(
            mapOf("en" to setOf("derana"), "si" to setOf("gamma"))
        )
    )

    private fun pipeline(id: String): CatalogPipeline = CatalogPipeline(
        id = id,
        sourceId = id.substringBefore('/'),
        sourceName = id.substringBefore('/'),
        homepage = null,
        language = id.substringAfter('/'),
        status = CatalogStatus.ACTIVE,
        revision = RecipeRevision(0, catalogHashes(), catalogRecipe()),
        supplyVersion = 1,
        goodVersion = null,
        detail = null
    )
}
