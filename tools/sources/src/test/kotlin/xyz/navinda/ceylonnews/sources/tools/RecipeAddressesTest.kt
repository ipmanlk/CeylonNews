package xyz.navinda.ceylonnews.sources.tools

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeAddressesTest {
    private val now = Instant.parse("2026-12-26T06:00:00Z")

    @Test
    fun `the newswire plan names the latest list both history pages and the story`() {
        val sources = TestSources.withPublishers("newswire")
        val pipeline = PipelineCatalog(sources).load("newswire/en")

        val plan = RecipeAddresses.plan(
            pipeline,
            "https://www.newswire.lk/2026/12/20/tax-plan/",
            now
        )

        assertTrue(plan.problems.toString(), plan.problems.isEmpty())
        assertTrue(plan.addresses.all { it.url.startsWith("https://www.newswire.lk/") })
        assertEquals(
            listOf(
                "latest",
                "history main newest",
                "history main older",
                "article 1 json",
                "article 2 page"
            ),
            plan.addresses.map { it.phase }
        )
        assertEquals(pipeline.id, plan.addresses.first().pipeline)
        assertTrue(
            plan.addresses.first { it.phase == "latest" }.url.contains("per_page=20")
        )
        assertTrue(
            plan.addresses.filter { it.phase.startsWith("history") }.all {
                it.url.contains("before=") && it.url.contains("page=")
            }
        )
        assertEquals(
            "https://www.newswire.lk/2026/12/20/tax-plan/",
            plan.addresses.last().url
        )
        assertEquals(plan.addresses.size, plan.addresses.map { it.url }.distinct().size)
    }

    @Test
    fun `an offset pager asks the first and the next offset`() {
        val sources = TestSources.withPublishers("daily-ft")
        val pipeline = PipelineCatalog(sources).load("daily-ft/en")

        val plan = RecipeAddresses.plan(pipeline, null, now)

        assertTrue(plan.problems.toString(), plan.problems.isEmpty())
        val history = plan.addresses.filter { it.phase.startsWith("history") }
        assertEquals(12, history.size)
        assertTrue(history.any { it.url.endsWith("/0") })
        assertTrue(history.any { it.url.endsWith("/30") })
        assertEquals(6, history.map { it.phase.substringBefore(" offset") }.distinct().size)
        assertTrue(plan.addresses.all { it.url.startsWith("https://") })
    }

    @Test
    fun `an inline article entry adds no address`() {
        val sources = TestSources.withPublishers("newswire")
        val pipeline = PipelineCatalog(sources).load("newswire/en")

        val plan = RecipeAddresses.plan(pipeline, null, now)

        assertTrue(plan.addresses.none { it.phase.contains("inline") })
        assertEquals("https://www.newswire.lk/", plan.addresses.last().url)
    }
}
