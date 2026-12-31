package xyz.navinda.ceylonnews.ingest.engine.block

import org.jsoup.Jsoup
import xyz.navinda.ceylonnews.ingest.engine.image.ImagePromoter

/**
 * Makes an article body ready for the shared cleaner: lifts images out of noscript,
 * resolves lazy image addresses, drops SVG and splits double-break paragraphs.
 */
internal object BodyPrep {
    fun prepare(
        html: String,
        lazyAttributes: List<String>,
        baseUrl: String,
        tick: () -> Unit
    ): String {
        tick()
        val document = Jsoup.parseBodyFragment(html, baseUrl)
        val root = document.body()
        root.select("svg").remove()
        ImagePromoter.promote(root, lazyAttributes, baseUrl, tick)
        BrSplitter.split(root, tick)
        tick()
        return root.html()
    }
}
