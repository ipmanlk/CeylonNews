package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import java.io.PrintStream
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * Runs the daily source check, compares it with earlier clean runs, keeps a short
 * report for each of the last sixty days and alerts after two bad runs in a row.
 */
internal class NightlyCommand(
    private val catalog: PipelineCatalog,
    private val reportsDirectory: File,
    private val stateFile: File,
    private val out: PrintStream = System.out,
    private val alertSender: ((NightlyAlert) -> Boolean)? = null
) {
    suspend fun run(
        client: (Interceptor) -> OkHttpClient = ::liveClient,
        clock: Clock = Clock.systemUTC(),
        maxSamples: Int = 30,
        sendAlert: ((NightlyAlert) -> Boolean)? = null
    ): Boolean {
        val today = LocalDate.now(clock)
        val day = today.toString()
        reportsDirectory.mkdirs()
        stateFile.parentFile?.mkdirs()
        val removed = pruneNightlyReports(reportsDirectory, today)
        if (removed.isNotEmpty()) {
            out.println("Removed ${removed.size} nightly report(s) older than 60 days.")
        }
        val expectedIds = expectedPipelines()
        val previous = loadState()
        val reportFile = reportsDirectory.resolve("$day.jsonl")
        try {
            CheckCommand(catalog, reportFile, out).run(
                ids = expectedIds,
                fresh = false,
                client = client,
                clock = clock
            )
        } catch (error: Exception) {
            out.println(
                "Nightly check stopped before finishing: " +
                    (error.message ?: error.javaClass.simpleName) +
                    ". No state change and no alert."
            )
            return false
        }
        val lines = readCheckLines(reportFile, NightlyReportJson)
            .associateBy { it.pipeline }
        val missing = expectedIds.filter { it !in lines }
        if (missing.isNotEmpty()) {
            out.println(
                "Nightly check interrupted before finishing: ${missing.size} " +
                    "pipeline(s) have no result" +
                    missing.take(3).joinToString(prefix = " (", postfix = ")") +
                    ". No state change and no alert."
            )
            return false
        }
        val sender = sendAlert ?: alertSender ?: AlertCommand(out)::send
        val evaluation = evaluateNightly(
            day = day,
            now = clock.instant(),
            expectedIds = expectedIds,
            lines = lines,
            previous = previous,
            sendAlert = sender,
            maxSamples = maxSamples
        )
        if (evaluation.interrupted) return false
        writeReport(reportFile, expectedIds, lines, evaluation.problems)
        if (!evaluation.alreadyProcessed) {
            val saved = evaluation.state.copy(
                pipelines = evaluation.state.pipelines.filterKeys { it in expectedIds }
            )
            val text = NightlyStateJson.encodeToString(NightlyState.serializer(), saved) +
                "\n"
            writeFileAtomically(stateFile, text.toByteArray(Charsets.UTF_8))
        }
        val problemCount = evaluation.problems.values.count { it.isNotEmpty() }
        out.println(
            "Nightly check for $day: ${expectedIds.size} pipeline(s), " +
                "$problemCount with problems."
        )
        for (id in expectedIds) {
            val problems = evaluation.problems[id].orEmpty()
            if (problems.isNotEmpty()) {
                out.println("  $id: ${problems.joinToString(", ")}")
            }
        }
        evaluation.notices.forEach { out.println(it) }
        if (evaluation.alreadyProcessed) {
            out.println("This day was already processed; streaks and alerts are unchanged.")
        }
        out.println("Report: ${reportFile.path}")
        out.println("State: ${stateFile.path}")
        return !evaluation.bad
    }

    private fun expectedPipelines(): List<String> {
        val loaded = catalog.ids().map { id ->
            id to runCatching { catalog.load(id) }.getOrNull()
        }
        val paused = loaded.filter { (_, pipeline) -> pipeline?.state == "paused" }
        val browser = loaded.filter { (_, pipeline) ->
            pipeline != null && pipeline.state != "paused" && pipeline.needsBrowser
        }
        if (paused.isNotEmpty() || browser.isNotEmpty()) {
            out.println(
                "Nightly check skips ${browser.size} browser pipeline(s) and " +
                    "${paused.size} paused pipeline(s). Check browser sources weekly " +
                    "on a phone."
            )
        }
        return loaded.filter { (_, pipeline) ->
            pipeline == null || (pipeline.state != "paused" && !pipeline.needsBrowser)
        }.map { it.first }
    }

    private fun loadState(): NightlyState {
        if (!stateFile.isFile) return NightlyState()
        val text = stateFile.readText(Charsets.UTF_8)
        return runCatching {
            NightlyStateJson.decodeFromString(NightlyState.serializer(), text)
        }.getOrElse { error ->
            out.println(
                "Nightly state could not be read; starting with no earlier runs: " +
                    (error.message ?: error.javaClass.simpleName)
            )
            NightlyState()
        }
    }

    private fun writeReport(
        reportFile: File,
        expectedIds: List<String>,
        lines: Map<String, CheckLine>,
        problems: Map<String, List<String>>
    ) {
        val text = buildString {
            for (id in expectedIds) {
                val line = lines.getValue(id).copy(
                    nightlyProblems = problems[id].orEmpty()
                )
                append(NightlyReportJson.encodeToString(CheckLine.serializer(), line))
                append('\n')
            }
        }
        writeFileAtomically(reportFile, text.toByteArray(Charsets.UTF_8))
    }
}

/** Deletes date-named nightly reports older than the kept window. */
internal fun pruneNightlyReports(
    directory: File,
    today: LocalDate,
    keepDays: Int = 60
): List<String> {
    val deleted = mutableListOf<String>()
    val files = directory.listFiles { file ->
        file.isFile && file.name.endsWith(".jsonl")
    } ?: return deleted
    for (file in files) {
        val dateText = file.name.removeSuffix(".jsonl")
        val date = runCatching { LocalDate.parse(dateText) }.getOrNull() ?: continue
        if (ChronoUnit.DAYS.between(date, today) >= keepDays && file.delete()) {
            deleted += file.name
        }
    }
    return deleted
}
