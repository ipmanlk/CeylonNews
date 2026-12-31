package xyz.navinda.ceylonnews.sources.tools

import java.io.PrintStream
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.StepProblem
import xyz.navinda.ceylonnews.ingest.timeline.StepStatus

private const val MIN_DATES = 0.9
private const val MIN_SHARE = 0.8

internal fun reportStep(
    listId: String,
    status: StepStatus,
    coverage: ListCoverage,
    olderPages: Int,
    out: PrintStream
) {
    val top = coverage.top
    val reach = top?.let { "down to ${it.oldestAt}" } ?: "without a range"
    when (status) {
        StepStatus.More -> out.println(
            "  app history ($listId) after $olderPages page(s): covers $reach; more available"
        )

        is StepStatus.Ended -> out.println(
            "  app history ($listId) after $olderPages page(s): $reach, ended " +
                "(${status.reason.name.lowercase()})"
        )

        is StepStatus.SetAside -> {
            if (status.problem == StepProblem.UNFINISHED) {
                out.println(
                    "  app history ($listId) after $olderPages page(s): covers $reach; " +
                        "the step used its request limit"
                )
            } else {
                out.println(
                    "  app history ($listId): set aside " +
                        "(${status.problem.name.lowercase()}) after $olderPages page(s)"
                )
            }
        }
    }
}

internal fun dropReread(pages: List<WalkPage>, pageOneLabel: String): List<WalkPage> =
    pages.filterNot { it.label == pageOneLabel }

internal fun reportRaw(
    history: History.Pages,
    walk: ListWalk,
    failures: MutableList<String>,
    out: PrintStream
) {
    if (!walk.walked) return
    val fieldPages = listOf(walk.pageOne) + walk.kept
    val storyPages = if (walk.latest != null) {
        listOf(
            WalkPage(
                label = "${walk.latest.label} page 1",
                stories = walkStories(
                    "${walk.latest.label} page 1",
                    walk.latest.items.filter { it.rejected == null }
                ),
                answerItems = walk.latest.items.size,
                rejected = walk.latest.items.count { it.rejected != null }
            )
        ) + walk.kept
    } else {
        listOf(walk.pageOne) + walk.kept
    }
    val sequence = storyPages.flatMap { it.stories }
    val order = measureOrder(sequence)
    reportOrder(walk.listId, history, order, failures, out)
    reportFields(walk.listId, fieldPages, history, failures, out)
    reportOverlap(walk.listId, walk.pageOne, walk.kept, failures, out)
    reportDistinct(walk.listId, fieldPages, failures, out)
    reportEnding(walk, out)
}

internal fun reportEnding(walk: ListWalk, out: PrintStream) {
    val status = walk.status ?: StepStatus.More
    val listId = walk.listId
    if (status !is StepStatus.Ended) {
        out.println(
            "  ending ($listId): not reached in ${walk.olderPages} page(s); " +
                "the list claimed no end"
        )
        return
    }
    val empty = walk.kept.any { it.answerItems == 0 }
    val repeats = walk.kept.zipWithNext().any { (first, second) ->
        val ids = orderedIdentities(first.stories)
        ids.isNotEmpty() && ids == orderedIdentities(second.stories)
    }
    val proof = when {
        empty -> "proven by an empty page"
        repeats -> "proven because the source repeated its last page"
        else -> "the answer reported the end itself"
    }
    out.println(
        "  ending ($listId): pass - ended (${status.reason.name.lowercase()}) " +
            "after ${walk.olderPages} page(s), $proof"
    )
}

internal fun reportOrder(
    listId: String,
    history: History.Pages,
    order: OrderMeasurement,
    failures: MutableList<String>,
    out: PrintStream
) {
    val current = history.orderSlackMinutes.toLong()
    val suggested = order.suggestedMinutes
    if (order.pair == null) {
        out.println("  order ($listId): every dated story is in order; suggests 0 minutes")
        return
    }
    val pair = order.pair
    val evidence =
        "\"${pair.earlier.title}\" on ${pair.earlier.page} (${pair.earlier.at}) " +
            "sits above \"${pair.later.title}\" on ${pair.later.page} (${pair.later.at})"
    val outlierNote = if (order.outliers.isEmpty()) {
        ""
    } else {
        " (left out ${order.outliers.size} odd story/stories)"
    }
    out.println(
        "  order ($listId): largest distance ${describe(order.distance)}; $evidence$outlierNote"
    )
    out.println("  order ($listId): suggests order_slack_minutes=$suggested; current $current")
    if (suggested > current) {
        failures +=
            "order ($listId): ${describe(order.distance)} out of place " +
            "($evidence); order_slack_minutes is $current, needs $suggested"
    }
}

