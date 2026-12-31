package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.isHeld
import dittotrace.board.moved
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.packed
import dittotrace.model.Uuid
import dittotrace.model.referencePrefix
import dittotrace.model.trailingNumber
import kotlin.math.sqrt

/** How far apart footprints are packed, and the groups that those of different sheets make. Null for [betweenSheets] mixes them. */
data class FootprintGaps(val between: Int = 1_000_000, val betweenSheets: Int? = 1_500_000)

/** Footprints that move together, and the [size] they take up from their upper left corner on. */
private class Pack(val size: Point, val places: List<Pair<Int, Point>>)

/**
 * The board with the footprints of [ids] close together from [at] on, clear of each other: those of one size in rows by their
 * references, and these rows side by side. Locked ones stay where they are.
 */
fun BoardView.withPacked(ids: Collection<Uuid>, at: Point, gaps: FootprintGaps = FootprintGaps()): Board {
    val boxes = ids.mapNotNull { board.handles[it] }.filter { !board.isHeld(it) }.associateWith { handle ->
        (get(ItemKey(handle)) as? FootprintItem)?.form?.boxWithoutTexts
    }
    val known = boxes.keys.filter { boxes[it]?.isEmpty == false }.sorted()
    fun footprint(handle: Int) = board.items[handle] as Footprint
    fun box(handle: Int): Box = checkNotNull(boxes[handle])
    fun size(handle: Int) = box(handle).let { Point(it.width.toInt() + gaps.between, it.height.toInt() + gaps.between) }
    val sheets = known.groupBy { if (gaps.betweenSheets == null) emptyList() else footprint(it).origin.path.steps.dropLast(1) }
    val packs = sheets.entries.sortedBy { it.key.joinToString("/") }.map { (_, handles) ->
        val rows = handles.groupBy(::size).entries.sortedBy { it.key }.map { (size, alike) ->
            val order = alike.sortedWith(
                compareBy({ referencePrefix(footprint(it).reference) }, { trailingNumber(footprint(it).reference) }),
            )
            inRows(order, size)
        }
        together(rows, 0)
    }
    val whole = together(packs, gaps.betweenSheets ?: 0)
    return board.edited {
        for ((handle, place) in whole.places) set(handle, footprint(handle).moved(at + place - box(handle).origin))
    }
}

private fun together(packs: List<Pack>, gap: Int): Pack {
    val places = packed(packs.map { Point(it.size.x + gap, it.size.y + gap) })
    val size = packs.indices.fold(Point.ZERO) { size, i ->
        Point(maxOf(size.x, places[i].x + packs[i].size.x), maxOf(size.y, places[i].y + packs[i].size.y))
    }
    return Pack(size, packs.flatMapIndexed { i, pack -> pack.places.map { (handle, at) -> handle to at + places[i] } })
}

/** The footprints of [handles], all in need of [size], in one line across their longer side, or in more where that would get too long. */
private fun inRows(handles: List<Int>, size: Point): Pack {
    val isAcross = size.x < size.y
    val short = minOf(size.x, size.y)
    val long = maxOf(size.x, size.y)
    val count = handles.size
    val isLong = short.toLong() * count / long > LONGEST_LINE
    val inLine = if (isLong) lineLength(count, (sqrt(short.toDouble() * long * count) / short).toInt()) else count
    fun place(along: Int, line: Int) = if (isAcross) Point(size.x * along, size.y * line) else Point(size.x * line, size.y * along)
    val lines = (count + inLine - 1) / inLine
    return Pack(place(inLine, lines), handles.mapIndexed { i, handle -> handle to place(i % inLine, i / inLine) })
}

/** The length near [first] of lines of [count] things of which the last line has the fewest missing. */
private fun lineLength(count: Int, first: Int): Int {
    if (count % first == 0) return first
    var best = first
    for (length in maxOf(2, first - 2)..minOf(count - 2, first + 2)) {
        val rest = count % length
        if (rest == 0 || (count % best != 0 && rest >= count % best)) best = length
    }
    return best
}

/** How much longer than its width a single line may get. */
private const val LONGEST_LINE = 5
