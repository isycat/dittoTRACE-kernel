package dittotrace.project

import dittotrace.board.files.FormatLoss
import dittotrace.schematic.files.SheetLoss

/** What a board does not have any more in a file for an older version of KiCad. */
internal val FormatLoss.text: String
    get() = when (this) {
        FormatLoss.NOTES -> "The notes on items are gone"
        FormatLoss.CONSTRAINTS -> "The constraints between items are gone, and all stays where it is"
        FormatLoss.HEIGHT -> "The heights of parts are gone"
        FormatLoss.RAISED_BODIES -> "Bodies raised from outlines are gone"
        FormatLoss.SIMULATION_SETTINGS -> "Settings of parts for simulation are gone"
        FormatLoss.PADS_BESIDE_THE_PART -> "Pads that are not part of their component are pads like any other"
        FormatLoss.LINE_ENDINGS -> "What lines end in is drawn beside them"
        FormatLoss.SHAPES -> "Ellipses are lines of many sides"
        FormatLoss.PICTURE_LOOK -> "Pictures are not turned, and nothing shows through them"
        FormatLoss.LIVE_TABLES -> "Tables that follow the board stay as they are"
        FormatLoss.DRILL_MAPS -> "Drill maps are gone"
        FormatLoss.LOCAL_GRIDS -> "Grids for parts of the board are gone"
        FormatLoss.THIEVING -> "Areas of thieving are filled"
        FormatLoss.POINTS -> "Reference points are gone"
        FormatLoss.BARCODES -> "Barcodes are drawings"
        FormatLoss.JUMPERS -> "Pads that a part joins are not said to be joined"
        FormatLoss.VARIANTS -> "Parts are the same in all variants"
        FormatLoss.LAYER_COUNT -> "The count of copper layers of footprints is gone"
        FormatLoss.UNITS -> "The units of parts are gone"
        FormatLoss.WIDENED_HOLES -> "Holes that are wider at one end are plain"
        FormatLoss.DELAYS -> "The delays of pads are gone"
        FormatLoss.PRESS_FIT -> "Pads for press fit are pads like any other"
        FormatLoss.KNOCKOUT_BOXES -> "Text boxes that are cut out are plain"
        FormatLoss.LINKED_AREAS -> "Areas that repeat others are areas of their own"
        FormatLoss.SCALES -> "Scaled parts have footprints of their own"
        FormatLoss.GENERATORS -> "What rules made stays, but the rules are gone"
        FormatLoss.NET_CHAINS -> "The chains of nets are gone"
        FormatLoss.DRILL_SYMBOLS -> "The choice of drill marks is gone"
        FormatLoss.DIELECTRIC_MODELS -> "The insulation is the same at all frequencies"
        FormatLoss.VARIABLES -> "Some variables in texts are not known, and show their names"
    }

/** What a sheet does not have any more in a file for an older version of KiCad. */
internal val SheetLoss.text: String
    get() = when (this) {
        SheetLoss.NOTES -> "The notes on items are gone"
        SheetLoss.PIN_STACK_LOOK -> "All numbers of stacked pins are drawn"
        SheetLoss.PIN_STACKS -> "Some stacked pins are pins of their own"
        SheetLoss.VARIANT_SYMBOLS -> "Variants have the usual symbols"
        SheetLoss.LOCKS -> "Items are not locked any more"
        SheetLoss.LINE_ENDINGS -> "What lines end in is drawn beside them"
        SheetLoss.SHAPES -> "Ellipses are lines of many sides"
        SheetLoss.PIN_MAPS -> "Pins go to the pads of the same number"
        SheetLoss.PASSTHROUGH -> "Whether nets go on through a part is not said"
        SheetLoss.NET_CHAINS -> "The chains of nets are gone"
        SheetLoss.AREA_VARIANTS -> "Rule areas are the same in all variants"
        SheetLoss.PICTURE_LOOK -> "Pictures are not turned, and nothing shows through them"
        SheetLoss.BUS_ZEROS -> "Nets of buses that count with leading zeros have other names"
        SheetLoss.VARIABLES -> "Some variables in texts are not known, and show their names"
    }
