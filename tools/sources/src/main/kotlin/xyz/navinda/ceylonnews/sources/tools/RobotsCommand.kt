package xyz.navinda.ceylonnews.sources.tools

import java.io.IOException
import java.io.PrintStream
import java.net.SocketTimeoutException
import java.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.net.FetchResult
import xyz.navinda.ceylonnews.ingest.net.RobotsDecision
import xyz.navinda.ceylonnews.ingest.net.RobotsDownloader
import xyz.navinda.ceylonnews.ingest.net.RobotsPolicy

/**
 * Checks every request address in every recipe against the app's robots rules. Only
 * robots.txt is downloaded; the pages themselves are not read.
 */
internal class RobotsCommand(
    private val catalog: PipelineCatalog,
    private val corpus: Corpus,
    private val out: PrintStream = System.out,
    private val client: OkHttpClient = liveClient(
        okhttp3.Interceptor { chain -> chain.proceed(chain.request()) }
    ),
    private val clock: Clock = Clock.systemUTC(),
    private val robotsDownloader: RobotsDownloader = HttpRobotsDownloader(client, clock)
) {
    suspend fun run(ids: List<String>? = null): Boolean {
        val wanted = ids?.takeIf { it.isNotEmpty() } ?: catalog.ids()
        val policy = RobotsPolicy(clock = clock)
        val downloader = CountingRobotsDownloader(robotsDownloader)
        val failures = mutableListOf<String>()
        val expectedHosts = mutableSetOf<String>()
        var addressesChecked = 0
        for (id in wanted) {
            val pipeline = try {
                catalog.load(id)
            } catch (error: Exception) {
                failures += "$id: recipe does not build: ${error.message}"
                continue
            }
            val robots = pipeline.recipe.site.robots
            if (robots?.ignore == true) {
                out.println("$id: robots ignored - ${robots.reason.orEmpty()}")
                continue
            }
            val plan = RecipeAddresses.plan(
                pipeline,
                corpus.readExpected(id)?.articles?.firstOrNull()?.url,
                clock.instant()
            )
            plan.problems.forEach { failures += it }
            if (plan.addresses.isNotEmpty()) {
                out.println(
                    "${pipeline.id}: ${plan.addresses.size} address(es) on " +
                        hostCount(plan.addresses) + " host(s)"
                )
            }
            for (address in plan.addresses) {
                expectedHosts += address.url.toHttpUrlOrNull()?.host.orEmpty()
                val decision = policy.decision(
                    targetUrl = address.url,
                    ignored = false,
                    download = downloader
                )
                addressesChecked += 1
                if (!decision.allowed) {
                    failures += describe(address, decision)
                    out.println("  denied ${address.phase}: ${address.url}")
                }
            }
        }
        val requests = downloader.counts()
        val hostCount = expectedHosts.count { it.isNotEmpty() }
        if (requests.size != hostCount) {
            failures += "robots.txt was fetched for ${requests.size} host(s), " +
                "but $hostCount host(s) were checked"
        }
        requests.filterValues { it > 1 }.forEach { (host, count) ->
            failures += "robots.txt was fetched $count times for $host"
        }
        out.println()
        out.println(
            "robots.txt: ${requests.values.sum()} request(s) for $hostCount host(s); " +
                "$addressesChecked address(es)"
        )
        if (failures.isEmpty()) {
            out.println("PASS robots")
            return true
        }
        out.println("FAIL robots: ${failures.size} problem(s)")
        failures.forEach { out.println("  $it") }
        return false
    }

    private fun describe(address: RecipeAddress, decision: RobotsDecision): String {
        val failure = decision.failure
        val reason = failure?.let { "${it.kind.name.lowercase()} ${it.detail.orEmpty()}" }
            ?.trim()
            ?.ifEmpty { null }
            ?: "disallowed by robots.txt"
        return "${address.pipeline} ${address.phase}: $reason (${address.url})"
    }

    private fun hostCount(addresses: List<RecipeAddress>): Int =
        addresses.mapNotNull { it.url.toHttpUrlOrNull()?.host }.distinct().size
}

/** Downloads robots.txt as the app does, with the app's name and a bounded body. */
internal class HttpRobotsDownloader(
    private val client: OkHttpClient,
    private val clock: Clock = Clock.systemUTC()
) : RobotsDownloader {
    override suspend fun download(url: String): FetchResult {
        var target = url
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val request = try {
                Request.Builder().url(target).get().build()
            } catch (error: IllegalArgumentException) {
                return FetchResult.Failed(FailureKind.OTHER_DOMAIN, detail = "robots_url")
            }
            try {
                client.newCall(request).execute().use { response ->
                    val location = response.header("Location")
                    if (response.code in 300..399 && location != null) {
                        val resolved = request.url.resolve(location)
                            ?: return FetchResult.Failed(
                                FailureKind.OTHER_DOMAIN,
                                detail = "redirect_url"
                            )
                        if (resolved.scheme != "https" || resolved.host != request.url.host) {
                            return FetchResult.Failed(
                                FailureKind.OTHER_DOMAIN,
                                detail = "redirect_host"
                            )
                        }
                        target = resolved.toString()
                        redirects += 1
                        return@use null
                    }
                    val body = response.body
                    val declared = body.contentLength()
                    if (declared > MAX_BYTES) {
                        return FetchResult.Failed(FailureKind.TOO_LARGE, detail = "robots_body")
                    }
                    val bytes = body.byteStream().use { stream ->
                        readLimited(stream, MAX_BYTES + 1)
                    }
                    if (bytes.size > MAX_BYTES) {
                        return FetchResult.Failed(FailureKind.TOO_LARGE, detail = "robots_body")
                    }
                    return FetchResult.Success(
                        url = request.url.toString(),
                        status = response.code,
                        headers = response.headers,
                        body = bytes,
                        fetchedAt = clock.instant()
                    )
                }
            } catch (error: SocketTimeoutException) {
                return FetchResult.Failed(FailureKind.TIMEOUT, detail = error.message)
            } catch (error: IOException) {
                return FetchResult.Failed(FailureKind.NETWORK, detail = error.message)
            }
        }
        return FetchResult.Failed(FailureKind.OTHER_DOMAIN, detail = "redirect_limit")
    }

    private fun readLimited(stream: java.io.InputStream, limit: Long): ByteArray {
        val buffer = ByteArray(limit.toInt())
        var total = 0
        while (total < buffer.size) {
            val count = stream.read(buffer, total, buffer.size - total)
            if (count < 0) break
            total += count
        }
        return buffer.copyOf(total)
    }

    private companion object {
        const val MAX_REDIRECTS = 10
        const val MAX_BYTES = 2L * 1024 * 1024
    }
}

/** Downloads robots.txt once per host in one run and counts each host's requests. */
internal class CountingRobotsDownloader(private val delegate: RobotsDownloader) : RobotsDownloader {
    private val counts = mutableMapOf<String, Int>()
    private val answers = mutableMapOf<String, FetchResult>()
    private val mutex = Mutex()

    override suspend fun download(url: String): FetchResult {
        val host = url.toHttpUrlOrNull()?.host ?: url
        mutex.withLock { answers[host]?.let { return it } }
        val answer = delegate.download(url)
        mutex.withLock {
            counts[host] = (counts[host] ?: 0) + 1
            answers.getOrPut(host) { answer }
        }
        return answer
    }

    suspend fun counts(): Map<String, Int> = mutex.withLock { counts.toMap() }
}
