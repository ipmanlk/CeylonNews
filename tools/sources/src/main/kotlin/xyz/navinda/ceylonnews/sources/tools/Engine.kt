package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunnerImpl
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RecipeArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.engine.time.DateReadContext
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.PublicOnlyDns
import xyz.navinda.ceylonnews.ingest.net.RequestScheduler
import xyz.navinda.ceylonnews.sources.tools.CorpusFiles.sha256

/** The engine the app runs, wired for one pipeline. */
internal class ToolEngine(
    pipeline: ToolPipeline,
    client: OkHttpClient,
    private val clock: Clock,
    renderer: PageRenderer = PhoneOnlyRenderer,
    skipGaps: Boolean = false
) {
    private val http = if (skipGaps) {
        val time = SkipTime()
        HttpFetcher(
            baseClient = client,
            clock = time.clock,
            wait = time::advance,
            scheduler = RequestScheduler(nowMillis = time::nowMillis, wait = time::advance),
            botChecks = pipeline.botChecks
        )
    } else {
        HttpFetcher(baseClient = client, clock = Clock.systemUTC(), botChecks = pipeline.botChecks)
    }
    private val dates = ListDateFactory { recipe, now ->
        ListDates(
            DateReader(pipeline.words, pipeline.english),
            DateReadContext(
                now = now,
                zone = runCatching { ZoneId.of(recipe.site.timezone) }
                    .getOrDefault(ZoneId.of("Asia/Colombo")),
                dates = recipe.dates
            )
        )
    }
    val list: ListRunner = ListRunnerImpl(http, renderer, dates, clock)
    val article: ArticleRunner = RecipeArticleRunner(
        fetcher = http,
        tables = mapOf(pipeline.tableKey to pipeline.words),
        english = pipeline.english,
        renderer = renderer,
        clock = clock
    )
}

/** A renderer that reports the phone requirement instead of opening a browser. */
internal object PhoneOnlyRenderer : PageRenderer {
    override suspend fun render(request: RenderRequest): RenderResult =
        RenderResult.Failed(FailureKind.NEEDS_FOREGROUND, detail = "needs_phone")
}

/** Time that jumps forward instead of sleeping, for reading saved pages. */
internal class SkipTime {
    private var millis = System.currentTimeMillis()

    fun nowMillis(): Long = millis

    fun advance(delayMillis: Long) {
        millis += delayMillis.coerceAtLeast(0)
    }

    val clock: Clock = object : Clock() {
        override fun instant(): Instant = Instant.ofEpochMilli(millis)
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }
}

internal fun liveClient(recorder: Interceptor): OkHttpClient = OkHttpClient.Builder()
    .dns(PublicOnlyDns())
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .addInterceptor(recorder)
    .build()

/** One request the engine made, for the try report. */
internal data class TraceCall(
    val phase: String,
    val method: String,
    val url: String,
    val status: Int
)

internal class TraceRecorder : Interceptor {
    val calls = mutableListOf<TraceCall>()

    @Volatile var phase: String = ""

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        calls += TraceCall(phase, request.method, request.url.toString(), response.code)
        return response
    }
}

