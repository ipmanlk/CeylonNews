package xyz.navinda.ceylonnews.sources

import java.io.File
import java.time.Instant
import kotlin.system.exitProcess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.Cache
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.discovery.SourceValidators
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.IngestHttpClient
import xyz.navinda.ceylonnews.ingest.http.RobotsCache

suspend fun main(args: Array<String>) {
    SourceLiveAudit.run(args)
}

/** Audits configured HTTP source pipelines against their current publisher pages. */
object SourceLiveAudit {
    private val json = Json {
        prettyPrint = true
        explicitNulls = false
    }

    suspend fun run(args: Array<String>) {
        val options = parse(args)
        if (options.help) {
            println(USAGE)
            return
        }
        val root = File(System.getProperty("user.dir"))
        val bundleFile = File(root, "sources/bundle.json")
        val signatureFile = File(root, "sources/bundle.sig")
        val bundle = SourceBundleSignature(SourceBundleSignature.productionKeys).verify(
            bundleFile.readBytes(),
            signatureFile.readBytes()
        )
        val sources = bundle.sources.filter { source ->
            options.sourceIds == null || source.id in options.sourceIds
        }.map { source ->
            if (options.language == null) {
                source
            } else {
                source.copy(
                    languages = source.languages.filter { it.language == options.language }
                )
            }
        }
        require(sources.isNotEmpty()) { "No matching source pipelines" }
        require(sources.all { it.languages.isNotEmpty() }) { "No matching language pipeline" }

        val report = audit(bundle.bundleVersion, sources, options.limit)
        val output = json.encodeToString(report)
        if (options.output == null) {
            println(output)
        } else {
            val outputFile = File(root, options.output)
            outputFile.parentFile?.mkdirs()
            outputFile.writeText(output)
            println("Wrote source audit to ${outputFile.absolutePath}")
        }
        val incomplete = report.pipelines.filterNot { it.status in COMPLETE_STATUSES }
        if (incomplete.isNotEmpty()) {
            System.err.println(
                "Live source audit incomplete for ${incomplete.size} pipelines; inspect the report"
            )
            exitProcess(AUDIT_INCOMPLETE_EXIT_CODE)
        }
    }

    private suspend fun audit(
        bundleVersion: Long,
        sources: List<xyz.navinda.ceylonnews.ingest.config.SourceConfig>,
        limit: Int
    ): SourceAuditReport {
        val cacheDirectory = createCacheDirectory()
        val cache = Cache(cacheDirectory, HTTP_CACHE_BYTES)
        val client = IngestHttpClient.create(cache, USER_AGENT)
        val fetcher = HttpFetcher(client)
        val ingestor = SourceIngestor(fetcher, RobotsCache(fetcher, USER_AGENT))
        return try {
            val requested = sources.flatMap { source ->
                source.languages.map { language -> source to language }
            }
            val pipelines = coroutineScope {
                requested.map { (source, language) ->
                    async { auditPipeline(source, language, ingestor, limit) }
                }.awaitAll()
            }
            SourceAuditReport(
                bundleVersion = bundleVersion,
                auditedAt = Instant.now().toString(),
                requestedArticleLimit = limit,
                oldApiBodyComparison = "not_measured; no retained live output baseline",
                pipelines = pipelines
            )
        } finally {
            cache.close()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            cacheDirectory.deleteRecursively()
        }
    }

