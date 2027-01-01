package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Small authoring trees built from the shared layers of the configured sources. */
internal object TestSources {
    private val original: File by lazy {
        File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
    }

    /** A temporary sources folder holding the shared files and the named publishers. */
    fun withPublishers(vararg publishers: String): File {
        val target = Files.createTempDirectory("source-tools").toFile()
        copyDirectory(original.resolve("shared"), target.resolve("shared"))
        copyDirectory(original.resolve("schema"), target.resolve("schema"))
        copyFile(original.resolve("settings.json"), target.resolve("settings.json"))
        listOf("engine-levels.json", "retired.json").forEach { name ->
            val file = original.resolve(name)
            if (file.isFile) copyFile(file, target.resolve(name))
        }
        val publisherDirectory = target.resolve("publishers")
        publisherDirectory.mkdirs()
        val recommended = sortedMapOf<String, MutableSet<String>>()
        publishers.forEach { id ->
            val source = original.resolve("publishers/$id.json")
            val document = Json.parseToJsonElement(source.readText(Charsets.UTF_8)).jsonObject
            document["pipelines"]?.jsonObject?.keys?.forEach { language ->
                recommended.getOrPut(language) { sortedSetOf() }.add(id)
            }
            copyFile(source, publisherDirectory.resolve("$id.json"))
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
        return target
    }

    /** Every publisher file whose pipelines use one template. */
    fun publishersUsing(template: String): List<String> = publisherFiles()
        .filter { file -> pipelines(file).any { (_, use) -> template in use } }
        .map { file -> pipelineDocument(file).getValue("id").jsonPrimitive.content }
        .sorted()

    /** Every pipeline id whose pipeline layer names one template. */
    fun pipelinesUsing(template: String): List<String> = publisherFiles().flatMap { file ->
        val id = pipelineDocument(file).getValue("id").jsonPrimitive.content
        pipelines(file)
            .filter { (_, use) -> template in use }
            .map { (language, _) -> "$id/$language" }
    }.sorted()

    private fun publisherFiles(): List<File> = original.resolve("publishers")
        .listFiles { file -> file.isFile && file.extension == "json" }
        .orEmpty()
        .sortedBy(File::getName)

    private fun pipelineDocument(file: File): JsonObject =
        Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject

    private fun pipelines(file: File): List<Pair<String, List<String>>> {
        val entries = pipelineDocument(file)["pipelines"] as? JsonObject ?: return emptyList()
        return entries.map { (language, value) ->
            val use = (value as? JsonObject)?.get("use") as? JsonArray
            language to use.orEmpty().map { it.jsonPrimitive.content }
        }
    }

    private fun copyDirectory(from: File, to: File) {
        from.walkTopDown().forEach { file ->
            val relative = file.toRelativeString(from)
            val destination = to.resolve(relative)
            if (file.isDirectory) {
                destination.mkdirs()
            } else {
                copyFile(file, destination)
            }
        }
    }

    private fun copyFile(from: File, to: File) {
        to.parentFile.mkdirs()
        from.copyTo(to, overwrite = true)
    }
}

/** Answers a WordPress JSON API from a fixed pair of stories, without a network. */
internal class FakeWordpressPublisher : Interceptor {
    private val posts = listOf(
        FakePost(
            id = "101",
            title = "Cabinet approves the new tax plan",
            time = "2026-12-20T10:00:00",
            story = "tax-plan"
        ),
        FakePost(
            id = "102",
            title = "Port city opens a second terminal",
            time = "2026-12-20T09:00:00",
            story = "port-terminal"
        )
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath
        return when {
            path.endsWith("/robots.txt") ->
                answer(request, 200, "text/plain", "User-agent: *\nAllow: /\n")

            path == "/wp-json/wp/v2/posts" ->
                answer(request, 200, "application/json", postsJson())

            path.startsWith("/wp-json/wp/v2/posts/") ->
                answer(
                    request,
                    200,
                    "application/json",
                    articleJson(request.url.encodedPath.substringAfterLast('/'))
                )

            else -> answer(request, 404, "text/plain", "not found\n")
        }
    }

    private fun answer(request: Request, status: Int, type: String, text: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message(if (status == 200) "OK" else "Not Found")
            .header("Content-Type", type)
            .body(text.toResponseBody(type.toMediaTypeOrNull()))
            .build()

    private fun postsJson(): String = posts.joinToString(prefix = "[", postfix = "]") { post ->
        """{"id":${post.id},"date_gmt":"${post.time}","link":"${storyUrl(post)}",""" +
            """"title":{"rendered":"${post.title}"},""" +
            """"excerpt":{"rendered":"Reporters in Colombo filed this account."}}"""
    }

    private fun articleJson(id: String): String {
        val post = posts.firstOrNull { it.id == id } ?: posts.first()
        return """{"id":${post.id},"link":"${storyUrl(post)}",""" +
            """"title":{"rendered":"${post.title}"},""" +
            """"content":{"rendered":"${bodyHtml(post)}"}}"""
    }

    private fun storyUrl(post: FakePost): String =
        "https://www.newswire.lk/${post.story}/"

    private fun bodyHtml(post: FakePost): String =
        "<p>${post.title}. The decision was announced after a long meeting in Colombo. " +
            "Officials said the plan would take effect next month and would be reviewed " +
            "again after the first quarter. Opposition members asked for more details " +
            "before the vote, and the speaker promised a full debate.</p>"

    private data class FakePost(
        val id: String,
        val title: String,
        val time: String,
        val story: String
    )
}

/** A client that adds the fake publisher after the recorder so every answer is saved. */
internal fun fakeClient(fake: Interceptor): (Interceptor) -> OkHttpClient = { recorder ->
    liveClient(recorder).newBuilder().addInterceptor(fake).build()
}
