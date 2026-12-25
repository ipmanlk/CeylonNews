package xyz.navinda.ceylonnews.ingest.engine

import com.google.re2j.Pattern
import java.util.concurrent.ConcurrentHashMap
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.time.DateReader
import xyz.navinda.ceylonnews.ingest.engine.time.WordTable
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** The merged word table, date reader and phrase patterns for one pipeline language. */
internal class ArticleLanguage(
    val table: WordTable,
    val dateReader: DateReader,
    val sentenceEnds: List<String>,
    val phrasePatterns: Map<String, List<Pattern?>>
)

/** Builds and caches one language plan per runner. Missing tables give null. */
internal class ArticleLanguageCache(
    private val english: WordTable,
    private val tables: Map<String, WordTable>
) {
    private val plans = ConcurrentHashMap<String, ArticleLanguage>()

    fun get(code: String): ArticleLanguage? {
        val specific = if (code == english.language) english else tables[code]
        if (specific == null) return null
        return plans.computeIfAbsent(code) { build(specific) }
    }

    private fun build(specific: WordTable): ArticleLanguage {
        val combined = WordTable.combine(english, specific)
        val patterns = combined.phrases.mapValues { (_, list) ->
            list.map { phrase -> Patterns.compile(RecipePattern(phrase)) }
        }
        return ArticleLanguage(
            table = combined,
            dateReader = DateReader(specific, english),
            sentenceEnds = combined.sentenceEnds,
            phrasePatterns = patterns
        )
    }
}
