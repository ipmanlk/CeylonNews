package xyz.navinda.ceylonnews.sources.tools

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The remembered comparison state for the nightly check. */
@Serializable
internal data class NightlyState(
    val pipelines: Map<String, PipelineNightlyState> = emptyMap(),
    @SerialName("connection_bad_runs") val connectionBadRuns: Int = 0,
    @SerialName("connection_alerted") val connectionAlerted: Boolean = false,
    @SerialName("last_day") val lastDay: String? = null
)

/** One pipeline's last streak, alert state and usual measurements. */
@Serializable
internal data class PipelineNightlyState(
    @SerialName("bad_runs") val badRuns: Int = 0,
    val alerted: Boolean = false,
    val problems: List<String> = emptyList(),
    @SerialName("alerted_problems") val alertedProblems: List<String> = emptyList(),
    @SerialName("problem_runs") val problemRuns: Map<String, Int> = emptyMap(),
    @SerialName("repeat_problems") val repeatProblems: List<String> = emptyList(),
    @SerialName("repeat_runs") val repeatRuns: Int = 0,
    @SerialName("repeat_samples") val repeatSamples: List<NightlySample> = emptyList(),
    val samples: List<NightlySample> = emptyList(),
    @SerialName("last_day") val lastDay: String? = null
)

/** One clean run's short measurements, used as that pipeline's usual rhythm. */
@Serializable
internal data class NightlySample(
    val items: Int = 0,
    @SerialName("date_share") val dateShare: Double = 0.0,
    @SerialName("image_share") val imageShare: Double = 0.0,
    @SerialName("reject_share") val rejectShare: Double = 0.0,
    @SerialName("article_chars") val articleChars: Int? = null,
    @SerialName("newest_age_minutes") val newestAgeMinutes: Long? = null,
    @SerialName("story_gap_minutes") val storyGapMinutes: Long? = null,
    @SerialName("order_minutes") val orderMinutes: Long? = null,
    @SerialName("article_fail_share") val articleFailShare: Double = 0.0
)

internal enum class NightlyAlertKind {
    PROBLEM,
    RECOVERY,
    CONNECTION_PROBLEM,
    CONNECTION_RECOVERY
}

/** A message for the owner, sent safely as one argument to the alert command. */
internal data class NightlyAlert(
    val kind: NightlyAlertKind,
    val pipeline: String? = null,
    val message: String
)

internal data class NightlyEvaluation(
    val state: NightlyState,
    val problems: Map<String, List<String>>,
    val alerts: List<NightlyAlert>,
    val bad: Boolean,
    val connectionProblem: Boolean = false,
    val interrupted: Boolean = false,
    val alreadyProcessed: Boolean = false,
    val deliveryFailed: Boolean = false,
    val notices: List<String> = emptyList()
)

internal val NightlyStateJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    prettyPrint = true
    prettyPrintIndent = "  "
}

internal val NightlyReportJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}
