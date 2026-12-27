package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightlyEvaluatorTest {
    private val baseNow = Instant.parse("2026-12-26T01:00:00Z")

    private val baseline = NightlySample(
        items = 20,
        dateShare = 1.0,
        imageShare = 0.5,
        rejectShare = 0.0,
        articleChars = 2000,
        newestAgeMinutes = 120,
        storyGapMinutes = 60,
        orderMinutes = 0
    )

    private fun list(
        listId: String = "main",
        ok: Boolean = true,
        items: Int = 20,
        rejected: Int = 0,
        dates: Int = 20,
        images: Int = 10,
        newestAt: String? = "2026-12-25T23:00:00Z",
        gap: Long? = 60,
        order: Long = 0,
        failure: String? = null,
        failureKind: String? = null
    ) = CheckList(
        list = listId,
        ok = ok,
        answerItems = items + rejected,
        items = items,
        rejected = rejected,
        end = if (ok) "end" else null,
        failure = failure,
        failureKind = failureKind,
        dates = dates,
        images = images,
        newestAt = newestAt,
        storyGapMinutes = gap,
        orderMinutes = order
    )

    private fun line(
        pipeline: String = "alpha/en",
        latest: List<CheckList> = listOf(list()),
        history: List<CheckList> = emptyList(),
        articles: List<CheckArticle> = listOf(
            CheckArticle(
                url = "https://example.test/a",
                ok = true,
                textLength = 2000,
                blocks = 3,
                hasImage = true
            )
        ),
        ok: Boolean = latest.all { it.ok } && history.all { it.ok } && articles.all { it.ok },
        failures: List<String> = emptyList(),
        connection: Boolean = false,
        orderSlack: Long = 5
    ) = CheckLine(
        pipeline = pipeline,
        name = pipeline,
        language = "en",
        host = "example.test",
        checkedAt = baseNow.toString(),
        ok = ok,
        latest = latest,
        history = history,
        articles = articles,
        failures = failures,
        connection = connection,
        orderSlackMinutes = orderSlack
    )

    private fun cleanLine(now: Instant, pipeline: String = "alpha/en"): CheckLine =
        line(
            pipeline = pipeline,
            latest = listOf(
                list(newestAt = now.minusSeconds(3600).toString())
            )
        )

    private fun noItemsLine(now: Instant, pipeline: String = "alpha/en"): CheckLine =
        line(
            pipeline = pipeline,
            latest = listOf(
                list(
                    items = 0,
                    dates = 0,
                    images = 0,
                    newestAt = null,
                    gap = null
                )
            ),
            articles = emptyList(),
            ok = false,
            failures = listOf("articles: the newest list had no accepted stories")
        )

    @Test
    fun `a clean run records a baseline sample without problems`() {
        val result = problemsFor(cleanLine(baseNow), PipelineNightlyState(), baseNow)
        assertTrue(result.first.toString(), result.first.isEmpty())
        assertNotNull(result.second)
        assertEquals(20, result.second?.items)
    }

    @Test
    fun `every quality problem and history order is named`() {
        val current = line(
            latest = listOf(
                list(
                    items = 20,
                    rejected = 10,
                    dates = 10,
                    images = 0,
                    newestAt = baseNow.minusSeconds(6L * 86400).toString(),
                    gap = 60
                )
            ),
            history = listOf(
                list(
                    items = 0,
                    dates = 0,
                    images = 0,
                    newestAt = null,
                    gap = null,
                    order = 180
                )
            ),
            articles = listOf(
                CheckArticle(
                    url = "https://example.test/a",
                    ok = true,
                    textLength = 1000,
                    blocks = 2,
                    hasImage = true
                )
            ),
            orderSlack = 5
        )
        val result = problemsFor(
            current,
            PipelineNightlyState(samples = listOf(baseline)),
            baseNow
        )
        assertNotNull(result.second)
        assertEquals(
            listOf(
                "fewer dates",
                "fewer images",
                "shorter articles",
                "more rejections",
                "newest story too old",
                "order (history main)"
            ),
            result.first
        )
    }

    @Test
    fun `hard failures and empty latest lists name the failing part`() {
        val empty = noItemsLine(baseNow)
        assertEquals(
            listOf("latest (main): no items"),
            problemsFor(empty, PipelineNightlyState(), baseNow).first
        )
        val failedLatest = line(
            latest = listOf(
                list(ok = false, items = 0, dates = 0, images = 0, newestAt = null, gap = null)
            ),
            articles = emptyList(),
            ok = false,
            failures = listOf("latest (main): http")
        )
        assertEquals(
            listOf("latest (main) failed"),
            problemsFor(failedLatest, PipelineNightlyState(), baseNow).first
        )
        val failedArticle = line(
            articles = listOf(
                CheckArticle(url = "u", ok = false, failure = "parse", failureKind = "parse")
            ),
            ok = false,
            failures = listOf("article 1: parse")
        )
        assertEquals(
            listOf("article 1 failed"),
            problemsFor(failedArticle, PipelineNightlyState(), baseNow).first
        )
        val failedHistory = line(
            history = listOf(
                list(ok = false, items = 0, dates = 0, images = 0, newestAt = null, gap = null)
            ),
            ok = false,
            failures = listOf("history (main): http")
        )
        assertEquals(
            listOf("history (main) failed"),
            problemsFor(failedHistory, PipelineNightlyState(), baseNow).first
        )
        val unbuilt = line(
            latest = emptyList(),
            articles = emptyList(),
            ok = false,
            failures = listOf("the pipeline could not be built")
        )
        assertEquals(
            listOf("recipe could not be built"),
            problemsFor(unbuilt, PipelineNightlyState(), baseNow).first
        )
    }

    @Test
    fun `two bad runs alert once and a clean run recovers once`() {
        val alerts = mutableListOf<NightlyAlert>()
        var state = NightlyState()
        fun night(day: String, line: CheckLine): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to line),
                previous = state,
                sendAlert = { alert ->
                    alerts += alert
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        val first = night("2026-12-01", cleanLine(Instant.parse("2026-12-01T01:00:00Z")))
        assertFalse(first.bad)
        assertTrue(alerts.isEmpty())
        val oneBad = night("2026-12-02", noItemsLine(Instant.parse("2026-12-02T01:00:00Z")))
        assertTrue(oneBad.bad)
        assertEquals(1, state.pipelines.getValue("alpha/en").badRuns)
        assertTrue(alerts.isEmpty())
        val twoBad = night("2026-12-03", noItemsLine(Instant.parse("2026-12-03T01:00:00Z")))
        assertTrue(twoBad.bad)
        assertEquals(1, alerts.size)
        val alert = alerts.single()
        assertEquals(NightlyAlertKind.PROBLEM, alert.kind)
        assertEquals("alpha/en", alert.pipeline)
        assertTrue(alert.message.contains("alpha/en"))
        assertTrue(alert.message.contains("latest (main): no items"))
        assertTrue(alert.message.contains("make sources-try ID=alpha/en"))
        assertFalse(alert.message.contains("\n"))
        val rerun = evaluateNightly(
            day = "2026-12-03",
            now = Instant.parse("2026-12-03T23:00:00Z"),
            expectedIds = listOf("alpha/en"),
            lines = mapOf(
                "alpha/en" to noItemsLine(Instant.parse("2026-12-03T23:00:00Z"))
            ),
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        assertTrue(rerun.alreadyProcessed)
        assertEquals(state, rerun.state)
        assertEquals(1, alerts.size)
        val thirdBad = night("2026-12-04", noItemsLine(Instant.parse("2026-12-04T01:00:00Z")))
        assertTrue(thirdBad.bad)
        assertEquals(1, alerts.size)
        val fixed = night("2026-12-05", cleanLine(Instant.parse("2026-12-05T01:00:00Z")))
        assertFalse(fixed.bad)
        assertEquals(2, alerts.size)
        assertEquals(NightlyAlertKind.RECOVERY, alerts[1].kind)
        assertTrue(alerts[1].message.contains("alpha/en recovered"))
        assertTrue(alerts[1].message.contains("make sources-check ID=alpha/en"))
        val nextClean = night("2026-12-06", cleanLine(Instant.parse("2026-12-06T01:00:00Z")))
        assertFalse(nextClean.bad)
        assertEquals(2, alerts.size)
    }

    @Test
    fun `a failed alert delivery is tried again on the next bad run`() {
        val alerts = mutableListOf<NightlyAlert>()
        var state = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(
                    badRuns = 1,
                    problems = listOf("latest (main): no items"),
                    problemRuns = mapOf("latest (main): no items" to 1),
                    samples = listOf(baseline)
                )
            )
        )
        val now = Instant.parse("2026-12-10T01:00:00Z")
        val refused = evaluateNightly(
            day = "2026-12-10",
            now = now,
            expectedIds = listOf("alpha/en"),
            lines = mapOf("alpha/en" to noItemsLine(now)),
            previous = state,
            sendAlert = { false }
        )
        assertTrue(refused.alerts.isEmpty())
        assertTrue(refused.bad)
        assertFalse(refused.state.pipelines.getValue("alpha/en").alerted)
        state = refused.state
        val tried = evaluateNightly(
            day = "2026-12-11",
            now = now.plusSeconds(86400),
            expectedIds = listOf("alpha/en"),
            lines = mapOf("alpha/en" to noItemsLine(now.plusSeconds(86400))),
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        assertEquals(1, alerts.size)
        assertEquals(NightlyAlertKind.PROBLEM, alerts.single().kind)
        assertTrue(tried.state.pipelines.getValue("alpha/en").alerted)
    }

    @Test
    fun `an alert with no command is not recorded and a later command sends it`() {
        val output = ByteArrayOutputStream()
        val out = PrintStream(output, true, StandardCharsets.UTF_8)
        val unset = AlertCommand(out, command = null)::send
        val configured = AlertCommand(out, command = "/bin/sh -c 'exit 0'")::send
        val previous = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(
                    badRuns = 1,
                    problems = listOf("latest (main): no items"),
                    problemRuns = mapOf("latest (main): no items" to 1),
                    samples = listOf(baseline)
                )
            )
        )
        val now = Instant.parse("2026-12-10T01:00:00Z")
        val unsent = evaluateNightly(
            day = "2026-12-10",
            now = now,
            expectedIds = listOf("alpha/en"),
            lines = mapOf("alpha/en" to noItemsLine(now)),
            previous = previous,
            sendAlert = unset
        )
        assertFalse(unsent.state.pipelines.getValue("alpha/en").alerted)
        assertTrue(unsent.bad)
        assertTrue(output.toString(StandardCharsets.UTF_8).contains("No alert was sent"))

        val sent = mutableListOf<NightlyAlert>()
        val later = evaluateNightly(
            day = "2026-12-11",
            now = now.plusSeconds(86400),
            expectedIds = listOf("alpha/en"),
            lines = mapOf("alpha/en" to noItemsLine(now.plusSeconds(86400))),
            previous = unsent.state,
            sendAlert = { alert ->
                sent += alert
                configured(alert)
            }
        )
        assertEquals(1, sent.size)
        assertEquals(NightlyAlertKind.PROBLEM, sent.single().kind)
        assertTrue(later.state.pipelines.getValue("alpha/en").alerted)
    }

    @Test
    fun `an interrupted run keeps state and sends nothing`() {
        val previous = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(
                    badRuns = 1,
                    samples = listOf(baseline)
                )
            ),
            lastDay = "2026-12-01"
        )
        val alerts = mutableListOf<NightlyAlert>()
        val evaluation = evaluateNightly(
            day = "2026-12-02",
            now = baseNow,
            expectedIds = listOf("alpha/en", "beta/en"),
            lines = mapOf("alpha/en" to noItemsLine(baseNow)),
            previous = previous,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        assertTrue(evaluation.interrupted)
        assertTrue(evaluation.bad)
        assertEquals(previous, evaluation.state)
        assertTrue(evaluation.alerts.isEmpty())
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `one unreachable source alerts after two nights and recovers`() {
        val previousAlpha = PipelineNightlyState(
            badRuns = 0,
            samples = listOf(baseline)
        )
        var state = NightlyState(pipelines = mapOf("alpha/en" to previousAlpha))
        val alerts = mutableListOf<NightlyAlert>()
        fun disconnected(now: Instant): CheckLine = line(
            pipeline = "alpha/en",
            latest = listOf(
                list(
                    ok = false,
                    items = 0,
                    dates = 0,
                    images = 0,
                    newestAt = null,
                    gap = null,
                    failureKind = "timeout"
                )
            ),
            articles = emptyList(),
            ok = false,
            failures = listOf("latest (main): timeout"),
            connection = true
        )
        fun night(day: String, alpha: (Instant) -> CheckLine): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en", "beta/en"),
                lines = mapOf(
                    "alpha/en" to alpha(now),
                    "beta/en" to cleanLine(now, "beta/en")
                ),
                previous = state,
                sendAlert = { alertItem ->
                    alerts += alertItem
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        val first = night("2026-12-02", ::disconnected)
        assertEquals(listOf("no connection"), first.problems["alpha/en"])
        assertEquals(1, state.pipelines.getValue("alpha/en").badRuns)
        assertEquals(listOf(baseline), state.pipelines.getValue("alpha/en").samples)
        assertTrue(alerts.isEmpty())
        val second = night("2026-12-03", ::disconnected)
        assertEquals(1, alerts.size)
        assertEquals(NightlyAlertKind.PROBLEM, alerts.single().kind)
        assertEquals("alpha/en", alerts.single().pipeline)
        assertTrue(alerts.single().message.contains("no connection"))
        assertTrue(alerts.single().message.contains("make sources-try ID=alpha/en"))
        assertEquals(2, second.state.pipelines.getValue("alpha/en").badRuns)
        val third = night("2026-12-04", ::disconnected)
        assertTrue(third.bad)
        assertEquals(1, alerts.size)
        val recovered = night("2026-12-05") { now -> cleanLine(now, "alpha/en") }
        assertFalse(recovered.bad)
        assertEquals(2, alerts.size)
        assertEquals(NightlyAlertKind.RECOVERY, alerts[1].kind)
        assertTrue(alerts[1].message.contains("alpha/en recovered"))
        assertEquals(0, state.pipelines.getValue("alpha/en").badRuns)
        assertFalse(state.pipelines.getValue("alpha/en").alerted)
    }

    @Test
    fun `every source failing reports one connection problem and one recovery`() {
        val ids = listOf("a/en", "b/en", "c/en")
        val alerts = mutableListOf<NightlyAlert>()
        var state = NightlyState(
            pipelines = mapOf(
                "a/en" to PipelineNightlyState(
                    badRuns = 1,
                    samples = listOf(baseline)
                )
            )
        )
        fun failed(id: String, connection: Boolean): CheckLine = line(
            pipeline = id,
            latest = listOf(
                list(
                    ok = false,
                    items = 0,
                    dates = 0,
                    images = 0,
                    newestAt = null,
                    gap = null,
                    failureKind = if (connection) "network" else "http"
                )
            ),
            articles = emptyList(),
            ok = false,
            failures = listOf("latest (main): failed"),
            connection = connection
        )
        fun allClean(now: Instant): Map<String, CheckLine> =
            ids.associateWith { cleanLine(now, it) }

        val night1 = Instant.parse("2026-12-02T01:00:00Z")
        val first = evaluateNightly(
            day = "2026-12-02",
            now = night1,
            expectedIds = ids,
            lines = ids.associateWith { failed(it, it != "c/en") },
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        state = first.state
        assertTrue(first.connectionProblem)
        assertTrue(alerts.isEmpty())
        assertEquals(1, state.connectionBadRuns)
        assertEquals(1, state.pipelines.getValue("a/en").badRuns)
        assertEquals(listOf(baseline), state.pipelines.getValue("a/en").samples)
        val second = evaluateNightly(
            day = "2026-12-03",
            now = night1.plusSeconds(86400),
            expectedIds = ids,
            lines = ids.associateWith { failed(it, it != "c/en") },
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        state = second.state
        assertEquals(1, alerts.size)
        assertEquals(NightlyAlertKind.CONNECTION_PROBLEM, alerts.single().kind)
        assertNull(alerts.single().pipeline)
        assertTrue(alerts.single().message.contains("connection problem"))
        assertTrue(alerts.single().message.contains("3 tried"))
        assertTrue(alerts.single().message.contains("make sources-check"))
        val third = evaluateNightly(
            day = "2026-12-04",
            now = night1.plusSeconds(2 * 86400),
            expectedIds = ids,
            lines = ids.associateWith { failed(it, true) },
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        state = third.state
        assertEquals(1, alerts.size)
        val restored = evaluateNightly(
            day = "2026-12-05",
            now = night1.plusSeconds(3 * 86400),
            expectedIds = ids,
            lines = allClean(night1.plusSeconds(3 * 86400)),
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        state = restored.state
        assertEquals(2, alerts.size)
        assertEquals(NightlyAlertKind.CONNECTION_RECOVERY, alerts[1].kind)
        assertTrue(alerts[1].message.contains("reachable again"))
        assertFalse(state.connectionAlerted)
        val again = evaluateNightly(
            day = "2026-12-06",
            now = night1.plusSeconds(4 * 86400),
            expectedIds = ids,
            lines = allClean(night1.plusSeconds(4 * 86400)),
            previous = state,
            sendAlert = { alertItem ->
                alerts += alertItem
                true
            }
        )
        assertEquals(2, alerts.size)
        assertFalse(again.bad)
    }

    @Test
    fun `weekly and quiet sources are judged by their own rhythm`() {
        val weekly = line(
            latest = listOf(
                list(
                    items = 20,
                    dates = 20,
                    images = 10,
                    newestAt = baseNow.minusSeconds(8L * 86400).toString(),
                    gap = 7L * 24 * 60
                )
            )
        )
        val weeklyResult = problemsFor(weekly, PipelineNightlyState(), baseNow)
        assertTrue(weeklyResult.first.toString(), weeklyResult.first.isEmpty())

        val quietBaseline = baseline.copy(
            storyGapMinutes = 24 * 60,
            newestAgeMinutes = 3L * 24 * 60
        )
        val quiet = line(
            latest = listOf(
                list(
                    newestAt = baseNow.minusSeconds(5L * 86400).toString(),
                    gap = 24 * 60
                )
            )
        )
        val quietResult = problemsFor(
            quiet,
            PipelineNightlyState(samples = listOf(quietBaseline)),
            baseNow
        )
        assertTrue(quietResult.first.toString(), quietResult.first.isEmpty())

        val stopped = line(
            latest = listOf(
                list(
                    newestAt = baseNow.minusSeconds(4L * 86400).toString(),
                    gap = 60
                )
            )
        )
        val stoppedResult = problemsFor(
            stopped,
            PipelineNightlyState(samples = listOf(baseline)),
            baseNow
        )
        assertEquals(listOf("newest story too old"), stoppedResult.first)
    }

    @Test
    fun `a new problem alerts after its own two bad nights`() {
        val alerts = mutableListOf<NightlyAlert>()
        var state = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(samples = listOf(baseline))
            )
        )
        fun night(day: String, makeLine: (Instant) -> CheckLine): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to makeLine(now)),
                previous = state,
                sendAlert = { alertItem ->
                    alerts += alertItem
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        fun fewerImages(now: Instant): CheckLine = line(
            latest = listOf(
                list(images = 0, newestAt = now.minusSeconds(3600).toString())
            )
        )
        fun latestBroken(now: Instant): CheckLine = line(
            latest = listOf(
                list(
                    ok = false,
                    items = 0,
                    dates = 0,
                    images = 0,
                    newestAt = null,
                    gap = null,
                    failureKind = "parse"
                )
            ),
            articles = emptyList(),
            ok = false,
            failures = listOf("latest (main): parse")
        )
        night("2026-12-01", ::fewerImages)
        assertTrue(alerts.isEmpty())
        night("2026-12-02", ::fewerImages)
        assertEquals(1, alerts.size)
        assertTrue(alerts.single().message.contains("fewer images"))
        val third = night("2026-12-03", ::fewerImages)
        assertTrue(third.bad)
        assertEquals(1, alerts.size)
        val newFirst = night("2026-12-04", ::latestBroken)
        assertTrue(newFirst.bad)
        assertEquals(1, alerts.size)
        assertTrue(state.pipelines.getValue("alpha/en").alerted)
        night("2026-12-05", ::latestBroken)
        assertEquals(2, alerts.size)
        val secondAlert = alerts[1]
        assertEquals(NightlyAlertKind.PROBLEM, secondAlert.kind)
        assertTrue(secondAlert.message, secondAlert.message.contains("latest (main) failed"))
        assertTrue(
            secondAlert.message,
            secondAlert.message.contains("make sources-try ID=alpha/en")
        )
        val repeated = night("2026-12-06", ::latestBroken)
        assertTrue(repeated.bad)
        assertEquals(2, alerts.size)
    }

    @Test
    fun `a lasting quality change becomes usual after seven nights`() {
        val alerts = mutableListOf<NightlyAlert>()
        var state = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(samples = listOf(baseline))
            )
        )
        fun night(day: String): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val changed = line(
                latest = listOf(
                    list(images = 0, newestAt = now.minusSeconds(3600).toString())
                )
            )
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to changed),
                previous = state,
                sendAlert = { alertItem ->
                    alerts += alertItem
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        night("2026-12-01")
        assertTrue(alerts.isEmpty())
        night("2026-12-02")
        assertEquals(1, alerts.size)
        assertTrue(alerts.single().message.contains("fewer images"))
        assertEquals(0, state.pipelines.getValue("alpha/en").repeatRuns)
        for (day in 3..8) {
            val evaluation = night("2026-12-0$day")
            assertTrue(evaluation.problems.getValue("alpha/en").isNotEmpty())
            assertTrue(evaluation.notices.isEmpty())
            assertEquals(day - 2, state.pipelines.getValue("alpha/en").repeatRuns)
        }
        assertEquals(1, alerts.size)
        val accepted = night("2026-12-09")
        assertTrue(accepted.problems.getValue("alpha/en").isEmpty())
        assertFalse(accepted.bad)
        assertTrue(accepted.alerts.isEmpty())
        assertEquals(1, accepted.notices.size)
        val notice = accepted.notices.single()
        assertTrue(notice, notice.contains("alpha/en"))
        assertTrue(notice, notice.contains("fewer images"))
        assertTrue(notice, notice.contains("7 nights"))
        assertEquals(1, alerts.size)
        val saved = state.pipelines.getValue("alpha/en")
        assertEquals(0, saved.badRuns)
        assertFalse(saved.alerted)
        assertEquals(7, saved.samples.size)
        assertTrue(saved.samples.all { it.imageShare == 0.0 })
        assertEquals(0, saved.repeatRuns)
        val next = night("2026-12-10")
        assertTrue(next.problems.getValue("alpha/en").isEmpty())
        assertFalse(next.bad)
        assertTrue(next.notices.isEmpty())
        assertEquals(1, alerts.size)
        assertEquals(8, state.pipelines.getValue("alpha/en").samples.size)
    }

    @Test
    fun `hard and severe problems are never accepted as usual`() {
        data class NeverAccepted(
            val label: String,
            val expected: String,
            val current: (Instant) -> CheckLine
        )
        val cases = listOf(
            NeverAccepted("hard failure", "latest (main) failed") { _ ->
                line(
                    latest = listOf(
                        list(
                            ok = false,
                            items = 0,
                            dates = 0,
                            images = 0,
                            newestAt = null,
                            gap = null,
                            failureKind = "parse"
                        )
                    ),
                    articles = emptyList(),
                    ok = false,
                    failures = listOf("latest (main): parse")
                )
            },
            NeverAccepted("no items", "latest (main): no items") { now ->
                noItemsLine(now)
            },
            NeverAccepted("all dates missing", "fewer dates") { now ->
                line(
                    latest = listOf(
                        list(
                            dates = 0,
                            newestAt = now.minusSeconds(3600).toString()
                        )
                    )
                )
            },
            NeverAccepted("newest story too old", "newest story too old") { now ->
                line(
                    latest = listOf(
                        list(newestAt = now.minusSeconds(5L * 86400).toString())
                    )
                )
            }
        )
        for (case in cases) {
            val alerts = mutableListOf<NightlyAlert>()
            var state = NightlyState(
                pipelines = mapOf(
                    "alpha/en" to PipelineNightlyState(samples = listOf(baseline))
                )
            )
            for (dayIndex in 1..10) {
                val day = "2026-12-${dayIndex.toString().padStart(2, '0')}"
                val now = Instant.parse("${day}T01:00:00Z")
                val evaluation = evaluateNightly(
                    day = day,
                    now = now,
                    expectedIds = listOf("alpha/en"),
                    lines = mapOf("alpha/en" to case.current(now)),
                    previous = state,
                    sendAlert = { alertItem ->
                        alerts += alertItem
                        true
                    }
                )
                state = evaluation.state
                assertTrue(case.label, evaluation.notices.isEmpty())
                assertTrue(
                    case.label,
                    evaluation.problems.getValue("alpha/en").contains(case.expected)
                )
            }
            assertTrue(case.label, alerts.size == 1)
            assertEquals(case.label, listOf(baseline), state.pipelines.getValue("alpha/en").samples)
            assertEquals(case.label, 10, state.pipelines.getValue("alpha/en").badRuns)
            assertEquals(case.label, 0, state.pipelines.getValue("alpha/en").repeatRuns)
        }
    }

    @Test
    fun `a partial article failure is tolerated unless failures increase or all fail`() {
        val partialBaseline = baseline.copy(articleFailShare = 0.5)
        var state = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(samples = listOf(partialBaseline))
            )
        )
        val alerts = mutableListOf<NightlyAlert>()
        fun partialFailed(now: Instant): CheckLine = line(
            latest = listOf(
                list(newestAt = now.minusSeconds(3600).toString())
            ),
            articles = listOf(
                CheckArticle(
                    url = "https://example.test/a",
                    ok = true,
                    textLength = 2000,
                    blocks = 3,
                    hasImage = true
                ),
                CheckArticle(
                    url = "https://example.test/b",
                    ok = false,
                    failure = "parse",
                    failureKind = "parse"
                )
            ),
            ok = false,
            failures = listOf("article 2: parse")
        )
        fun night(day: String, current: (Instant) -> CheckLine): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to current(now)),
                previous = state,
                sendAlert = { alertItem ->
                    alerts += alertItem
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        val first = night("2026-12-01", ::partialFailed)
        assertTrue(first.problems.getValue("alpha/en").isEmpty())
        assertFalse(first.bad)
        assertTrue(alerts.isEmpty())
        assertEquals(2, state.pipelines.getValue("alpha/en").samples.size)
        assertEquals(0.5, state.pipelines.getValue("alpha/en").samples.last().articleFailShare, 0.0)
        night("2026-12-02", ::partialFailed)
        assertFalse(state.pipelines.getValue("alpha/en").alerted)
        assertTrue(alerts.isEmpty())

        val allFailedLine: (Instant) -> CheckLine = { now ->
            line(
                latest = listOf(
                    list(newestAt = now.minusSeconds(3600).toString())
                ),
                articles = listOf(
                    CheckArticle(url = "a", ok = false, failure = "parse", failureKind = "parse"),
                    CheckArticle(url = "b", ok = false, failure = "parse", failureKind = "parse")
                ),
                ok = false,
                failures = listOf("article 1: parse", "article 2: parse")
            )
        }
        val allFailedFirst = night("2026-12-05", allFailedLine)
        assertEquals(
            listOf("article 1 failed", "article 2 failed"),
            allFailedFirst.problems.getValue("alpha/en")
        )
        assertTrue(allFailedFirst.bad)
        assertTrue(alerts.isEmpty())
        val allFailedSecond = night("2026-12-06", allFailedLine)
        assertTrue(allFailedSecond.bad)
        assertEquals(1, alerts.size)
        assertTrue(alerts.single().message.contains("article 1 failed"))
    }

    @Test
    fun `some articles failed keeps one label and alerts after four nights`() {
        var state = NightlyState(
            pipelines = mapOf(
                "alpha/en" to PipelineNightlyState(samples = listOf(baseline))
            )
        )
        val alerts = mutableListOf<NightlyAlert>()
        fun partialAt(now: Instant, failedIndex: Int): CheckLine = line(
            latest = listOf(
                list(newestAt = now.minusSeconds(3600).toString())
            ),
            articles = listOf(0, 1).map { index ->
                if (index == failedIndex) {
                    CheckArticle(
                        url = "https://example.test/$index",
                        ok = false,
                        failure = "parse",
                        failureKind = "parse"
                    )
                } else {
                    CheckArticle(
                        url = "https://example.test/$index",
                        ok = true,
                        textLength = 2000,
                        blocks = 3,
                        hasImage = true
                    )
                }
            },
            ok = false,
            failures = listOf("article ${failedIndex + 1}: parse")
        )
        fun night(day: String, failedIndex: Int): NightlyEvaluation {
            val now = Instant.parse("${day}T01:00:00Z")
            val evaluation = evaluateNightly(
                day = day,
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to partialAt(now, failedIndex)),
                previous = state,
                sendAlert = { alertItem ->
                    alerts += alertItem
                    true
                }
            )
            state = evaluation.state
            return evaluation
        }
        val nightOne = night("2026-12-01", 1)
        assertEquals(listOf("some articles failed"), nightOne.problems.getValue("alpha/en"))
        assertEquals(1, state.pipelines.getValue("alpha/en").problemRuns[PARTIAL_ARTICLE_PROBLEM])
        assertTrue(alerts.isEmpty())
        val nightTwo = night("2026-12-02", 0)
        assertEquals(listOf("some articles failed"), nightTwo.problems.getValue("alpha/en"))
        assertEquals(2, state.pipelines.getValue("alpha/en").problemRuns[PARTIAL_ARTICLE_PROBLEM])
        assertTrue(alerts.isEmpty())
        assertFalse(state.pipelines.getValue("alpha/en").alerted)
        val nightThree = night("2026-12-03", 1)
        assertEquals(listOf("some articles failed"), nightThree.problems.getValue("alpha/en"))
        assertEquals(3, state.pipelines.getValue("alpha/en").problemRuns[PARTIAL_ARTICLE_PROBLEM])
        assertTrue(alerts.isEmpty())
        assertFalse(state.pipelines.getValue("alpha/en").alerted)
        val nightFour = night("2026-12-04", 0)
        assertEquals(listOf("some articles failed"), nightFour.problems.getValue("alpha/en"))
        assertTrue(nightFour.bad)
        assertEquals(1, alerts.size)
        assertEquals(NightlyAlertKind.PROBLEM, alerts.single().kind)
        assertEquals("alpha/en", alerts.single().pipeline)
        assertTrue(alerts.single().message.contains("some articles failed"))
        assertTrue(alerts.single().message.contains("make sources-try ID=alpha/en"))
        assertTrue(state.pipelines.getValue("alpha/en").alerted)
        val nightFive = night("2026-12-05", 1)
        assertTrue(nightFive.bad)
        assertEquals(1, alerts.size)
    }

    @Test
    fun `baseline samples stay bounded`() {
        var state = NightlyState()
        for (day in 1..4) {
            val now = Instant.parse("2026-12-0${day}T01:00:00Z")
            state = evaluateNightly(
                day = "2026-12-0$day",
                now = now,
                expectedIds = listOf("alpha/en"),
                lines = mapOf("alpha/en" to cleanLine(now)),
                previous = state,
                maxSamples = 2
            ).state
        }
        assertEquals(2, state.pipelines.getValue("alpha/en").samples.size)
    }
}
