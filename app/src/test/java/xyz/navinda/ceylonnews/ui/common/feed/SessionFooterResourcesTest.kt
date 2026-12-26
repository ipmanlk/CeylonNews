package xyz.navinda.ceylonnews.ui.common.feed

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.R

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SessionFooterResourcesTest {
    private val footerStrings = listOf(
        R.string.feed_session_loading,
        R.string.feed_session_set_aside,
        R.string.feed_session_offline,
        R.string.feed_session_mobile_off,
        R.string.feed_session_data_saver,
        R.string.feed_session_back_online,
        R.string.feed_session_failed,
        R.string.feed_session_daily_limit,
        R.string.feed_session_nothing_unread,
        R.string.feed_session_end,
        R.string.feed_session_end_without_history
    )

    @Test
    fun eachFooterStateHasEnglishSinhalaAndTamilCopy() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val english = footerStrings.map { context.getString(it, "Hiru News") }
        for (language in listOf("en", "si", "ta")) {
            val configuration = Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val localized = context.createConfigurationContext(configuration)
            footerStrings.forEachIndexed { index, id ->
                val text = localized.getString(id, "Hiru News")
                assertFalse("$language:$id", text.isBlank())
                if (language != "en") {
                    assertNotEquals("$language:$id", english[index], text)
                }
            }
        }
    }
}
