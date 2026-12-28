package dittotrace.schematic.files

/** What sheets and symbols can have that KiCad 10 does not know. */
enum class SheetLoss {
    /** The notes users made on items. */
    NOTES,

    /** The numbers of pins that stand for many are all drawn. */
    PIN_STACK_LOOK,

    /** Pins that stand for others with `-`, `,` or brackets in their numbers are pins of their own. */
    PIN_STACKS,

    /** A variant that puts another symbol in the place of one has the usual one. */
    VARIANT_SYMBOLS,

    /** Items are not locked. Groups can be. */
    LOCKS,

    /** What lines end in is drawn beside them. */
    LINE_ENDINGS,

    /** Ellipses are polygons. */
    SHAPES,

    /** Pins go to the pads of the same number. */
    PIN_MAPS,

    /** What a symbol says of nets that go on through it. */
    PASSTHROUGH,
    NET_CHAINS,

    /** Rule areas are the same in all variants. */
    AREA_VARIANTS,

    /** Pictures are not turned, and nothing shows through them. */
    PICTURE_LOOK,

    /** The nets of buses that count with leading zeros have other names. */
    BUS_ZEROS,

    /** Texts show the names of variables that are not known there. */
    VARIABLES,
}
