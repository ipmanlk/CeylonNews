package xyz.navinda.ceylonnews.sources.drills

import java.io.File
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.sources.tools.PipelineCatalog

/**
 * Break drills. Each drill's `before.json` is a publisher file that breaks against the invented
 * pages of its folder, and `after.json` is the same publisher with a recipe edit that passes
 * on the same engine. Both run through the tools the owner uses.
 */
class SourceDrillsTest {
    @Test
    fun everyDrillFolderIsListedHere() {
        assertEquals(EXPECTED_DRILLS, Drills.names())
    }

    @Test
    fun feedRemovedMovesTheListToTheNewsPage() {
        val folder = Drills.folder("feed-removed")
        val id = "drill-feed-removed/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("FAILED at latest (main)"))
        assertTrue(before.output, before.output.contains("HTTP 404"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("01 feed removed", before, after)
    }

    @Test
    fun wordpressBlockedSwitchesToItsFeed() {
        val folder = Drills.folder("wordpress-blocked")
        val id = "drill-wordpress-blocked/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 403"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("02 WordPress API blocked", before, after)
    }

    @Test
    fun newDomainKeepsStoriesFromTheOldAddress() {
        val folder = Drills.folder("new-domain")
        val id = "drill-new-domain/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("redirect_host"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("new-paper.example/news/102"))
        assertFalse(after.output, after.output.contains("old-paper.example/news/102"))
        record("03 new domain", before, after)
    }

    @Test
    fun completeRebuildUsesANewRecipe() {
        val folder = Drills.folder("complete-rebuild")
        val id = "drill-complete-rebuild/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("wrong_type"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("04 complete rebuild", before, after)
    }

    @Test
    fun embeddedJsonReadsStoriesFromTheScript() {
        val folder = Drills.folder("embedded-json")
        val id = "drill-embedded-json/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("no_items"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("05 data moved into embedded JSON", before, after)
    }

    @Test
    fun postApiSendsItsBody() {
        val folder = Drills.folder("post-api")
        val id = "drill-post-api/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 405"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.publisher.served.any { it.method == "POST" && it.status == 200 })
        record("06 data moved to a POST API", before, after)
    }

    @Test
    fun tokenRequestFetchesThePageTokenFirst() {
        val folder = Drills.folder("token-request")
        val id = "drill-token-request/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 401"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        val keyed = after.publisher.served.any {
            it.url.endsWith("/api/list?limit=20&key=drill-token-7f3a")
        }
        assertTrue(after.output, keyed)
        record("07 token request", before, after)
    }

    @Test
    fun rejectedHeadersAreSetInTheSite() {
        val folder = Drills.folder("rejected-headers")
        val id = "drill-rejected-headers/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 406"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("08 rejected headers", before, after)
    }

    @Test
    fun botCheckIsReportedAndTheBrowserIsAsked() {
        val folder = Drills.folder("bot-check")
        val id = "drill-bot-check/en"
        val beforeBrowser = DrillRenderer(folder.resolve("rendered.html").readText())
        val before = tryRecipe(folder, folder.resolve("before.json"), id, beforeBrowser)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("bot_check"))
        assertTrue(beforeBrowser.requested.isEmpty())

        val afterBrowser = DrillRenderer(folder.resolve("rendered.html").readText())
        val after = tryRecipe(folder, folder.resolve("after.json"), id, afterBrowser)
        assertPasses(after)
        assertTrue(afterBrowser.requested.any { it.endsWith("/news/") })
        record("09 bot check", before, after)
    }

