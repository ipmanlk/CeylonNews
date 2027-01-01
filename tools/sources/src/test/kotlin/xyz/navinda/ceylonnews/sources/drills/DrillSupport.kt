package xyz.navinda.ceylonnews.sources.drills

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.RenderRequest
import xyz.navinda.ceylonnews.ingest.engine.RenderResult
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.sources.BundleBuild
import xyz.navinda.ceylonnews.sources.tools.PipelineCatalog
import xyz.navinda.ceylonnews.sources.tools.TryCommand
import xyz.navinda.ceylonnews.sources.tools.WalkCommand
import xyz.navinda.ceylonnews.sources.tools.fakeClient
import xyz.navinda.ceylonnews.sources.tools.fixedClock

/** The moment the drills treat as now, so their invented stories are recent. */
internal val DRILL_NOW: Instant = Instant.parse("2026-12-26T06:00:00Z")

/** The drill folders under the test resources, and a temporary authoring tree for each run. */
internal object Drills {
    private val root: File = File(
        checkNotNull(Drills::class.java.classLoader.getResource("drills")).toURI()
    )
    private val authoring: File =
        File(checkNotNull(System.getProperty("authoringSourcesDirectory")))

    /** Pages shared by every drill; a drill's own folder is searched first. */
    val common: File = root.resolve("common")

    fun folder(name: String): File {
        val folder = root.resolve(name)
        check(folder.isDirectory) { "no drill folder named $name" }
        return folder
    }

    fun names(): List<String> = root.listFiles { file -> file.isDirectory && file != common }
        .orEmpty()
        .map(File::getName)
        .sorted()

    /**
     * A temporary sources folder: the shared layers of the real sources, the publisher file
     * given (if any), other publisher files and the retired list given (if any). Nothing else
     * from the real sources.
     */
    fun sources(publisher: File?, retired: File? = null, others: List<File> = emptyList()): File {
        val target = Files.createTempDirectory("drill-sources").toFile()
        copyTree(authoring.resolve("shared"), target.resolve("shared"))
        copyTree(authoring.resolve("schema"), target.resolve("schema"))
        authoring.resolve("settings.json").copyTo(target.resolve("settings.json"))
        authoring.resolve("engine-levels.json").takeIf(File::isFile)
            ?.copyTo(target.resolve("engine-levels.json"))
        target.resolve("publishers").mkdirs()
        val recommended = sortedMapOf<String, MutableSet<String>>()
        (listOfNotNull(publisher) + others).forEach { file ->
            val document = Json.parseToJsonElement(file.readText(StandardCharsets.UTF_8)).jsonObject
            val id = document.getValue("id").jsonPrimitive.content
            document["pipelines"]?.jsonObject?.keys?.forEach { language ->
                recommended.getOrPut(language) { sortedSetOf() }.add(id)
            }
            file.copyTo(target.resolve("publishers/$id.json"))
        }
        target.resolve("shared/recommended.json").writeText(
            Json.encodeToString(
                JsonObject.serializer(),
                JsonObject(
                    recommended.mapValues { (_, ids) ->
                        JsonArray(ids.map(::JsonPrimitive))
                    }
                )
            )
        )
        retired?.copyTo(target.resolve("retired.json"))
        return target
    }

    private fun copyTree(from: File, to: File) {
        from.walkTopDown().forEach { file ->
            val destination = to.resolve(file.toRelativeString(from))
            if (file.isDirectory) {
                destination.mkdirs()
            } else {
                destination.parentFile.mkdirs()
                file.copyTo(destination, overwrite = true)
            }
        }
    }
}

/** One route of a drill's publisher. Every field the drill does not need keeps its default. */
@Serializable
internal data class DrillRoute(
    val method: String = "GET",
    val host: String? = null,
    val path: String,
    val prefix: Boolean = false,
    val query: String? = null,
    val requires: Map<String, String> = emptyMap(),
    val status: Int = 200,
    val type: String = "text/html; charset=utf-8",
    val file: String? = null,
    val text: String? = null,
    val headers: Map<String, String> = emptyMap(),
    @SerialName("min_gap_ms") val minGapMs: Long? = null
) {
    fun matches(request: Request): Boolean {
        if (request.method != method) return false
        if (host != null && request.url.host != host) return false
        val requestPath = request.url.encodedPath
        if (if (prefix) !requestPath.startsWith(path) else requestPath != path) return false
        if (query != null && !request.url.encodedQuery.orEmpty().contains(query)) return false
        return requires.all { (name, part) -> request.header(name)?.contains(part) == true }
    }
}

/** One answer the drill publisher gave. */
internal data class DrillServed(val method: String, val url: String, val status: Int)

/**
 * A publisher made of invented pages. Its routes come from the drill's routes file; a path
 * with no route answers 404, and every host answers its robots file with no restrictions.
 */
