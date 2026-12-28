package dittotrace.board.files

/** What footprints and boards can have that older versions of KiCad do not know. */
enum class FormatLoss {
    /** The notes users made on items. */
    NOTES,
    CONSTRAINTS,
    HEIGHT,

    /** Bodies raised from an outline. Models in files stay. */
    RAISED_BODIES,
    SIMULATION_SETTINGS,

    /** Pads that are not part of the component are pads like any other. */
    PADS_BESIDE_THE_PART,

    /** What lines end in is drawn beside them. */
    LINE_ENDINGS,

    /** Ellipses and rounded rectangles are polygons, and hatched areas are filled. */
    SHAPES,
    PICTURE_LOOK,

    /** Tables that follow the board stay as they are now. */
    LIVE_TABLES,
    DRILL_MAPS,
    LOCAL_GRIDS,
    THIEVING,
    POINTS,

    /** Codes for machines are polygons. */
    BARCODES,
    JUMPERS,
    VARIANTS,
    LAYER_COUNT,
    UNITS,
    WIDENED_HOLES,
    DELAYS,
    PRESS_FIT,
    KNOCKOUT_BOXES,
    LINKED_AREAS,

    /** Parts that were scaled have the same size, but as footprints of their own. */
    SCALES,

    /** Items that a rule made stay, but cannot be made anew. */
    GENERATORS,
    NET_CHAINS,
    DRILL_SYMBOLS,

    /** What insulation does to signals is the same at all frequencies. */
    DIELECTRIC_MODELS,

    /** Texts show the names of variables that are not known there. */
    VARIABLES,
}
