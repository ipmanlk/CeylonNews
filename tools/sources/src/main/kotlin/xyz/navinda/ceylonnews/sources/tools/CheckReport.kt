package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeoutException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item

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
    @SerialName("duration_ms") val durationMs: Long = 0,
    @SerialName("connection") val connection: Boolean = false,
    @SerialName("order_slack_minutes") val orderSlackMinutes: Long = 0,
    @SerialName("nightly_problems") val nightlyProblems: List<String> = emptyList()
)

@Serializable
internal data class CheckList(
    val list: String,
    val ok: Boolean,
    @SerialName("answer_items") val answerItems: Int = 0,
    val items: Int = 0,
    val rejected: Int = 0,
    val end: String? = null,
    val failure: String? = null,
    @SerialName("failure_kind") val failureKind: String? = null,
    val dates: Int = 0,
    val images: Int = 0,
    @SerialName("newest_at") val newestAt: String? = null,
    @SerialName("previous_issue") val previousIssue: Boolean = false,
    @SerialName("story_gap_minutes") val storyGapMinutes: Long? = null,
    @SerialName("order_minutes") val orderMinutes: Long = 0
)

@Serializable
internal data class CheckArticle(
    val url: String,
    val ok: Boolean,
    val failure: String? = null,
    @SerialName("failure_kind") val failureKind: String? = null,
    @SerialName("text_length") val textLength: Int = 0,
    val blocks: Int = 0,
    @SerialName("has_image") val hasImage: Boolean = false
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

/** Reads one saved report line, ignoring blank or damaged lines. */
internal fun readCheckLines(reportFile: File, json: Json): List<CheckLine> {
    if (!reportFile.isFile) return emptyList()
    return reportFile.readLines(Charsets.UTF_8).mapNotNull { line ->
        runCatching { json.decodeFromString(CheckLine.serializer(), line) }.getOrNull()
    }
}

internal fun datedItems(items: List<Item>): List<Item> =
    items.filter { item -> item.rejected == null && item.time != null }

internal fun newestTime(items: List<Item>): Instant? =
    items.filter { it.rejected == null }.mapNotNull { it.time?.at }.maxOrNull()

/** The median gap between distinct dated stories on one page, in minutes. */
internal fun storyGapMinutes(items: List<Item>): Long? {
    val times = datedItems(items).mapNotNull { it.time?.at }.distinct().sortedDescending()
    if (times.size < 2) return null
    val gaps = times.zipWithNext { newer, older ->
        Duration.between(older, newer).toMinutes()
    }.filter { it > 0 }.sorted()
    if (gaps.isEmpty()) return null
    return gaps[gaps.size / 2]
}

internal val CONNECTION_FAILURE_KINDS = setOf(
    FailureKind.OFFLINE.name.lowercase(),
    FailureKind.TIMEOUT.name.lowercase(),
    FailureKind.NETWORK.name.lowercase()
)

/** True when a thrown failure came from the network or a timeout. */
internal fun isConnectionException(error: Throwable): Boolean {
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 8) {
        if (current is IOException || current is TimeoutException) return true
        current = current.cause
        depth += 1
    }
    return false
}
