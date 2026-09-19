package xyz.navinda.ceylonnews.data.di

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.ArticleContentDao
import xyz.navinda.ceylonnews.data.db.ArticleDao
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.FeedMetaDao
import xyz.navinda.ceylonnews.data.db.LibraryDao
import xyz.navinda.ceylonnews.data.db.MIGRATION_1_2
import xyz.navinda.ceylonnews.data.db.MIGRATION_2_3
import xyz.navinda.ceylonnews.data.db.MIGRATION_3_4
import xyz.navinda.ceylonnews.data.db.MIGRATION_4_5
import xyz.navinda.ceylonnews.data.db.RemoteKeyDao
import xyz.navinda.ceylonnews.data.db.SearchDao
import xyz.navinda.ceylonnews.data.db.SourceDao
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Wires the database and its data access objects. The driver is Android's own
 * SQLite, so the app ships no native library.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CnDatabase =
        Room.databaseBuilder(context, CnDatabase::class.java, "ceylonnews.db")
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()

    @Provides
    fun provideArticleDao(database: CnDatabase): ArticleDao = database.articleDao()

    @Provides
    fun provideArticleContentDao(
        database: CnDatabase
    ): ArticleContentDao = database.articleContentDao()

    @Provides
    fun provideSourceDao(database: CnDatabase): SourceDao = database.sourceDao()

    @Provides
    fun provideRemoteKeyDao(database: CnDatabase): RemoteKeyDao = database.remoteKeyDao()

    @Provides
    fun provideFeedMetaDao(database: CnDatabase): FeedMetaDao = database.feedMetaDao()

    @Provides
    fun provideLibraryDao(database: CnDatabase): LibraryDao = database.libraryDao()

    @Provides
    fun provideSearchDao(database: CnDatabase): SearchDao = database.searchDao()

    @Provides
    fun provideClock(): Clock = Clock { System.currentTimeMillis() }
}
