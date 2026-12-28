package dittotrace.board.format

import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.geometry.Point

/**
 * Pieces of track that lie end to end and differ in nothing but their ends. The corner after a [mids] one is the end of an arc through
 * that.
 */
internal class TrackRun(val points: List<Point>, val mids: List<Point?>)

/** One piece as it lies on the board, from its lower end to its higher one. */
private class Piece(track: Track) {
    private val isTurned = track.end < track.start
    val low: Point = if (isTurned) track.end else track.start
    val high: Point = if (isTurned) track.start else track.end
    val mid: Point? = (track as? TrackArc)?.mid
    var isUsed = false

    fun other(end: Point): Point = if (end == low) high else low
}

private val byPlace = compareBy<Piece> { it.low }.thenBy { it.high }.thenBy(nullsFirst()) { it.mid }

private val byCorners = Comparator<TrackRun> { a, b ->
    val shared = minOf(a.points.size, b.points.size)
    (0 until shared).firstNotNullOfOrNull { i ->
        val order = a.points[i].compareTo(b.points[i])
        (if (order != 0) order else compareValues(a.mids[i], b.mids[i])).takeIf { it != 0 }
    } ?: a.points.size.compareTo(b.points.size)
}

/**
 * Joins [tracks] into runs. A run goes on through a corner where just two pieces meet and ends anywhere else. It starts at the lower of
 * its ends, and one that is closed at its lowest corner. So the same tracks always give the same runs, in the same order.
 */
internal fun runsOf(tracks: List<Track>): List<TrackRun> {
    if (tracks.size == 1) return listOf(Piece(tracks[0]).alone())
    val pieces = tracks.map(::Piece).sortedWith(byPlace)
    val runs = ArrayList<TrackRun>()
    val byCorner = HashMap<Point, ArrayList<Piece>>(pieces.size * 2)
    for (piece in pieces) {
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

private fun Piece.alone() = TrackRun(listOf(low, high), listOf(mid, null))

private fun follow(start: Point, first: Piece, byCorner: Map<Point, List<Piece>>): TrackRun {
    val points = arrayListOf(start)
    val mids = ArrayList<Point?>()
    var at = start
    var piece: Piece? = first
    while (piece != null) {
        piece.isUsed = true
        at = piece.other(at)
        points += at
        mids += piece.mid
        val here = byCorner.getValue(at)
        piece = if (here.size == 2) here.find { !it.isUsed } else null
    }
    mids += null
    return if (points.last() < start) TrackRun(points.asReversed(), mids.dropLast(1).asReversed() + null) else TrackRun(points, mids)
}
