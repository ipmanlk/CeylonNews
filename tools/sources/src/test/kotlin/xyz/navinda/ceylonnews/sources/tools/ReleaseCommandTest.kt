package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.sources.BundleBuild

class ReleaseCommandTest {
    private val publishedAt = "2026-12-26T06:00:00Z"
    private val clock = Clock.fixed(Instant.parse(publishedAt), ZoneOffset.UTC)
    private val key = TestReleaseKey()

    @Test
    fun `a first release tests signs verifies and records version one`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val out = CapturedOutput()
        val signer = TestBundleSigner(sources, key)

        val released = runBlocking {
            ReleaseCommand(
                root = sources,
                sources = sources,
                catalog = PipelineCatalog(sources),
                corpus = corpus,
                out = out.stream,
                clock = clock,
                signer = signer,
                reader = BundleReader(key.trustedKeys),
                analyzeChanges = { analysis },
                runRobots = { true },
                runTests = { true },
                askReason = { null },
                versionAtAddress = { null }
            ).run(false, "first release", null, false)
        }

        assertTrue(out.text(), released)
        val entry = PublishLog(sources.resolve("published.json")).read().single()
        assertEquals(1, entry.version)
        assertEquals(publishedAt, entry.publishedAt)
        assertEquals("first release", entry.reason)
        val bytes = sources.resolve("dist/bundle.json").readBytes()
        assertEquals(CorpusFiles.sha256(bytes), entry.sha256)
        val signature = sources.resolve("dist/bundle.sig").readBytes()
        val digestSignature = sources.resolve("dist/signatures/${entry.sha256}.sig")
        assertTrue(digestSignature.isFile)
        assertTrue(digestSignature.readBytes().contentEquals(signature))
        val read = BundleReader(key.trustedKeys).read(bytes, signature)
        assertTrue(read is BundleRead.Accepted)
        assertFalse(releaseJournalFile(sources).isFile)
        assertTrue(out.text(), "Published version 1" in out.text())
    }

    @Test
    fun `a failing saved test stops before signing`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())

        val released = run(sources, corpus, analysis, robots = true, tests = false)

        assertFalse(released.ok)
        assertTrue(released.out.text(), "FAIL release" in released.out.text())
        assertFalse(sources.resolve("dist").exists())
        assertTrue(PublishLog(sources.resolve("published.json")).read().isEmpty())
    }

    @Test
    fun `a disallowed address stops before signing`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())

        val released = run(sources, corpus, analysis, robots = false, tests = true)

        assertFalse(released.ok)
        assertTrue(released.out.text(), "robots.txt" in released.out.text())
        assertFalse(sources.resolve("dist").exists())
    }

    @Test
    fun `missing dates on saved history stories stop the release`() {
        val sources = TestSources.withPublishers("newswire")
        val items = (1..10).map { index ->
            ExpectedItem(
                title = "Story $index",
                url = "https://www.newswire.lk/story-$index/",
                time = if (index <= 8) "2026-12-20T10:00:00Z" else null
            )
        }
        val corpus = corpus(sources, listOf("newswire/en"), items)
        val analysis = analysis(sources, emptyList())

        val released = run(sources, corpus, analysis, robots = true, tests = true)

        assertFalse(released.ok)
        assertTrue(released.out.text(), "dates on 8 of 10" in released.out.text())
        assertFalse(sources.resolve("dist").exists())
    }

    @Test
    fun `a changed pipeline without saved pages stops the release`() {
        val sources = TestSources.withPublishers("newswire", "bbc")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, listOf(OutputChange("bbc/en", added = true)))

        val released = run(sources, corpus, analysis, robots = true, tests = true)

        assertFalse(released.ok)
        assertTrue(released.out.text(), "bbc/en" in released.out.text())
        assertTrue(released.out.text(), "no saved pages" in released.out.text())
        assertFalse(sources.resolve("dist").exists())
    }

    @Test
    fun `an unchanged bundle needs force and then gets the next version`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val firstBytes = publishBaseline(sources, signer, 1)

        val refused = run(
            sources,
            corpus,
            analysis,
            force = false,
            reason = "publish again",
            signer = signer
        )

        assertFalse(refused.ok)
        assertTrue(refused.out.text(), "has not changed" in refused.out.text())
        assertTrue(sources.resolve("dist/bundle.json").readBytes().contentEquals(firstBytes))
        assertEquals(1, PublishLog(sources.resolve("published.json")).read().size)

        val published = run(
            sources,
            corpus,
            analysis,
            force = true,
            reason = "publish the same bundle again",
            signer = signer
        )

        assertTrue(published.out.text(), published.ok)
        val log = PublishLog(sources.resolve("published.json")).read()
        assertEquals(listOf(1, 2), log.map { it.version })
        assertEquals(2, bundleVersionOf(sources.resolve("dist/bundle.json")))
    }

    @Test
    fun `a dry run signs and verifies without changing sources dist`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val out = CapturedOutput()

        val released = runBlocking {
            ReleaseCommand(
                root = sources,
                sources = sources,
                catalog = PipelineCatalog(sources),
                corpus = corpus,
                out = out.stream,
                clock = clock,
                signer = signer,
                reader = BundleReader(key.trustedKeys),
                analyzeChanges = { analysis },
                runRobots = { true },
                runTests = { true },
                askReason = { null },
                versionAtAddress = { null }
            ).run(false, "dry run", null, true)
        }

        assertTrue(out.text(), released)
        assertTrue(out.text(), "Dry run" in out.text())
        assertFalse(sources.resolve("dist").exists())
        assertTrue(PublishLog(sources.resolve("published.json")).read().isEmpty())
        val staged = releaseStageDirectory(sources, 1).resolve("dist")
        assertTrue(staged.resolve("bundle.json").isFile)
        val read = BundleReader(key.trustedKeys).read(
            staged.resolve("bundle.json").readBytes(),
            staged.resolve("bundle.sig").readBytes()
        )
        assertTrue(read is BundleRead.Accepted)
    }

    @Test
    fun `an address with a newer version raises the next version`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val out = CapturedOutput()

        val released = runBlocking {
            ReleaseCommand(
                root = sources,
                sources = sources,
                catalog = PipelineCatalog(sources),
                corpus = corpus,
                out = out.stream,
                clock = clock,
                signer = signer,
                reader = BundleReader(key.trustedKeys),
                analyzeChanges = { analysis },
                runRobots = { true },
                runTests = { true },
                askReason = { null },
                versionAtAddress = { 7 }
            ).run(false, "new source", "https://example.com/recipes", false)
        }

        assertTrue(out.text(), released)
        assertEquals(8, PublishLog(sources.resolve("published.json")).read().single().version)
        assertEquals(8, bundleVersionOf(sources.resolve("dist/bundle.json")))
    }

    @Test
    fun `a reason is required before anything is signed`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val out = CapturedOutput()

        val released = runBlocking {
            ReleaseCommand(
                root = sources,
                sources = sources,
                catalog = PipelineCatalog(sources),
                corpus = corpus,
                out = out.stream,
                clock = clock,
                signer = TestBundleSigner(sources, key),
                reader = BundleReader(key.trustedKeys),
                analyzeChanges = { analysis },
                runRobots = { true },
                runTests = { true },
                askReason = { null },
                versionAtAddress = { null }
            ).run(false, null, null, false)
        }

        assertFalse(released)
        assertTrue(out.text(), "one-line reason" in out.text())
        assertFalse(sources.resolve("dist").exists())
    }

    @Test
    fun `earlier published content can be released as a new version`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val oldFile = olderPublishedContent(sources, signer)
        val old = bundleAt(oldFile)

        val result = run(sources, corpus, analysis, signer = signer, from = oldFile.path)

        assertTrue(result.out.text(), result.ok)
        assertTrue(result.out.text(), "Republishing the content of version 1" in result.out.text())
        val log = PublishLog(sources.resolve("published.json")).read()
        assertEquals(listOf(1, 2, 3), log.map { it.version })
        val published = bundleAt(sources.resolve("dist/bundle.json"))
        assertEquals(
            old.copy(version = 3, publishedAt = publishedAt),
            published
        )
        val read = BundleReader(key.trustedKeys).read(
            sources.resolve("dist/bundle.json").readBytes(),
            sources.resolve("dist/bundle.sig").readBytes()
        )
        assertTrue(read is BundleRead.Accepted)
    }

    @Test
    fun `republishing still runs robots and the saved page tests`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val oldFile = olderPublishedContent(sources, signer)

        val denied =
            run(sources, corpus, analysis, robots = false, signer = signer, from = oldFile.path)
        assertFalse(denied.out.text(), denied.ok)
        assertTrue(denied.out.text(), "robots.txt" in denied.out.text())
        assertEquals(2, bundleVersionOf(sources.resolve("dist/bundle.json")))

        val failed =
            run(sources, corpus, analysis, tests = false, signer = signer, from = oldFile.path)
        assertFalse(failed.out.text(), failed.ok)
        assertTrue(failed.out.text(), "saved pages" in failed.out.text())
    }

    @Test
    fun `a file outside the publish log cannot be republished`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val stranger = sources.resolve("stranger.json")
        assertTrue(signer.sign(9, publishedAt, sources.resolve("a")))
        stranger.writeBytes(sources.resolve("a/bundle.json").readBytes())

        val result = run(sources, corpus, analysis, signer = signer, from = stranger.path)

        assertFalse(result.out.text(), result.ok)
        assertTrue(result.out.text(), "not in the publish log" in result.out.text())
        assertTrue(PublishLog(sources.resolve("published.json")).read().isEmpty())
    }

    @Test
    fun `an edited earlier file cannot be republished`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        val oldFile = olderPublishedContent(sources, signer)
        val bytes = oldFile.readBytes()
        bytes[bytes.lastIndex - 2] = '0'.code.toByte()
        oldFile.writeBytes(bytes)

        val result = run(sources, corpus, analysis, signer = signer, from = oldFile.path)

        assertFalse(result.out.text(), result.ok)
        assertTrue(result.out.text(), "does not match any published checksum" in result.out.text())
    }

    @Test
    fun `the current content is published again with force not from`() {
        val sources = TestSources.withPublishers("newswire")
        val corpus = corpus(sources, listOf("newswire/en"))
        val analysis = analysis(sources, emptyList())
        val signer = TestBundleSigner(sources, key)
        publishBaseline(sources, signer, 1)

        val result = run(
            sources,
            corpus,
            analysis,
            signer = signer,
            from = sources.resolve("dist/bundle.json").path
        )

        assertFalse(result.out.text(), result.ok)
        assertTrue(result.out.text(), "use --force" in result.out.text())
    }

    private fun olderPublishedContent(sources: File, signer: BundleSigner): File {
        val dist = sources.resolve("dist")
        assertTrue(signer.sign(1, publishedAt, dist))
        val oldFile = sources.resolve("old-bundle.json")
        oldFile.writeBytes(dist.resolve("bundle.json").readBytes())
        assertTrue(signer.sign(2, publishedAt, dist))
        PublishLog(sources.resolve("published.json")).write(
            listOf(
                PublishEntry(
                    1,
                    CorpusFiles.sha256(oldFile.readBytes()),
                    publishedAt,
                    "old content"
                ),
                PublishEntry(
                    2,
                    CorpusFiles.sha256(dist.resolve("bundle.json").readBytes()),
                    publishedAt,
                    "later content"
                )
            )
        )
        return oldFile
    }

    private fun bundleAt(file: File): Bundle =
        RecipeJson.format.decodeFromString(
            Bundle.serializer(),
            file.readText(Charsets.UTF_8)
        )

    private fun run(
        sources: File,
        corpus: Corpus,
        analysis: DiffAnalysis,
        robots: Boolean = true,
        tests: Boolean = true,
        force: Boolean = false,
        reason: String = "release test",
        signer: BundleSigner = TestBundleSigner(sources, key),
        from: String? = null
    ): Result {
        val out = CapturedOutput()
        val ok = runBlocking {
            ReleaseCommand(
                root = sources,
                sources = sources,
                catalog = PipelineCatalog(sources),
                corpus = corpus,
                out = out.stream,
                clock = clock,
                signer = signer,
                reader = BundleReader(key.trustedKeys),
                analyzeChanges = { analysis },
                runRobots = { robots },
                runTests = { tests },
                askReason = { null },
                versionAtAddress = { null }
            ).run(force, reason, null, false, from)
        }
        return Result(ok, out)
    }

    private fun publishBaseline(
        sources: File,
        signer: BundleSigner,
        version: Int
    ): ByteArray {
        val dist = sources.resolve("dist")
        assertTrue(signer.sign(version, "2026-12-25T06:00:00Z", dist))
        val bytes = dist.resolve("bundle.json").readBytes()
        PublishLog(sources.resolve("published.json")).write(
            listOf(
                PublishEntry(
                    version,
                    CorpusFiles.sha256(bytes),
                    "2026-12-25T06:00:00Z",
                    "first release"
                )
            )
        )
        return bytes
    }

    private fun analysis(sources: File, changes: List<OutputChange>): DiffAnalysis {
        val bundle: Bundle = BundleBuild(sources)
            .build(1, key.keyId, "1970-01-01T00:00:00Z")
            .bundle
        return DiffAnalysis(bundle, bundle, changes)
    }

    private fun corpus(
        sources: File,
        saved: List<String>,
        items: List<ExpectedItem> = datedItems()
    ): Corpus {
        val corpus = Corpus(
            indexDirectory = sources.resolve("checks/index"),
            pagesDirectory = sources.resolve("checks/pages")
        )
        saved.forEach { id ->
            corpus.write(
                PipelineIndex(
                    pipeline = id,
                    capturedAt = publishedAt,
                    clock = publishedAt,
                    expected = ExpectedSummary()
                )
            )
            corpus.writeExpected(
                id,
                ExpectedPipeline(
                    latest = mapOf("main" to ExpectedPage(items.size, items)),
                    history = mapOf("main" to listOf(ExpectedPage(items.size, items)))
                )
            )
        }
        return corpus
    }

    private fun datedItems(): List<ExpectedItem> = (1..10).map { index ->
        ExpectedItem(
            title = "Story $index",
            url = "https://www.newswire.lk/story-$index/",
            time = "2026-12-20T10:00:00Z"
        )
    }

    private data class Result(val ok: Boolean, val out: CapturedOutput)

    private class CapturedOutput {
        private val bytes = ByteArrayOutputStream()
        val stream = PrintStream(bytes, true, Charsets.UTF_8)

        fun text(): String = bytes.toString(Charsets.UTF_8)
    }
}
