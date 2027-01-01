package xyz.navinda.ceylonnews.designsystem.icons

import androidx.compose.runtime.Immutable
import xyz.navinda.ceylonnews.designsystem.R

/**
 * A Phosphor icon available in one or both weights. The regular weight is an
 * outline; the fill weight is a solid glyph. Icons that ship in a single weight
 * point both fields at the same drawable, so callers never have to know which
 * weights exist.
 */
@Immutable
class PhosphorIcon internal constructor(
    internal val regularRes: Int,
    internal val fillRes: Int = regularRes
) {
    /** Whether this icon has a distinct solid variant. */
    val hasFill: Boolean get() = fillRes != regularRes
}

/** The app's icon inventory, named after the Phosphor assets it is generated from. */
object PhosphorIcons {
    /** A left-pointing arrow, used for back navigation. */
    val arrowLeft = PhosphorIcon(R.drawable.ic_ph_arrow_left_regular)

    /** An arrow leaving a square, used for "open original". */
    val arrowSquareOut = PhosphorIcon(R.drawable.ic_ph_arrow_square_out_regular)

    /** A single circular update arrow, used for the news refresh cadence. */
    val arrowClockwise = PhosphorIcon(R.drawable.ic_ph_arrow_clockwise_regular)

    /** Two circular update arrows, used for checking source updates. */
    val arrowsClockwise = PhosphorIcon(R.drawable.ic_ph_arrows_clockwise_regular)

    /** A counter-clockwise arrow, used to restore defaults. */
    val arrowCounterClockwise = PhosphorIcon(R.drawable.ic_ph_arrow_counter_clockwise_regular)

    /** A bell, used for story alerts and their frequency. */
    val bell = PhosphorIcon(R.drawable.ic_ph_bell_regular)

    /** An open book, used for reading duration and history. */
    val bookOpen = PhosphorIcon(R.drawable.ic_ph_book_open_regular)

    /** A broadcast mark, used for the news source inventory. */
    val broadcast = PhosphorIcon(R.drawable.ic_ph_broadcast_regular)

    /** A half-shaded circle, used for the theme choice. */
    val circleHalfTilt = PhosphorIcon(R.drawable.ic_ph_circle_half_tilt_regular)

    /** Stacked storage, used for temporary files. */
    val database = PhosphorIcon(R.drawable.ic_ph_database_regular)

    /** An envelope, used for contact mail. */
    val envelopeSimple = PhosphorIcon(R.drawable.ic_ph_envelope_simple_regular)

    /** A crossed-out eye, used to hide read articles. */
    val eyeSlash = PhosphorIcon(R.drawable.ic_ph_eye_slash_regular)

    /** A folded document, used for licences and legal copy. */
    val fileText = PhosphorIcon(R.drawable.ic_ph_file_text_regular)

    /** A six-tooth gear, used for the Settings destination. */
    val gearSix = PhosphorIcon(
        R.drawable.ic_ph_gear_six_regular,
        R.drawable.ic_ph_gear_six_fill
    )

    /** A globe, used for language and web links. */
    val globe = PhosphorIcon(R.drawable.ic_ph_globe_regular)

    /** A landscape, used for image loading. */
    val image = PhosphorIcon(R.drawable.ic_ph_image_regular)

    /** A folded newspaper with both outline and solid variants. */
    val newspaper = PhosphorIcon(
        R.drawable.ic_ph_newspaper_regular,
        R.drawable.ic_ph_newspaper_fill
    )

    /** A paper plane, used to share a troubleshooting report. */
    val paperPlaneTilt = PhosphorIcon(R.drawable.ic_ph_paper_plane_tilt_regular)

    /** A shield with a check, used for the privacy policy. */
    val shieldCheck = PhosphorIcon(R.drawable.ic_ph_shield_check_regular)

    /** Unequal text rows, used for the news layout choice. */
    val rows = PhosphorIcon(R.drawable.ic_ph_rows_regular)

    /** A video camera, used for video loading. */
    val videoCamera = PhosphorIcon(R.drawable.ic_ph_video_camera_regular)

    /** Ascending signal bars, used for mobile data. */
    val wifiHigh = PhosphorIcon(R.drawable.ic_ph_wifi_high_regular)

    /** A solid bookmark, used when an article is saved. */
    val bookmark = PhosphorIcon(R.drawable.ic_ph_bookmark_fill)

    /** A bookmark with both an outline and a solid variant. */
    val bookmarkSimple = PhosphorIcon(
        R.drawable.ic_ph_bookmark_simple_regular,
        R.drawable.ic_ph_bookmark_simple_fill
    )