internal fun reportFields(
    listId: String,
    pages: List<WalkPage>,
    history: History.Pages,
    failures: MutableList<String>,
    out: PrintStream
) {
    val gaps = fieldGaps(pages)
    val total = pages.sumOf { it.stories.size }
    val dated = total - gaps.undated.size
    val datedShare = share(dated, total)
    val dateOk = total == 0 || datedShare >= MIN_DATES
    out.println(
        "  dates ($listId): ${percent(datedShare)} dated ($dated/$total); " +
            if (dateOk) "pass" else "FAIL, needs 90%"
    )
    if (!dateOk) {
        failures +=
            "dates ($listId): only ${percent(datedShare)} of stories dated; " +
            titlesOf(gaps.undated)
    }
    if (history.joinsHome) {
        val titled = total - gaps.untitled.size
        val titledShare = share(titled, total)
        val titleOk = total == 0 || titledShare >= MIN_DATES
        out.println(
            "  titles ($listId): ${percent(
                titledShare
            )} titled from the list ($titled/$total); " +
                if (titleOk) "pass" else "FAIL, needs 90%"
        )
        if (!titleOk) {
            failures +=
                "titles ($listId): only ${percent(titledShare)} come straight from the list; " +
                titlesOf(gaps.untitled)
        }
    }
}

internal fun reportOverlap(
    listId: String,
    pageOne: WalkPage,
    kept: List<WalkPage>,
    failures: MutableList<String>,
    out: PrintStream
) {
    val newest = pageOne.stories.map { it.identity }.toSet()
    if (newest.isNotEmpty()) {
        val repeat = kept.firstOrNull { page ->
            page.stories.map { it.identity }.toSet() == newest
        }
        if (repeat != null) {
            failures +=
                "overlap ($listId): ${repeat.label} repeats page 1 (${titlesOf(
                    repeat.stories
                )})"
            out.println(
                "  overlap ($listId): FAIL - ${repeat.label} repeats page 1 " +
                    "(${titlesOf(repeat.stories)})"
            )
            return
        }
    }
    var found = false
    var boundary = 0
    for (index in 1 until kept.size) {
        val shared = sharedStories(kept[index - 1], kept[index])
        if (shared.isEmpty()) continue
        val sizes = kept[index].stories.size to kept[index - 1].stories.size
        val same = shared.size == sizes.first && sizes.first == sizes.second
        if (same) {
            out.println(
                "  overlap ($listId): ${kept[index].label} repeats " +
                    "${kept[index - 1].label}; the app treats this as the end"
            )
            continue
        }
        val smaller = minOf(sizes.first, sizes.second)
        if (shared.size >= maxOf(3, (smaller + 1) / 2)) {
            found = true
            failures +=
                "overlap ($listId): ${kept[index].label} shares ${shared.size} " +
                "stor${if (shared.size == 1) "y" else "ies"} with " +
                "${kept[index - 1].label} (${titlesOf(shared)})"
        } else {
            boundary += shared.size
        }
    }
    if (boundary > 0) {
        out.println(
            "  overlap ($listId): $boundary stor" +
                "${if (boundary == 1) "y repeats" else "ies repeat"} at the page " +
                "boundaries, which the overlap allows"
        )
    } else if (!found) {
        out.println("  overlap ($listId): no page repeats another")
    }
}

