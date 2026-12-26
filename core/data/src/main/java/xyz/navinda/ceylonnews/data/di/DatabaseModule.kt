package xyz.navinda.ceylonnews.data.di

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.db.ArticleContentDao
import xyz.navinda.ceylonnews.data.db.ArticleDao
import xyz.navinda.ceylonnews.data.db.ArticleSearchDao
import xyz.navinda.ceylonnews.data.db.ArticleUrlDao
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.LibraryDao
import xyz.navinda.ceylonnews.data.db.MIGRATION_1_2
import xyz.navinda.ceylonnews.data.db.MIGRATION_2_3
import xyz.navinda.ceylonnews.data.db.MIGRATION_3_4
import xyz.navinda.ceylonnews.data.db.MIGRATION_4_5
import xyz.navinda.ceylonnews.data.db.MIGRATION_5_6
import xyz.navinda.ceylonnews.data.db.MIGRATION_6_7
import xyz.navinda.ceylonnews.data.db.MIGRATION_7_8
import xyz.navinda.ceylonnews.data.db.MIGRATION_8_9
import xyz.navinda.ceylonnews.data.db.MIGRATION_9_10
import xyz.navinda.ceylonnews.data.db.RejectedUrlDao
import xyz.navinda.ceylonnews.data.db.SourceQuotaDao
import xyz.navinda.ceylonnews.data.db.SourceStateDao
import xyz.navinda.ceylonnews.data.repository.ArticleBodyRefresher
import xyz.navinda.ceylonnews.data.repository.ArticleContentRefresher
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Wires the database and its data access objects using the bundled SQLite
 * engine, which supplies FTS5 consistently across supported Android versions.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CnDatabase =
        Room.databaseBuilder(context, CnDatabase::class.java, CnDatabase.DATABASE_NAME)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10
            )
            .build()

    @Provides
    @Singleton
    fun provideNewsDatabase(@ApplicationContext context: Context): NewsDatabase =
        Room.databaseBuilder(context, NewsDatabase::class.java, NewsDatabase.DATABASE_NAME)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setDriver(BundledSQLiteDriver())
            .build()

    @Provides
    fun provideArticleDao(database: CnDatabase): ArticleDao = database.articleDao()

    @Provides
    fun provideArticleContentDao(
        database: CnDatabase
    ): ArticleContentDao = database.articleContentDao()

    @Provides
    fun provideLibraryDao(database: CnDatabase): LibraryDao = database.libraryDao()

    @Provides
    fun provideArticleSearchDao(database: CnDatabase): ArticleSearchDao =
        database.articleSearchDao()

    @Provides
    fun provideArticleUrlDao(database: CnDatabase): ArticleUrlDao = database.articleUrlDao()

    @Provides
    fun provideSourceStateDao(database: CnDatabase): SourceStateDao = database.sourceStateDao()

    @Provides
    fun provideRejectedUrlDao(database: CnDatabase): RejectedUrlDao = database.rejectedUrlDao()

    @Provides
    fun provideSourceQuotaDao(database: CnDatabase): SourceQuotaDao = database.sourceQuotaDao()

    @Provides
    fun provideClock(): Clock = Clock { System.currentTimeMillis() }

    @Provides
    fun provideArticleContentRefresher(refresher: ArticleBodyRefresher): ArticleContentRefresher =
        refresher
}
