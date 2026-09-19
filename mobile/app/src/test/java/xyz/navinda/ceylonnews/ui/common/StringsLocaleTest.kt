package xyz.navinda.ceylonnews.ui.common

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The chrome-localization contract: the full string table resolves in
 * Sinhala and Tamil, with English underneath for anything untranslated.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StringsLocaleTest {
    @Test
    fun `home chrome resolves in sinhala`() {
        assertEquals("මුල් පිටුව", string("tab_home", SINHALA))
        assertEquals("සැකසීම්", string("settings_title", SINHALA))
        assertEquals("දැන්", string("time_just_now", SINHALA))
    }

    @Test
    fun `home chrome resolves in tamil`() {
        assertEquals("முகப்பு", string("tab_home", TAMIL))
        assertEquals("அமைப்புகள்", string("settings_title", TAMIL))
        assertEquals("இப்போது", string("time_just_now", TAMIL))
    }

    @Test
    fun `brand names stay put across locales`() {
        assertEquals("Ceylon News", string("app_name", SINHALA))
        assertEquals("Ceylon News", string("app_name", TAMIL))
    }

    private fun string(name: String, locale: Locale): String {
        val base = ApplicationProvider.getApplicationContext<android.content.Context>()
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        val localized = base.createConfigurationContext(config)
        val id = localized.resources.getIdentifier(name, "string", base.packageName)
        return localized.getString(id)
    }

    private companion object {
        val SINHALA: Locale = Locale.forLanguageTag("si")
        val TAMIL: Locale = Locale.forLanguageTag("ta")
    }
}
