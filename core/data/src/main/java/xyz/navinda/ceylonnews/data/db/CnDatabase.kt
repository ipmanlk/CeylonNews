package xyz.navinda.ceylonnews.data.db

import androidx.room3.Database
import androidx.room3.RoomDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleSearchMapEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleUrlEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticlesFtsEntity
import xyz.navinda.ceylonnews.data.db.entity.FolderEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.db.entity.SourceQuotaEntity
import xyz.navinda.ceylonnews.data.db.entity.SourceStateEntity

/**
 * The single database the app reads from. Schema export is on so every future
 * migration has a checked-in snapshot to test against. Saved rows keep their
 * publisher date snapshot after article pruning.
 */
@Database(
    entities = [
        ArticleEntity::class,
        ArticleContentEntity::class,
        SavedEntity::class,
        HistoryEntity::class,
        FolderEntity::class,
        ArticleUrlEntity::class,
        SourceStateEntity::class,
        RejectedUrlEntity::class,
        ArticleSearchMapEntity::class,
        ArticlesFtsEntity::class,
        SourceQuotaEntity::class
    ],
    version = 9,
    exportSchema = true
)
abstract class CnDatabase : RoomDatabase() {
    companion object {
        const val DATABASE_NAME = "ceylonnews.db"
    }

    abstract fun articleDao(): ArticleDao

    abstract fun articleContentDao(): ArticleContentDao

    abstract fun libraryDao(): LibraryDao

    abstract fun articleSearchDao(): ArticleSearchDao

    abstract fun articleUrlDao(): ArticleUrlDao

    abstract fun sourceStateDao(): SourceStateDao

    abstract fun rejectedUrlDao(): RejectedUrlDao

    abstract fun sourceQuotaDao(): SourceQuotaDao
}
