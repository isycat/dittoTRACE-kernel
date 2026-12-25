package dittotrace.routing

import dittotrace.board.moved
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.collides
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.last

/**
 * Drags several things at once, among them pads: footprints, or any part of the board. What lies between them moves along, and
 * tracks that lead away from them are bent.
 */
class BlockDrag(private val root: World, private val settings: RoutingSettings, private val isFree: Boolean = false) : Drag {
    /** A track with one end that moves, at [end], or that moves as a whole while the tracks at its ends stay. */
    private class Tie(val line: Line, val end: Point, val movesAsWhole: Boolean = false)

    private val solid = LinkedHashSet<RoutedItem>()
    private val chosen = LinkedHashSet<LinkedItem>()
    private val between = LinkedHashSet<LinkedItem>()
    private val ties = ArrayList<Tie>()
    private val seen = HashSet<LinkedItem>()
    private val movingJoints = LinkedHashSet<Joint>()
    private val held = ArrayList<RoutedArc>()
    private var from = Point.ZERO
    private var last: World? = null

    /** Arcs that were to be dragged and stay, for both ends are held by things that stay. */
    val heldArcs: List<RoutedArc> get() = held

    override var dragged: List<RoutedItem> = emptyList()
        private set
    override val world: World get() = last ?: root

    override fun start(at: Point, items: List<RoutedItem>): Boolean {
        from = at
        for (item in items) {
            when (item) {
                is Solid, is RoutedVia -> solid += item
                is LinkedItem -> chosen += item
                else -> Unit
            }
        }
        chosen.forEach(::sort)
        solid.forEach(::followFrom)
        movingJoints.forEach(::follow)
        return solid.isNotEmpty() || between.isNotEmpty() || ties.isNotEmpty() || held.isNotEmpty()
    }

    private fun stays(item: RoutedItem): Boolean = item.isLocked && item !in chosen && item !in solid

    /** Whether something that stays holds [joint], other than the pieces of [line]. */
    private fun isHeld(joint: Joint, line: Line): Boolean = joint.links.any { item ->
        val counts = !item.isVirtual && item !in solid && !line.isLinkedTo(item)
        counts && (item.isOf(Kinds.VIA or Kinds.SOLID) || stays(item))
    } || isCovered(joint, isMoving = false)

    /** Whether a pad or via of the same net lies over [joint] that moves, or that does not. */
    private fun isCovered(joint: Joint, isMoving: Boolean): Boolean = root.at(joint.at).any { item ->
        val counts = item.isOf(Kinds.SOLID or Kinds.VIA) && !item.isVirtual && item in solid == isMoving
        counts && item.net == joint.net && item.layers.overlaps(joint.layers)
    }

    private fun isMoving(joint: Joint): Boolean = joint.links.any { !it.isVirtual && it in solid } || isCovered(joint, isMoving = true)

    private fun isAtBlock(joint: Joint?): Boolean =
        joint != null && (joint in movingJoints || joint.links.any { !it.isVirtual && (it in chosen || it in solid) })

    /** Tells whether [piece], one of the chosen, moves, bends or stays. */
    private fun sort(piece: LinkedItem) {
        if (!seen.add(piece)) return
        val line = lineOf(piece)
        val start = piece.anchor(0)
        val end = piece.anchor(1)
        val joints = listOf(root.joint(start, piece), root.joint(end, piece))
        val (startMoves, endMoves) = joints.map { joint ->
            val moves = joint == null || !isHeld(joint, line)
            if (moves && joint != null) movingJoints += joint
            moves
        }
        when {
            startMoves && endMoves -> between += piece
            startMoves || endMoves -> ties += Tie(line, if (startMoves) start else end)
            piece is RoutedArc -> held += piece
            else -> ties += Tie(line, (start + end) / 2, movesAsWhole = true)
        }
    }

    private fun lineOf(piece: LinkedItem): Line {
        val path = Polyline()
        if (piece is RoutedArc) path.add(piece.arc) else for (i in 0..1) path.add(piece.anchor(i))
        return Line(path, piece.width, piece.layers, piece.net, piece.source).also { it.link(piece) }
    }

    private fun followFrom(item: RoutedItem) {
        if (item is RoutedVia) root.joint(item.at, item)?.let(::follow)
        if (item !is Solid || !item.isRoutable) return
        root.joint(item.at, item)?.let(::follow)
        val shape = item.shape(item.layers.start) ?: return
        for (joint in root.joints(shape.box, item.layers, Kinds.TRACK)) {
            if (joint.net == item.net && joint.links.size == 1 && shape.collides(joint.at)) follow(joint)
        }
    }

    private fun follow(joint: Joint) {
        for (piece in joint.links) if (piece is RoutedSegment || piece is RoutedArc) follow(joint, piece)
    }

    /** Sorts the track that goes on from [joint] with [piece]. */
    private fun follow(joint: Joint, piece: LinkedItem) {
        if (piece in seen || stays(piece)) return
        val line = root.lineOf(piece)
        clipToBlock(line, joint.at, piece)
        seen += piece
        seen += line.links
        val far = root.joint(if (line.path.first() == joint.at) line.path.last() else line.path.first(), piece)
        val farMoves = far != null && (far in movingJoints || (isMoving(far) && !isHeld(far, line)))
        if (farMoves) between += line.links else ties += Tie(line, joint.at)
    }

    /** Cuts [line], which goes on from [entry] with [piece], off where it comes to the block again. */
    private fun clipToBlock(line: Line, entry: Point, piece: LinkedItem) {
        val path = line.path
        val at = path.indexOf(entry)
        val other = path.indexOf(if (piece.anchor(0) == entry) piece.anchor(1) else piece.anchor(0))
        if (at < 0 || other < 0 || other == at) return
        fun isEnd(index: Int) = isAtBlock(root.joint(path[index], line))
        if (other > at) {
            val end = (at + 1 until path.lastIndex).firstOrNull(::isEnd) ?: path.lastIndex
            line.clip(at, end)
        } else {
            val start = (at - 1 downTo 1).firstOrNull(::isEnd) ?: 0
            line.clip(start, at)
        }
    }

    override fun move(to: Point): Boolean {
        val by = to - from
        val now = root.branch()
        val parts = ArrayList<RoutedItem>()
        for (item in solid) {
            val new = if (item is Solid) item.movedTo(item.at + by) else (item as RoutedVia).with(at = item.at + by)
            now.replace(item, new)
            parts += new
        }
        for (piece in between) {
            now.remove(piece)
            val new = if (piece is RoutedArc) {
                piece.along(piece.arc.moved(by))
            } else {
                (piece as RoutedSegment).between(piece.segment.a + by, piece.segment.b + by)
            }
            now.add(new)
            parts += new
        }
        for (tie in ties) {
            val new = tie.line.loose()
            new.unmark()
            if (tie.movesAsWhole) new.dragSegment(tie.end + by, 0) else new.dragCorner(tie.end + by, new.path.indexOf(tie.end), isFree)
            now.takeOut(tie.line)
            now.add(new, allowsTwins = true)
            parts += new
        }
        last = now
        dragged = parts
        return true
    }

    override fun result(isForced: Boolean): World? = world.takeIf { settings.allowsViolations || isForced || !it.hasCollision(dragged) }
}
