package dittotrace.drawing.format

import dittotrace.geometry.Point
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineWriter

/**
 * Pieces of track or wire that lie end to end and differ in nothing but their ends. The corner after a [mids] one is the end of an arc
 * through that.
 */
class Run internal constructor(internal val points: List<Point>, internal val mids: List<Point?>)

/** One piece as it lies, from its lower end to its higher one. The middle of an arc is [mid]. */
class RunPiece(start: Point, end: Point, internal val mid: Point? = null) {
    private val isTurned = end < start
    internal val low: Point = if (isTurned) end else start
    internal val high: Point = if (isTurned) start else end
    internal var isUsed = false

    internal fun other(end: Point): Point = if (end == low) high else low
}

private val byPlace = compareBy<RunPiece> { it.low }.thenBy { it.high }.thenBy(nullsFirst()) { it.mid }

private val byCorners = Comparator<Run> { a, b ->
    val shared = minOf(a.points.size, b.points.size)
    (0 until shared).firstNotNullOfOrNull { i ->
        val order = a.points[i].compareTo(b.points[i])
        (if (order != 0) order else compareValues(a.mids[i], b.mids[i])).takeIf { it != 0 }
    } ?: a.points.size.compareTo(b.points.size)
}

/**
 * Joins [pieces] into runs. A run goes on through a corner where just two pieces meet and ends anywhere else. It starts at the lower of
 * its ends, and one that is closed at its lowest corner. So the same pieces always give the same runs, in the same order.
 */
fun runsOf(pieces: List<RunPiece>): List<Run> {
    if (pieces.size == 1) return listOf(pieces[0].alone())
    val runs = ArrayList<Run>()
    val byCorner = HashMap<Point, ArrayList<RunPiece>>(pieces.size * 2)
    for (piece in pieces.sortedWith(byPlace)) {
        if (piece.low == piece.high) {
            runs += piece.alone()
            continue
        }
        byCorner.getOrPut(piece.low) { ArrayList(2) } += piece
        byCorner.getOrPut(piece.high) { ArrayList(2) } += piece
    }
    val corners = byCorner.keys.sorted()
    for (corner in corners) {
        val here = byCorner.getValue(corner)
        if (here.size != 2) for (piece in here) if (!piece.isUsed) runs += follow(corner, piece, byCorner)
    }
    // Only closed runs without a branch are left.
    for (corner in corners) byCorner.getValue(corner).find { !it.isUsed }?.let { runs += follow(corner, it, byCorner) }
    return runs.sortedWith(byCorners)
}

private fun RunPiece.alone() = Run(listOf(low, high), listOf(mid, null))

private fun follow(start: Point, first: RunPiece, byCorner: Map<Point, List<RunPiece>>): Run {
    val points = arrayListOf(start)
    val mids = ArrayList<Point?>()
    var at = start
    var piece: RunPiece? = first
    while (piece != null) {
        piece.isUsed = true
        at = piece.other(at)
        points += at
        mids += piece.mid
        val here = byCorner.getValue(at)
        piece = if (here.size == 2) here.find { !it.isUsed } else null
    }
    mids += null
    return if (points.last() < start) Run(points.asReversed(), mids.dropLast(1).asReversed() + null) else Run(points, mids)
}

/** Appends the places of the [run], the middle of an arc after a `~`. */
fun LineWriter.run(run: Run) {
    for (i in run.points.indices) {
        point(run.points[i])
        run.mids[i]?.let { point(it, "~") }
    }
}

/** Gives [read] each piece of the run that the rest of this line is. */
inline fun LineReader.pieces(read: (from: Point, mid: Point?, to: Point) -> Unit) {
    var from = point()
    if (isAtEnd) fail("There should be two places or more here")
    while (!isAtEnd) {
        val mid = if (skipMark('~')) point() else null
        val to = point()
        read(from, mid, to)
        from = to
    }
}
