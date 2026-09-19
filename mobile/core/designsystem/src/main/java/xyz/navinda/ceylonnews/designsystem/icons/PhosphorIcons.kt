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

    /** A solid bookmark, used when an article is saved. */
    val bookmark = PhosphorIcon(R.drawable.ic_ph_bookmark_fill)

    /** A bookmark with both an outline and a solid variant. */
    val bookmarkSimple = PhosphorIcon(
        R.drawable.ic_ph_bookmark_simple_regular,
        R.drawable.ic_ph_bookmark_simple_fill
    )

    /** A solid broom, used for clearing cached data. */
    val broom = PhosphorIcon(R.drawable.ic_ph_broom_fill)

    /** A circled check mark, used as the read indicator on feed cards. */
    val checkCircle = PhosphorIcon(R.drawable.ic_ph_check_circle_regular)

    /** A blank calendar page, used next to an article's date. */
    val calendarBlank = PhosphorIcon(R.drawable.ic_ph_calendar_blank_regular)

    /** A right-pointing caret, used on rows that open something. */
    val caretRight = PhosphorIcon(R.drawable.ic_ph_caret_right_regular)

    /** Two overlapping squares, used for copying a link. */
    val copy = PhosphorIcon(R.drawable.ic_ph_copy_regular)

    /** An arrow into a tray, used for saving an image. */
    val downloadSimple = PhosphorIcon(R.drawable.ic_ph_download_simple_regular)

    /** A clock with both outline and solid variants, used for history. */
    val clockCounterClockwise = PhosphorIcon(
        R.drawable.ic_ph_clock_counter_clockwise_regular,
        R.drawable.ic_ph_clock_counter_clockwise_fill
    )

    /** An envelope, used for the contact link. */
    val envelope = PhosphorIcon(R.drawable.ic_ph_envelope_regular)

    /** A gear with both outline and solid variants, used for settings. */
    val gear = PhosphorIcon(
        R.drawable.ic_ph_gear_regular,
        R.drawable.ic_ph_gear_fill
    )

    /** A solid hard drive, used for storage. */
    val hardDrive = PhosphorIcon(R.drawable.ic_ph_hard_drive_fill)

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

    /** A solid newspaper, used for feeds. */
    val newspaper = PhosphorIcon(R.drawable.ic_ph_newspaper_fill)

    /** A solid clipping of a newspaper, used on the language screen. */
    val newspaperClipping = PhosphorIcon(R.drawable.ic_ph_newspaper_clipping_fill)

    /** A text size mark with both outline and solid variants. */
    val textAa = PhosphorIcon(
        R.drawable.ic_ph_text_aa_regular,
        R.drawable.ic_ph_text_aa_fill
    )

    /** A solid text size mark, used for the largest text setting. */
    val textT = PhosphorIcon(R.drawable.ic_ph_text_t_fill)

    /** A solid translate mark, used for the language setting. */
    val translate = PhosphorIcon(R.drawable.ic_ph_translate_fill)

    /** A trash can, used for clearing history. */
    val trash = PhosphorIcon(R.drawable.ic_ph_trash_regular)

    /** A circled warning, used in error states. */
    val warningCircle = PhosphorIcon(R.drawable.ic_ph_warning_circle_regular)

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

    /** Every icon in the inventory, for the preview sheet. */
    val all: List<PhosphorIcon> = listOf(
        arrowLeft,
        arrowSquareOut,
        bookmark,
        bookmarkSimple,
        broom,
        checkCircle,
        calendarBlank,
        caretRight,
        copy,
        downloadSimple,
        clockCounterClockwise,
        envelope,
        gear,
        hardDrive,
        house,
        magnifyingGlass,
        moon,
        newspaper,
        newspaperClipping,
        textAa,
        textT,
        translate,
        trash,
        warningCircle,
        wifiSlash,
        x,
        xCircle,
        arrowUp,
        shareNetwork,
        pause,
        play,
        stop
    )
}
