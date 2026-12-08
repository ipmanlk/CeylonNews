package xyz.navinda.ceylonnews.sources

import java.io.File
import java.time.Instant
import okhttp3.Cache
import xyz.navinda.ceylonnews.ingest.config.ArchiveTransport
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature
import xyz.navinda.ceylonnews.ingest.discovery.ArchiveCursor
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.IngestHttpClient
import xyz.navinda.ceylonnews.ingest.http.RobotsCache

/**
 * Walks three archive pages for every configured pipeline and reports whether
 * the pages are genuinely older, distinct and parsable. It is the evidence a
 * source needs before its archive block is enabled.
 */
object SourceArchiveAudit {
    private const val PAGES = 3
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36"
    private const val CACHE_BYTES = 8L * 1024 * 1024

    suspend fun run(args: Array<String>) {
        val root = File(System.getProperty("user.dir"))
        val bundle = SourceBundleSignature(SourceBundleSignature.productionKeys).verify(
            File(root, "sources/bundle.json").readBytes(),
            File(root, "sources/bundle.sig").readBytes()
        )
        val only = args.filterNot { it.startsWith("-") }.toSet()
        val cacheDirectory = File(System.getProperty("java.io.tmpdir"), "archive-audit-cache")
        cacheDirectory.deleteRecursively()
        val cache = Cache(cacheDirectory, CACHE_BYTES)
        val client = IngestHttpClient.create(cache, USER_AGENT)
        val fetcher = HttpFetcher(client)
        val ingestor = SourceIngestor(fetcher, RobotsCache(fetcher, USER_AGENT))
        try {
            bundle.sources
                .filter { only.isEmpty() || it.id in only }
                .forEach { source ->
                    source.languages.forEach { language ->
                        if (language.archive.type == ArchiveType.None) {
                            println(
                                "${source.id}/${language.language}: none (${language.archive.reason})"
                            )
                            return@forEach
                        }
                        if (language.archive.transport == ArchiveTransport.Browser) {
                            println(
                                "${source.id}/${language.language}: browser transport, device only"
                            )
                            return@forEach
                        }
                        var cursor = ArchiveCursor(null, System.currentTimeMillis())
                        val known = mutableSetOf<String>()
                        val seen = mutableSetOf<String>()
                        print("${source.id}/${language.language} ${language.archive.type}:")
                        repeat(PAGES) { index ->
                            val page = try {
                                ingestor.discoverArchivePage(
                                    source,
                                    language,
                                    cursor,
                                    known,
                                    System.currentTimeMillis()
                                )
                            } catch (error: Exception) {
                                println(" page${index + 1}=error:${error.message}")
                                return@repeat
                            }
                            val fresh = page.candidates.count { it.url !in known }
                            val duplicates = page.candidates.size - fresh
                            println(
                                " page${index + 1}=${page.candidates.size}" +
                                    " new=$fresh dup=$duplicates" +
                                    " bytes=${page.bytes}" +
                                    " ageLimit=${page.reachedAgeLimit}" +
                                    " oldest=${oldestDate(page.candidates)}"
                            )
                            known += page.candidates.map { it.url }
                            seen += page.candidates.map { it.url }
                            cursor = ArchiveCursor(page.nextToken, System.currentTimeMillis())
                            if (fresh == 0) return@repeat
                        }
                        println("  distinct_urls=${seen.size}")
                    }
                }
        } finally {
            cache.close()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            cacheDirectory.deleteRecursively()
        }
        Instant.now().let { println("audited_at=$it") }
    }

    private fun oldestDate(
        candidates: List<xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate>
    ): String = candidates
        .mapNotNull { it.feedPublishedRaw ?: it.listingPublishedRaw }
        .minOrNull()
        ?: "unknown"
}

suspend fun main(args: Array<String>) = SourceArchiveAudit.run(args)