    private suspend fun auditPipeline(
        source: xyz.navinda.ceylonnews.ingest.config.SourceConfig,
        language: xyz.navinda.ceylonnews.ingest.config.SourceLanguage,
        ingestor: SourceIngestor,
        limit: Int
    ): PipelineAudit {
        if (language.discovery.browser || language.extraction.browser) {
            return PipelineAudit(
                source = source.id,
                language = language.language,
                status = "device_required",
                error = "browser discovery or extraction requires the Android renderer"
            )
        }
        return try {
            val batch = ingestor.discover(
                source,
                language,
                validators = SourceValidators(),
                maxItemsOverride = limit
            )
            val candidates = mutableListOf<CandidateAudit>()
            for (candidate in batch.candidates) {
                candidates += try {
                    val page = ingestor.extractArticle(source, language, candidate)
                    if (page == null) {
                        CandidateAudit(candidate.url, "unavailable", 0, 0, false, false)
                    } else {
                        val fallback = ingestor.feedFallbackPage(candidate)
                        val prepared = ArticlePipeline.prepare(
                            page,
                            language,
                            feedFallbackPage = fallback
                        )
                        val blocks = runCatching {
                            json.parseToJsonElement(prepared.blocksJson) as? JsonArray
                        }.getOrNull()?.size ?: 0
                        CandidateAudit(
                            url = candidate.url,
                            extractor = prepared.extractor,
                            bodyCodePoints = prepared.bodyText.codePointCount(
                                0,
                                prepared.bodyText.length
                            ),
                            blockCount = blocks,
                            hasImage = if (prepared.extractor == "feed") {
                                fallback?.image != null
                            } else {
                                page.image != null
                            },
                            gatePassed = prepared.accepted,
                            rejectionReason = prepared.rejectionReason
                        )
                    }
                } catch (error: Exception) {
                    CandidateAudit(
                        candidate.url,
                        "error",
                        0,
                        0,
                        false,
                        false,
                        error.message ?: error.javaClass.simpleName
                    )
                }
            }
            val hasFailure = candidates.any { !it.gatePassed }
            val feedOnly = candidates.any { it.extractor in SUMMARY_EXTRACTORS }
            val status = when {
                candidates.isEmpty() -> "no_candidates"
                hasFailure -> "quality_gate_failed"
                feedOnly -> "feed_only"
                else -> "passed"
            }
            PipelineAudit(
                source = source.id,
                language = language.language,
                status = status,
                discovered = batch.candidates.size,
                fullArticleCount = candidates.count {
                    it.extractor !in SUMMARY_EXTRACTORS && it.gatePassed
                },
                feedOnlyCount = candidates.count { it.extractor == "feed" && it.gatePassed },
                summaryOnlyCount = candidates.count {
                    it.extractor == "summary" && it.gatePassed
                },
                candidates = candidates
            )
        } catch (error: Exception) {
            PipelineAudit(
                source = source.id,
                language = language.language,
                status = "error",
                error = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun createCacheDirectory(): File {
        val directory = File.createTempFile("ceylonnews-source-audit", "cache")
        check(directory.delete() && directory.mkdir()) { "audit_cache_unavailable" }
        return directory
    }

    private fun parse(args: Array<String>): Options {
        var all = false
        var sourceIds: Set<String>? = null
        var language: String? = null
        var limit = DEFAULT_LIMIT
        var output: String? = null
        var help = false
        var index = 0
        while (index < args.size) {
            when (val flag = args[index++]) {
                "--all" -> all = true

                "--source" -> sourceIds = args.value(flag, index++)
                    .split(',')
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .toSet()

                "--language" -> language = args.value(flag, index++)

                "--limit" -> limit = args.value(flag, index++).toIntOrNull()
                    ?: error("--limit must be an integer")

                "--output" -> output = args.value(flag, index++)

                "--help", "-h" -> help = true

                else -> error("Unknown option: $flag\n$USAGE")
            }
        }
        if (!help) {
            require(all.xor(sourceIds != null)) { "Specify exactly one of --all or --source" }
            require(sourceIds?.isNotEmpty() != false) { "--source needs at least one source id" }
            require(limit in 1..MAX_LIMIT) { "--limit must be between 1 and $MAX_LIMIT" }
            require(language == null || language in setOf("en", "si", "ta")) {
                "--language must be en, si or ta"
            }
        }
        return Options(sourceIds, language, limit, output, help)
    }

    private fun Array<String>.value(flag: String, index: Int): String =
        getOrNull(index)?.takeIf { !it.startsWith("--") }
            ?: error("$flag needs a value\n$USAGE")

    private data class Options(
        val sourceIds: Set<String>?,
        val language: String?,
        val limit: Int,
        val output: String?,
        val help: Boolean
    )

    @Serializable
    private data class SourceAuditReport(
        val bundleVersion: Long,
        val auditedAt: String,
        val requestedArticleLimit: Int,
        val oldApiBodyComparison: String,
        val pipelines: List<PipelineAudit>
    )

    @Serializable
    private data class PipelineAudit(
        val source: String,
        val language: String,
        val status: String,
        val discovered: Int = 0,
        val fullArticleCount: Int = 0,
        val feedOnlyCount: Int = 0,
        val summaryOnlyCount: Int = 0,
        val candidates: List<CandidateAudit> = emptyList(),
        val error: String? = null
    )

    @Serializable
    private data class CandidateAudit(
        val url: String,
        val extractor: String,
        val bodyCodePoints: Int,
        val blockCount: Int,
        val hasImage: Boolean,
        val gatePassed: Boolean,
        val rejectionReason: String? = null
    )

    private const val DEFAULT_LIMIT = 10
    private const val MAX_LIMIT = 10
    private const val AUDIT_INCOMPLETE_EXIT_CODE = 2
    private const val HTTP_CACHE_BYTES = 30L * 1024 * 1024
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 CeylonNews"
    private val COMPLETE_STATUSES = setOf("passed", "feed_only")
    private val SUMMARY_EXTRACTORS = setOf("feed", "summary")
    private val USAGE = """Usage:
        :tools:sources:live --args="--all [--limit 10] [--output report.json]"
        :tools:sources:live --args="--source bbc,daily-ft [--language en] [--limit 10]"
    """.trimIndent()
}
