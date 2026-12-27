package xyz.navinda.ceylonnews.widget

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** Resolves the widget's stories for the system-owned widget receiver. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetArticlesEntryPoint {
    fun articles(): NewWidgetArticles
}

object WidgetDependencies {
    fun from(context: Context): NewWidgetArticles = EntryPointAccessors.fromApplication(
        context.applicationContext,
        WidgetArticlesEntryPoint::class.java
    ).articles()
}
