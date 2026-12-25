package xyz.navinda.ceylonnews.ingest.engine.list

import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.ParseAs

/**
 * Reads one list answer into the stories it carries. Every listing kind gives the
 * same raw story type; the list runner makes addresses absolute, applies the link
 * rules, makes keys, cleans text, checks and fills.
 */
object ListParser {
    fun parse(
        rules: Parse,
        answer: String,
        address: String,
        dates: ListDates
    ): ParsedList = when (rules.kind) {
        ParseAs.RSS -> RssListParser.parse(rules, answer, address, dates)
        ParseAs.JSON -> JsonListParser.parse(rules, answer, address, dates)
        ParseAs.HTML -> HtmlListParser.parse(rules, answer, address, dates)
        ParseAs.SITEMAP -> SitemapListParser.parse(rules, answer, address, dates)
    }
}
