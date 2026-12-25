package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Pad
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.board.withMembers
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.indexToLetters
import dittotrace.model.lettersToIndex
import kotlin.math.abs
import kotlin.math.sign
import kotlin.random.Random

/** The numbers or letters along one direction of an array: every [step]th one from the one at [offset] on. */
data class ArrayAxis(val kind: Kind, val offset: Int = 0, val step: Int = 1, val isLowercase: Boolean = false) {
    init {
        require(step != 0) { "The numbers of an axis have to differ" }
    }

    /** [CLEAR_LETTERS] leaves out those that are easily taken for others. */
    enum class Kind(internal val signs: String) {
        NUMBERS("0123456789"),
        HEXADECIMAL("0123456789ABCDEF"),
        LETTERS(dittotrace.model.ALL_LETTERS),
        CLEAR_LETTERS(dittotrace.model.CLEAR_LETTERS),
        ;

        internal val isOfLetters: Boolean get() = this == LETTERS || this == CLEAR_LETTERS
    }

    operator fun get(index: Int): String {
        val place = offset + step * index
        val text = indexToLetters(abs(place), kind.signs, startsWithoutZero = kind.isOfLetters)
        return (if (place < 0) "-" else "") + if (isLowercase) text.lowercase() else text
    }

    companion object {
        /** The axis that begins with [first]. Null where that is not of this [kind]. */
        fun from(first: String, kind: Kind, step: Int = 1): ArrayAxis? {
            val text = if (kind.isOfLetters) first.uppercase() else first
            if (text.isEmpty() || text.any { it !in kind.signs }) return null
            val offset = if (kind.isOfLetters) lettersToIndex(text, kind.signs) else text.toIntOrNull(kind.signs.length) ?: return null
            return ArrayAxis(kind, offset, step, isLowercase = first[0].isLowerCase())
        }
    }
}

/** The places of the items of an array, and which numbers they have. */
sealed interface ItemArray {
    val size: Int

    /** How an item that is at [place] is moved and then turned about its new place to be the one at [index]. */
    fun wayOf(index: Int, place: Point): Pair<Point, Angle>

    fun numberOf(index: Int, first: ArrayAxis, second: ArrayAxis?): String

    /** Items in rows and columns, which can be slanted. */
    data class Grid(
        val columns: Int,
        val rows: Int,
        /** From one column to the next, and from one row to the next. */
        val pitch: Point,
        /** How far each row is shifted sideways from the one before, and each column up or down. */
        val slant: Point = Point.ZERO,
        /**
         * After how many rows or columns the shift by a part of the pitch begins again. It goes backwards for a negative number, and
         * there is none for -1, 0 and 1.
         */
        val stagger: Int = 1,
        val staggersRows: Boolean = true,
        /** Whether a row is filled before the next one, and not a column. */
        val isByRow: Boolean = true,
        /** Whether every other row or column is filled backwards. */
        val turnsBack: Boolean = false,
        /** Whether the middle of the array is where the item was, and not the first place. */
        val isCentered: Boolean = false,
    ) : ItemArray {
        override val size: Int get() = columns * rows

        /** The place along the line that is filled first, and which line it is. */
        private fun lineOf(index: Int): Pair<Int, Int> {
            val length = if (isByRow) columns else rows
            val line = index / length
            val along = index % length
            return (if (turnsBack && line % 2 != 0) length - 1 - along else along) to line
        }

        override fun wayOf(index: Int, place: Point): Pair<Point, Angle> {
            val (along, line) = lineOf(index)
            val (column, row) = if (isByRow) along to line else line to along
            val way = wayTo(column, row) + staggered(column, row)
            return (if (isCentered) way - wayTo(columns - 1, rows - 1) / 2 else way) to Angle.ZERO
        }

        private fun wayTo(column: Int, row: Int) = Point(column * pitch.x + row * slant.x, row * pitch.y + column * slant.y)

        private fun staggered(column: Int, row: Int): Point {
            if (abs(stagger) <= 1) return Point.ZERO
            val step = if (staggersRows) Point(pitch.x, slant.y) else Point(slant.x, pitch.y)
            val shift = (if (staggersRows) row else column) % abs(stagger) * stagger.sign
            return (step.toReal() * (shift.toDouble() / abs(stagger))).rounded()
        }

        override fun numberOf(index: Int, first: ArrayAxis, second: ArrayAxis?): String {
            if (second == null) return first[index]
            val (along, line) = lineOf(index)
            return first[along] + second[line]
        }
    }

