package xyz.navinda.ceylonnews.data.store

import androidx.room3.Database
import androidx.room3.RoomDatabase
import xyz.navinda.ceylonnews.data.catalog.CatalogDao

/**
 * The database the new path reads from: stored stories, coverage, pipeline health and
 * the user's saved and read state. Schema export is on so its first snapshot is checked
 * in beside the database.
 */
@Database(
    entities = [
        PipelineEntity::class,
        CatalogStateEntity::class,
        RecipeStateEntity::class,
        CoverageEntity::class,
        StoredArticleEntity::class,
        ArticleKeyEntity::class,
        ArticleBodyEntity::class,
        ArticleRawEntity::class,
        RejectedEntity::class,
        HostStateEntity::class,
        RobotsEntity::class,
        SavedArticleEntity::class,
        FolderEntity::class,
        ReadHistoryEntity::class,
        ArticlesFtsEntity::class,
        FillAttemptEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class NewsDatabase : RoomDatabase() {
    companion object {
        const val DATABASE_NAME = "news.db"
    }

    abstract fun pipelineDao(): PipelineDao

    abstract fun catalogStateDao(): CatalogStateDao

    abstract fun recipeStateDao(): RecipeStateDao

    abstract fun coverageDao(): CoverageDao

    abstract fun articleDao(): ArticleDao

    abstract fun articleContentDao(): ArticleContentDao

    abstract fun articleSearchDao(): ArticleSearchDao

    abstract fun feedDao(): FeedDao

    abstract fun rejectedDao(): RejectedDao

    abstract fun hostStateDao(): HostStateDao

    abstract fun robotsDao(): RobotsDao

    abstract fun savedArticleDao(): SavedArticleDao

    abstract fun readHistoryDao(): ReadHistoryDao

    abstract fun fillAttemptDao(): FillAttemptDao

    abstract fun alertDao(): AlertDao

    abstract fun widgetDao(): WidgetDao

    abstract fun catalogDao(): CatalogDao

    abstract fun diagnosticsDao(): DiagnosticsDao
}
