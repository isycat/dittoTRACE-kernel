package dittotrace.footprints

import dittotrace.board.Drill
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.plus
import kotlin.math.sqrt
import kotlin.random.Random

/** Makes the pads of new footprints. */
internal class PadMaker(private val style: FootprintStyle, private val random: Random) {
    /** A pad for a contact on the front, with round corners. */
    fun surface(number: String, at: Point, size: Point, layers: LayerSet = SURFACE): Pad =
        Pad(Uuid.random(random), number, Pad.Kind.SURFACE, at, PadStack(rounded(size)), layers)

    /** This pad with [corner] cut off by [cut], for more room to the next one there. */
    fun cut(pad: Pad, corner: PadShape.Corner, cut: Int): Pad {
        val shape = pad.stack.main
        val ratio = minOf(cut.toDouble() / minOf(shape.size.x, shape.size.y), LARGEST_CUT)
        val cutShape = shape.copy(kind = PadShape.Kind.CHAMFERED_RECTANGLE, chamferRatio = ratio, chamfered = shape.chamfered + corner)
        return pad.copy(stack = PadStack(cutShape))
    }

    fun ball(number: String, at: Point, width: Int): Pad =
        Pad(Uuid.random(random), number, Pad.Kind.SURFACE, at, PadStack(round(Point(width, width))), SURFACE, role = Pad.Role.BGA)

    /** A pad for a pin that goes through the board. The first one is square, so that it is found from either side. */
    fun through(number: String, at: Point, size: Point, hole: Int, isFirst: Boolean): Pad = Pad(
        Uuid.random(random),
        number,
        Pad.Kind.PLATED_HOLE,
        at,
        PadStack(if (isFirst) rounded(size) else round(size), Drill(Point(hole, hole))),
        THROUGH,
    )

    private fun rounded(size: Point): PadShape {
        val side = minOf(size.x, size.y)
        val ratio = minOf(style.cornerRatio, style.largestCorner.toDouble() / side)
        return PadShape(if (ratio > 0) PadShape.Kind.ROUNDED_RECTANGLE else PadShape.Kind.RECTANGLE, size, cornerRatio = ratio)
    }

    private fun round(size: Point) = PadShape(if (size.x == size.y) PadShape.Kind.CIRCLE else PadShape.Kind.OVAL, size)

    private fun field(number: String, size: Point, layers: LayerSet, role: Pad.Role? = null) = Pad(
        Uuid.random(random),
        number,
        Pad.Kind.SURFACE,
        Point.ZERO,
        PadStack(PadShape(PadShape.Kind.RECTANGLE, size)),
        layers,
        role = role,
    )

    /** The field under a part, called [number], with its openings, its vias and the field on the back. */
    fun exposed(exposed: ExposedPad, number: String): List<Pad> = buildList {
        val size = exposed.size
        val opening = exposed.opening
        val front = LayerSet.of(Layer.FRONT_COPPER)
        add(field(number, size, if (opening == null) front + Layer.FRONT_MASK else front, Pad.Role.HEAT_SINK))
        if (opening != null) add(field("", opening, LayerSet.of(Layer.FRONT_MASK)))
        exposed.vias?.let { addVias(it, size, number) }
        addWindows(exposed, opening?.let { Point(minOf(it.x, size.x), minOf(it.y, size.y)) } ?: size)
    }

    private fun MutableList<Pad>.addVias(vias: ThermalVias, size: Point, number: String) {
        val width = vias.hole + 2 * vias.ring
        val pitch = vias.pitch ?: Point(spread(size.x - width, vias.columns), spread(size.y - width, vias.rows))
        for (at in grid(vias.columns, vias.rows, pitch)) {
            val stack = PadStack(round(Point(width, width)), Drill(Point(vias.hole, vias.hole)))
            add(Pad(Uuid.random(random), number, Pad.Kind.PLATED_HOLE, at, stack, LayerSet.ALL_COPPER, role = Pad.Role.HEAT_SINK))
        }
        val whole = Point((vias.columns - 1) * pitch.x + width, (vias.rows - 1) * pitch.y + width)
        if (vias.hasBackPad) add(field(number, whole, LayerSet.of(Layer.BACK_COPPER), Pad.Role.HEAT_SINK))
    }

    private fun spread(room: Int, count: Int) = (room / maxOf(1, count - 1)).onGrid()

    private fun MutableList<Pad>.addWindows(exposed: ExposedPad, area: Point) {
        val windows = exposed.pasteWindows ?: Point(windowsAlong(area.x), windowsAlong(area.y))
        val part = sqrt(exposed.pasteCover)
        val size = Point((area.x * part / windows.x).onGrid(), (area.y * part / windows.y).onGrid())
        val pitch = Point((area.x / windows.x).onGrid(), (area.y / windows.y).onGrid())
        for (at in grid(windows.x, windows.y, pitch)) add(surface("", at, size, LayerSet.of(Layer.FRONT_PASTE)))
    }

    private fun windowsAlong(length: Int) = (length.toDouble() / WINDOW).rounded().coerceAtLeast(1)

    private fun grid(columns: Int, rows: Int, pitch: Point): List<Point> = (0 until columns).flatMap { x ->
        (0 until rows).map { y -> Point((2 * x - columns + 1) * pitch.x / 2, (2 * y - rows + 1) * pitch.y / 2) }
    }

    private fun Number.onGrid(): Int = (toDouble() / GRID).rounded() * GRID

    private companion object {
        val SURFACE = Layer.FRONT_COPPER + Layer.FRONT_MASK + Layer.FRONT_PASTE
        val THROUGH = LayerSet.ALL_COPPER + Layer.FRONT_MASK + Layer.BACK_MASK

        const val LARGEST_CUT = 0.5

        /** About how wide the windows in the paste are. */
        const val WINDOW = 1_300_000
        const val GRID = 10_000
    }
}
