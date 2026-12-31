package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Transform
import dittotrace.geometry.collides
import dittotrace.model.CLEAR_LETTERS
import dittotrace.model.Uuid
import dittotrace.model.indexToLetters
import kotlin.math.PI
import kotlin.math.atan2

/** The ways in which the pads of parts are counted. */
enum class Counting {
    /** Down on the left and up on the right, as with most parts. */
    AROUND,

    /** The other way round, as with parts seen from below. */
    AROUND_CLOCKWISE,

    /** From left to right in each row, as with pin headers. */
    BY_ROW,

    /** From right to left in each row, as with pin sockets. */
    BY_ROW_FROM_RIGHT,

    /** From top to bottom in each column. */
    BY_COLUMN,

    /** A letter for the row and a number for the column, as with a BGA. */
    LETTER_AND_NUMBER,
}

/** This with new numbers for its pads, or for [only] these. Pads with one number that touch each other keep one number between them. */
fun Footprint.renumbered(counting: Counting, first: Int = 1, prefix: String = "", only: Set<Uuid>? = null): Footprint {
    val units = units(pads.filter { it.canHaveNumber && (only == null || it.id in only) })
    if (counting == Counting.LETTER_AND_NUMBER) return withNumbers(lettered(units, prefix))
    // The field under a part is counted last.
    val (fields, others) = units.partition { unit -> unit.pads.any { it.role == Pad.Role.HEAT_SINK } }
    val sorted = when (counting) {
        Counting.AROUND -> around(others, isClockwise = false)
        Counting.AROUND_CLOCKWISE -> around(others, isClockwise = true)
        Counting.BY_ROW -> inLines(others, Point::y, Point::x)
        Counting.BY_ROW_FROM_RIGHT -> inLines(others, Point::y) { -it.x }
        else -> inLines(others, Point::x, Point::y)
    }
    val numbers = HashMap<Uuid, String>()
    (sorted + fields).forEachIndexed { i, unit -> unit.pads.forEach { numbers[it.id] = "$prefix${first + i}" } }
    return withNumbers(numbers)
}

/** The way in which the pads are counted now, or null where it is none of those that are known. */
fun Footprint.counting(): Counting? {
    // Pads such as MP, for the frame of a connector, are not counted.
    val numbered = pads.filter { pad -> pad.canHaveNumber && pad.number.any { it.isDigit() } }
    if (numbered.size < 2) return null
    val ids = numbered.mapTo(HashSet()) { it.id }
    return Counting.entries.find { renumbered(it, only = ids).pads == pads }
}

/** This with the pads in [order], counted from [first] in steps of [step]. A number that another pad has goes there in exchange. */
fun Footprint.renumbered(order: List<Uuid>, first: Int = 1, step: Int = 1, prefix: String = ""): Footprint {
    val before = pads.associate { it.id to it.number }
    val given = LinkedHashMap<Uuid, String>()
    order.distinct().filter(before::containsKey).forEachIndexed { i, id -> given[id] = "$prefix${first + i * step}" }
    val taken = given.values.toSet()
    val free = given.keys.map(before::getValue).filter { it.isNotEmpty() && it !in taken }.toMutableList()
    val others = pads.filter { it.id !in given && it.number in taken }
    return withNumbers(given + others.associate { it.id to (free.removeFirstOrNull() ?: "") })
}

/** The pads that a [stroke] of the pointer goes over, in the order in which it comes to them. */
fun Footprint.padsAlong(stroke: List<Point>): List<Uuid> {
    val left = pads.filter { it.canHaveNumber }.map { it to PlacedPad(it, Transform()) }.toMutableList()
    val found = ArrayList<Uuid>()
    val line = Polyline(stroke)
    for (i in 0 until line.segmentCount) {
        val part = line.segment(i)
        val hit = left.filter { (pad, placed) -> pad.layers.copper.firstOrNull()?.let { placed.shape(it) }?.collides(part) == true }
        found += hit.sortedBy { (pad, _) -> part.placeOf(pad.at) }.map { it.first.id }
        left -= hit.toSet()
    }
    return found
}

