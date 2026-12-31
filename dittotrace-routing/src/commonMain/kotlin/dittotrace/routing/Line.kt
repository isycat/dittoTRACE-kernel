package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape

/**
 * A track from one joint to another, as the router works on it: a path of one width, perhaps with a via at its end. It may be
 * linked to the pieces in a world that it was made of. Unlike them it can be changed.
 */
class Line(path: Polyline, width: Int, override var layers: LayerRange, override var net: Int, override var source: PlacedItem? = null) :
    RoutedItem() {
    var path: Polyline = path
        set(value) {
            field = value
            field.width = width
        }

    var width: Int = width
        set(value) {
            field = value
            path.width = value
        }

    init {
        path.width = width
    }

    /** The via at the end of the path. */
    var via: RoutedVia? = null
        private set

    private var pieces = ArrayList<LinkedItem>()
    val links: List<LinkedItem> get() = pieces
    val isLinked: Boolean get() = pieces.isNotEmpty()

    /** How close to what is around it a dragged corner or side has to be to go there. */
    var snapDistance: Int = 0

    /** What stopped the line, where the router knows. */
    var blocker: RoutedItem? = null

    override val kind: Int get() = Kinds.LINE
    override val anchorCount: Int get() = minOf(2, path.size)
    override fun anchor(index: Int): Point = if (path.isEmpty()) {
        Point.ZERO
    } else if (index == 0) {
        path.first()
    } else {
        path.last()
    }
    override fun shape(layer: Int): Shape = path

    val segmentCount: Int get() = path.segmentCount

    /** Whether each piece of the path is linked. */
    val isFullyLinked: Boolean get() = isLinked && pieces.size == path.shapeCount

    fun link(piece: LinkedItem) {
        if (pieces.none { it === piece }) pieces += piece
    }

    internal fun linkNew(piece: LinkedItem) {
        pieces += piece
    }

    fun unlink(piece: LinkedItem) {
        pieces.removeAll { it === piece }
    }

    fun clearLinks() {
        pieces = ArrayList()
    }

    fun isLinkedTo(item: RoutedItem): Boolean = pieces.any { it === item }

    /** A copy that is linked to the same pieces. */
    fun copy(): Line = like(path.copy()).also {
        it.via = via
        it.marks = ownMarks
        it.rank = ownRank
        it.blocker = blocker
        it.pieces = ArrayList(pieces)
    }

    /** A line on another path with the net, width and layers of this one, and nothing else. */
    fun like(path: Polyline): Line = Line(path, width, layers, net, source).also {
        it.snapDistance = snapDistance
        it.ownRank = ownRank
        it.ownMarks = ownMarks
    }

    /** Puts a copy of [via] with the net of this line at its end. */
    fun appendVia(via: RoutedVia) {
        turnTo(via)
        this.via = via.with(net = net)
    }

    /** Takes [via], which is in a world, as the end of this line. */
    fun linkVia(via: RoutedVia) {
        turnTo(via)
        this.via = via
        link(via)
    }

    private fun turnTo(via: RoutedVia) {
        if (path.size > 1 && via.at == path.first()) reverse()
    }

    fun removeVia() {
        via?.let(::unlink)
        via = null
    }

    /** Gives the via at the end another diameter and drill. */
    fun resizeVia(diameter: Int, drill: Int) {
        val old = via ?: return
        via = old.with(form = old.form.copy(mode = ViaForm.Mode.SAME, diameters = listOf(diameter), drill = drill))
    }

    fun reverse() {
        path = path.reversed()
        pieces.reverse()
    }

    fun clear() {
        clearLinks()
        via = null
        path = Polyline()
    }

    private var ownMarks = 0
    private var ownRank = -1

    /** The marks of the line and of all its pieces. */
    override var marks: Int
        get() = pieces.fold(ownMarks) { marks, piece -> marks or piece.marks }
        set(value) {
            ownMarks = value
        }

    override fun mark(marks: Int) {
        ownMarks = marks
        for (piece in pieces) piece.mark(marks)
    }

    override fun unmark(marks: Int) {
        for (piece in pieces) piece.unmark(marks)
        ownMarks = 0
    }

    /** The lowest rank of the pieces, or that of the line where it has none. */
    override var rank: Int
        get() = if (isLinked) pieces.minOf { it.rank } else ownRank
        set(value) {
            ownRank = value
            for (piece in pieces) piece.rank = value
        }

    val hasLockedPieces: Boolean get() = pieces.any { it.isLocked }

    fun cornerCount(corners: Set<Corner>): Int = (0 until path.segmentCount - 1).count { i ->
        val before = Direction.of(path.segment(i))
        val after = Direction.of(path.segment(i + 1))
        before != null && after != null && before.cornerWith(after) in corners
    }

    /** Whether the path comes back to one of its corners. */
    val hasLoops: Boolean get() {
        val seen = HashMap<Point, Int>()
        for (i in path.indices) {
            val before = seen.getOrPut(path[i]) { i }
            if (before < i - 1) return true
        }
        return false
    }

    /** Keeps the corners from [first] to [last] and the links to the pieces between. */
    fun clip(first: Int, last: Int) {
        var firstLink = 0
        var lastLink = maxOf(0, pieces.size - 1)
        var link = 0
        var i = 0
        while (i >= 0 && i < path.size) {
            if (i <= first) firstLink = link
            if (i >= last - 1 || link >= lastLink) {
                lastLink = link
                break
            }
            i = path.nextShape(i)
            link++
        }
        path = path.slice(first, last)
        if (isLinked) pieces = ArrayList(pieces.subList(firstLink, minOf(lastLink + 1, pieces.size)))
    }

    /** The box around all that is not the same in [other], or null where nothing is. */
    fun changedArea(other: Line): Box? {
        val mine = path.copy().also { it.simplify() }
        val its = other.path.copy().also { it.simplify() }
        val shared = minOf(mine.size, its.size)
        var first = shared
        for (i in 0 until shared) {
            if (mine[i] == its[i]) continue
            if (i == shared - 1 || !mine.segment(i).contains(its[i])) {
                first = i
                break
            }
        }
        val same = (0 until shared).firstOrNull { mine[mine.size - 1 - it] != its[its.size - 1 - it] }
        var area = Box.EMPTY
        for (i in first until (if (same == null) mine.size else mine.size - same)) area = area.merged(mine[i])
        for (i in first until (if (same == null) its.size else its.size - same)) area = area.merged(its[i])
        return if (area.isEmpty) null else area.inflated(maxOf(width, other.width))
    }

    fun indexOf(segment: Segment): Int = (0 until path.segmentCount).firstOrNull { path.segment(it) == segment } ?: -1

    fun pieceAlong(segment: Segment): RoutedSegment? = pieces.firstNotNullOfOrNull {
        if (it is RoutedSegment && (it.segment == segment || (it.segment.a == segment.b && it.segment.b == segment.a))) it else null
    }

    fun pieceThrough(p: Point): RoutedSegment? = pieces.firstNotNullOfOrNull {
        if (it is RoutedSegment &&
            it.segment.contains(p)
        ) {
            it
        } else {
            null
        }
    }

    companion object {
        /** A line that is nothing but [via], which it does not own. */
        fun of(via: RoutedVia): Line = Line(Polyline(), via.diameter(via.layers.start), via.layers, via.net).also {
            it.via = via
            it.rank = via.rank
        }
    }
}

/** The line up to the first thing in its way, or an empty one where no end of it is free. */
fun Line.clippedToObstacle(world: World): Line {
    val line = copy()
    repeat(CLIP_TRIES) {
        val obstacle = world.nearestObstacle(line) ?: return line
        line.removeVia()
        val at = line.path.nearestSegment(obstacle.at)
        if (line.path.isArcSegment(at)) {
            line.path.clear()
        } else {
            val end = line.path.splitAt(line.path.segment(at).nearestPoint(obstacle.at))
            if (end + 1 < line.path.size) line.path.remove(end + 1, line.path.lastIndex)
        }
    }
    line.path.clear()
    return line
}

private const val CLIP_TRIES = 5
