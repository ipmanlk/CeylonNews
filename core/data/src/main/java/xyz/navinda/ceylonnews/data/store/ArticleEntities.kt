package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Fts5
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One stored story. [rowId] is the identity the feed, search and read history use, so
 * an update writes the same row and never a replacement. [articleId] is opaque and
 * survives changes to how keys are read.
 */
@Entity(
    tableName = "articles",
    indices = [
        Index(value = ["id"], unique = true),
        Index(value = ["language", "sort_at", "row_id"]),
        Index(value = ["pipeline_id", "sort_at", "row_id"])
    ]
)
data class StoredArticleEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "row_id")
    val rowId: Long = 0,
    @ColumnInfo(name = "id")
    val articleId: String,
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String,
    @ColumnInfo(name = "source_name")
    val sourceName: String,
    @ColumnInfo(name = "language")
    val language: String,
    @ColumnInfo(name = "text_language")
    val textLanguage: String? = null,
    @ColumnInfo(name = "url")
    val url: String,
    @ColumnInfo(name = "ref")
    val ref: String? = null,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "title_raw")
    val titleRaw: String? = null,
    @ColumnInfo(name = "excerpt")
    val excerpt: String? = null,
    @ColumnInfo(name = "excerpt_raw")
    val excerptRaw: String? = null,
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "image_referer")
    val imageReferer: String? = null,
    @ColumnInfo(name = "image_width")
    val imageWidth: Int? = null,
    @ColumnInfo(name = "image_height")
    val imageHeight: Int? = null,
    @ColumnInfo(name = "published_at")
    val publishedAt: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long? = null,
    @ColumnInfo(name = "time_precision")
    val timePrecision: String? = null,
    @ColumnInfo(name = "time_confidence")
    val timeConfidence: Int? = null,
    @ColumnInfo(name = "time_source")
    val timeSource: String? = null,
    @ColumnInfo(name = "time_status")
    val timeStatus: String? = null,
    @ColumnInfo(name = "time_raw")
    val timeRaw: String? = null,
    @ColumnInfo(name = "time_zone")
    val timeZone: String? = null,
    @ColumnInfo(name = "sort_at")
    val sortAt: Long,
    @ColumnInfo(name = "pending_sort_at")
    val pendingSortAt: Long? = null,
    @ColumnInfo(name = "placement")
    val placement: String? = null,
    @ColumnInfo(name = "origin")
    val origin: String? = null,
    @ColumnInfo(name = "announce")
    val announce: Boolean = false,
    @ColumnInfo(name = "first_seen_at")
    val firstSeenAt: Long,
    @ColumnInfo(name = "changed_at")
    val changedAt: Long? = null,
    @ColumnInfo(name = "word_count")
    val wordCount: Int? = null,
    /** Set while a changed `card` part still has to clean this story's raw card again. */
    @ColumnInfo(name = "card_dirty", defaultValue = "0")
    val cardDirty: Boolean = false
)

/** A stored story's row and URL, read when a host move rewrites story addresses. */
data class ArticleUrlRow(
    @ColumnInfo(name = "row_id")
    val rowId: Long,
    @ColumnInfo(name = "url")
    val url: String
)

/** One way of naming a story: its URL key or the publisher's id, scoped to its pipeline. */
@Entity(
    tableName = "article_keys",
    foreignKeys = [
        ForeignKey(
            entity = StoredArticleEntity::class,
            parentColumns = ["row_id"],
            childColumns = ["article_row"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["article_row"])]
)
data class ArticleKeyEntity(
    @PrimaryKey
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "article_row")
    val articleRow: Long
)

/** The cleaned body of a story: blocks for drawing and plain text for reading aloud. */
@Entity(
    tableName = "article_bodies",
    foreignKeys = [
        ForeignKey(
            entity = StoredArticleEntity::class,
            parentColumns = ["row_id"],
            childColumns = ["article_row"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ArticleBodyEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_row")
    val articleRow: Long,
    @ColumnInfo(name = "blocks")
    val blocks: ByteArray? = null,
    @ColumnInfo(name = "text")
    val text: String? = null,
    @ColumnInfo(name = "article_hash")
    val articleHash: String? = null,
    @ColumnInfo(name = "extractor")
    val extractor: String? = null,
    @ColumnInfo(name = "content_hash")
    val contentHash: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long? = null,
    @ColumnInfo(name = "checked_at")
    val checkedAt: Long? = null,
    @ColumnInfo(name = "bytes")
    val bytes: Long? = null
)

/** The untouched copy of a downloaded article, used to reprocess it after a fix. */
@Entity(
    tableName = "article_raw",
    foreignKeys = [
        ForeignKey(
            entity = StoredArticleEntity::class,
            parentColumns = ["row_id"],
            childColumns = ["article_row"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ArticleRawEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_row")
    val articleRow: Long,
    @ColumnInfo(name = "file")
    val file: String,
    @ColumnInfo(name = "kind")
    val kind: String? = null,
    @ColumnInfo(name = "base_url")
    val baseUrl: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long? = null,
    @ColumnInfo(name = "bytes")
    val bytes: Long? = null,
    /** The recipe's article hash this copy failed with, cleared when it works again. */
    @ColumnInfo(name = "failed_hash")
    val failedHash: String? = null
)

/**
 * Sinhala and Tamil combining marks. The unicode61 tokenizer treats them as
 * separators unless they are named as token characters, which would let a query
 * match a different word that differs only by a vowel sign.
 */
internal const val STORE_FTS_MARK_CHARS =
    "\u0B82\u0BBE\u0BBF\u0BC0\u0BC1\u0BC2\u0BC6\u0BC7\u0BC8\u0BCA\u0BCB\u0BCC" +
        "\u0BCD\u0BD7\u0D81\u0D82\u0D83\u0DCA\u0DCF\u0DD0\u0DD1\u0DD2\u0DD3\u0DD4" +
        "\u0DD6\u0DD8\u0DD9\u0DDA\u0DDB\u0DDC\u0DDD\u0DDE\u0DDF\u0DF2\u0DF3"

/** Keeps the mark characters inside a token while folding Latin diacritics. */
internal const val STORE_FTS_TOKENIZER_ARGS = "tokenchars '$STORE_FTS_MARK_CHARS'"

/** Search text for a story, keyed by the story's [StoredArticleEntity.rowId]. */
@Fts5(tokenizer = "unicode61", tokenizerArgs = [STORE_FTS_TOKENIZER_ARGS])
@Entity(tableName = "articles_fts")
data class ArticlesFtsEntity(
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "excerpt")
    val excerpt: String,
    @ColumnInfo(name = "search_text")
    val searchText: String
)