    @Test
    fun repeatedHistoryPageIsReportedByTheWalk() {
        val folder = Drills.folder("repeated-history-page")
        val id = "drill-repeated-history-page/en"
        val before = walkRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("page 2 repeats page 1"))
        val after = walkRecipe(folder, folder.resolve("after.json"), id)
        assertTrue(after.output, after.ok)
        record("10 repeated history page", before, after)
    }

    @Test
    fun publisherAskingForLessTrafficGetsAGap() {
        val folder = Drills.folder("less-traffic")
        val id = "drill-less-traffic/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("status_429"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("11 publisher asks for less traffic", before, after)
    }

    @Test
    fun pausedSourceKeepsStoriesAndShowsTheReason() {
        val folder = Drills.folder("source-paused")
        val id = "drill-source-paused/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("status_503"))

        val entry = bundleOf(Drills.sources(folder.resolve("after.json")))
            .pipelines.single { it.id == id }
        assertEquals(PipelineState.PAUSED, entry.state)
        assertTrue(entry.reason.orEmpty().isNotBlank())
        DrillReport.add(
            "12 source paused",
            before.output,
            "bundle state paused, reason: ${entry.reason}"
        )
    }

    @Test
    fun removedSourceLeavesTheBundleAndIsRetired() {
        val folder = Drills.folder("source-removed")
        val id = "drill-source-removed/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 410"))
        val other = Drills.folder("feed-removed").resolve("after.json")
        assertTrue(
            bundleOf(Drills.sources(folder.resolve("before.json"), others = listOf(other)))
                .pipelines.any { it.id == id }
        )

        val after = bundleOf(
            Drills.sources(
                publisher = null,
                retired = folder.resolve("after-retired.json"),
                others = listOf(other)
            )
        )
        assertTrue(after.pipelines.none { it.id == id })
        assertEquals(listOf(id), after.retired.map { it.id })
        DrillReport.add("13 source removed", before.output, "bundle has no $id; retired: $id")
    }

    @Test
    fun newSourceNeedsOnlyANewPublisherFile() {
        val folder = Drills.folder("new-source-added")
        val id = "drill-new-source/en"
        val other = Drills.folder("feed-removed").resolve("after.json")
        val missing = runCatching {
            PipelineCatalog(Drills.sources(null, others = listOf(other))).load(id)
        }.exceptionOrNull()
            ?: throw AssertionError("a pipeline with no publisher file loaded")
        val message = missing.message.orEmpty()
        assertTrue(message, message.contains("publisher not found"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(
            bundleOf(Drills.sources(folder.resolve("after.json"), others = listOf(other)))
                .pipelines.any { it.id == id }
        )
        DrillReport.add("14 new source added", message, after.output)
    }

    @Test
    fun categorySplitReadsEachSectionList() {
        val folder = Drills.folder("categories-split")
        val id = "drill-categories-split/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("FAILED at latest (main)"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("latest (sport)"))
        record("15 list split into categories", before, after)
    }

    @Test
    fun changedClassesNameTheNewCards() {
        val folder = Drills.folder("changed-classes")
        val id = "drill-changed-classes/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("FAILED at latest (main)"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        record("16 changed classes", before, after)
    }

    @Test
    fun newDateFormatIsReadWithItsOwnPattern() {
        val folder = Drills.folder("new-date-format")
        val id = "drill-new-date-format/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.output.contains("2026-03-12T13:00:00Z"))
        assertFalse(before.output, before.output.contains("2026-12-03T13:00:00Z"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("2026-12-03T13:00:00Z"))
        assertFalse(after.output, after.output.contains("2026-03-12T13:00:00Z"))
        record("17 new date format", before, after)
    }

    @Test
    fun wrongDateComesFromThePublishedTime() {
        val folder = Drills.folder("wrong-date")
        val id = "drill-wrong-date/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.output.contains("2026-12-26T03:30:00Z"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("2026-12-24T03:00:00Z"))
        assertFalse(after.output, after.output.contains("2026-12-26T03:30:00Z"))
        record("18 wrong date", before, after)
    }

    @Test
    fun wrongTitleLosesTheSiteSuffix() {
        val folder = Drills.folder("wrong-title")
        val id = "drill-wrong-title/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(
            before.output,
            before.output.contains("Harbour road reopens after repairs | Daily Ledger")
        )
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("-> \"Harbour road reopens after repairs\""))
        record("19 wrong title", before, after)
    }

    @Test
    fun wrongImageIsRejectedForTheStoryPicture() {
        val folder = Drills.folder("wrong-image")
        val id = "drill-wrong-image/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(
            before.output,
            before.output.contains("image: https://wrong-image.example/static/share-default.jpg")
        )
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(
            after.output,
            after.output.contains("image: https://wrong-image.example/photos/harbour-road.jpg")
        )
        record("20 wrong image", before, after)
    }

    @Test
    fun imageHostNeedsTheSiteAsReferer() {
        val folder = Drills.folder("image-referer")
        val id = "drill-image-referer/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 403"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("(referer https://image-referer.example/)"))
        record("21 image needs another referer", before, after)
    }

    @Test
    fun missingArticleTextFallsBackToTheExcerptUntilFixed() {
        val folder = Drills.folder("missing-article-text")
        val id = "drill-missing-article-text/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.output.contains("only the excerpt is shown"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("ok from page"))
        assertFalse(after.output, after.output.contains("only the excerpt is shown"))
        record("22 missing article text", before, after)
    }

    @Test
    fun junkPanelIsRemovedFromArticleText() {
        val folder = Drills.folder("junk-in-articles")
        val id = "drill-junk-in-articles/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.output.contains("Enter your email address"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertFalse(after.output, after.output.contains("Enter your email address"))
        record("23 junk in articles", before, after)
    }

    @Test
    fun advertsAreDroppedFromTheList() {
        val folder = Drills.folder("adverts-in-list")
        val id = "drill-adverts-in-list/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.output.contains("5 shown; 0 rejected"))
        assertTrue(before.output, before.output.contains("Partner offer: Save on home loans"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("3 shown"))
        val shown = after.output.lines().filterNot { it.contains("rejected:") }
        assertFalse(after.output, shown.any { it.contains("Partner offer") })
        record("24 adverts in the list", before, after)
    }

    @Test
    fun halfTheListIsKeptByTheLinkRule() {
        val folder = Drills.folder("half-missing")
        val id = "drill-half-missing/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertTrue(before.output, before.ok)
        assertTrue(before.output, before.output.contains("answered 4 entries; 2 shown; 2 rejected"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("answered 4 entries; 4 shown; 0 rejected"))
        record("25 half the stories missing", before, after)
    }

    @Test
    fun olderStoriesGoneEndTheArchiveWithNone() {
        val folder = Drills.folder("older-stories-gone")
        val id = "drill-older-stories-gone/en"
        val before = walkRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 410"))
        val after = walkRecipe(folder, folder.resolve("after.json"), id)
        assertTrue(after.output, after.ok)
        assertTrue(after.output, after.output.contains("no older-story list; nothing to walk"))
        record("26 older stories gone", before, after)
    }

    @Test
    fun imageAddressMovedIsReplacedInTheRecipe() {
        val folder = Drills.folder("image-address-moved")
        val id = "drill-image-address-moved/en"
        val before = tryRecipe(folder, folder.resolve("before.json"), id)
        assertFalse(before.output, before.ok)
        assertTrue(before.output, before.output.contains("HTTP 404"))
        assertTrue(before.output, before.output.contains("old-images.example"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(
            after.output,
            after.output.contains("image: https://new-images.example/media/harbour-road.jpg")
        )
        record("27 image address moved", before, after)
    }

    @Test
    fun newSinhalaSourceNeedsOnlyItsPublisherFile() {
        val folder = Drills.folder("new-source-sinhala")
        val id = "drill-sinhala-source/si"
        val other = Drills.folder("feed-removed").resolve("after.json")
        val missing = runCatching {
            PipelineCatalog(Drills.sources(null, others = listOf(other))).load(id)
        }.exceptionOrNull()
            ?: throw AssertionError("a Sinhala pipeline with no publisher file loaded")
        val message = missing.message.orEmpty()
        assertTrue(message, message.contains("publisher not found"))
        val after = tryRecipe(folder, folder.resolve("after.json"), id)
        assertPasses(after)
        assertTrue(after.output, after.output.contains("(si, active)"))
        assertTrue(
            bundleOf(Drills.sources(folder.resolve("after.json"), others = listOf(other)))
                .pipelines.any { it.id == id && it.language == "si" }
        )
        DrillReport.add("28 new Sinhala source", message, after.output)
    }

    private fun assertPasses(outcome: DrillOutcome) {
        assertTrue(outcome.output, outcome.ok)
        assertTrue(outcome.output, outcome.output.contains("All phases passed"))
    }

    private fun record(title: String, before: DrillOutcome, after: DrillOutcome) {
        DrillReport.add(title, before.output, after.output)
    }

    companion object {
        private val EXPECTED_DRILLS = listOf(
            "adverts-in-list",
            "bot-check",
            "categories-split",
            "changed-classes",
            "complete-rebuild",
            "embedded-json",
            "feed-removed",
            "half-missing",
            "image-address-moved",
            "image-referer",
            "junk-in-articles",
            "less-traffic",
            "missing-article-text",
            "new-date-format",
            "new-domain",
            "new-source-added",
            "new-source-sinhala",
            "older-stories-gone",
            "post-api",
            "rejected-headers",
            "repeated-history-page",
            "source-paused",
            "source-removed",
            "token-request",
            "wordpress-blocked",
            "wrong-date",
            "wrong-image",
            "wrong-title"
        )

        @JvmStatic
        @AfterClass
        fun writeReport() {
            DrillReport.write(File("build/drills/report.md"))
        }
    }
}

/** Collects what every drill printed and writes it once the drills have run. */
internal object DrillReport {
    private val sections = mutableListOf<String>()

    fun add(title: String, before: String, after: String) {
        sections += "## $title\n\n**Before (the old recipe)**\n\n```\n${before.trim()}\n```\n\n" +
            "**After (the edited recipe)**\n\n```\n${after.trim()}\n```\n"
    }

    fun write(file: File) {
        file.parentFile.mkdirs()
        file.writeText(
            "# Break drills\n\n" +
                "Each section is one drill: the old recipe breaks, the edited one passes.\n\n" +
                sections.joinToString("\n"),
            Charsets.UTF_8
        )
    }
}
