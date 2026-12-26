package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One pipeline's result, written as one JSON line so a stopped run keeps it. */
@Serializable
internal data class CheckLine(
    val pipeline: String,
    val name: String,
    val language: String,
    val host: String,
    @SerialName("checked_at") val checkedAt: String,
    val ok: Boolean,
    val latest: List<CheckList> = emptyList(),
    val history: List<CheckList> = emptyList(),
    val articles: List<CheckArticle> = emptyList(),
    val failures: List<String> = emptyList(),
    @SerialName("duration_ms") val durationMs: Long = 0
)

@Serializable
internal data class CheckList(
    val list: String,
    val ok: Boolean,
    @SerialName("answer_items") val answerItems: Int = 0,
    val items: Int = 0,
    val rejected: Int = 0,
    val end: String? = null,
    val failure: String? = null
)

@Serializable
internal data class CheckArticle(
    val url: String,
    val ok: Boolean,
    val failure: String? = null,
    @SerialName("text_length") val textLength: Int = 0,
    val blocks: Int = 0
)

/**
 * Splits the work into groups of at most [limit] pipelines that all run on
 * different hosts, so one host never has two pipelines at the same time.
 */
internal fun <T> batchesOf(items: List<T>, host: (T) -> String, limit: Int = 2): List<List<T>> {
    val remaining = items.toMutableList()
    val groups = mutableListOf<List<T>>()
    while (remaining.isNotEmpty()) {
        val picked = mutableListOf<T>()
        val hosts = mutableSetOf<String>()
        val remainingItems = remaining.iterator()
        while (remainingItems.hasNext() && picked.size < limit) {
            val item = remainingItems.next()
            if (hosts.add(host(item))) {
                picked += item
                remainingItems.remove()
            }
        }
        groups += picked
    }
    return groups
}

/** The pipelines a report already holds, so a stopped check can continue where it ended. */
internal fun finishedPipelines(reportFile: File, json: Json): Set<String> {
    if (!reportFile.isFile) return emptySet()
    return reportFile.readLines(Charsets.UTF_8).mapNotNull { line ->
        runCatching { json.parseToJsonElement(line).jsonObject }
            .getOrNull()
            ?.get("pipeline")
            ?.jsonPrimitive
            ?.content
    }.toSet()
}
