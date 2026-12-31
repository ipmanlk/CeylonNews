package xyz.navinda.ceylonnews.platform.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Remembers across restarts which publisher the stored cookies belong to, so a visit
 * already accepted by its security check is not started over each time the app opens.
 */
internal class BrowserStorageOwner(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var host: String?
        get() = preferences.getString(HOST, null)
        set(value) = preferences.edit { putString(HOST, value) }

    private companion object {
        const val FILE = "page_browser"
        const val HOST = "host"
    }
}

/** Removes cookies and site storage after a full app reset. */
suspend fun clearBrowserStorage() = withContext(Dispatchers.Main.immediate) {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
}
