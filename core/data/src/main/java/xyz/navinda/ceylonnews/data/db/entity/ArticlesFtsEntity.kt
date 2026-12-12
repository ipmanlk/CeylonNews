package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts5

/**
 * Sinhala and Tamil combining marks. The unicode61 tokenizer treats them as
 * separators unless they are named as token characters, which would let a
 * query match a different word that differs only by a vowel sign.
 */
internal const val FTS_MARK_CHARS =
    "\u0B82\u0BBE\u0BBF\u0BC0\u0BC1\u0BC2\u0BC6\u0BC7\u0BC8\u0BCA\u0BCB\u0BCC" +
        "\u0BCD\u0BD7\u0D81\u0D82\u0D83\u0DCA\u0DCF\u0DD0\u0DD1\u0DD2\u0DD3\u0DD4" +
        "\u0DD6\u0DD8\u0DD9\u0DDA\u0DDB\u0DDC\u0DDD\u0DDE\u0DDF\u0DF2\u0DF3"

/** Keeps the mark characters inside a token while folding Latin diacritics. */
internal const val FTS_TOKENIZER_ARGS = "tokenchars '$FTS_MARK_CHARS'"

/** Standalone FTS5 text for title, excerpt and a bounded article-body prefix. */
@Fts5(tokenizer = "unicode61", tokenizerArgs = [FTS_TOKENIZER_ARGS])
@Entity(tableName = "articles_fts")
data class ArticlesFtsEntity(
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "excerpt") val excerpt: String,
    @ColumnInfo(name = "search_text") val searchText: String
)
