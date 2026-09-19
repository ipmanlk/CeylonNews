package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** One source with the languages it covers, cached for the filter row. */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "languages")
    val languages: String,
    @ColumnInfo(name = "homepage")
    val homepage: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long
)
