package dittotrace.footprints

import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.CLEAR_LETTERS
import dittotrace.model.indexToLetters
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/** The pads for a part, the box of its [body] and the room that it needs around. */
internal class Lands(val pads: List<Pad>, val body: Box, val margin: Int)

/** The inner and the outer end of two pads that face each other, from the middle, and how wide they are. */
private class Facing(val inner: Double, val outer: Double, val width: Double) {
    val middle: Int get() = ((inner + outer) / 2 * MM).rounded()
    val length: Int get() = ((outer - inner) * MM).rounded()
    val across: Int get() = (width * MM).rounded()

    companion object {
        fun of(own: OwnLands) = Facing(
            (own.distance - own.length) / 2 / MM,
            (own.distance + own.length) / 2 / MM,
            own.width / MM,
        )
    }
}

internal class LandMaker(private val density: Density, private val maker: PadMaker) {
    fun lands(shape: PartShape): Lands = when (shape) {
        is ChipShape -> chip(shape)
        is SidedShape -> sided(shape)
        is GridShape -> grid(shape)
        is ThroughShape -> through(shape)
    }

    private fun middleBox(shape: PartShape): Box = Box.around(Point.ZERO, shape.bodyX.usual, shape.bodyY.usual)

    private fun chip(shape: ChipShape): Lands {
        val joint = if (shape.bodyX.usual < SMALL_CHIP) Joint.SMALL_CHIP else Joint.CHIP
        val goals = joint[density]
        val facing = shape.lands?.let(Facing::of)
            ?: facing(shape.bodyX, shape.contact, Measure(0), shape.contactWidth ?: shape.bodyY, joint)
        val size = Point(facing.length, facing.across)
        val pads = listOf(maker.surface("1", Point(-facing.middle, 0), size), maker.surface("2", Point(facing.middle, 0), size))
        return Lands(pads, middleBox(shape), goals.margin)
    }

    private val Fillets.margin: Int get() = (courtyard * MM).rounded()

    /** The pads for contacts of [length] and [width] that reach [span] across, less [pullBack] on both sides. */
    private fun facing(span: Measure, length: Measure, pullBack: Measure, width: Measure, joint: Joint): Facing {
        val goals = joint[density]
        val whole = Tolerance(span).without(Tolerance(pullBack))
        val gap = whole.without(Tolerance(length))
        return Facing(
            gap.narrowed(goals.heel, joint.grid) / 2,
            whole.grown(goals.toe, joint.grid) / 2,
            Tolerance(width).grown(goals.side, joint.grid),
        )
    }

    private fun jointOf(shape: SidedShape): Joint = when (shape.leads) {
        Leads.GULL_WING -> if (shape.pitch < FINE_PITCH) Joint.FINE_GULL_WING else Joint.WIDE_GULL_WING
        Leads.FLAT -> Joint.FLAT
        Leads.J -> Joint.J
        Leads.NONE -> if (shape.pullBack.most > 0) Joint.PULLED_BACK else Joint.NO_LEAD
    }

    private fun sided(shape: SidedShape): Lands {
        val joint = jointOf(shape)
        fun facing(span: Measure, own: OwnLands?, exposed: Int?): Facing {
            if (own != null) return Facing.of(own)
            val facing = facing(span, shape.leadLength, shape.pullBack, shape.leadWidth, joint)
            val least = if (exposed == null) 0.0 else exposed / MM / 2 + GAP_TO_EXPOSED
            return Facing(maxOf(facing.inner, least), facing.outer, facing.width)
        }
        val sides = facing(shape.spanX, shape.lands, shape.exposed?.size?.x)
        val ends = facing(shape.spanY, shape.landsAtEnds, shape.exposed?.size?.y)
        val alongSides = Point(sides.length, sides.across)
        val alongEnds = Point(ends.across, ends.length)
        fun offsets(count: Int) = (0 until count).map { (2 * it - count + 1) * shape.pitch / 2 }
        val down = offsets(shape.pinsAtSides)
        val across = offsets(shape.pinsAtEnds)
        val places = down.map { Point(-sides.middle, it) to alongSides } +
            across.map { Point(it, ends.middle) to alongEnds } +
            down.reversed().map { Point(sides.middle, it) to alongSides } +
            across.reversed().map { Point(it, -ends.middle) to alongEnds }
        var number = 0
        val pads = ArrayList<Pad>()
        places.forEachIndexed { i, (at, size) ->
            val isAbsent = i + 1 in shape.absent
            if (!isAbsent || shape.absentHaveNumbers) number++
            if (!isAbsent) pads += maker.surface(number.toString(), at, size)
        }
        if (shape.leads == Leads.NONE && shape.pinsAtSides > 0 && shape.pinsAtEnds > 0) cutCorners(pads, sides, ends)
        shape.exposed?.let { pads += maker.exposed(it, (number + 1).toString()) }
        return Lands(pads, middleBox(shape), joint[density].margin)
    }

