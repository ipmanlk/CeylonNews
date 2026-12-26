package xyz.navinda.ceylonnews.platform.browser

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Removes cookies and site storage after a full app reset. */
suspend fun clearBrowserStorage() = withContext(Dispatchers.Main.immediate) {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
}
