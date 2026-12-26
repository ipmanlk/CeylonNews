package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.BundleRead
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson

/**
 * Tests, checks and signs the bundle, then writes sources/dist and the publish log. A
 * release stops before any committed file changes when a gate fails.
 */
internal class ReleaseCommand(
    private val root: File,
    private val sources: File,
    private val catalog: PipelineCatalog,
    private val corpus: Corpus,
    private val out: PrintStream = System.out,
    private val clock: Clock = Clock.systemUTC(),
    private val client: OkHttpClient = liveClient(
        Interceptor { chain -> chain.proceed(chain.request()) }
    ),
    private val signer: BundleSigner = GradleBundleSigner(root, out),
    private val reader: BundleReader = BundleReader(),
    private val analyzeChanges: () -> DiffAnalysis? = {
        val analysis = DiffCommand(sources, root, out).analyze()
        if (analysis != null) printDiff(analysis, out)
        analysis
    },
    private val runRobots: suspend () -> Boolean = {
        RobotsCommand(catalog, corpus, out, client, clock).run()
    },
    private val runTests: suspend (List<String>) -> Boolean = { ids ->
        TestCommand(catalog, corpus, out).run(ids = ids, accept = false)
    },
    private val askReason: () -> String? = ::consoleReason,
    private val versionAtAddress: (String) -> Int? = { address ->
        fetchBundleVersion(client, address, out)
    }
) {
    suspend fun run(
        force: Boolean,
        reasonArgument: String?,
        address: String?,
        dryRun: Boolean,
        fromArgument: String? = null
    ): Boolean {
        if (!recoverInterruptedRelease(root, sources, out)) return false
        val log = try {
            PublishLog(sources.resolve("published.json")).read()
        } catch (error: Exception) {
            out.println("FAIL release: ${error.message}")
            return false
        }
        val published = publishedState(log) ?: return false
        val remote = if (address == null) {
            0
        } else {
            versionAtAddress(address) ?: return false
        }
        val next = maxOf(
            log.maxOfOrNull { it.version } ?: 0,
            published.version ?: 0,
            remote
        ) + 1
        val publishedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()
        val republish = if (fromArgument == null) {
            null
        } else {
            prepareRepublish(
                sources,
                out,
                fromArgument,
                log,
                next,
                publishedAt,
                published.version
            ) ?: return false
        }

        val analysis = if (republish == null) analyzeChanges() ?: return false else null
        if (analysis != null && !unchangedAllowed(analysis, published.bundle, force)) return false

        val reason = releaseReason(reasonArgument) ?: return false

        out.println()
        out.println("Checking every request address against robots.txt...")
        if (!runRobots()) {
            out.println("FAIL release: an address is not allowed by robots.txt")
            return false
        }

        val changed = analysis?.changes
            ?.map { it.id }
            ?.filter { it in catalog.ids().toSet() }
            .orEmpty()
        val saved = corpus.ids()
        val missing = changed.filter { id ->
            id !in saved && !needsBrowser(id)
        }.sorted()
        if (missing.isNotEmpty()) {
            out.println("FAIL release: these changed pipelines have no saved pages:")
            missing.take(10).forEach { out.println("  $it") }
            if (missing.size > 10) out.println("  ... ${missing.size - 10} more")
            out.println("Run make sources-capture ID=<pipeline> and make sources-test ACCEPT=1.")
            return false
        }
        if (saved.isEmpty()) {
            out.println("FAIL release: no saved pages on this machine; run sources-test first")
            return false
        }
        out.println()
        out.println("Testing ${saved.size} pipeline(s) on saved pages...")
        if (!runTests(saved)) {
            out.println("FAIL release: the saved pages do not match their expected results")
            return false
        }
        val dateProblem = historyDateProblem(saved)
        if (dateProblem != null) {
            out.println("FAIL release: $dateProblem")
            return false
        }

        val stagedDist = releaseStageDirectory(root, next).resolve("dist")
        stagedDist.deleteRecursively()
        stagedDist.parentFile.mkdirs()
        out.println()
        out.println("Signing version $next published at $publishedAt...")
        val signed = if (republish == null) {
            signer.sign(next, publishedAt, stagedDist)
        } else {
            signer.signBytes(republish.bytes, stagedDist)
        }
        if (!signed) {
            out.println("FAIL release: the signed bundle was not written")
            return false
        }
        val digest = verifySignedBundle(
            stagedDist,
            next,
            publishedAt,
            republish?.pipelineIds
        ) ?: return false
        if (dryRun) {
            out.println()
            out.println(
                "Dry run: version $next is ready in ${stagedDist.path}; " +
                    "sources/dist was not changed."
            )
            return true
        }
        val entry = PublishEntry(next, digest, publishedAt, reason)
        if (!commitRelease(root, sources, entry, stagedDist, out)) {
            out.println("FAIL release: version $next was not committed")
            return false
        }
        out.println()
        out.println("Published version $next, sha256 $digest.")
        out.println("Upload ${sources.resolve("dist").path} with signatures/ first.")
        return true
    }

    private data class PublishedState(val version: Int?, val bundle: Bundle?, val sha256: String?)

    private fun publishedState(log: List<PublishEntry>): PublishedState? {
        val distFile = sources.resolve("dist/bundle.json")
        val version = try {
            distBundleVersion(sources)
        } catch (error: Exception) {
            out.println("FAIL release: ${error.message}")
            return null
        }
        val loggedMax = log.maxOfOrNull { it.version } ?: 0
        if (version == null) {
            if (loggedMax > 0) {
                out.println(
                    "FAIL release: the publish log has version $loggedMax, " +
                        "but sources/dist is missing"
                )
                return null
            }
            return PublishedState(null, null, null)
        }
        val entry = log.firstOrNull { it.version == version }
        if (entry == null) {
            out.println(
                "FAIL release: sources/dist is version $version, " +
                    "but the publish log does not have it"
            )
            return null
        }
        if (loggedMax > version) {
            out.println(
                "FAIL release: the publish log has version $loggedMax, " +
                    "newer than sources/dist version $version"
            )
            return null
        }
        val digest = sha256(distFile.readBytes())
        if (entry.sha256 != digest) {
            out.println(
                "FAIL release: sources/dist version $version does not match " +
                    "the checksum in the publish log"
            )
            return null
        }
        val bundle = try {
            RecipeJson.format.decodeFromString(
                Bundle.serializer(),
                distFile.readText(Charsets.UTF_8)
            )
        } catch (error: Exception) {
            out.println("FAIL release: sources/dist is not readable: ${error.message}")
            return null
        }
        return PublishedState(version, bundle, digest)
    }

    private fun unchangedAllowed(
        analysis: DiffAnalysis,
        publishedBundle: Bundle?,
        force: Boolean
    ): Boolean {
        val unchanged = publishedBundle != null &&
            analysis.current.copy(
                version = publishedBundle.version,
                publishedAt = publishedBundle.publishedAt
            ) == publishedBundle
        if (!unchanged) return true
        if (force) {
            out.println("Publishing the unchanged bundle because --force was given.")
            return true
        }
        out.println(
            "FAIL release: the bundle has not changed since it was published; " +
                "pass --force and a reason to publish it again"
        )
        return false
    }

    private fun releaseReason(argument: String?): String? {
        if (argument != null) {
            val reason = normalizeReason(argument)
            if (reason == null) {
                out.println("FAIL release: the reason must be one line and not empty")
            }
            return reason
        }
        val reason = normalizeReason(askReason())
        if (reason == null) {
            out.println("FAIL release: a release needs a one-line reason")
            out.println("Pass --reason=\"...\" or set REASON, or run it in a terminal.")
            return null
        }
        out.println("Reason: $reason")
        return reason
    }

    private fun needsBrowser(id: String): Boolean = try {
        catalog.load(id).needsBrowser
    } catch (error: Exception) {
        false
    }

    /**
     * Refuses a saved history list whose accepted stories carry dates on fewer than
     * nine in ten, because the app could not place the rest.
     */
    private fun historyDateProblem(saved: List<String>): String? {
        for (id in saved) {
            val expected = corpus.readExpected(id) ?: continue
            for ((list, pages) in expected.history) {
                val items = pages.flatMap { it.items }
                if (items.isEmpty()) continue
                val accepted = items.filter { it.rejected == null }
                val dated = accepted.count { it.time != null }
                if (accepted.isEmpty() || dated * 10 < accepted.size * 9) {
                    return "$id history:$list has dates on $dated of " +
                        "${accepted.size} accepted saved stories"
                }
            }
        }
        return null
    }

    /** Reads the staged bundle back with the app reader and checks every file it needs. */
    private fun verifySignedBundle(
        dist: File,
        version: Int,
        publishedAt: String,
        expectedIds: Set<String>? = null
    ): String? {
        val bundleFile = dist.resolve("bundle.json")
        val signatureFile = dist.resolve("bundle.sig")
        if (!bundleFile.isFile || !signatureFile.isFile) {
            out.println("FAIL release: the signed bundle or its signature is missing")
            return null
        }
        val bytes = bundleFile.readBytes()
        val signature = signatureFile.readBytes()
        when (val read = reader.read(bytes, signature)) {
            is BundleRead.Rejected -> {
                out.println("FAIL release: the app reader refuses the bundle:")
                read.problems.take(10).forEach { out.println("  $it") }
                return null
            }

            is BundleRead.Accepted -> {
                val problems = read.refused + read.unsupported.flatMap { it.problems }
                if (problems.isNotEmpty()) {
                    out.println("FAIL release: the app reader refuses ${problems.size} problem(s):")
                    problems.take(10).forEach { out.println("  $it") }
                    return null
                }
                val ids = read.pipelines.map { it.id }.toSet()
                val wanted = expectedIds ?: catalog.ids().toSet()
                val missing = wanted.filter { it !in ids }
                if (missing.isNotEmpty()) {
                    out.println("FAIL release: the bundle is missing ${missing.size} pipeline(s):")
                    missing.take(10).forEach { out.println("  $it") }
                    return null
                }
            }
        }
        val rootJson = try {
            Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        } catch (error: Exception) {
            out.println("FAIL release: the signed bundle is not JSON: ${error.message}")
            return null
        }
        if (rootJson.int("version") != version) {
            out.println("FAIL release: the signed bundle has the wrong version")
            return null
        }
        if (rootJson.text("published_at") != publishedAt) {
            out.println("FAIL release: the signed bundle has the wrong published_at")
            return null
        }
        val digest = sha256(bytes)
        val contentSignature = dist.resolve("signatures/$digest.sig")
        if (!contentSignature.isFile || !contentSignature.readBytes().contentEquals(signature)) {
            out.println(
                "FAIL release: signatures/$digest.sig is missing or differs from bundle.sig"
            )
            return null
        }
        out.println("The app reader accepts every pipeline in version $version.")
        return digest
    }

    private fun JsonObject.int(name: String): Int? =
        (this[name] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull
}

private fun normalizeReason(value: String?): String? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty() || text.any { it == '\n' || it == '\r' }) return null
    return text
}

private fun consoleReason(): String? =
    System.console()?.readLine("Reason for releasing (one line): ")
