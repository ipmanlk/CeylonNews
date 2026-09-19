package xyz.navinda.ceylonnews.nav

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.R

/**
 * The shortcut contract: the launcher extras resolve to their tab, and
 * anything else lands on Home.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ShortcutTabTest {
    @Test
    fun `extras resolve to their tab`() {
        assertEquals(TopLevelRoute.Search, tabForShortcut("search"))
        assertEquals(TopLevelRoute.Saved, tabForShortcut("saved"))
        assertEquals(TopLevelRoute.Home, tabForShortcut("new-stories"))
    }

    @Test
    fun `anything else lands on home`() {
        assertEquals(TopLevelRoute.Home, tabForShortcut(null as String?))
        assertEquals(TopLevelRoute.Home, tabForShortcut(""))
    }

    @Test
    fun `shortcut data uris resolve by host`() {
        assertEquals(
            TopLevelRoute.Search,
            tabForShortcut(android.net.Uri.parse("ceylonnews://search"))
        )
        assertEquals(
            TopLevelRoute.Saved,
            tabForShortcut(android.net.Uri.parse("ceylonnews://saved"))
        )
        assertEquals(TopLevelRoute.Home, tabForShortcut(null as android.net.Uri?))
    }

    @Test
    fun `launcher shortcuts include new stories`() {
        val parser = ApplicationProvider.getApplicationContext<Context>()
            .resources
            .getXml(R.xml.shortcuts)
        val ids = buildList {
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG &&
                    parser.name == "shortcut"
                ) {
                    add(parser.getAttributeValue(ANDROID_NS, "shortcutId"))
                }
            }
        }

        assertEquals(listOf("search", "saved", "new_stories"), ids)
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
