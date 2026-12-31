package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.math.sign
import kotlin.random.Random

/** Which part of a pad stays where it is as the pad gets another size: the end towards the middle of the part, its own middle, or the far end. */
enum class Kept { INNER, MIDDLE, OUTER }

/** This with the pads of [grid] put at another pitch. The middle of the grid stays where it is. */
fun Footprint.withPitch(grid: PadGrid, pitch: Point): Footprint {
    val changed = grid.copy(pitch = pitch)
    val places = grid.pads.entries.associate { (place, id) -> id to changed.at(place) }
    return withPads { pad -> places[pad.id]?.let { pad.copy(at = it) } ?: pad }
}

/** This with the pads of [grid] made [size] large as they lie. Where there are two columns or two rows, [kept] tells how these grow. */
fun Footprint.withPadSize(grid: PadGrid, size: Point, kept: Kept = Kept.MIDDLE): Footprint {
    val way = when (kept) {
        Kept.INNER -> 1
        Kept.MIDDLE -> 0
        Kept.OUTER -> -1
    }
    val ids = grid.pads.values.toSet()
    return withPads { pad ->
        if (pad.id !in ids) return@withPads pad
        val x = if (grid.columns == 2) (pad.at.x - grid.center.x).sign * way * (size.x - grid.size.x) / 2 else 0
        val y = if (grid.rows == 2) (pad.at.y - grid.center.y).sign * way * (size.y - grid.size.y) / 2 else 0
        pad.resized(size).copy(at = pad.at + Point(x, y))
    }
}

/**
 * This with [columns] and [rows] in [grid], about the same middle. New pads are like those next to them, and get no number:
 * [renumbered] gives all of them theirs. Places that were empty stay so.
 */
fun Footprint.withCounts(grid: PadGrid, columns: Int, rows: Int, random: Random = Random.Default): Footprint {
    require(columns > 0 && rows > 0) { "A grid has at least one pad" }
    val changed = grid.copy(columns = columns, rows = rows)
    val byId = pads.associateBy { it.id }
    val kept = grid.pads.filterKeys { it.column < columns && it.row < rows }
    val gone = grid.pads.values.toSet() - kept.values.toSet()
    val places = kept.entries.associate { (place, id) -> id to changed.at(place) }
    val added = (0 until rows).flatMap { row -> (0 until columns).map { PadGrid.Place(it, row) } }
        .filter { it.column >= grid.columns || it.row >= grid.rows }
        .mapNotNull { place ->
            val near = grid.nearestTo(place)?.let(byId::get) ?: return@mapNotNull null
            near.copy(id = Uuid.random(random), at = changed.at(place), number = "")
        }
    val left = copy(pads = pads.filter { it.id !in gone }).withPads { pad -> places[pad.id]?.let { pad.copy(at = it) } ?: pad }
    return left.copy(pads = left.pads + added, groups = groups.map { it.copy(members = it.members - gone) })
}

/** The pad of the last place in line with [place], which is not the first one of all where that can be, as that often has its own shape. */
private fun PadGrid.nearestTo(place: PadGrid.Place): Uuid? = pads.entries.minByOrNull { (other, _) ->
    val isFirst = other.column == 0 && other.row == 0
    abs(other.column - place.column) + abs(other.row - place.row) + if (isFirst) columns + rows else 0
}?.value

private inline fun Footprint.withPads(change: (Pad) -> Pad): Footprint = copy(pads = pads.map(change))

/** This made [size] large as it lies, which for a pad on its side is the other way round in its own frame. */
private fun Pad.resized(size: Point): Pad {
    val isOnSide = (angle.degrees / Angle.QUARTER.degrees).rounded() % 2 != 0
    val own = if (isOnSide) Point(size.y, size.x) else size
    return copy(stack = stack.copy(shapes = stack.shapes.mapValues { (_, shape) -> shape.resized(own) }))
}

private fun PadShape.resized(size: Point): PadShape = when {
    kind == PadShape.Kind.CUSTOM -> this
    kind == PadShape.Kind.CIRCLE && size.x != size.y -> copy(kind = PadShape.Kind.OVAL, size = size)
    kind == PadShape.Kind.OVAL && size.x == size.y -> copy(kind = PadShape.Kind.CIRCLE, size = size)
    else -> copy(size = size)
}
