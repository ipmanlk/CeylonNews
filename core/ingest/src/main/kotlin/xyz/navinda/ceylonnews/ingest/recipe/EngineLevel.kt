package xyz.navinda.ceylonnews.ingest.recipe

/**
 * The engine level in which each recipe field and operation first appeared. The build
 * reads this to work out `min_engine`; the app compares it with [CURRENT].
 */
object EngineLevel {
    const val CURRENT = 1

    /**
     * Every field and operation the format defines, with its level. `[]` is left out of
     * the path: a list of operations uses the operation's path, and the part name says
     * which list it belongs to.
     */
    private val levels: Map<String, Int> = buildMap {
        fun levelOne(vararg fields: String) {
            fields.forEach { put(it, CURRENT) }
        }

        levelOne(
            "site.domains",
            "site.hosts",
            "site.timezone",
            "site.charset",
            "site.headers",
            "site.host_aliases",
            "site.identity"
        )
        levelOne("site.robots", "site.robots.ignore", "site.robots.reason", "site.robots.delay_ms")
        levelOne("dates.formats", "dates.zones", "dates.order")
        levelOne("words")
        levelOne(
            "browser.wait_for",
            "browser.quiet_ms",
            "browser.max_ms",
            "browser.scroll",
            "browser.images",
            "browser.styles",
            "browser.scripts",
            "browser.allow_scripts",
            "browser.allow_xhr",
            "browser.dismiss",
            "browser.capture"
        )
        levelOne(
            "fetch.url",
            "fetch.query",
            "fetch.via",
            "fetch.method",
            "fetch.headers",
            "fetch.body",
            "fetch.body.json",
            "fetch.body.form",
            "fetch.body.text",
            "fetch.prepare",
            "fetch.prepare.fetch",
            "fetch.prepare.take",
            "fetch.browser"
        )
        levelOne(
            "parse.as",
            "parse.items",
            "parse.embedded",
            "parse.embedded.find",
            "parse.embedded.join",
            "parse.embedded.decode",
            "parse.embedded.match",
            "parse.base",
            "parse.title_from_url",
            "parse.ref",
            "parse.url",
            "parse.title",
            "parse.time",
            "parse.excerpt",
            "parse.image",
            "parse.body"
        )
        levelOne("links.keep", "links.drop", "links.replace", "links.strip_params")
        levelOne(
            "checks.field",
            "checks.value",
            "checks.contains",
            "checks.not_contains",
            "checks.matches",
            "checks.not_matches",
            "checks.equals",
            "checks.not_equals",
            "checks.min_chars",
            "checks.max_chars"
        )
        levelOne("fill.from", "fill.fields", "fill.max")
        levelOne("fill.fetch", "fill.parse")
        levelOne(
            "latest.same_as",
            "latest.every_minutes",
            "latest.fetch",
            "latest.parse",
            "latest.links",
            "latest.checks",
            "latest.fill",
            "latest.lists",
            "latest.lists.id",
            "latest.lists.vars",
            "latest.lists.covers",
            "latest.covers",
            "latest.limit"
        )
        levelOne(
            "history.none",
            "history.fetch",
            "history.parse",
            "history.links",
            "history.checks",
            "history.fill",
            "history.lists",
            "history.lists.id",
            "history.lists.vars",
            "history.pager",
            "history.pager.by",
            "history.pager.format",
            "history.pager.overlap_ms",
            "history.pager.ties",
            "history.pager.first",
            "history.pager.step",
            "history.pager.weekday",
            "history.pager.take",
            "history.pager.match",
            "history.time",
            "history.order_slack_minutes",
            "history.joins_home",
            "history.max_age_days",
            "history.recheck_days"
        )
        levelOne("card.title", "card.excerpt")
        levelOne(
            "article.from",
            "article.from.as",
            "article.from.fetch",
            "article.from.embedded",
            "article.from.body",
            "article.from.title",
            "article.from.published",
            "article.from.updated",
            "article.from.clean",
            "article.from.quality",
            "article.body",
            "article.title",
            "article.published",
            "article.updated",
            "article.image",
            "article.image.from",
            "article.image.reject",
            "article.image.min_width",
            "article.image.referer",
            "article.image.lazy_attributes",
            "article.clean",
            "article.checks",
            "article.quality"
        )
        levelOne(
            "clean.remove",
            "clean.remove_words",
            "clean.leading",
            "clean.trailing",
            "clean.anywhere",
            "clean.tidy",
            "clean.tidy.repeated_title",
            "clean.tidy.section_label",
            "clean.tidy.trailing_links",
            "clean.tidy.date_lines",
            "clean.tidy.legal_footer"
        )
        levelOne("block_op.drop_if", "block_op.drop_words", "block_op.cut", "block_op.replace")
        levelOne(
            "quality.min_chars",
            "quality.min_chars_selected",
            "quality.max_link_share",
            "quality.needs_sentence",
            "quality.image_credit",
            "quality.embed_credit",
            "quality.max_phrases",
            "quality.max_phrases.list",
            "quality.max_phrases.max"
        )
        levelOne(
            "text_op.cut",
            "text_op.cut_start",
            "text_op.cut_end",
            "text_op.cut_from",
            "text_op.replace"
        )
        levelOne(
            "extractor.css",
            "extractor.json",
            "extractor.xml",
            "extractor.meta",
            "extractor.ld",
            "extractor.url",
            "extractor.const",
            "extractor.readable",
            "extractor.attr",
            "extractor.text",
            "extractor.all",
            "extractor.match",
            "extractor.replace",
            "extractor.then",
            "extractor.format",
            "extractor.zone"
        )
        levelOne("image_source.card", "image_source.body", "image_source.extractor")
    }

    /** The level a field or operation first appeared in. An unregistered path is an error. */
    fun since(field: String): Int = levels.getValue(field)

    /** Every field and operation the registry knows. */
    fun fields(): Set<String> = levels.keys
}