/** How far along this the nearest point to [point] is. */
private fun Segment.placeOf(point: Point): Double {
    val way = b - a
    val off = point - a
    return (way.x.toDouble() * off.x + way.y.toDouble() * off.y) / way.length.coerceAtLeast(1)
}

private fun Footprint.withNumbers(numbers: Map<Uuid, String>): Footprint =
    copy(pads = pads.map { pad -> numbers[pad.id]?.let { pad.copy(number = it) } ?: pad })

/** Pads that are counted as one. */
private class Unit(val pads: List<Pad>) {
    /** Where the largest of them is. */
    val at: Point = pads.maxBy { pad -> pad.stack.main.size.run { x.toDouble() * y } }.at
}

private fun units(pads: List<Pad>): List<Unit> = pads.filter { it.number.isNotEmpty() }.groupBy { it.number }.values.flatMap(::touching) +
    pads.filter { it.number.isEmpty() }.map { Unit(listOf(it)) }

/** Pads with the same number, by which of them touch. */
private fun touching(pads: List<Pad>): List<Unit> {
    if (pads.size == 1) return listOf(Unit(pads))
    val left = pads.map { it to PlacedPad(it, Transform()).box }.toMutableList()
    val units = ArrayList<Unit>()
    while (left.isNotEmpty()) {
        val joined = arrayListOf(left.removeFirst())
        do {
            val next = left.filter { (_, box) -> joined.any { it.second.intersects(box) } }
            joined += next
            left -= next.toSet()
        } while (next.isNotEmpty())
        units += Unit(joined.map { it.first })
    }
    return units
}

/** Beginning at the top left, or at the left end of a single row. */
private fun around(units: List<Unit>, isClockwise: Boolean): List<Unit> {
    if (units.isEmpty()) return units
    val left = units.minOf { it.at.x }
    val right = units.maxOf { it.at.x }
    val top = units.minOf { it.at.y }
    val bottom = units.maxOf { it.at.y }
    if (left == right || top == bottom) return inLines(units, Point::y, Point::x)
    val middle = Point(((left.toLong() + right) / 2).toInt(), ((top.toLong() + bottom) / 2).toInt())
    // Counted from straight up; on the left side first where the way is against the clock.
    val turn = if (isClockwise) 1 else -1
    fun angle(at: Point): Double = atan2(turn * (at.x - middle.x).toDouble(), (middle.y - at.y).toDouble()).let {
        if (it <
            0
        ) {
            it + 2 * PI
        } else {
            it
        }
    }
    // Either way a part begins at the top left: with the top of the left side, or with the left of the top.
    val start = if (isClockwise) units.filter { it.at.y == top }.minBy { it.at.x } else units.filter { it.at.x == left }.minBy { it.at.y }
    val from = angle(start.at)
    return units.sortedBy { unit -> (angle(unit.at) - from).let { if (it < -SAME) it + 2 * PI else it } }
}

private inline fun inLines(units: List<Unit>, crossinline line: (Point) -> Int, crossinline along: (Point) -> Int): List<Unit> =
    linesOf(units) { line(it) }.flatMap { all -> all.sortedBy { along(it.at) } }

/** The pads in rows or columns: whatever is less than half a pad off is in the same. */
private inline fun linesOf(units: List<Unit>, line: (Point) -> Int): List<List<Unit>> {
    val lines = ArrayList<ArrayList<Unit>>()
    var last = 0
    for ((place, unit) in units.map { line(it.at) to it }.sortedBy { it.first }) {
        val room = unit.pads.minOf { pad -> pad.stack.main.size.run { minOf(x, y) } } / 2
        if (lines.isEmpty() || place - last > room) {
            lines += arrayListOf(unit)
            last = place
        } else {
            lines.last() += unit
        }
    }
    return lines
}

private fun lettered(units: List<Unit>, prefix: String): Map<Uuid, String> {
    val grid = linesOf(units) { it.x }.withIndex().flatMap { (i, column) -> column.map { it to i + 1 } }.toMap()
    val numbers = HashMap<Uuid, String>()
    linesOf(units) { it.y }.forEachIndexed { row, all ->
        for (unit in all) for (pad in unit.pads) numbers[pad.id] = prefix + indexToLetters(row, CLEAR_LETTERS) + grid.getValue(unit)
    }
    return numbers
}

private const val SAME = 1e-9