internal fun reportDistinct(
    listId: String,
    pages: List<WalkPage>,
    failures: MutableList<String>,
    out: PrintStream
) {
    val repeatedInPage = pages.mapNotNull { page ->
        val repeated = repeatedStories(page)
        if (repeated.isEmpty()) null else page.label to repeated
    }
    val seen = mutableMapOf<String, Triple<Int, WalkStory, Int>>()
    val farApart = mutableListOf<Pair<WalkStory, WalkStory>>()
    val adjacent = mutableListOf<WalkStory>()
    val endRepeats = mutableListOf<WalkStory>()
    pages.forEachIndexed { index, page ->
        for (story in page.stories) {
            val first = seen[story.identity]
            if (first == null) {
                seen[story.identity] = Triple(index, story, page.stories.size)
            } else if (index - first.first > 1) {
                val (_, firstStory, firstSize) = first
                if (page.stories.size >= 3 && firstSize >= 3) {
                    farApart += firstStory to story
                } else {
                    endRepeats += story
                }
            } else {
                adjacent += story
            }
        }
    }
    val problems = mutableListOf<String>()
    repeatedInPage.forEach { (label, repeated) ->
        problems += "distinct ($listId): $label repeats ${titlesOf(repeated)}"
    }
    farApart.take(3).forEach { (first, second) ->
        problems +=
            "distinct ($listId): \"${second.title}\" on ${second.page} also appears " +
            "on ${first.page}"
    }
    if (problems.isEmpty()) {
        val count = seen.size
        val notes = listOfNotNull(
            adjacent.takeIf { it.isNotEmpty() }?.let {
                "${it.size} repeat${if (it.size == 1) "s" else ""} next to its page"
            },
            endRepeats.takeIf { it.isNotEmpty() }?.let {
                "${it.size} repeat${if (it.size == 1) "s" else ""} while the end was checked"
            }
        )
        if (notes.isEmpty()) {
            out.println("  distinct ($listId): $count stories, no repeats")
        } else {
            out.println(
                "  distinct ($listId): $count stories; " + notes.joinToString(", ") +
                    ", which the page boundary and end checks explain"
            )
        }
        return
    }
    failures += problems
    out.println(
        "  distinct ($listId): FAIL - ${repeatedInPage.size} page(s) repeat a story, " +
            "${farApart.size} repeat far from their first page"
    )
}

internal fun reportCovers(
    recipe: Recipe,
    latestAnswers: List<LatestAnswer>,
    walks: List<ListWalk>,
    failures: MutableList<String>,
    out: PrintStream
) {
    for (latest in latestAnswers.filter { it.covers.isNotEmpty() }) {
        for (listId in latest.covers) {
            val walk = walks.firstOrNull { it.listId == listId } ?: continue
            val dated = latest.items.filter { it.rejected == null && it.time != null }
            if (dated.isEmpty()) {
                out.println("  covers ($listId): latest has no dated stories; not checked")
                continue
            }
            val newest = dated.map { identityOf(it) }.toSet()
            val oldest = dated.minOf { it.time?.at ?: Instant.MIN }
            val inPeriod = (listOf(walk.pageOne) + walk.kept)
                .flatMap { it.stories }
                .filter { it.at != null && !it.at.isBefore(oldest) }
            val missing = inPeriod.filter { it.identity !in newest }
            if (missing.isEmpty()) {
                out.println(
                    "  covers ($listId): pass - ${inPeriod.size} walked list stories in " +
                        "the latest period are all in ${latest.label}"
                )
            } else {
                failures +=
                    "covers ($listId): ${missing.size} stor" +
                    "${if (missing.size == 1) "y" else "ies"} in the lists " +
                    "(${titlesOf(missing)}) never appear in ${latest.label}"
                out.println(
                    "  covers ($listId): FAIL - ${titlesOf(missing)} " +
                        "not in ${latest.label}"
                )
            }
        }
    }
    val sameAs = recipe.latest is Listing.SameAsHistory
    if (sameAs) {
        out.println("  covers: latest is the first history page, so the claims hold")
        return
    }
    val historyStories = walks.flatMap { listOf(it.pageOne) + it.kept }
        .flatMap { it.stories }
        .filter { it.at != null }
    if (historyStories.isEmpty() || latestAnswers.isEmpty()) {
        out.println("  latest share: no dated history stories to compare")
        return
    }
    val oldest = historyStories.minOf { it.at ?: Instant.MIN }
    val ids = historyStories.map { it.identity }.toSet()
    for (latest in latestAnswers) {
        val period = latest.items.filter {
            it.rejected == null && it.time?.at?.let { at -> !at.isBefore(oldest) } == true
        }
        if (period.isEmpty()) {
            out.println("  latest share (${latest.listId}): no stories in the shared period")
            continue
        }
        val present = period.count { identityOf(it) in ids }
        val value = share(present, period.size)
        val text = "${percent(value)} ($present/${period.size})"
        if (value < MIN_SHARE) {
            out.println(
                "  latest share (${latest.listId}): WARNING $text; " +
                    "add lists to cover the newest stories"
            )
        } else {
            out.println("  latest share (${latest.listId}): $text; pass")
        }
    }
}
