package xyz.navinda.ceylonnews.sources.tools

import java.time.Instant

private const val MAX_SAMPLES = 30
private const val ACCEPT_REPEATS = 7

internal fun evaluateNightly(
    day: String,
    now: Instant,
    expectedIds: List<String>,
    lines: Map<String, CheckLine>,
    previous: NightlyState,
    sendAlert: (NightlyAlert) -> Boolean = { true },
    maxSamples: Int = MAX_SAMPLES
): NightlyEvaluation {
    if (expectedIds.any { id -> id !in lines }) {
        return NightlyEvaluation(previous, emptyMap(), emptyList(), bad = true, interrupted = true)
    }
    if (previous.lastDay == day) {
        val problems = expectedIds.associateWith { id ->
            val line = lines.getValue(id)
            if (line.connection) {
                listOf("no connection")
            } else {
                assessLine(
                    line,
                    previous.pipelines[id] ?: PipelineNightlyState(),
                    now
                ).problems
            }
        }
        return NightlyEvaluation(
            previous,
            problems,
            emptyList(),
            bad = problems.values.any { it.isNotEmpty() },
            alreadyProcessed = true
        )
    }
    val ordered = expectedIds.map { lines.getValue(it) }
    val allFailed = ordered.isNotEmpty() && ordered.all { !it.ok }
    val allConnection = ordered.isNotEmpty() && ordered.all { it.connection }
    if (allFailed && (allConnection || ordered.size >= 3)) {
        return evaluateConnection(day, expectedIds, previous, sendAlert)
    }

    val alerts = mutableListOf<NightlyAlert>()
    val notices = mutableListOf<String>()
    var deliveryFailed = false
    var connectionAlerted = previous.connectionAlerted
    if (previous.connectionAlerted) {
        val alert = NightlyAlert(
            NightlyAlertKind.CONNECTION_RECOVERY,
            message = "Ceylon News nightly check: sources are reachable again. " +
                "Run: make sources-check"
        )
        if (sendAlert(alert)) {
            alerts += alert
            connectionAlerted = false
        } else {
            deliveryFailed = true
        }
    }
    val pipelines = previous.pipelines.toMutableMap()
    val problems = linkedMapOf<String, List<String>>()
    for (id in expectedIds) {
        val line = lines.getValue(id)
        val previousState = previous.pipelines[id] ?: PipelineNightlyState()
        val assessment = when {
            line.connection -> NightlyAssessment(
                problems = listOf("no connection"),
                sample = null,
                qualityProblems = emptySet(),
                hardFailure = true
            )

            else -> assessLine(line, previousState, now)
        }
        val found = assessment.problems
        problems[id] = found
        if (found.isEmpty()) {
            var alerted = previousState.alerted
            if (alerted) {
                val alert = NightlyAlert(
                    NightlyAlertKind.RECOVERY,
                    pipeline = id,
                    message = recoveryMessage(id)
                )
                if (sendAlert(alert)) {
                    alerts += alert
                    alerted = false
                } else {
                    deliveryFailed = true
                }
            }
            val samples = when (val sample = assessment.sample) {
                null -> previousState.samples
                else -> (previousState.samples + sample).takeLast(maxSamples)
            }
            pipelines[id] = if (alerted) {
                previousState.copy(
                    badRuns = 0,
                    problems = emptyList(),
                    problemRuns = emptyMap(),
                    repeatProblems = emptyList(),
                    repeatRuns = 0,
                    repeatSamples = emptyList(),
                    samples = samples,
                    lastDay = day
                )
            } else {
                PipelineNightlyState(
                    badRuns = 0,
                    alerted = false,
                    samples = samples,
                    lastDay = day
                )
            }
            continue
        }
        val priorAlerted = if (previousState.alerted &&
            previousState.alertedProblems.isEmpty()
        ) {
            previousState.problems
        } else {
            previousState.alertedProblems
        }
        val newlyAlertable = found.filter { problem ->
            (previousState.problemRuns[problem] ?: 0) + 1 >= alertAfterNights(problem) &&
                problem !in priorAlerted
        }
        var alerted = previousState.alerted
        val alertedProblems = priorAlerted.toMutableList()
        if (newlyAlertable.isNotEmpty()) {
            val alert = NightlyAlert(
                NightlyAlertKind.PROBLEM,
                pipeline = id,
                message = problemMessage(id, newlyAlertable)
            )
            if (sendAlert(alert)) {
                alerts += alert
                alerted = true
                alertedProblems += newlyAlertable
            } else {
                deliveryFailed = true
            }
        }
        val problemRuns = found.associateWith { problem ->
            (previousState.problemRuns[problem] ?: 0) + 1
        }
        val currentSample = assessment.sample
        val qualityOnly = !assessment.hardFailure &&
            found.all { it in assessment.qualityProblems }
        val allFoundWereAlerted = found.all { it in priorAlerted }
        val canRepeat = qualityOnly &&
            previousState.alerted &&
            allFoundWereAlerted &&
            previousState.problems == found &&
            currentSample != null
        val sameRepeat = canRepeat && previousState.repeatProblems == found
        val repeatRuns = when {
            canRepeat -> (if (sameRepeat) previousState.repeatRuns else 0) + 1
            else -> 0
        }
        val repeatSamples = if (canRepeat) {
            val earlier = if (sameRepeat) previousState.repeatSamples else emptyList()
            (earlier + requireNotNull(currentSample)).takeLast(ACCEPT_REPEATS)
        } else {
            emptyList()
        }
        if (canRepeat && repeatRuns >= ACCEPT_REPEATS) {
            notices += acceptanceNotice(id, found)
            problems[id] = emptyList()
            pipelines[id] = PipelineNightlyState(
                badRuns = 0,
                alerted = false,
                samples = repeatSamples.takeLast(maxSamples),
                lastDay = day
            )
            continue
        }
        pipelines[id] = previousState.copy(
            badRuns = previousState.badRuns + 1,
            alerted = alerted,
            problems = found,
            alertedProblems = alertedProblems,
            problemRuns = problemRuns,
            repeatProblems = if (canRepeat) found else emptyList(),
            repeatRuns = repeatRuns,
            repeatSamples = repeatSamples,
            lastDay = day
        )
    }
    val state = NightlyState(
        pipelines = pipelines,
        connectionBadRuns = 0,
        connectionAlerted = connectionAlerted,
        lastDay = day
    )
    val bad = problems.values.any { it.isNotEmpty() } || deliveryFailed
    return NightlyEvaluation(
        state,
        problems,
        alerts,
        bad,
        deliveryFailed = deliveryFailed,
        notices = notices
    )
}

