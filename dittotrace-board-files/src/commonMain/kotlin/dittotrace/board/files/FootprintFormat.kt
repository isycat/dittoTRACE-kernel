package dittotrace.board.files

/** The versions of KiCad whose footprint files can be written. Each version also opens the files of those before it. */
enum class FootprintFormat(internal val version: Int, internal val generator: String) {
    KICAD_9(Versions.FOOTPRINT_9, "9.0"),
    KICAD_10(Versions.FOOTPRINT_10, "10.0"),
    KICAD_11(Versions.FOOTPRINT_11, Versions.GENERATOR),
}

/** What a footprint can have that older versions of KiCad do not know. */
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
}
