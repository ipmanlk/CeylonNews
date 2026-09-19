package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The full colour palette a screen paints with. Every value comes from the
 * current app's stylesheet, so the two themes describe the same surfaces with
 * different values and nothing is inferred at the call site.
 */
@Immutable
data class CnPalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardHover: Color,
    val textMain: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentLight: Color,
    val border: Color,
    val borderLight: Color,
    val glassBackground: Color,
    val glassBorder: Color,
    val onAccent: Color,
    val accentGradient: List<Color>,
    val heroOverlay: List<Color>,
    val heroMeta: Color
)

/** Fixed colours that do not change with the theme. */
object CnColors {
    /** White text drawn on the accent colour in both themes. */
    val OnAccent = Color(0xFFFFFFFF)

    /** The error red used by the danger button and warning copy. */
    val Danger = Color(0xFFEF4444)

    /** The dim layer behind a dialog. */
    val DialogScrim = Color(0x80000000)

    /** The background the launcher icon art sits on. */
    val LauncherBackground = Color(0xFFE5E5E5)

    /** The full-screen image viewer behind the photo. */
    val ViewerBackground = Color(0xFF000000)

    /** The colour painted during the launch splash. */
    val SplashBackground = Color(0xFF161616)

    /** The grey a missing image settles on while it loads. */
    val ImagePlaceholder = Color(0xFFF5F5F5)

    /** The outline of the placeholder's picture glyph. */
    val PlaceholderStroke = Color(0xFFC9C9C9)

    /** The caption colour on the placeholder artwork. */
    val PlaceholderText = Color(0xFF888888)

    /** The light theme. */
    val Light = CnPalette(
        isDark = false,
        background = Color(0xFFFAFAFA),
        card = Color(0xFFFFFFFF),
        cardHover = Color(0xFFF5F5F5),
        textMain = Color(0xFF1A1A1A),
        textSecondary = Color(0xFF555555),
        textMuted = Color(0xFF888888),
        accent = Color(0xFFE5493A),
        accentLight = Color(0xFFFEF2F2),
        border = Color(0xFFEEEEEE),
        borderLight = Color(0xFFF5F5F5),
        glassBackground = Color(0xD9FFFFFF),
        glassBorder = Color(0x14000000),
        onAccent = OnAccent,
        accentGradient = listOf(Color(0xFFE5493A), Color(0xFFFF6B5B)),
        heroOverlay = listOf(Color(0xD9000000), Color(0x99000000), Color(0x00000000)),
        heroMeta = Color(0xCCFFFFFF)
    )

    /** The dark theme. */
    val Dark = CnPalette(
        isDark = true,
        background = Color(0xFF0A0A0A),
        card = Color(0xFF161616),
        cardHover = Color(0xFF1F1F1F),
        textMain = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFA0A0A0),
        textMuted = Color(0xFF666666),
        accent = Color(0xFFFF6B5B),
        accentLight = Color(0x26FF6B5B),
        border = Color(0xFF222222),
        borderLight = Color(0xFF1A1A1A),
        glassBackground = Color(0xD90A0A0A),
        glassBorder = Color(0x14FFFFFF),
        onAccent = OnAccent,
        accentGradient = listOf(Color(0xFFFF6B5B), Color(0xFFFF8A7A)),
        heroOverlay = listOf(Color(0xD9000000), Color(0x99000000), Color(0x00000000)),
        heroMeta = Color(0xCCFFFFFF)
    )

    /**
     * The true-black variant. Surfaces sit on black so lit pixels stay minimal;
     * cards lift one step to remain visible against the ground.
     */
    val Black = CnPalette(
        isDark = true,
        background = Color(0xFF000000),
        card = Color(0xFF0A0A0A),
        cardHover = Color(0xFF1A1A1A),
        textMain = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFA0A0A0),
        textMuted = Color(0xFF666666),
        accent = Color(0xFFFF6B5B),
        accentLight = Color(0x26FF6B5B),
        border = Color(0xFF262626),
        borderLight = Color(0xFF1A1A1A),
        glassBackground = Color(0xD9000000),
        glassBorder = Color(0x14FFFFFF),
        onAccent = OnAccent,
        accentGradient = listOf(Color(0xFFFF6B5B), Color(0xFFFF8A7A)),
        heroOverlay = listOf(Color(0xD9000000), Color(0x99000000), Color(0x00000000)),
        heroMeta = Color(0xCCFFFFFF)
    )

    /**
     * Blends two palettes. The theme switch drives this with a single progress
     * value so every token moves together over the same duration.
     */
    fun lerp(start: CnPalette, stop: CnPalette, fraction: Float): CnPalette {
        fun mix(a: Color, b: Color): Color = lerp(a, b, fraction)
        return CnPalette(
            isDark = if (fraction < 0.5f) start.isDark else stop.isDark,
            background = mix(start.background, stop.background),
            card = mix(start.card, stop.card),
            cardHover = mix(start.cardHover, stop.cardHover),
            textMain = mix(start.textMain, stop.textMain),
            textSecondary = mix(start.textSecondary, stop.textSecondary),
            textMuted = mix(start.textMuted, stop.textMuted),
            accent = mix(start.accent, stop.accent),
            accentLight = mix(start.accentLight, stop.accentLight),
            border = mix(start.border, stop.border),
            borderLight = mix(start.borderLight, stop.borderLight),
            glassBackground = mix(start.glassBackground, stop.glassBackground),
            glassBorder = mix(start.glassBorder, stop.glassBorder),
            onAccent = mix(start.onAccent, stop.onAccent),
            accentGradient = start.accentGradient.zip(stop.accentGradient, ::mix),
            heroOverlay = start.heroOverlay.zip(stop.heroOverlay, ::mix),
            heroMeta = mix(start.heroMeta, stop.heroMeta)
        )
    }

    /** The accent gradient brush, angled from the top left to the bottom right. */
    fun accentBrush(palette: CnPalette): Brush = Brush.linearGradient(palette.accentGradient)

    /** The dark gradient laid over a hero image so white text stays readable. */
    fun heroOverlayBrush(palette: CnPalette): Brush =
        Brush.verticalGradient(palette.heroOverlay.reversed())
}
