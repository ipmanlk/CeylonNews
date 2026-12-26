package xyz.navinda.ceylonnews.widget

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.model.WidgetArticle
import xyz.navinda.ceylonnews.data.repository.WidgetAppearance
import xyz.navinda.ceylonnews.data.repository.WidgetRepository
import xyz.navinda.ceylonnews.platform.work.BackgroundWorkCutover

/** The two reads the widget list makes, from whichever store is in charge. */
interface WidgetSource {
    val appearance: Flow<WidgetAppearance>

    suspend fun latest(limit: Int): List<WidgetArticle>
}

/** The old repository read model, used while the background cutover is off. */
class LegacyWidgetSource(private val repository: WidgetRepository) : WidgetSource {
    override val appearance: Flow<WidgetAppearance> get() = repository.appearance

    override suspend fun latest(limit: Int): List<WidgetArticle> = repository.latest(limit)
}

/** The new store read model, used once the background cutover is on. */
class StoredWidgetSource(private val articles: NewWidgetArticles) : WidgetSource {
    override val appearance: Flow<WidgetAppearance> get() = articles.appearance

    override suspend fun latest(limit: Int): List<WidgetArticle> = articles.latest(limit)
}

/** Resolves the widget read model for the system-owned widget receiver. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetRepositoryEntryPoint {
    fun repository(): WidgetRepository

    fun stored(): NewWidgetArticles
}

object WidgetDependencies {
    fun from(context: Context): WidgetSource {
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetRepositoryEntryPoint::class.java
        )
        return if (BackgroundWorkCutover.ENABLED) {
            StoredWidgetSource(entry.stored())
        } else {
            LegacyWidgetSource(entry.repository())
        }
    }
}
