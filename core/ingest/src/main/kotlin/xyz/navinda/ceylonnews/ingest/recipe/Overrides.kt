package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A partial `quality` written on an article entry, or on a `clean`. The engine merges
 * it over the article's values the way the build merges objects: objects join key by
 * key, single values and lists replace.
 */
@Serializable
data class QualityOverride(
    @SerialName("min_chars")
    val minChars: Int? = null,
    @SerialName("min_chars_selected")
    val minCharsSelected: Int? = null,
    @SerialName("max_link_share")
    val maxLinkShare: Double? = null,
    @SerialName("needs_sentence")
    val needsSentence: Boolean? = null,
    @SerialName("image_credit")
    val imageCredit: Int? = null,
    @SerialName("embed_credit")
    val embedCredit: Int? = null,
    @SerialName("max_phrases")
    val maxPhrases: MaxPhrasesOverride? = null
)

/** A partial `max_phrases` inside a quality override. */
@Serializable
data class MaxPhrasesOverride(val list: String? = null, val max: Int? = null)

/** A partial `clean` written on an article entry. */
@Serializable
data class CleanOverride(
    val remove: List<String>? = null,
    @SerialName("remove_words")
    val removeWords: List<String>? = null,
    val leading: List<BlockOp>? = null,
    val trailing: List<BlockOp>? = null,
    val anywhere: List<BlockOp>? = null,
    val tidy: TidyOverride? = null
)

/** A partial `tidy` inside a clean override. */
@Serializable
data class TidyOverride(
    @SerialName("repeated_title")
    val repeatedTitle: Boolean? = null,
    @SerialName("section_label")
    val sectionLabel: Boolean? = null,
    @SerialName("trailing_links")
    val trailingLinks: Boolean? = null,
    @SerialName("date_lines")
    val dateLines: Boolean? = null,
    @SerialName("legal_footer")
    val legalFooter: Boolean? = null
)

/** Settings a request gives over the recipe's `browser`. */
@Serializable
data class BrowserOverride(
    @SerialName("wait_for")
    val waitFor: String? = null,
    @SerialName("quiet_ms")
    val quietMs: Int? = null,
    @SerialName("max_ms")
    val maxMs: Int? = null,
    val scroll: Boolean? = null,
    val images: Boolean? = null,
    val styles: Boolean? = null,
    val scripts: Boolean? = null,
    @SerialName("allow_scripts")
    val allowScripts: List<String>? = null,
    @SerialName("allow_xhr")
    val allowXhr: List<String>? = null,
    val dismiss: List<String>? = null,
    val capture: BrowserCapture? = null
)

/** Takes every value the override gives and keeps the base for the rest. */
fun Quality.mergeOverride(override: QualityOverride?): Quality {
    if (override == null) return this
    return copy(
        minChars = override.minChars ?: minChars,
        minCharsSelected = override.minCharsSelected ?: minCharsSelected,
        maxLinkShare = override.maxLinkShare ?: maxLinkShare,
        needsSentence = override.needsSentence ?: needsSentence,
        imageCredit = override.imageCredit ?: imageCredit,
        embedCredit = override.embedCredit ?: embedCredit,
        maxPhrases = maxPhrases.mergeOverride(override.maxPhrases)
    )
}

fun MaxPhrases.mergeOverride(override: MaxPhrasesOverride?): MaxPhrases {
    if (override == null) return this
    return copy(
        list = override.list ?: list,
        max = override.max ?: max
    )
}

fun Clean.mergeOverride(override: CleanOverride?): Clean {
    if (override == null) return this
    return copy(
        remove = override.remove ?: remove,
        removeWords = override.removeWords ?: removeWords,
        leading = override.leading ?: leading,
        trailing = override.trailing ?: trailing,
        anywhere = override.anywhere ?: anywhere,
        tidy = tidy.mergeOverride(override.tidy)
    )
}

fun Tidy.mergeOverride(override: TidyOverride?): Tidy {
    if (override == null) return this
    return copy(
        repeatedTitle = override.repeatedTitle ?: repeatedTitle,
        sectionLabel = override.sectionLabel ?: sectionLabel,
        trailingLinks = override.trailingLinks ?: trailingLinks,
        dateLines = override.dateLines ?: dateLines,
        legalFooter = override.legalFooter ?: legalFooter
    )
}

fun Browser.mergeOverride(override: BrowserOverride?): Browser {
    if (override == null) return this
    return copy(
        waitFor = override.waitFor ?: waitFor,
        quietMs = override.quietMs ?: quietMs,
        maxMs = override.maxMs ?: maxMs,
        scroll = override.scroll ?: scroll,
        images = override.images ?: images,
        styles = override.styles ?: styles,
        scripts = override.scripts ?: scripts,
        allowScripts = override.allowScripts ?: allowScripts,
        allowXhr = override.allowXhr ?: allowXhr,
        dismiss = override.dismiss ?: dismiss,
        capture = override.capture ?: capture
    )
}

/**
 * Adds a request's headers over the site's. A shared name takes the request's value,
 * and a `null` request value removes the site's header.
 */
fun HeaderValues?.mergeOverride(override: HeaderValues?): HeaderValues? {
    if (override == null) return this
    val base = this ?: return override
    val merged = base.values.toMutableMap()
    override.values.forEach { (name, value) ->
        if (value == null) merged.remove(name) else merged[name] = value
    }
    return HeaderValues(merged)
}
