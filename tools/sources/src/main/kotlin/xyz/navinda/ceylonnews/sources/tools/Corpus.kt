package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One pipeline's committed record: where each answer came from, its checksum and size, the
 * counts the recipe produced and one digest per expected section. The headlines and full
 * expected results stay beside the saved pages in the git-ignored corpus folder.
 */
@Serializable
internal data class PipelineIndex(
    val version: Int = 1,
    val pipeline: String,
    @SerialName("captured_at") val capturedAt: String,
    /** The clock the recipe's pager placeholders were written with. */
    val clock: String,
    val pages: List<CorpusPage> = emptyList(),
    val expected: ExpectedSummary = ExpectedSummary()
)

@Serializable
internal data class CorpusPage(
    val phase: String,
    val method: String,
    val url: String,
    @SerialName("request_sha256") val requestSha256: String? = null,
    val file: String,
    val sha256: String,
    val status: Int,
    @SerialName("content_type") val contentType: String? = null,
    val bytes: Long = 0,
    val headers: Map<String, String> = emptyMap()
)

/** Counts and one digest per expected section; the titles stay beside the pages. */
@Serializable
internal data class ExpectedSummary(
    val lists: List<ListSummary> = emptyList(),
    val articles: List<ArticleSummary> = emptyList()
)

@Serializable
internal data class ListSummary(
    val section: String,
    @SerialName("answer_items") val answerItems: Int,
    val items: Int,
    val rejected: Int,
    val sha256: String
)

@Serializable
internal data class ArticleSummary(
    val section: String,
    val url: String,
    val failure: String? = null,
    @SerialName("text_length") val textLength: Int = 0,
    val sha256: String
)

@Serializable
internal data class ExpectedPipeline(
    val latest: Map<String, ExpectedPage> = emptyMap(),
    val history: Map<String, List<ExpectedPage>> = emptyMap(),
    val articles: List<ExpectedArticle> = emptyList()
)

@Serializable
internal data class ExpectedPage(
    @SerialName("answer_items") val answerItems: Int,
    val items: List<ExpectedItem>,
    val next: String? = null,
    val end: String? = null
)

@Serializable
internal data class ExpectedItem(
    val title: String,
    val url: String,
    val time: String? = null,
    val rejected: String? = null
)

@Serializable
internal data class ExpectedArticle(
    val url: String,
    val failure: String? = null,
    val detail: String? = null,
    val title: String? = null,
    val source: String? = null,
    @SerialName("text_length") val textLength: Int = 0,
    @SerialName("block_count") val blockCount: Int = 0,
    @SerialName("clean_before") val cleanBefore: Int = 0,
    @SerialName("clean_after") val cleanAfter: Int = 0,
    val skips: List<String> = emptyList(),
    val tried: List<String> = emptyList()
)

internal object CorpusFiles {
    const val EXPECTED = "expected.json"

    /**
     * The response headers the engine reads. Nothing else is kept in the committed index,
     * so cookies and publisher bookkeeping stay out of the repository.
     */
    val STORED_HEADERS = setOf(
        "content-type",
        "date",
        "age",
        "etag",
        "last-modified",
        "location",
        "retry-after",
        "link"
    )

    val json = Json {
        prettyPrint = true
        explicitNulls = false
        encodeDefaults = true
    }

    fun directoryName(pipeline: String): String = pipeline.replace('/', '-')

    fun extensionFor(contentType: String?): String {
        val type = contentType?.lowercase().orEmpty()
        return when {
            "json" in type -> "json"
            "xml" in type -> "xml"
            "html" in type -> "html"
            else -> "txt"
        }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    fun digest(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))
}

/** The committed index in the checkout and the pages in the shared corpus folder. */
internal class Corpus(val indexDirectory: File, val pagesDirectory: File) {
    fun indexFile(pipeline: String): File =
        indexDirectory.resolve(CorpusFiles.directoryName(pipeline) + ".json")

    fun expectedFile(pipeline: String): File =
        pageDirectory(pipeline).resolve(CorpusFiles.EXPECTED)

    fun pageDirectory(pipeline: String): File =
        pagesDirectory.resolve(CorpusFiles.directoryName(pipeline))

    fun pageFile(page: CorpusPage): File = pagesDirectory.resolve(page.file)

