package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.DrillSymbols
import dittotrace.files.KicadFormat

/** The versions of KiCad's board and footprint files at which their meaning changed. */
internal object Versions {
    /** From here on the marks of holes can have tolerances. */
    const val TOLERANCES = 20261217

    /** Those of the last change to footprints in each version, so that the first releases of KiCad 11 open its files as well. */
    const val FOOTPRINT_9 = 20241229
    const val FOOTPRINT_10 = 20260206
    const val FOOTPRINT_11 = 20261031

    /** The version of a board that does not say its own. A footprint that does not is older than all of them. */
    const val UNSAID = 20201115

    /** From here on layers can have a name for the user beside their own. */
    const val USER_LAYER_NAMES = 20200922

    /** Footprints before did not say that they have holes. */
    const val HOLES_SAID = 20200826
    const val BRACED_OVERBARS = 20210606
    const val COLORS_WITH_ALPHA = 20210824

    /** The last version in which an arc was given by its centre. */
    const val LAST_ARCS_BY_CENTER = 20210925

    /** The last version in which spokes to custom pads on a circle were straight. */
    const val LAST_SQUARE_SPOKES = 20211014
    const val FREE_PRIVATE_LAYERS = 20220427

    /** The last version in which the keywords made a footprint a net tie. */
    const val LAST_NET_TIE_KEYWORDS = 20220815
    const val TEARDROPS_FOR_PADS = 20230517
    const val FIELDS = 20230620
    const val BORDER_FLAGS = 20230825

    /** The last version in which a margin of 0 meant that none was given. */
    const val LAST_ZERO_IS_UNSAID = 20240201
    const val BARS = 20240706
    const val NEW_LAYER_NUMBERS = 20240819
    const val FILLS_WITHOUT_STROKE = 20250210
    const val VIA_PROTECTION = 20250228

    /** The last version in which delays were written as lengths. */
    const val LAST_DELAYS_AS_LENGTHS = 20250926
    const val THIEVING = 20260513

    /** From here on what is in a footprint has its places in the frame of that throughout. */
    const val OWN_FRAMES = 20260616
    const val PICTURE_DENSITY = 20260623
    const val BOLD_AS_SAID = 20260826
}

/**
 * The version that the file of [board] for this KiCad says it is: the lowest that has all that is on the board, as the first release
 * candidate of KiCad 11 refuses files with the last change, even where that is not used.
 */
internal fun KicadFormat.versionOf(board: Board): Int = when (this) {
    KicadFormat.KICAD_9 -> error("Boards are not written for KiCad 9")
    KicadFormat.KICAD_10 -> Versions.FOOTPRINT_10
    KicadFormat.KICAD_11 -> if (board.setup.drillSymbols.hasTolerances) Versions.TOLERANCES else Versions.FOOTPRINT_11
}

/** Whether holes are allowed to be wider or narrower by default. */
internal val DrillSymbols.hasTolerances: Boolean
    get() = platedTolerance != null || unplatedTolerance != null || sizeTolerances.isNotEmpty()

/** The version that footprints for this KiCad say they are. */
internal val KicadFormat.footprints: Int get() = when (this) {
    KicadFormat.KICAD_9 -> Versions.FOOTPRINT_9
    KicadFormat.KICAD_10 -> Versions.FOOTPRINT_10
    KicadFormat.KICAD_11 -> Versions.FOOTPRINT_11
}

/** How many decimal places of a millimetre a length on a board has. */
internal const val PLACES = 6
