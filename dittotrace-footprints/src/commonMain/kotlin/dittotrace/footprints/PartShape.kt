package dittotrace.footprints

import dittotrace.geometry.Point

/** How much room solder joints and parts are given: [LEAST] for crowded boards, [MOST] for boards that are soldered by hand. */
enum class Density { LEAST, NOMINAL, MOST }

/** A part by the dimensions in its datasheet, which a footprint can be made for. All lengths are seen from above, with pin 1 at the top left. */
sealed interface PartShape {
    /** What such parts are called, as `SOIC`. */
    val family: String

    /** The size of the body. */
    val bodyX: Measure
    val bodyY: Measure

    /** How high the part is over the board; 0 where it is not known. */
    val height: Int
}

/** Pads as a datasheet recommends them, in place of those that follow from the part: how long and wide, and how far apart in the middle. */
data class OwnLands(val length: Int, val width: Int, val distance: Int)

/** A resistor, capacitor or other part with a contact at either end. */
data class ChipShape(
    override val bodyX: Measure,
    override val bodyY: Measure,
    /** How far the contacts go in from the ends. */
    val contact: Measure,
    /** How wide the contacts are where that is not all of the body. */
    val contactWidth: Measure? = null,
    override val family: String = "R",
    override val height: Int = 0,
    /** Whether it matters which way round the part is. Pin 1 is on the left then, and marked. */
    val isPolarised: Boolean = false,
    val lands: OwnLands? = null,
) : PartShape

/** How the pins of a part come to the board. */
enum class Leads {
    /** Bent down and out, as those of an SOIC or a QFP. */
    GULL_WING,

    /** Straight out at the bottom, as those of an SOT-563. */
    FLAT,

    /** Bent under the body, as those of a PLCC. */
    J,

    /** Contacts under the edges of the body, as those of a QFN. */
    NONE,
}

/** A metal field under the middle of a part. */
data class ExposedPad(
    val size: Point,
    /** How big the opening in the mask is where it is not all of the pad. */
    val opening: Point? = null,
    /** Into how many windows the paste is split, null for as many as suit the size, and how much of the pad they cover. */
    val pasteWindows: Point? = null,
    val pasteCover: Double = 0.65,
    val vias: ThermalVias? = null,
)

/** Vias in an exposed pad that lead the heat away. */
data class ThermalVias(
    val columns: Int,
    val rows: Int,
    val hole: Int = 200_000,
    val ring: Int = 150_000,
    /** From one to the next; null spreads them over the pad. */
    val pitch: Point? = null,
    val hasBackPad: Boolean = true,
)

/** A part with pins along two or all four of its sides, as SOIC, SOT, QFP, DFN and QFN. */
data class SidedShape(
    override val family: String,
    override val bodyX: Measure,
    override val bodyY: Measure,
    val leads: Leads,
    val pitch: Int,
    /** How many pins there are on the left and as many on the right, and on the top and as many on the bottom. */
    val pinsAtSides: Int,
    val pinsAtEnds: Int = 0,
    val leadWidth: Measure,
    /** How long the part of a pin is that lies on the board. */
    val leadLength: Measure,
    /** From tip to tip of the pins. For parts without leads it is the body. */
    val spanX: Measure = bodyX,
    val spanY: Measure = bodyY,
    /** How far contacts under the body stay back from its edge. */
    val pullBack: Measure = Measure(0),
    /** Places that have no pin, counted against the clock from the top left. */
    val absent: Set<Int> = emptySet(),
    /** Whether an absent place takes a number all the same. */
    val absentHaveNumbers: Boolean = false,
    val exposed: ExposedPad? = null,
    override val height: Int = 0,
    val lands: OwnLands? = null,
    /** Those for the top and the bottom where they are others. */
    val landsAtEnds: OwnLands? = lands,
) : PartShape

/** A part with balls or flat contacts in rows and columns under it, as a BGA. */
data class GridShape(
    override val family: String,
    override val bodyX: Measure,
    override val bodyY: Measure,
    val columns: Int,
    val rows: Int,
    val pitch: Point,
    val ball: Int,
    /** Whether the balls melt into the joint. */
    val melts: Boolean = true,
    /** Names of balls that are not there, as `A1`. */
    val absent: Set<String> = emptySet(),
    override val height: Int = 0,
    /** How wide the pads are where the datasheet says it. */
    val land: Int? = null,
) : PartShape

/** A part whose pins go through the board, as a DIP or a pin header. */
data class ThroughShape(
    override val family: String,
    override val bodyX: Measure,
    override val bodyY: Measure,
    /** The pins stand in [columns] columns that are [columnPitch] apart. */
    val pinsInColumn: Int,
    val columns: Int,
    val pitch: Int,
    val columnPitch: Int = 0,
    /** The two sides of a pin, or twice the same for a round one. */
    val pinX: Measure,
    val pinY: Measure = pinX,
    val isPinRound: Boolean = false,
    /** Whether the pins are counted around the part, and not row by row. */
    val isCountedAround: Boolean = true,
    /** Where the middle of the body is from the middle of the pins. */
    val bodyOffset: Point = Point.ZERO,
    override val height: Int = 0,
    /** The width of the hole and of the pad where they are given. */
    val hole: Int? = null,
    val land: Point? = null,
) : PartShape
