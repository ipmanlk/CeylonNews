package xyz.navinda.ceylonnews.platform.browser

import java.util.Locale
import org.json.JSONArray
import xyz.navinda.ceylonnews.ingest.discovery.BrowserRenderMode

internal object BrowserJavascript {
    fun originRules(host: String): Set<String> =
        setOf("https://$host", "https://*.$host")

    fun renderedContent(mode: BrowserRenderMode, text: String, html: String): String =
        if (mode == BrowserRenderMode.RawBody) text else html

    const val NETWORK_QUIET_HOOK = """
        (() => {
          const mark = () => { window.__cnLastRequest = Date.now(); };
          mark();
          const open = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function() {
            this.addEventListener('loadend', mark, {once: true});
            mark();
            return open.apply(this, arguments);
          };
          const fetcher = window.fetch;
          if (fetcher) {
            window.fetch = function() {
              mark();
              return fetcher.apply(this, arguments).finally(mark);
            };
          }
        })();
    """

    fun quietCheck(millis: Long) = """
        (() => {
          const quietFor = Date.now() - (window.__cnLastRequest || 0);
          return document.readyState === 'complete' && quietFor >= $millis;
        })()
    """.trimIndent()

    fun dismissAndScroll(selectors: List<String>): String {
        val selectorArray = JSONArray(selectors).toString()
        return """
            (() => {
              const selectors = $selectorArray;
              for (const selector of selectors) {
                try { document.querySelectorAll(selector).forEach(node => node.remove()); }
                catch (_) {}
              }
              window.scrollTo(0, document.body ? document.body.scrollHeight : 0);
              return 'ready';
            })()
        """.trimIndent()
    }

    val extractContent = """
        (() => {
          window.scrollTo(0, 0);
          const title = document.title || '';
          const text = document.body ? document.body.innerText : '';
          const html = document.documentElement ? document.documentElement.outerHTML : '';
          return JSON.stringify({title, text, html});
        })()
    """.trimIndent()

    val challengeCheck = """
        (() => {
          const title = (document.title || '').toLowerCase();
          const text = (document.body ? document.body.innerText : '')
            .slice(0, 2000).toLowerCase();
          let scripts = '';
          for (const script of document.scripts) {
            const remaining = 8000 - scripts.length;
            if (remaining <= 0) break;
            scripts += (script.textContent || '').slice(0, remaining).toLowerCase();
          }
          const noScript = Array.from(document.querySelectorAll('noscript'))
            .some(node => (node.textContent || '').toLowerCase()
              .includes('javascript is required'));
          return title.includes('you are being redirected') &&
            scripts.includes('sucuri_cloudproxy_js') &&
            (text.includes('javascript is required') || noScript);
        })()
    """.trimIndent()

    fun isChallenge(title: String, text: String, html: String): Boolean {
        val sample = listOf(title, text.take(2_000), html.take(8_000))
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        val sucuriRedirect = title.lowercase(Locale.ROOT)
            .contains(SUCURI_REDIRECT_TITLE) &&
            sample.contains(SUCURI_SCRIPT_MARKER) &&
            sample.contains(SUCURI_JAVASCRIPT_REQUIRED)
        return sucuriRedirect || CHALLENGE_MARKERS.any(sample::contains)
    }

    private val CHALLENGE_MARKERS = setOf(
        "verify you are human",
        "checking your browser",
        "cf-chl-"
    )

    private const val SUCURI_REDIRECT_TITLE = "you are being redirected"
    private const val SUCURI_SCRIPT_MARKER = "sucuri_cloudproxy_js"
    private const val SUCURI_JAVASCRIPT_REQUIRED = "javascript is required"
}
