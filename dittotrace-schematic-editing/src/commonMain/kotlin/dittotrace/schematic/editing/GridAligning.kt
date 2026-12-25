package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.Note
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.isWired

/** Points at equal distances of [step] from each other, one of them at [origin]. */
data class Grid(val step: Point, val origin: Point = Point.ZERO) {
    constructor(step: Int) : this(Point(step, step))

    fun nearest(p: Point): Point = Point(nearest(p.x, origin.x, step.x), nearest(p.y, origin.y, step.y))

    private fun nearest(value: Int, from: Int, step: Int): Int {
        val offset = value.toLong() - from
        return (from + (2 * offset + step).floorDiv(2L * step) * step).toInt()
    }
}

/**
 * Moves what can be connected of items to the [grid], with the wires at them: most pins of a symbol, both ends of a line, two
 * corners and the pins of a sheet.
 */
data class AlignToGrid(
    override val path: String,
    val items: Set<Int>,
    val grid: Grid,
    override val seed: Uuid,
    val wires: WireMoves = WireMoves(),
) : SheetCommand {
    override val name get() = "Align to Grid"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val all = draft.withMembers(items)
        draft.refusal(all)?.let { return it }
        val changes = Changes()
        for (handle in all) align(draft, handle, all, changes)
        draft.move(changes.moved, changes.tugs, wires) { for ((handle, sheet) in changes.sheets) set(handle, sheet) }
        return null
    }

    private fun align(draft: SheetDraft, handle: Int, all: Set<Int>, changes: Changes) {
        when (val item = draft[handle]) {
            is Line -> item.wireEnds().filterNot { draft.staysAt(it, all) }.forEach { changes.pull(handle, it, grid.nearest(it)) }
            is Sheet -> {
                val aligned = item.aligned()
                item.pins.zip(aligned.pins) { before, after -> changes.pull(handle, before.at, after.at) }
                changes.sheets[handle] = aligned
            }
            else -> shift(draft, item).let { if (it != Point.ZERO) changes.moved[handle] = it }
        }
    }

    private class Changes {
        val moved = LinkedHashMap<Int, Point>()
        val tugs = ArrayList<Tug>()
        val sheets = LinkedHashMap<Int, Sheet>()

        fun pull(handle: Int, from: Point, to: Point) {
            if (from != to) tugs += Tug(handle, from, to - from)
        }
    }

    private fun Line.wireEnds(): List<Point> = if (isWired) listOf(start, end) else emptyList()

    private fun Sheet.aligned(): Sheet {
        val start = grid.nearest(at)
        val moved = copy(at = start, size = grid.nearest(at + size) - start)
        return moved.copy(
            pins = pins.map { pin ->
                val p = grid.nearest(pin.at)
                val box = moved.box
                pin.copy(at = moved.onEdge(Point(p.x.coerceIn(box.left, box.right), p.y.coerceIn(box.top, box.bottom)), pin.side))
            },
        ).let { sheet -> sheet.copy(fields = sheet.fields.map { it.copy(at = it.at + (start - at)) }) }
    }

    /** What brings most of the points of [item] to the grid. */
    private fun shift(draft: SheetDraft, item: SchematicItem): Point {
        val points = if (item is Note) listOf(item.at) else draft.file.connectionPoints(item)
        return points.groupingBy { grid.nearest(it) - it }.eachCount().maxByOrNull { it.value }?.key ?: Point.ZERO
    }

    /** Whether a pin or label at [p] stays there, since it is not among [moving]. */
    private fun SheetDraft.staysAt(p: Point, moving: Set<Int>): Boolean = connectedAt(p).any { handle ->
        handle !in moving && get(handle).let { it is Symbol || it is Sheet || it is Label }
    }
}