    /** Items around a [center]. */
    data class Circle(
        val count: Int,
        val center: Point,
        /** From one item to the next. Null where they are spread over the whole circle. */
        val step: Angle? = null,
        /** How far the first item is turned from where it was. */
        val start: Angle = Angle.ZERO,
        val isClockwise: Boolean = false,
        /** Whether the items are turned as well, and not only moved. */
        val turnsItems: Boolean = true,
    ) : ItemArray {
        override val size: Int get() = count

        override fun wayOf(index: Int, place: Point): Pair<Point, Angle> {
            val turn = start + if (step == null) Angle.FULL * index.toDouble() / count.toDouble() else step * index.toDouble()
            val angle = if (isClockwise) -turn else turn
            return place.rotated(center, angle) - place to if (turnsItems) angle else Angle.ZERO
        }

        override fun numberOf(index: Int, first: ArrayAxis, second: ArrayAxis?): String = first[index]
    }
}

/** How the pads of an array are numbered. */
data class ArrayNumbering(
    val first: ArrayAxis,
    /** Follows the number along a line with that of the line. */
    val second: ArrayAxis? = null,
    /** Whether numbers that other pads have are passed over. */
    val skipsUsed: Boolean = true,
)

/**
 * This board with the items [ids] and copies of them at all places of [array]. The items themselves take the first place. Pads get
 * numbers where there is a [numbering], and what [references] says becomes of those of the copied footprints.
 */
fun Board.withArray(
    ids: List<Uuid>,
    array: ItemArray,
    random: Random,
    numbering: ArrayNumbering? = null,
    references: PastedReferences = PastedReferences.KEEP,
): Copied {
    if (array.size < 1) return Copied(this, emptyList())
    val places = ArrayPlaces(this, ids)
    val numbers = numbering?.let {
        numbers(array, it, all<Pad>().filter { pad -> pad.id !in places }.mapTo(HashSet()) { pad -> pad.number })
    }
    fun placed(items: List<BoardItem>, index: Int) = items.sortedBy(places::orderOf).map { item ->
        val moved = places.moved(item, array, index)
        if (numbers != null && moved is Pad && moved.canHaveNumber) moved.copy(number = numbers.next()) else moved
    }
    val originals = withMembers(ids).map { items[it] }
    val first = edited { placed(originals, 0).forEach { set(handles.getValue(it.id), it) } }
    val piece = copied(ids)
    val copied = ArrayList<BoardItem>().apply { piece.items.forEach { _, item -> add(item) } }
    val copies = (1..<array.size).map { piece.copy(items = Table.of(placed(copied, it))) }
    return first.withGroupedCopies(copies, random, Pasting(references, keepsOrigins = true))
}

/**
 * This board with the items [ids] laid out in [array], each at the place that it has in the order of [ids], beginning from where the
 * first one is. Those that the array has no place for stay.
 */
fun Board.withArranged(ids: List<Uuid>, array: ItemArray): Board {
    val shown = ids.distinct().mapNotNull(handles::get).map { items[it] }.filter { placeOf(it) != null }
    val start = shown.firstOrNull()?.let(::placeOf) ?: return this
    return edited {
        for ((index, item) in shown.take(array.size).withIndex()) {
            val (way, turn) = array.wayOf(index, start)
            val to = start + way
            val from = checkNotNull(placeOf(item))
            for (handle in withMembers(listOf(item.id))) set(handle, items[handle].moved(to - from).rotated(to, turn))
        }
    }
}

/** For each of the items [ids] and their members the place by which it is moved. */
private class ArrayPlaces(board: Board, ids: List<Uuid>) {
    private val places = HashMap<Uuid, Pair<Int, Point>>()

    init {
        for ((order, id) in ids.withIndex()) {
            val place = board.handles[id]?.let { board.placeOf(board.items[it]) } ?: continue
            for (handle in board.withMembers(listOf(id))) places.getOrPut(board.items[handle].id) { order to place }
        }
    }

    operator fun contains(id: Uuid): Boolean = id in places

    fun orderOf(item: BoardItem): Int = places[item.id]?.first ?: Int.MAX_VALUE

    fun moved(item: BoardItem, array: ItemArray, index: Int): BoardItem {
        val place = places[item.id]?.second ?: return item
        val (way, turn) = array.wayOf(index, place)
        return item.moved(way).rotated(place + way, turn)
    }
}

private val Pad.canHaveNumber: Boolean get() = kind != Pad.Kind.HOLE && !isAperture

private fun numbers(array: ItemArray, numbering: ArrayNumbering, used: Set<String>): Iterator<String> =
    generateSequence(0) { it + 1 }.map { array.numberOf(it, numbering.first, numbering.second) }
        .filter { !numbering.skipsUsed || it !in used }.iterator()