    fun read(pipeline: String): PipelineIndex? {
        val file = indexFile(pipeline)
        if (!file.isFile) return null
        return CorpusFiles.json.decodeFromString(
            PipelineIndex.serializer(),
            file.readText(Charsets.UTF_8)
        )
    }

    /** Every pipeline with a committed index, in file order. */
    fun ids(): List<String> {
        val files = indexDirectory.listFiles { file -> file.isFile && file.extension == "json" }
        return files.orEmpty()
            .sortedBy(File::getName)
            .map { file ->
                runCatching {
                    CorpusFiles.json.decodeFromString(
                        PipelineIndex.serializer(),
                        file.readText(Charsets.UTF_8)
                    ).pipeline
                }.getOrElse { error ->
                    throw IllegalStateException(
                        "corpus index ${file.name} is not readable: ${error.message}",
                        error
                    )
                }
            }
            .sorted()
    }

    fun write(index: PipelineIndex) {
        indexDirectory.mkdirs()
        val clean = index.copy(
            pages = index.pages.map { page ->
                page.copy(
                    headers = page.headers.filterKeys { name ->
                        name.lowercase() in CorpusFiles.STORED_HEADERS
                    }
                )
            }
        )
        indexFile(index.pipeline).writeText(
            CorpusFiles.json.encodeToString(PipelineIndex.serializer(), clean) + "\n",
            Charsets.UTF_8
        )
    }

    fun readExpected(pipeline: String): ExpectedPipeline? {
        val file = expectedFile(pipeline)
        if (!file.isFile) return null
        return CorpusFiles.json.decodeFromString(
            ExpectedPipeline.serializer(),
            file.readText(Charsets.UTF_8)
        )
    }

    fun writeExpected(pipeline: String, expected: ExpectedPipeline) {
        val file = expectedFile(pipeline)
        file.parentFile.mkdirs()
        file.writeText(
            CorpusFiles.json.encodeToString(ExpectedPipeline.serializer(), expected) + "\n",
            Charsets.UTF_8
        )
    }

    /** True when the pipeline has saved pages on this machine, not just a committed index. */
    fun hasPages(index: PipelineIndex): Boolean =
        index.pages.isNotEmpty() && index.pages.all { pageFile(it).isFile }
}

/** The committed counts and digests for one pipeline's expected results. */
internal fun summaryOf(expected: ExpectedPipeline): ExpectedSummary {
    val lists = expected.latest.map { (id, page) -> listSummary("latest:$id", page) } +
        expected.history.flatMap { (id, pages) ->
            pages.mapIndexed { index, page ->
                listSummary("history:$id:${index + 1}", page)
            }
        }
    val articles = expected.articles.mapIndexed { index, article ->
        ArticleSummary(
            section = "article:${index + 1}",
            url = article.url,
            failure = article.failure,
            textLength = article.textLength,
            sha256 = digestOf(article)
        )
    }
    return ExpectedSummary(lists, articles)
}

/** A digest per section, so a saved result can be checked without its headlines. */
internal fun sectionDigests(summary: ExpectedSummary): Map<String, String> =
    summary.lists.associate { it.section to it.sha256 } +
        summary.articles.associate { it.section to it.sha256 }

/** The first expected section whose saved results differ from the committed digest. */
internal fun digestMismatch(committed: ExpectedSummary, expected: ExpectedPipeline): String? {
    val saved = sectionDigests(committed)
    val found = sectionDigests(summaryOf(expected))
    if (saved == found) return null
    val section = (saved.keys + found.keys).firstOrNull { saved[it] != found[it] }
    return if (section == null) {
        "the expected results beside the pages differ from the committed digests"
    } else {
        "the expected results beside the pages differ from the committed digests at $section"
    }
}

internal fun digestOf(page: ExpectedPage): String =
    CorpusFiles.digest(CorpusFiles.json.encodeToString(ExpectedPage.serializer(), page))

internal fun digestOf(article: ExpectedArticle): String =
    CorpusFiles.digest(CorpusFiles.json.encodeToString(ExpectedArticle.serializer(), article))

private fun listSummary(section: String, page: ExpectedPage): ListSummary = ListSummary(
    section = section,
    answerItems = page.answerItems,
    items = page.items.size,
    rejected = page.items.count { it.rejected != null },
    sha256 = digestOf(page)
)
