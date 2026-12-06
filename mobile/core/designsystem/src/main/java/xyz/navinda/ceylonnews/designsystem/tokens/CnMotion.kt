package xyz.navinda.ceylonnews.designsystem.tokens

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec

/**
 * The timings the app animates with. The curve matches the stylesheet's
 * `cubic-bezier(0.4, 0, 0.2, 1)` so motion feels the same as the web app.
 */
object CnMotion {
    /** The shared easing curve, used for state changes such as a colour or a pill. */
    val easing: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    /** Material's standard decelerate curve, for screens entering. */
    val decelerate: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** Material's standard accelerate curve, for screens leaving. */
    val accelerate: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /**
     * The curve the stylesheet's entrance animations use. The stylesheet calls
     * it `ease`, which advances further per frame than [easing], so a card that
     * fades and rises into place settles earlier in the same duration.
     */
    val enterEasing: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

    /** How long a feed card takes to fade and rise into place. */
    val feedEnterMs = 280

    /** How far a feed card rises as it fades in, in dp. */
    val feedEnterRiseDp = 12

    /** The delay before the first standard card settles. */
    val staggerHeroMs = 30

    /** The delays before the second, third and fourth feed items settle. */
    val staggerStandardMs = listOf(60, 90, 120)

    /** How long a content panel takes to fade in. */
    val contentFadeMs = 300

    /** How long a press takes to shrink and recover. */
    val pressMs = 100

    /** How long the card press scale takes. */
    val cardPressMs = 100

    /** How long the button press scale takes. */
    val buttonPressMs = 100

    /** How long the bottom bar icon press takes. */
    val navPressMs = 120

    /** One pass of the skeleton shimmer. */
    val skeletonShimmerMs = 1500

    /** One full turn of a spinner. */
    val spinnerMs = 800

    /** How long a source pill takes to change state. */
    val pillMs = 200

    /** How long the switch thumb takes to slide. */
    val switchMs = 200

    /** How long a dialog takes to scale and fade in. */
    val dialogMs = 200

    /** How long a toast or banner takes to appear. */
    val toastMs = 200

    /** How long the theme colours take to cross-fade. */
    val themeMs = 300

    /** How long a pushed screen slides in. */
    val navEnterMs = 280

    /** How long the previous screen slides away on a push. */
    val navExitMs = 200

    /** The fade that follows a screen's slide, once the old screen is gone. */
    val navFadeInMs = 160

    /** The fade that clears the screen being replaced. */
    val navFadeOutMs = 100

    /** How long the fade waits for the old screen to clear. */
    val navFadeDelayMs = 100

    /** A top-level tab switch is a short fade, not a directional slide. */
    val topLevelFadeMs = 120

    /** How far a pushed screen drifts in from the edge, as a screen fraction. */
    val navSlideFraction = 0.1f

    /** The ending scale of the screen the reader is leaving on a back gesture. */
    val predictiveExitScale = 0.92f

    /** The starting scale of the screen the reader is returning to. */
    val predictiveEnterScale = 1.04f

    /** Builds a tween that uses the shared easing curve. */
    fun <T> tween(durationMillis: Int): FiniteAnimationSpec<T> =
        TweenSpec(durationMillis = durationMillis, easing = easing)

    /** Builds a tween that uses the entrance curve. */
    fun <T> enterTween(durationMillis: Int): FiniteAnimationSpec<T> =
        TweenSpec(durationMillis = durationMillis, easing = enterEasing)

    /** A tween with the default duration, for callers that do not care about the length. */
    fun <T> tween(): FiniteAnimationSpec<T> = tween(themeMs)
}
