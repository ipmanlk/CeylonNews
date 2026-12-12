package xyz.navinda.ceylonnews.platform.browser

import android.webkit.CookieManager
import android.webkit.WebStorage

/** Removes cookies and site storage after a full app reset. */
fun clearBrowserStorage() {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
}
