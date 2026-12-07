package xyz.navinda.ceylonnews.widget

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import xyz.navinda.ceylonnews.data.db.CnDatabase

/** Resolves the app database for the system-owned widget receiver. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDatabaseEntryPoint {
    fun database(): CnDatabase
}

object WidgetDatabase {
    fun from(context: Context): CnDatabase = EntryPointAccessors.fromApplication(
        context.applicationContext,
        WidgetDatabaseEntryPoint::class.java
    ).database()
}
