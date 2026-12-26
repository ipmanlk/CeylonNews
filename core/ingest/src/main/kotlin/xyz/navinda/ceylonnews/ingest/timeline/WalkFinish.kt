package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/** Closes a walk with its next horizon, remaining set-aside sources and footer. */
internal suspend fun WalkRun.finish(): WalkOutcome {
    val sources = all.map { it.asSource() }
    val nextHorizon = horizonOnlyOlder(sources)
    val currentAside = aside.filterKeys { id -> eligible.any { it.id == id } }
    val footer = footer(currentAside, sources, nextHorizon)
    return WalkOutcome(
        horizon = nextHorizon,
        aside = currentAside,
        footer = footer,
        stop = stop ?: WalkStop.ENOUGH,
        sources = sources,
        requests = mainRequests,
        joinRequests = joinRequests
    )
}

private suspend fun WalkRun.footer(
    currentAside: Map<String, AsideReason>,
    sources: List<WalkSource>,
    nextHorizon: Instant
): FooterState {
    val names = sources.associate { it.id to it.name }
    val asideNames = currentAside.keys.mapNotNull { names[it] }
    val withoutHistory = sources.filter { !it.hasHistory() }.map { it.name }
    val allEnded = eligible.all { it.frontier() == Frontier.Ended }
    if (currentAside.isNotEmpty()) {
        val reasons = currentAside.values
        if (reasons.isNotEmpty() && reasons.all { it == AsideReason.BLOCKED }) {
            return FooterState.Blocked(request.network)
        }
        if (reasons.isNotEmpty() && reasons.all { it == AsideReason.DAILY_LIMIT }) {
            return FooterState.DailyLimit
        }
        val failed = reasons.all {
            it == AsideReason.FAILED || it == AsideReason.NO_PROGRESS
        }
        if (currentAside.size >= eligible.size && failed) {
            return FooterState.Failed(asideNames)
        }
        return FooterState.SomeSetAside(asideNames)
    }
    if (eligible.isEmpty() || (allEnded && eligible.isNotEmpty())) {
        return FooterState.End(withoutHistory)
    }
    if (request.hideRead && visibleBetween(nextHorizon, request.session.horizon) == 0 &&
        stop != WalkStop.END
    ) {
        return FooterState.NothingUnread
    }
    return when (stop) {
        WalkStop.REQUEST_LIMIT, WalkStop.ROUND_LIMIT, WalkStop.TIME_LIMIT ->
            FooterState.Loading

        else -> FooterState.None
    }
}

private fun WalkRun.horizonOnlyOlder(sources: List<WalkSource>): Instant {
    val active = sources.filter { source ->
        source.id in eligible.map { it.id } && source.id !in aside
    }
    if (active.isEmpty()) return horizon
    val newest = newestFrontier(active.map { it.frontier() })
    val at = frontierAt(newest)
    return if (at < horizon) at else horizon
}

internal fun atOrBelow(frontier: Frontier, horizon: Instant): Boolean =
    when (frontier) {
        Frontier.Ended -> true
        Frontier.Uncovered -> false
        is Frontier.At -> !frontier.at.isAfter(horizon)
    }

internal fun timedStory(item: Item): TimedStory =
    TimedStory(
        at = item.time?.at,
        precision = item.time?.precision ?: TimePrecision.EXACT,
        keys = item.keys
    )