internal class DrillPublisher(private val folder: File) : Interceptor {
    private val routes: List<DrillRoute> = Json.decodeFromString(
        ListSerializer(DrillRoute.serializer()),
        folder.resolve("routes.json").readText(StandardCharsets.UTF_8)
    )
    private val lastRouteArrival = mutableMapOf<String, Long>()
    val served: MutableList<DrillServed> = java.util.Collections.synchronizedList(mutableListOf())

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val answer = answer(request)
        served += DrillServed(request.method, request.url.toString(), answer.status)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(answer.status)
            .message(messageFor(answer.status))
            .apply { answer.headers.forEach { (name, value) -> header(name, value) } }
            .header("Content-Type", answer.type)
            .body(answer.body.toResponseBody(answer.type.toMediaTypeOrNull()))
            .build()
    }

    private fun answer(request: Request): Answer {
        if (request.url.encodedPath == "/robots.txt") {
            return Answer(200, "text/plain; charset=utf-8", "User-agent: *\nAllow: /\n", emptyMap())
        }
        val route = routes.firstOrNull { it.matches(request) }
            ?: return Answer(404, "text/plain; charset=utf-8", "not found\n", emptyMap())
        val gap = route.minGapMs
        if (gap != null && tooSoon(request.url.host, gap)) {
            return Answer(429, "text/plain; charset=utf-8", "slow down\n", emptyMap())
        }
        val body = when {
            route.file != null -> readPage(route.file)
            else -> route.text.orEmpty()
        }
        return Answer(route.status, route.type, body, route.headers)
    }

    /** Whether a route with a gap rule was asked again before its gap had passed. */
    private fun tooSoon(host: String, gapMs: Long): Boolean {
        val now = System.nanoTime()
        val last = lastRouteArrival.put(host, now)
        return last != null && (now - last) / 1_000_000 < gapMs
    }

    private fun readPage(name: String): String {
        val file = listOf(folder, Drills.common).map { it.resolve(name) }.firstOrNull(File::isFile)
            ?: throw IllegalStateException("drill page $name not found in ${folder.name} or common")
        return file.readText(StandardCharsets.UTF_8)
    }

    private data class Answer(
        val status: Int,
        val type: String,
        val body: String,
        val headers: Map<String, String>
    )

    private fun messageFor(status: Int): String = when (status) {
        200 -> "OK"
        301 -> "Moved Permanently"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        406 -> "Not Acceptable"
        410 -> "Gone"
        429 -> "Too Many Requests"
        503 -> "Service Unavailable"
        else -> "Status $status"
    }
}

/** A browser that returns a fixed page and records the addresses it was asked to open. */
internal class DrillRenderer(private val page: String) : PageRenderer {
    val requested: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    override suspend fun render(request: RenderRequest): RenderResult {
        requested += request.url
        return RenderResult.Data(page, request.url)
    }
}

/** What one `try` or `walk` run printed, and whether it passed. */
internal class DrillOutcome(val ok: Boolean, val output: String, val publisher: DrillPublisher)

/** Runs `try` on one pipeline of a recipe file against a drill's invented publisher. */
internal fun tryRecipe(
    folder: File,
    recipe: File,
    pipeline: String,
    renderer: PageRenderer? = null
): DrillOutcome {
    val publisher = DrillPublisher(folder)
    val bytes = ByteArrayOutputStream()
    val out = PrintStream(bytes, true, StandardCharsets.UTF_8)
    val ok = runBlocking {
        TryCommand(PipelineCatalog(Drills.sources(recipe)), out).run(
            pipeline,
            client = fakeClient(publisher),
            clock = fixedClock(DRILL_NOW),
            articleLimit = 1,
            renderer = renderer
        )
    }
    out.flush()
    return DrillOutcome(ok, bytes.toString(StandardCharsets.UTF_8), publisher)
}

/** Runs `walk` over older pages of one pipeline of a recipe file against a drill's publisher. */
internal fun walkRecipe(
    folder: File,
    recipe: File,
    pipeline: String,
    pages: Int = 3
): DrillOutcome {
    val publisher = DrillPublisher(folder)
    val bytes = ByteArrayOutputStream()
    val out = PrintStream(bytes, true, StandardCharsets.UTF_8)
    val ok = runBlocking {
        WalkCommand(PipelineCatalog(Drills.sources(recipe)), out).run(
            pipeline,
            pages = pages,
            client = fakeClient(publisher),
            clock = fixedClock(DRILL_NOW),
            skipGaps = true
        )
    }
    out.flush()
    return DrillOutcome(ok, bytes.toString(StandardCharsets.UTF_8), publisher)
}

/** The bundle the build makes from a sources tree, as the app would receive it. */
internal fun bundleOf(sources: File): Bundle = BundleBuild(sources)
    .build(version = 1, keyId = "drill-key", publishedAt = "2026-12-26T00:00:00Z")
    .bundle
