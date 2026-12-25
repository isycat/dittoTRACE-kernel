package dittotrace.routing

import dittotrace.board.Track
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.last
import dittotrace.geometry.removeDuplicates

/** A line put together from the pieces of a world, and where in its path the piece is that it was started from. */
class AssembledLine(val line: Line, val originIndex: Int)

/** The line that [piece] belongs to, as far as pieces follow each other without a branch. */
fun World.lineOf(
    piece: LinkedItem,
    stopsAtLockedJoints: Boolean = false,
    followsLocked: Boolean = false,
    allowsWidthChange: Boolean = true,
): Line = assembleLine(piece, stopsAtLockedJoints, followsLocked, allowsWidthChange).line

fun World.assembleLine(
    piece: LinkedItem,
    stopsAtLockedJoints: Boolean = false,
    followsLocked: Boolean = false,
    allowsWidthChange: Boolean = true,
): AssembledLine {
    val follow = LineFollow(this, piece, stopsAtLockedJoints, followsLocked, allowsWidthChange)
    val back = follow.steps(0)
    val steps = back.asReversed() + if (follow.isClosed) emptyList() else follow.steps(1)
    val line = Line(Polyline(), piece.width, piece.layers, piece.net, piece.source)
    var before: LinkedItem? = null
    var origin = -1
    for (step in steps) {
        val item = step.piece
        if (item !is RoutedArc) line.path.add(step.at)
        if (item !== before) {
            if (item is RoutedArc) line.path.add(if (step.isTurned) item.arc.reversed else item.arc)
            line.linkNew(item)
            if (item === piece && origin < 0) origin = line.path.size - 1
        }
        before = item
    }
    line.path.removeDuplicates()
    return AssembledLine(line, minOf(origin, line.path.segmentCount - 1))
}

private class LineStep(val at: Point, val piece: LinkedItem, val isTurned: Boolean)

private class LineFollow(
    private val world: World,
    private val origin: LinkedItem,
    private val stopsAtLockedJoints: Boolean,
    private val followsLocked: Boolean,
    private val allowsWidthChange: Boolean,
) {
    /** Whether the line came back to where it started. */
    var isClosed = false
        private set

    /** The corners and the pieces before them on the way from [origin] past its anchor [end]. */
    fun steps(end: Int): List<LineStep> {
        val steps = ArrayList<LineStep>()
        val start = origin.anchor(end)
        var piece = origin
        var isTurned = false
        while (true) {
            val far = if (isTurned) 1 - end else end
            val at = piece.anchor(far)
            val joint = world.joint(at, piece) ?: break
            steps += LineStep(at, piece, piece is RoutedArc && at == piece.anchor(1 - end))
            if (steps.size > 1 && at == start) {
                isClosed = true
                break
            }
            if ((stopsAtLockedJoints && joint.isLocked) || steps.size == MOST_STEPS) break
            val next = joint.next(piece, followsLocked) ?: break
            if (!allowsWidthChange && next.width != origin.width) break
            piece = next
            isTurned = at == piece.anchor(end)
        }
        return steps
    }

    private companion object {
        const val MOST_STEPS = 8192
    }
}

/** The joints at the two ends of [line]. */
fun World.endsOf(line: Line): Pair<Joint, Joint>? {
    val first = joint(line.path.first(), line) ?: return null
    return first to (joint(line.path.last(), line) ?: return null)
}

/** The lines that go from [a] to [b], cut off at both. */
fun World.linesBetween(a: Joint, b: Joint): List<Line> = a.links.mapNotNull { item ->
    if (!item.isOf(Kinds.TRACK)) return@mapNotNull null
    val line = lineOf(item as LinkedItem)
    if (!line.layers.overlaps(b.layers)) return@mapNotNull null
    val first = line.path.indexOf(a.at)
    val last = line.path.indexOf(b.at)
    if (first < 0 || last < 0) return@mapNotNull null
    line.clip(minOf(first, last), maxOf(first, last))
    line
}

/** Cuts [piece] in two at [at], unless something of its net is there already. Whether it did. */
fun World.split(piece: RoutedItem, at: Point): Boolean {
    if (piece !is RoutedSegment && piece !is RoutedArc) return false
    if (joint(at, piece)?.links?.isNotEmpty() == true) return false
    if (joint(piece.anchor(0), piece)?.links?.any { it === piece } != true) return false
    if (piece is RoutedSegment) {
        if (piece.segment.distanceTo(at) > MOST_OFF_LINE) return false
        remove(piece)
        for ((a, b) in listOf(piece.segment.a to at, at to piece.segment.b)) {
            if (a != b) add(piece.between(a, b).also { it.unmark() })
        }
    } else if (piece is RoutedArc) {
        val arc = piece.arc
        remove(piece)
        for ((a, b) in listOf(arc.start to at, at to arc.end)) {
            add(piece.along(Arc.ofCenter(a, b, arc.center, arc.isClockwise, arc.width)))
        }
    }
    return true
}

/**
 * Puts stand-in vias where lines must not be joined although no pad or via is there: where three tracks meet, where the width
 * changes, and at the ends of locked tracks.
 */
fun World.addVirtualVias(joints: Collection<Joint>) {
    val vias = ArrayList<RoutedVia>()
    for (joint in joints) {
        if (!joint.layers.isSingle || joint.links.any { it is RoutedVia || it is Solid }) continue
        val pieces = joint.links.filterIsInstance<LinkedItem>()
        val locked = pieces.lastOrNull { it.isLocked }
        if (pieces.size < 3 && locked == null && !changesForm(pieces.filterIsInstance<RoutedSegment>())) continue
        val diameter = pieces.maxOf { it.width } + 2 * HULL_MARGIN
        fun addAt(at: Point) = vias.add(RoutedVia.virtual(at, joint.layers.start, diameter, joint.net))
        addAt(joint.at)
        if (locked != null) addAt(if (locked.anchor(0) == joint.at) locked.anchor(1) else locked.anchor(0))
    }
    for (via in vias) add(via)
}

/** Whether the pieces are not all of one width and one finish. */
private fun changesForm(pieces: List<RoutedSegment>): Boolean {
    fun finish(piece: RoutedSegment) =
        (piece.parent?.item as? Track).let { Triple(piece.width, it?.hasMaskOpening ?: false, it?.maskMargin) }
    return pieces.size > 1 && pieces.any { finish(it) != finish(pieces[0]) }
}

private const val MOST_OFF_LINE = 100