    /** A broom, used for clearing cached data. */
    val broom = PhosphorIcon(R.drawable.ic_ph_broom_regular)

    /** A check mark, used for a selected choice. */
    val check = PhosphorIcon(R.drawable.ic_ph_check_regular)

    /** A circled check mark, used as the read indicator on feed cards. */
    val checkCircle = PhosphorIcon(R.drawable.ic_ph_check_circle_regular)

    /** A blank calendar page, used next to an article's date. */
    val calendarBlank = PhosphorIcon(R.drawable.ic_ph_calendar_blank_regular)

    /** A right-pointing caret, used on rows that open something. */
    val caretRight = PhosphorIcon(R.drawable.ic_ph_caret_right_regular)

    /** Two overlapping squares, used for copying a link. */
    val copy = PhosphorIcon(R.drawable.ic_ph_copy_regular)

    /** Three vertical dots, used for an overflow menu. */
    val dotsThreeVertical = PhosphorIcon(R.drawable.ic_ph_dots_three_vertical_regular)

    /** An arrow into a tray, used for saving an image. */
    val downloadSimple = PhosphorIcon(R.drawable.ic_ph_download_simple_regular)

    /** A clock with both outline and solid variants, used for history. */
    val clockCounterClockwise = PhosphorIcon(
        R.drawable.ic_ph_clock_counter_clockwise_regular,
        R.drawable.ic_ph_clock_counter_clockwise_fill
    )

    /** A gear with both outline and solid variants, used for settings. */
    val gear = PhosphorIcon(
        R.drawable.ic_ph_gear_regular,
        R.drawable.ic_ph_gear_fill
    )

    /** A house with both outline and solid variants, used for the home tab. */
    val house = PhosphorIcon(
        R.drawable.ic_ph_house_regular,
        R.drawable.ic_ph_house_fill
    )

    /** A magnifier with both outline and solid variants, used for search. */
    val magnifyingGlass = PhosphorIcon(
        R.drawable.ic_ph_magnifying_glass_regular,
        R.drawable.ic_ph_magnifying_glass_fill
    )

    /** A solid moon, used for dark mode. */
    val moon = PhosphorIcon(R.drawable.ic_ph_moon_fill)

    /** A solid clipping of a newspaper, used on the language screen. */
    val newspaperClipping = PhosphorIcon(R.drawable.ic_ph_newspaper_clipping_fill)

    /** A text size mark with both outline and solid variants. */
    val textAa = PhosphorIcon(
        R.drawable.ic_ph_text_aa_regular,
        R.drawable.ic_ph_text_aa_fill
    )

    /** A text mark, used for the script font choice. */
    val textT = PhosphorIcon(R.drawable.ic_ph_text_t_regular)

    /** A solid translate mark, used for the language setting. */
    val translate = PhosphorIcon(R.drawable.ic_ph_translate_fill)

    /** A trash can, used for clearing history. */
    val trash = PhosphorIcon(R.drawable.ic_ph_trash_regular)

    /** A circled warning, used in error states. */
    val warningCircle = PhosphorIcon(R.drawable.ic_ph_warning_circle_regular)

    /** A wrench, used on the troubleshooting row. */
    val wrench = PhosphorIcon(R.drawable.ic_ph_wrench_regular)

    /** A crossed-out wifi mark, used on the offline banner. */
    val wifiSlash = PhosphorIcon(R.drawable.ic_ph_wifi_slash_regular)

    /** A close cross, used on dialogs. */
    val x = PhosphorIcon(R.drawable.ic_ph_x_regular)

    /** A cross inside a circle, used to clear the search box. */
    val xCircle = PhosphorIcon(R.drawable.ic_ph_x_circle_regular)

    /** An upward arrow, used by the new-stories pill. */
    val arrowUp = PhosphorIcon(R.drawable.ic_ph_arrow_up_regular)

    /** A share graph, used by the article share button. */
    val shareNetwork = PhosphorIcon(R.drawable.ic_ph_share_network_regular)

    /** Two pause bars, used by the listen controls. */
    val pause = PhosphorIcon(R.drawable.ic_ph_pause_regular)

    /** A play triangle, used by the listen controls. */
    val play = PhosphorIcon(R.drawable.ic_ph_play_regular)

    /** A stop square, used by the listen controls. */
    val stop = PhosphorIcon(R.drawable.ic_ph_stop_regular)
}
