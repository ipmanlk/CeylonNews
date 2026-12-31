package xyz.navinda.ceylonnews.sources.tools

import java.time.Duration
import java.time.Instant

private const val QUIET_MINUTES = 3L * 24 * 60
private const val ARTICLE_SHARE = 0.65
private const val SHARE_FLOOR = 0.15
private const val ARTICLE_FAILURE_FLOOR = 0.25
private const val PARTIAL_ARTICLE_ALERT_NIGHTS = 4

internal const val PARTIAL_ARTICLE_PROBLEM = "some articles failed"

internal fun alertAfterNights(problem: String): Int =
    if (problem == PARTIAL_ARTICLE_PROBLEM) PARTIAL_ARTICLE_ALERT_NIGHTS else 2

internal data class RunMetrics(
    val items: Int,
    val rejected: Int,
    val dateShare: Double,
    val imageShare: Double,
    val rejectShare: Double,
    val articleChars: Int?,
    val articleFailShare: Double,
    val newestAt: Instant?,
    val newestAgeMinutes: Long?,
    val storyGapMinutes: Long?,
    val orderMinutes: Long?,
    val orderEntries: List<Pair<String, Long>>
)

internal data class NightlyAssessment(
    val problems: List<String>,
    val sample: NightlySample?,
    val qualityProblems: Set<String>,
    val hardFailure: Boolean
)

internal fun problemsFor(
    line: CheckLine,
    previous: PipelineNightlyState,
    now: Instant
): Pair<List<String>, NightlySample?> {
    val assessment = assessLine(line, previous, now)
    return assessment.problems to assessment.sample
}

internal fun assessLine(
    line: CheckLine,
    previous: PipelineNightlyState,
    now: Instant
): NightlyAssessment {
    val hardParts = mutableListOf<String>()
    for (entry in line.latest) {
        if (entry.list == "none") continue
        if (!entry.ok) {
            hardParts += "latest (${entry.list}) failed"
        } else if (entry.items == 0) {
            hardParts += "latest (${entry.list}): no items"
        }
    }
    for (entry in line.history) {
        if (entry.list == "none") continue
        if (!entry.ok) hardParts += "history (${entry.list}) failed"
    }
    val failedArticles = line.articles.mapIndexedNotNull { index, article ->
        if (article.ok) null else index to article
    }
    val allArticlesFailed = line.articles.isNotEmpty() &&
        failedArticles.size == line.articles.size
    val articleParts = mutableListOf<String>()
    if (allArticlesFailed) {
        failedArticles.forEach { (index, _) ->
            articleParts += "article ${index + 1} failed"
        }
    }
    val unexplainedFailures = line.failures.filterNot { failure ->
        failure.startsWith("article ")
    }
    if (hardParts.isEmpty() && articleParts.isEmpty() &&
        unexplainedFailures.isNotEmpty()
    ) {
        hardParts += if (unexplainedFailures.any { it.contains("could not be built") }) {
            "recipe could not be built"
        } else {
            "check failed"
        }
    }
    if (hardParts.isNotEmpty() || articleParts.isNotEmpty()) {
        return NightlyAssessment(
            problems = (hardParts + articleParts).distinct(),
            sample = null,
            qualityProblems = emptySet(),
            hardFailure = true
        )
    }
    val metrics = metricsOf(line, now)
    val sample = NightlySample(
        items = metrics.items,
        dateShare = metrics.dateShare,
        imageShare = metrics.imageShare,
        rejectShare = metrics.rejectShare,
        articleChars = metrics.articleChars,
        newestAgeMinutes = metrics.newestAgeMinutes,
        storyGapMinutes = metrics.storyGapMinutes,
        orderMinutes = metrics.orderMinutes,
        articleFailShare = metrics.articleFailShare
    )
    val parts = mutableListOf<String>()
    val quality = mutableSetOf<String>()
    addQualityProblems(metrics, previous.samples, line.orderSlackMinutes, now, parts, quality)
    if (failedArticles.isNotEmpty() && previous.samples.isNotEmpty()) {
        val baseFail = medianOrNull(previous.samples.map { it.articleFailShare }) ?: 0.0
        val diff = metrics.articleFailShare - baseFail
        if (diff >= maxOf(ARTICLE_FAILURE_FLOOR, baseFail * 0.5)) {
            parts += PARTIAL_ARTICLE_PROBLEM
            quality += PARTIAL_ARTICLE_PROBLEM
        }
    }
    return NightlyAssessment(
        problems = parts.distinct(),
        sample = sample,
        qualityProblems = quality,
        hardFailure = false
    )
}

