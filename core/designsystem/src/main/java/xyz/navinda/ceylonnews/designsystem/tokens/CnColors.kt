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
    val danger: Color,
    val accent: Color,
    val accentStrong: Color,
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

    /** The fixed red for error icons and fills; text reads the danger token. */
    val Danger = Color(0xFFC0271B)

    /** The dim layer behind a dialog. */
    val DialogScrim = Color(0x80000000)

    /** The full-screen image viewer behind the photo. */
    val ViewerBackground = Color(0xFF000000)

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
        textMuted = Color(0xFF6B6B6B),
        danger = Color(0xFFC0271B),
        accent = Color(0xFFC63A2B),
        accentStrong = Color(0xFFC73E31),
        accentLight = Color(0xFFFEF2F2),
        border = Color(0xFFEEEEEE),
        borderLight = Color(0xFFF5F5F5),
        glassBackground = Color(0xF2FFFFFF),
        glassBorder = Color(0x14000000),
        onAccent = OnAccent,
        accentGradient = listOf(Color(0xFFD63A2C), Color(0xFFFF6B5B)),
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
        textMuted = Color(0xFF8F8F8F),
        danger = Color(0xFFFF6B5B),
        accent = Color(0xFFFF6B5B),
        accentStrong = Color(0xFFC73E31),
        accentLight = Color(0x26FF6B5B),
        border = Color(0xFF222222),
        borderLight = Color(0xFF1A1A1A),
        glassBackground = Color(0xF20A0A0A),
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
        textMuted = Color(0xFF8F8F8F),
        danger = Color(0xFFFF6B5B),
        accent = Color(0xFFFF6B5B),
        accentStrong = Color(0xFFC73E31),
        accentLight = Color(0x26FF6B5B),
        border = Color(0xFF262626),
        borderLight = Color(0xFF1A1A1A),
        glassBackground = Color(0xF2000000),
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
            danger = mix(start.danger, stop.danger),
            accent = mix(start.accent, stop.accent),
            accentStrong = mix(start.accentStrong, stop.accentStrong),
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

    /**
     * The palette at a theme progress. Progress runs light to dark over 0..1
     * and dark to true black over 1..2, so every step stays on one segment and
     * the two ends never overshoot their palettes.
     */
    fun paletteAt(progress: Float): CnPalette = when {
        progress <= 1f -> lerp(Light, Dark, progress.coerceIn(0f, 1f))
        else -> lerp(Dark, Black, (progress - 1f).coerceIn(0f, 1f))
    }

    /** The dark gradient laid over a hero image so white text stays readable. */
    fun heroOverlayBrush(palette: CnPalette): Brush =
        Brush.verticalGradient(palette.heroOverlay.reversed())
}
