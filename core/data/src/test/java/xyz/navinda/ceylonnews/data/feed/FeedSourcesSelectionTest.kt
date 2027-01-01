package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings

/** Feed screens roll up to the same per-language source rule as refresh and prefetch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedSourcesSelectionTest : FeedTestBase() {
    @Test
    fun `home follows recommended, All and Only choices`() = runTest {
        val recipes = mapOf(
            "derana/en" to ownRecipe(covers = listOf("main")),
            "ada/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) }),
            settings = UserSettings(language = "en", preloadArticles = false)
        )

        val recommended = rig.sessions(backgroundScope).open(feedRequest(language = "en"))
        assertEquals(setOf("derana/en"), recommended.state.value.displayIds)
        recommended.close()

        rig.settings = UserSettings(
            language = "en",
            sourceChoices = mapOf("en" to SourceChoice.All),
            preloadArticles = false
        )
        val all = rig.sessions(backgroundScope).open(feedRequest(language = "en", slot = "all"))
        assertEquals(setOf("derana/en", "ada/en"), all.state.value.displayIds)
        all.close()

        rig.settings = UserSettings(
            language = "en",
            sourceChoices = mapOf("en" to SourceChoice.Only(setOf("ada"))),
            preloadArticles = false
        )
        val only = rig.sessions(backgroundScope).open(feedRequest(language = "en", slot = "only"))
        assertEquals(setOf("ada/en"), only.state.value.displayIds)
        only.close()
    }
}
