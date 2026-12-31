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

    /**
     * True once the page's own text has arrived and the selector matches. A page still
     * being read may hold only part of its list.
     */
    fun waitCheck(selector: String): String = """
        (() => {
          try {
            return document.readyState !== 'loading' &&
              document.querySelector(${stringLiteral(selector)}) !== null;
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

    /** Reads the page. Its plain text needs a full layout, so only [withText] asks for it. */
    fun capture(withText: Boolean): String = """
        (() => {
          const title = document.title || '';
          const text = $withText && document.body ? document.body.innerText : '';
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
}
