package xyz.navinda.ceylonnews.widget

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import xyz.navinda.ceylonnews.data.repository.WidgetRepository

/** Resolves the widget read model for the system-owned widget receiver. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetRepositoryEntryPoint {
    fun repository(): WidgetRepository
}

object WidgetDependencies {
    fun from(context: Context): WidgetRepository = EntryPointAccessors.fromApplication(
        context.applicationContext,
        WidgetRepositoryEntryPoint::class.java
    ).repository()
}
