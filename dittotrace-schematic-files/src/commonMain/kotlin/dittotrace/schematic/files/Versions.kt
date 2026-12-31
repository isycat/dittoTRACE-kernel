package dittotrace.schematic.files

/** The versions KiCad's schematic files changed at, each a date as a number. */
internal object Versions {
    /** The version schematics and symbol libraries are written in, and the newest that can be read. */
    const val WRITTEN: Int = 20261130

    /** The version of KiCad that writes it. */
    const val GENERATOR: String = "11.0"

    const val SHEET_FIELDS_BY_NAME: Int = 20200311
    const val PAPER_NAMED: Int = 20200507
    const val ONE_PART_HOST: Int = 20200827
    const val PIN_IDS: Int = 20210126
    const val BRACED_OVERBARS: Int = 20210606
    const val BRACED_OVERBARS_IN_ALIASES: Int = 20210621
    const val DEFAULT_LINES_ARE_SOLID: Int = 20211124
    const val PATHS_FROM_ROOT: Int = 20221002
    const val ROOT_PAGE_BY_EMPTY_PATH: Int = 20221110
    const val ARCS_PAST_HALF: Int = 20230122
    const val PICTURES_AT_THEIR_DENSITY: Int = 20230122
    const val GENERATOR_VERSION_GIVEN: Int = 20231120
    const val BARS_IN_LIBRARIES: Int = 20240529
    const val BARS_IN_SCHEMATICS: Int = 20240620
    const val TILDE_IS_TEXT: Int = 20250318
    const val NAMED_BODY_STYLES: Int = 20250827
    const val VARIANT_PARTS_AS_NAMED: Int = 20260306
    const val PICTURE_DENSITY_EXACT: Int = 20260623
    const val BOLD_IS_WIDER: Int = 20260826
}

/** Lengths in schematics are in tenths of a micrometre. */
internal const val PLACES: Int = 4

/** A thousandth of an inch. */
internal const val MIL: Int = 254
