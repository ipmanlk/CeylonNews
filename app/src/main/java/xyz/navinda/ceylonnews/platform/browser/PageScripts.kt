package xyz.navinda.ceylonnews.platform.browser

/**
 * Page-side scripts stay fixed in the app. Recipe values enter a script only
 * through the JSON literal helpers below.
 */
internal object PageScripts {
    fun stringLiteral(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")

                '\\' -> out.append("\\\\")

                '\n' -> out.append("\\n")

                '\r' -> out.append("\\r")

                '\t' -> out.append("\\t")

                '\b' -> out.append("\\b")

                '\u000C' -> out.append("\\f")

                '\u2028' -> out.append("\\u2028")

                '\u2029' -> out.append("\\u2029")

                '<' -> out.append("\\u003c")

                '>' -> out.append("\\u003e")

                '&' -> out.append("\\u0026")

                else -> if (ch.code < 0x20) {
                    out.append("\\u")
                    out.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
        return out.toString()
    }

    fun listLiteral(values: List<String>): String =
        values.joinToString(",", "[", "]") { stringLiteral(it) }

    val NETWORK_HOOK = """
        (() => {
          const state = { last: Date.now() };
          window.__cnPageQuiet = state;
          const mark = () => { state.last = Date.now(); };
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
    """.trimIndent()

    fun quietCheck(quietMs: Int): String {
        val millis = quietMs.coerceIn(0, MAX_QUIET_MS)
        return """
            (() => {
              if (document.readyState !== 'complete') return false;
              const state = window.__cnPageQuiet;
              if (!state || typeof state.last !== 'number') return false;
              return Date.now() - state.last >= $millis;
            })()
        """.trimIndent()
    }

    fun waitCheck(selector: String): String = """
        (() => {
          try {
            return document.querySelector(${stringLiteral(selector)}) !== null;
          } catch (_) {
            return false;
          }
        })()
    """.trimIndent()

    fun actions(dismiss: List<String>, scroll: Boolean): String {
        val scrollLine = if (scroll) {
            "window.scrollTo(0, document.body ? document.body.scrollHeight : 0);"
        } else {
            ""
        }
        return """
            (() => {
              const selectors = ${listLiteral(dismiss)};
              for (const selector of selectors) {
                try {
                  document.querySelectorAll(selector).forEach(node => {
                    if (node.parentNode) node.parentNode.removeChild(node);
                  });
                } catch (_) {}
              }
              $scrollLine
              return 'ready';
            })()
        """.trimIndent()
    }

    val CAPTURE = """
        (() => {
          const title = document.title || '';
          const text = document.body ? document.body.innerText : '';
          const html = document.documentElement ? document.documentElement.outerHTML : '';
          const url = window.location ? window.location.href : '';
          return JSON.stringify({title, text, html, url});
        })()
    """.trimIndent()

    val CHALLENGE_PROBE = """
        (() => {
          const title = document.title || '';
          const body = document.body;
          const text = body ? body.innerText.slice(0, 4000) : '';
          let scripts = '';
          for (const script of document.scripts) {
            const remaining = 8000 - scripts.length;
            if (remaining <= 0) break;
            scripts += (script.textContent || '').slice(0, remaining) + '\n';
          }
          return JSON.stringify({title, text, scripts});
        })()
    """.trimIndent()

    const val MAX_QUIET_MS = 10_000
}
