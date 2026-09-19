package xyz.navinda.ceylonnews.data.db

import androidx.room3.Database
import androidx.room3.RoomDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.FeedMetaEntity
import xyz.navinda.ceylonnews.data.db.entity.FolderEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.db.entity.RemoteKeyEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.db.entity.SearchResultEntity
import xyz.navinda.ceylonnews.data.db.entity.SourceEntity

/**
 * The single database the app reads from. Schema export is on so every future
 * migration has a checked-in snapshot to test against. Version 5 stores the
 * article reading estimate on its summary.
 */
@Database(
    entities = [
        ArticleEntity::class,
        ArticleContentEntity::class,
        SourceEntity::class,
        RemoteKeyEntity::class,
        FeedMetaEntity::class,
        SavedEntity::class,
        HistoryEntity::class,
        SearchResultEntity::class,
        FolderEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class CnDatabase : RoomDatabase() {
    abstract fun articleDao(): ArticleDao

    abstract fun articleContentDao(): ArticleContentDao

    abstract fun sourceDao(): SourceDao

    abstract fun remoteKeyDao(): RemoteKeyDao

    abstract fun feedMetaDao(): FeedMetaDao

    abstract fun libraryDao(): LibraryDao

    abstract fun searchDao(): SearchDao
}