private fun addQualityProblems(
    metrics: RunMetrics,
    samples: List<NightlySample>,
    orderSlackMinutes: Long,
    now: Instant,
    parts: MutableList<String>,
    quality: MutableSet<String>
) {
    val baseDates = medianOrNull(samples.map { it.dateShare })
    if (metrics.items > 0) {
        val droppedDates = metrics.dateShare == 0.0
        val fewerDates = baseDates != null &&
            baseDates - metrics.dateShare >= maxOf(SHARE_FLOOR, baseDates * 0.2)
        if (droppedDates || fewerDates) {
            parts += "fewer dates"
            if (metrics.dateShare > 0.0) quality += "fewer dates"
        }
    }
    val baseImages = medianOrNull(samples.map { it.imageShare })
    if (baseImages != null &&
        baseImages - metrics.imageShare >= maxOf(SHARE_FLOOR, baseImages * 0.2)
    ) {
        parts += "fewer images"
        quality += "fewer images"
    }
    val chars = metrics.articleChars
    val baseChars = medianOrNull(
        samples.mapNotNull { it.articleChars }.map { it.toDouble() }
    )
    if (chars != null && baseChars != null &&
        chars < baseChars * ARTICLE_SHARE && baseChars - chars >= 100
    ) {
        parts += "shorter articles"
        quality += "shorter articles"
    }
    val baseRejects = medianOrNull(samples.map { it.rejectShare })
    if (metrics.rejected > 0 && baseRejects != null &&
        metrics.rejectShare - baseRejects >= maxOf(0.1, baseRejects * 0.5)
    ) {
        parts += "more rejections"
        quality += "more rejections"
    }
    if (newestTooOld(metrics, samples, now)) parts += "newest story too old"
    val orders = samples.mapNotNull { it.orderMinutes }
    val baseOrder = medianOrNull(orders.map { it.toDouble() })
    val relative = if (baseOrder != null) {
        baseOrder + maxOf(60.0, baseOrder * 0.5)
    } else {
        60.0
    }
    val threshold = maxOf(orderSlackMinutes.toDouble(), relative)
    metrics.orderEntries.forEach { (list, minutes) ->
        if (minutes > 0 && minutes > threshold) {
            val label = "order ($list)"
            parts += label
            quality += label
        }
    }
}

private fun newestTooOld(
    metrics: RunMetrics,
    samples: List<NightlySample>,
    now: Instant
): Boolean {
    val newest = metrics.newestAt ?: return false
    val ages = samples.mapNotNull { it.newestAgeMinutes }
    val gaps = samples.mapNotNull { it.storyGapMinutes } +
        listOfNotNull(metrics.storyGapMinutes)
    if (ages.isEmpty() && gaps.isEmpty()) return false
    val age = Duration.between(newest, now).toMinutes().coerceAtLeast(0)
    val usualGap = medianOrNull(gaps.map { it.toDouble() }) ?: 0.0
    val usualAge = medianOrNull(ages.map { it.toDouble() }) ?: 0.0
    val threshold = maxOf(
        QUIET_MINUTES.toDouble(),
        usualGap * 3.0,
        usualAge * 2.0
    )
    return age > threshold
}

internal fun metricsOf(line: CheckLine, now: Instant): RunMetrics {
    val lists = (line.latest + line.history).filter { it.list != "none" && it.ok }
    val latestLists = line.latest.filter {
        it.list != "none" && it.ok && !it.previousIssue
    }
    val items = lists.sumOf { it.items }
    val rejected = lists.sumOf { it.rejected }
    val dates = lists.sumOf { it.dates }
    val images = lists.sumOf { it.images }
    val newestAt = latestLists.mapNotNull { entry ->
        entry.newestAt?.let { value -> runCatching { Instant.parse(value) }.getOrNull() }
    }.maxOrNull()
    val articleChars = medianOrNull(
        line.articles.filter { it.ok }.map { it.textLength.toDouble() }
    )?.toInt()
    val articleFailShare = if (line.articles.isEmpty()) {
        0.0
    } else {
        line.articles.count { !it.ok }.toDouble() / line.articles.size.toDouble()
    }
    val storyGap = medianOrNull(
        latestLists.mapNotNull { it.storyGapMinutes }.map { it.toDouble() }
    )?.toLong()
    val orderEntries = linkedMapOf<String, Long>()
    line.latest.forEach { entry ->
        if (entry.list != "none" && entry.ok) {
            orderEntries["latest ${entry.list}"] = entry.orderMinutes
        }
    }
    line.history.forEach { entry ->
        if (entry.list != "none" && entry.ok) {
            val label = "history ${entry.list}"
            orderEntries[label] = maxOf(orderEntries[label] ?: 0L, entry.orderMinutes)
        }
    }
    val orders = orderEntries.values.filter { it > 0 }
    return RunMetrics(
        items = items,
        rejected = rejected,
        dateShare = if (items == 0) 0.0 else dates.toDouble() / items.toDouble(),
        imageShare = if (items == 0) 0.0 else images.toDouble() / items.toDouble(),
        rejectShare = if (items + rejected == 0) {
            0.0
        } else {
            rejected.toDouble() / (items + rejected).toDouble()
        },
        articleChars = articleChars,
        articleFailShare = articleFailShare,
        newestAt = newestAt,
        newestAgeMinutes = newestAt?.let {
            Duration.between(it, now).toMinutes().coerceAtLeast(0)
        },
        storyGapMinutes = storyGap,
        orderMinutes = orders.maxOrNull(),
        orderEntries = orderEntries.toList()
    )
}

internal fun medianOrNull(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    return sorted[sorted.size / 2]
}