    /** Cuts the inner corners of the pads next to the corners of the part where two of them come too close. */
    private fun cutCorners(pads: MutableList<Pad>, sides: Facing, ends: Facing) {
        val (atSides, atEnds) = pads.partition { abs(it.at.x) == sides.middle }
        val down = atSides.maxOfOrNull { abs(it.at.y) } ?: return
        val across = atEnds.maxOfOrNull { abs(it.at.x) } ?: return
        val gapX = sides.middle - sides.length / 2 - across - ends.across / 2
        val gapY = ends.middle - ends.length / 2 - down - sides.across / 2
        if (hypot(maxOf(gapX, 0).toDouble(), maxOf(gapY, 0).toDouble()) >= GAP_AT_CORNERS) return
        val cut = ceil((GAP_AT_CORNERS * sqrt(2.0) - gapX - gapY) / 2).toInt()
        for ((i, pad) in pads.withIndex()) {
            val isAtSide = abs(pad.at.x) == sides.middle
            if (if (isAtSide) abs(pad.at.y) < down else abs(pad.at.x) < across) continue
            // The corner is on the side of the middle across the pads, and on the side of the part's corner along them.
            val isRight = if (isAtSide) pad.at.x < 0 else pad.at.x > 0
            val isLow = if (isAtSide) pad.at.y > 0 else pad.at.y < 0
            pads[i] = maker.cut(pad, cornerAt(isRight, isLow), cut)
        }
    }

    private fun cornerAt(isRight: Boolean, isLow: Boolean): PadShape.Corner = when {
        isLow -> if (isRight) PadShape.Corner.BOTTOM_RIGHT else PadShape.Corner.BOTTOM_LEFT
        else -> if (isRight) PadShape.Corner.TOP_RIGHT else PadShape.Corner.TOP_LEFT
    }

    private fun grid(shape: GridShape): Lands {
        val growth = when (density) {
            Density.LEAST -> LEAST_BALL
            Density.NOMINAL -> NOMINAL_BALL
            Density.MOST -> MOST_BALL
        }
        val width = shape.land ?: ((shape.ball * (1 + if (shape.melts) growth else growth + CONTACT) / BALL_GRID).rounded() * BALL_GRID)
        val pads = (0 until shape.rows).flatMap { row ->
            (0 until shape.columns).mapNotNull { column ->
                val name = indexToLetters(row, CLEAR_LETTERS) + (column + 1)
                val at = Point((2 * column - shape.columns + 1) * shape.pitch.x / 2, (2 * row - shape.rows + 1) * shape.pitch.y / 2)
                if (name in shape.absent) null else maker.ball(name, at, width)
            }
        }
        return Lands(pads, middleBox(shape), GRID_MARGIN.getValue(density))
    }

    private fun through(shape: ThroughShape): Lands {
        val x = shape.pinX.most.toDouble()
        val y = shape.pinY.most.toDouble()
        val thickness = if (shape.isPinRound) maxOf(x, y) else hypot(x, y)
        val hole = shape.hole ?: (ceil((thickness + PLAY) / HOLE_GRID).toInt() * HOLE_GRID)
        val land = shape.land ?: landAround(shape, hole)
        val around = shape.isCountedAround && shape.columns == 2
        val pads = (0 until shape.columns * shape.pinsInColumn).map { i ->
            val column = if (around) i / shape.pinsInColumn else i % shape.columns
            val row = when {
                !around -> i / shape.columns
                column == 0 -> i
                else -> 2 * shape.pinsInColumn - 1 - i
            }
            maker.through((i + 1).toString(), Point(column * shape.columnPitch, row * shape.pitch), land, hole, i == 0)
        }
        val middle = Point((shape.columns - 1) * shape.columnPitch / 2, (shape.pinsInColumn - 1) * shape.pitch / 2) + shape.bodyOffset
        return Lands(pads, Box.around(middle, shape.bodyX.usual, shape.bodyY.usual), Joint.CHIP[density].margin)
    }

    /** A ring that is easy to solder, but leaves room between the pads. */
    private fun landAround(shape: ThroughShape, hole: Int): Point {
        val wanted = hole + 2 * RINGS.getValue(density)
        fun fitted(pitch: Int) = if (pitch == 0) wanted else minOf(wanted, pitch - ROOM_BETWEEN).coerceAtLeast(hole + 2 * LEAST_RING)
        val columnPitch = if (shape.columns > 1) shape.columnPitch else 0
        val pitch = if (shape.pinsInColumn > 1) shape.pitch else 0
        return Point(fitted(columnPitch), fitted(pitch))
    }

    private companion object {
        const val SMALL_CHIP = 1_300_000
        const val FINE_PITCH = 625_000
        const val GAP_TO_EXPOSED = 0.2

        /** How far apart the pads at the corners of a part have to be, as in KiCad's own footprints. */
        const val GAP_AT_CORNERS = 200_000.0
        const val LEAST_BALL = -0.25
        const val NOMINAL_BALL = -0.2
        const val MOST_BALL = -0.15

        /** Contacts that do not melt have pads larger than those for balls by this part of their size. */
        const val CONTACT = 0.3
        const val BALL_GRID = 10_000
        val GRID_MARGIN = mapOf(Density.LEAST to 500_000, Density.NOMINAL to 1_000_000, Density.MOST to 2_000_000)

        /** How much wider a hole is than the pin in it. */
        const val PLAY = 200_000
        const val HOLE_GRID = 50_000
        val RINGS = mapOf(Density.LEAST to 250_000, Density.NOMINAL to 350_000, Density.MOST to 500_000)
        const val LEAST_RING = 150_000
        const val ROOM_BETWEEN = 250_000
    }
}

/** The box of this size about [middle]. */
internal fun Box.Companion.around(middle: Point, width: Int, height: Int): Box =
    Box(middle.x - width / 2, middle.y - height / 2, middle.x - width / 2 + width, middle.y - height / 2 + height)
