package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// CSS splits the leading above and below a line, so text sits on the baseline it
// would in the browser. Compose trims by default, which shifts lines by a few
// pixels, so every style that sets a line height asks for centred, untrimmed
// leading instead.
private val CenteredLeading = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

private fun cnStyle(
    size: Int,
    weight: Int,
    lineHeightRatio: Float,
    letterSpacingEm: Float = 0f,
    align: TextAlign? = null,
    family: FontFamily = CnFonts.Inter
): TextStyle = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    fontWeight = FontWeight(weight),
    lineHeight = (size * lineHeightRatio).sp,
    lineHeightStyle = CenteredLeading,
    letterSpacing = letterSpacingEm.em,
    textAlign = align ?: TextAlign.Unspecified,
    color = androidx.compose.ui.graphics.Color.Unspecified
)

/**
 * Every text style in the app, named after its role. Sizes and line heights are
 * copied from the current stylesheet, so a component asks for a role and gets
 * the same type as the web app. Colours are left open; the palette supplies them
 * so light and dark track together.
 */
object CnType {
    /** Page titles such as "Ceylon News". */
    val h1 = cnStyle(size = 32, weight = 800, lineHeightRatio = 1.1f, letterSpacingEm = -0.02f)

    /** Dialog titles and the base hero title. */
    val h2 = cnStyle(size = 20, weight = 700, lineHeightRatio = 1.3f, letterSpacingEm = -0.02f)

    /** Card titles and the base article heading. */
    val h3 = cnStyle(size = 18, weight = 700, lineHeightRatio = 1.35f, letterSpacingEm = -0.02f)

    /** The default body copy. */
    val body = cnStyle(size = 16, weight = 400, lineHeightRatio = 1.5f)

    /** Dialog messages and other secondary paragraphs. */
    val paragraph = cnStyle(size = 15, weight = 400, lineHeightRatio = 1.6f)

    /** Subtitles, meta rows and storage notes. */
    val textSm = cnStyle(size = 13, weight = 400, lineHeightRatio = 1.4f)

    /** Compact card meta. */
    val textXs = cnStyle(size = 11, weight = 400, lineHeightRatio = 1.3f)

    /** Uppercase section headers. */
    val sectionTitle =
        cnStyle(size = 14, weight = 700, lineHeightRatio = 1.5f, letterSpacingEm = 0.08f)

    /** The "TODAY" label above the home title. */
    val headerSubtitle =
        cnStyle(size = 13, weight = 700, lineHeightRatio = 1.4f, letterSpacingEm = 0.05f)

    /** A source badge on a card. */
    val badge = cnStyle(size = 11, weight = 700, lineHeightRatio = 1.4f, letterSpacingEm = 0.05f)

    /** A source badge drawn on the accent colour. */
    val badgeSolid =
        cnStyle(size = 11, weight = 700, lineHeightRatio = 1.4f, letterSpacingEm = 0.05f)

    /** A clickable source label in a standard card byline. */
    val sourceLabel = cnStyle(size = 13, weight = 600, lineHeightRatio = 1.4f)

    /** The hero card's title. */
    val heroTitle = cnStyle(size = 24, weight = 700, lineHeightRatio = 1.2f)

    /** The photograph-led story at the top of the home page. */
    val leadTitle = cnStyle(
        size = 28,
        weight = 700,
        lineHeightRatio = 1.18f,
        letterSpacingEm = -0.02f
    )

    /** One of the three opening headlines under the lead. */
    val secondaryTitle = cnStyle(
        size = 18,
        weight = 600,
        lineHeightRatio = 1.3f,
        letterSpacingEm = -0.01f
    )

    /** A row in the Latest river. */
    val latestTitle = cnStyle(
        size = 16,
        weight = 600,
        lineHeightRatio = 1.35f,
        letterSpacingEm = -0.01f
    )

    /** A sentence-case section heading on the home page. */
    val homeSection = cnStyle(
        size = 20,
        weight = 700,
        lineHeightRatio = 1.3f,
        letterSpacingEm = -0.01f
    )

    /** A publisher tab in the home source strip. */
    val sourceTab = cnStyle(size = 14, weight = 500, lineHeightRatio = 1.4f)

    /** A standard card's title. */
    val standardTitle = cnStyle(size = 16, weight = 600, lineHeightRatio = 1.35f)

    /** A compact card's title. */
    val compactTitle = cnStyle(size = 14, weight = 600, lineHeightRatio = 1.3f)

    /** The article page title. */
    val articleTitle =
        cnStyle(size = 26, weight = 800, lineHeightRatio = 1.2f, letterSpacingEm = -0.02f)

    /** The article's date row. */
    val articleMeta = cnStyle(size = 14, weight = 400, lineHeightRatio = 1.5f)

    /** A button label. */
    val button = cnStyle(size = 15, weight = 600, lineHeightRatio = 1.5f)

    /** The large "Read Original" button label. */
    val buttonLarge = cnStyle(size = 17, weight = 600, lineHeightRatio = 1.5f)

    /** A bottom bar label. */
    val navLabel = cnStyle(size = 12, weight = 500, lineHeightRatio = 1.5f)

    /** A source pill. */
    val pill = cnStyle(size = 14, weight = 500, lineHeightRatio = 1.5f)

    /** A settings row label. */
    val settingLabel = cnStyle(size = 16, weight = 500, lineHeightRatio = 1.5f)

    /** The search input's text. */
    val searchInput = cnStyle(size = 16, weight = 400, lineHeightRatio = 1.5f)

    /** A dialog header title. */
    val modalTitle = cnStyle(size = 18, weight = 600, lineHeightRatio = 1.35f)

    /** A toast message. */
    val toast = cnStyle(size = 14, weight = 400, lineHeightRatio = 1.5f)

    /** The offline banner message. */
    val offlineBanner = cnStyle(size = 13, weight = 400, lineHeightRatio = 1.5f)

    /** An empty-state message. */
    val emptyState = cnStyle(size = 16, weight = 400, lineHeightRatio = 1.5f)

    /** The centred footer note on the language screen. */
    val footerNote = cnStyle(
        size = 12,
        weight = 400,
        lineHeightRatio = 1.5f,
        align = TextAlign.Center
    )

    /** A language card's endonym. */
    val langButton = cnStyle(size = 16, weight = 600, lineHeightRatio = 1.5f)

    /** The "EN"/"SI"/"TA" label inside a language badge. */
    val langBadge = cnStyle(size = 16, weight = 700, lineHeightRatio = 1.5f)

    /** Builds the article body style for one of the reader's text sizes. */
    fun articleBodyStyle(sizeSp: Int): TextStyle =
        cnStyle(size = sizeSp, weight = 400, lineHeightRatio = 1.75f)
}