private fun evaluateConnection(
    day: String,
    expectedIds: List<String>,
    previous: NightlyState,
    sendAlert: (NightlyAlert) -> Boolean
): NightlyEvaluation {
    val badRuns = previous.connectionBadRuns + 1
    var alerted = previous.connectionAlerted
    val alerts = mutableListOf<NightlyAlert>()
    var deliveryFailed = false
    if (badRuns >= 2 && !alerted) {
        val alert = NightlyAlert(
            NightlyAlertKind.CONNECTION_PROBLEM,
            message = "Ceylon News nightly check: every source failed, likely a " +
                "connection problem (${expectedIds.size} tried). Run: make sources-check"
        )
        if (sendAlert(alert)) {
            alerts += alert
            alerted = true
        } else {
            deliveryFailed = true
        }
    }
    val state = previous.copy(
        connectionBadRuns = badRuns,
        connectionAlerted = alerted,
        lastDay = day
    )
    val problems = expectedIds.associateWith { listOf("connection problem") }
    return NightlyEvaluation(
        state,
        problems,
        alerts,
        bad = true,
        connectionProblem = true,
        deliveryFailed = deliveryFailed
    )
}

private fun acceptanceNotice(pipeline: String, problems: List<String>): String {
    val shown = problemSummary(problems)
    return "Ceylon News nightly check: $pipeline accepted new usual values " +
        "for $shown after $ACCEPT_REPEATS nights."
}

private fun problemSummary(problems: List<String>): String = if (problems.size <= 3) {
    problems.joinToString(", ")
} else {
    problems.take(3).joinToString(", ") + " and ${problems.size - 3} more"
}

internal fun problemMessage(pipeline: String, problems: List<String>): String =
    "Ceylon News nightly check: $pipeline - ${problemSummary(problems)}. " +
        "Run: make sources-try ID=$pipeline"

internal fun recoveryMessage(pipeline: String): String =
    "Ceylon News nightly check: $pipeline recovered. " +
        "Run: make sources-check ID=$pipeline"