/** Writes every answer the engine read into the shared corpus folder. */
internal class CaptureRecorder(private val pagesDirectory: File, private val pipeline: String) :
    Interceptor {
    @Volatile var phase: String = ""
    private val directory = pagesDirectory.resolve(CorpusFiles.directoryName(pipeline))
    private val written = mutableMapOf<String, CorpusPage>()
    private val pages = mutableListOf<CorpusPage>()
    private var counter = 0

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val body = response.body
        val bytes = body.bytes()
        val contentType = body.contentType()?.toString()
        save(request, response, bytes, contentType)
        return response.newBuilder()
            .body(bytes.toResponseBody(body.contentType()))
            .build()
    }

    private fun save(request: Request, response: Response, bytes: ByteArray, contentType: String?) {
        val key = requestKey(request, requestBodyText(request.body))
        if (written.containsKey(key)) return
        directory.mkdirs()
        counter += 1
        val extension = CorpusFiles.extensionFor(contentType)
        val file = String.format(Locale.ROOT, "%04d.%s", counter, extension)
        val target = directory.resolve(file)
        target.writeBytes(bytes)
        val headers = response.headers.toMultimap().let { values ->
            values.filterKeys { it.lowercase() in CorpusFiles.STORED_HEADERS }
                .mapValues { (_, list) -> list.joinToString(", ") }
        }
        val page = CorpusPage(
            phase = phase,
            method = request.method,
            url = request.url.toString(),
            requestSha256 = requestBodySha(request.body),
            file = "${CorpusFiles.directoryName(pipeline)}/$file",
            sha256 = sha256(bytes),
            status = response.code,
            contentType = contentType,
            bytes = bytes.size.toLong(),
            headers = headers
        )
        pages += page
        written[key] = page
    }

    fun pages(): List<CorpusPage> = pages.toList()
}

/** Answers saved pages in request order and reports anything that was not captured. */
internal class ReplayStore(private val pagesDirectory: File) : Interceptor {
    private val pages = mutableMapOf<String, Pair<CorpusPage, ByteArray>>()
    val misses = mutableListOf<String>()

    fun load(index: PipelineIndex) {
        for (page in index.pages) {
            val file = pagesDirectory.resolve(page.file)
            val body = if (file.isFile) file.readBytes() else ByteArray(0)
            pages[requestKey(page.method, page.url, page.requestSha256)] = page to body
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val key = requestKey(request, requestBodyText(request.body))
        val saved = pages[key]
        if (saved != null) {
            val (page, body) = saved
            return response(request, page.status, page.headers, body, page.contentType)
        }
        if (request.url.encodedPath.endsWith("/robots.txt")) {
            return response(
                request,
                200,
                mapOf("Content-Type" to "text/plain"),
                "User-agent: *\nAllow: /\n".toByteArray(),
                "text/plain"
            )
        }
        misses += "${request.method} ${request.url}"
        return response(
            request,
            555,
            mapOf("Content-Type" to "text/plain"),
            "captured page missing for ${request.method} ${request.url}\n".toByteArray(),
            "text/plain"
        )
    }

    private fun response(
        request: Request,
        status: Int,
        stored: Map<String, String>,
        body: ByteArray,
        contentType: String?
    ): Response {
        val headers = Headers.Builder().apply {
            stored.forEach { (name, value) -> add(name, value) }
            if (get("Content-Type") == null && contentType != null) add("Content-Type", contentType)
        }.build()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message(statusText(status))
            .headers(headers)
            .body(body.toResponseBody(contentType?.toMediaTypeOrNull()))
            .build()
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        301 -> "Moved Permanently"
        302 -> "Found"
        304 -> "Not Modified"
        404 -> "Not Found"
        410 -> "Gone"
        else -> "Status $status"
    }
}

internal fun requestKey(request: Request, bodyText: String?): String =
    requestKey(request.method, request.url.toString(), bodySha(bodyText))

internal fun requestKey(method: String, url: String, bodySha: String?): String {
    val key = "$method $url"
    return if (bodySha.isNullOrEmpty()) key else "$key $bodySha"
}

internal fun requestBodyText(body: okhttp3.RequestBody?): String? {
    if (body == null) return null
    val buffer = Buffer()
    body.writeTo(buffer)
    return buffer.readUtf8()
}

internal fun requestBodySha(body: okhttp3.RequestBody?): String? {
    val text = requestBodyText(body) ?: return null
    return bodySha(text)
}

internal fun bodySha(text: String?): String? =
    if (text.isNullOrEmpty()) null else sha256(text.toByteArray(Charsets.UTF_8))

internal fun fixedClock(instant: Instant): Clock = Clock.fixed(instant, ZoneOffset.UTC)
