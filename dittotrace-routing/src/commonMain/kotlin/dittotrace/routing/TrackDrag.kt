package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.arcIndex
import dittotrace.geometry.distanceTo
import dittotrace.geometry.indexOf
import dittotrace.geometry.isOnArc
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.resized
import dittotrace.geometry.splitAt
import dittotrace.geometry.squaredDistanceTo
import kotlin.math.PI
import kotlin.math.abs

/** Drags a side, a corner or an arc of one track, or a via with the tracks that lead to it. */
class TrackDrag(private val root: World, private val settings: RoutingSettings, private val isFree: Boolean = false) : Drag {
    private enum class Part { SIDE, CORNER, ARC, VIA }

    private val base = root.branch()
    private val trail = PointerTrail()
    private var part = Part.SIDE
    private var line = Line(Polyline(), 0, LayerRange.of(0), NoNet.NEVER)
    private var index = 0
    private var firstVia: ViaHandle? = null
    private var via: ViaHandle? = null
    private var shove: Shove? = null
    private var lastLine = line
    private var lastGood = Point.ZERO
    private var last: World? = null
    private var isClear = false

    /** Whether the track goes over everything, for it could not be brought out of the way at the start. */
    private var ignoresOthers = false

    override var dragged: List<RoutedItem> = emptyList()
        private set
    override val world: World get() = last ?: root
    override val nets: List<Int> get() = listOf(via?.net ?: line.net)

    override fun start(at: Point, items: List<RoutedItem>): Boolean {
        val item = items.firstOrNull() ?: return false
        lastGood = at
        trail.add(at)
        item.unmark(Marks.LOCKED)
        val isPossible = when (item) {
            is RoutedSegment -> virtualViaAt(at, item)?.let(::startVia) ?: startSide(at, item)
            is RoutedVia -> startVia(item)
            is RoutedArc -> startArc(item)
            else -> false
        }
        if (settings.mode == RouteMode.SHOVE && !isFree) {
            base.takeOut(line)
            shove = Shove(base, settings)
        }
        return isPossible
    }

    private fun virtualViaAt(at: Point, piece: RoutedSegment): RoutedVia? {
        val end = listOf(piece.segment.a, piece.segment.b).firstOrNull { at.distanceTo(it) <= piece.width / 2 } ?: return null
        return root.joint(end, piece)?.links?.firstNotNullOfOrNull { item -> (item as? RoutedVia)?.takeIf { it.isVirtual } }
    }

    private fun startVia(item: RoutedVia): Boolean {
        firstVia = item.handle
        via = item.handle
        part = Part.VIA
        return true
    }

    private fun startSide(at: Point, piece: RoutedSegment): Boolean {
        val whole = root.assembleLine(piece)
        line = whole.line
        index = whole.originIndex
        lastLine = line
        val toStart = at.distanceTo(piece.segment.a)
        val toEnd = at.distanceTo(piece.segment.b)
        val reach = piece.width / 2
        val isAtCorner = toStart < reach || toEnd < reach
        part = if (isAtCorner || isFree) Part.CORNER else Part.SIDE
        val takesEnd = when {
            isAtCorner -> toEnd <= toStart
            isFree -> toEnd < toStart && index < line.path.size - 2 && !line.path.isOnArc(index + 1)
            else -> false
        }
        if (takesEnd) index++
        return true
    }

    private fun startArc(piece: RoutedArc): Boolean {
        if (abs(piece.arc.sweep.radians) + TANGENT_TOLERANCE >= PI) return false
        val path = root.lineOf(piece).path
        val corners = path.indices.filter { path.arcIndex(it) >= 0 }
        val number = corners.firstOrNull()?.let(path::arcIndex)
        val own = corners.filter { path.arcIndex(it) == number }
        // An arc can only be dragged between two sides, however short.
        if (own.firstOrNull() == 0) base.add(stub(piece, piece.arc.start))
        if (own.lastOrNull() == path.lastIndex) base.add(stub(piece, piece.arc.end))
        val whole = base.assembleLine(piece)
        line = whole.line
        index = whole.originIndex
        part = Part.ARC
        return true
    }

    /** A short track that goes on from the arc at its [end]. */
    private fun stub(piece: RoutedArc, end: Point): RoutedSegment {
        val across = (end - piece.arc.center).perpendicular
        val outward = if (across.dot(piece.arc.mid - end) > 0) -across else across
        val far = end + if (outward == Point.ZERO) Point(STUB, 0) else outward.resized(STUB)
        return RoutedSegment(Segment(end, far), piece.width, piece.layers, piece.net)
    }

    override fun move(to: Point): Boolean {
        trail.add(to)
        val isFirst = last == null
        val isDone = when {
            isFree || ignoresOthers -> moveOver(to)
            settings.mode == RouteMode.SHOVE -> moveByShoving(to)
            settings.mode == RouteMode.WALK_AROUND -> moveAround(to)
            else -> moveOver(to)
        }
        if (!isDone && isFirst) {
            ignoresOthers = true
            moveOver(to)
        } else if (!isDone) {
            restore()
        }
        if (isDone || isFirst) lastGood = to
        return isDone || isFirst
    }

    /** Goes back to where the track found room last. */
    private fun restore() {
        val back = (shove?.current ?: base).branch()
        val old = lastLine.loose()
        back.add(old)
        last = back
        dragged = emptyList()
    }

    override fun result(isForced: Boolean): World? {
        if (!isClear && !ignoresOthers) move(lastGood)
        return if (isClear || (ignoresOthers && isForced)) world else null
    }

    private fun moved(to: Point, snap: Int, isFree: Boolean = false): Line {
        val new = line.loose()
        new.snapDistance = if (settings.smoothsDragged && part != Part.ARC) snap else 0
        when (part) {
            Part.SIDE -> new.dragSegment(to, index)
            Part.CORNER -> new.dragCorner(to, index, isFree)
            Part.ARC -> new.dragArc(to, index)
            Part.VIA -> Unit
        }
        return new
    }

    // Over everything.

    private fun moveOver(to: Point): Boolean {
        val now = base.branch().also { last = it }
        val handle = firstVia
        if (handle != null) {
            dragged = moveVia(now, handle, to)
        } else {
            val new = moved(to, line.width / 4, isFree)
            now.takeOut(line)
            now.add(new)
            dragged = listOf(new)
        }
        isClear = settings.allowsViolations || !now.hasCollision(dragged)
        return true
    }

    private fun moveVia(now: World, handle: ViaHandle, to: Point): List<RoutedItem> = now.fanout(handle).map { item ->
        if (item is Line) {
            val new = item.loose()
            new.dragCorner(to, item.path.indexOf(handle.at), isFree)
            now.takeOut(item)
            now.add(new)
            new
        } else {
            val new = (item as RoutedVia).with(at = to)
            now.replace(item, new)
            new
        }
    }

    // Around everything.

    private fun moveAround(to: Point): Boolean {
        val now = base.branch().also { last = it }
        val handle = firstVia
        isClear = if (handle != null) {
            moveViaAround(now, handle, to)
        } else {
            val new = clearOf(now, moved(to, line.width / 4))
            if (new != null) {
                now.takeOut(line)
                dragged = listOf(simplified(now, new, line, to))
            }
            new != null
        }
        return isClear
    }

    private fun clearOf(now: World, new: Line): Line? =
        (if (root.firstObstacle(new) == null) new else now.shortestWay(new, settings, MOST_GROWTH, clustersOwnNet = true))
            ?.takeIf { it.path.size > 1 }

    private fun moveViaAround(now: World, handle: ViaHandle, to: Point): Boolean {
        val fanout = now.fanout(handle)
        if (fanout.isEmpty()) return true
        val via = moveVia(now, fanout, to) ?: return false
        val parts = ArrayList<RoutedItem>()
        parts += via
        fanout.filterIsInstance<Line>().mapNotNullTo(parts) { track ->
            val moved = track.loose()
            moved.dragCorner(via.at, track.path.indexOf(handle.at), isFree)
            fitted(now, track, moved, to)
        }
        val isDone = parts.size == fanout.size
        if (isDone) dragged = parts
        return isDone
    }

    /** Moves the via of [fanout] to the place near [to] that has room for it. */
    private fun moveVia(now: World, fanout: List<RoutedItem>, to: Point): RoutedVia? {
        val old = fanout.firstNotNullOfOrNull { it as? RoutedVia } ?: return null
        now.remove(old)
        val place = now.clearPlace(old.with(at = to), -trail.lead, Kinds.ANY, settings.viaPushSteps) ?: return null
        return old.with(at = place).also(now::add)
    }

    /** Puts [moved] in place of [track], or the shortest way around what is in its way. */
    private fun fitted(now: World, track: Line, moved: Line, to: Point): Line? {
        if (root.firstObstacle(moved) == null) {
            now.takeOut(track)
            now.add(moved)
            return moved
        }
        val walk = now.shortestWay(moved, settings, MOST_GROWTH, clustersOwnNet = true) ?: return null
        now.takeOut(track)
        return simplified(now, walk, track, to)
    }

    // Shoving.

    private fun moveByShoving(to: Point): Boolean {
        val shove = checkNotNull(shove)
        isClear = if (part == Part.VIA) shoveVia(shove, to) else shoveLine(shove, to)
        return isClear
    }

    private fun shoveLine(shove: Shove, to: Point): Boolean {
        val new = moved(to, line.width / 2)
        val policy = HeadPolicy(locksEnds = false, isReversed = part == Part.CORNER && index == 0)
        shove.clearHeads()
        val isDone = if (new.path.size > 1) {
            shove.add(new, policy)
            shove.run()
        } else {
            part != Part.ARC
        }
        val now = shove.current.branch().also { last = it }
        if (!isDone) return false
        val shoved = (if (shove.isAnyChanged) shove.line(0) else null) ?: new
        lastLine = simplified(now, shoved, line, to)
        dragged = listOf(lastLine)
        return true
    }

    private fun shoveVia(shove: Shove, to: Point): Boolean {
        shove.clearHeads()
        shove.add(checkNotNull(via), to)
        val isDone = shove.run()
        if (shove.isAnyChanged) via = shove.via(0)
        val now = shove.current.branch().also { last = it }
        dragged = emptyList()
        return isDone || moveViaAround(now, checkNotNull(via), to)
    }

    /** Puts [new] into [now], simpler than it is, but still through the place nearest to [to]. */
    private fun simplified(now: World, new: Line, old: Line, to: Point): Line {
        val line = new.loose()
        line.unmark()
        val anchor = if (line.path.indexOf(to) < 0) anchorNear(line.path, to) else to
        line.path.splitAt(anchor)
        val effort = Effort.MERGE_SEGMENTS or (if (settings.smoothsDragged) Effort.MERGE_IN_LINE else 0) or
            (if (settings.dragsWideCorners) Effort.ONLY_OBTUSE else 0)
        val area = if (settings.optimizesWholeDraggedTrack) null else line.changedArea(old) ?: Box(to.x, to.y, to.x, to.y)
        Optimizer(now, effort, area = area, keptPoint = anchor).optimize(line)
        now.add(line)
        return line
    }

    private companion object {
        /** By how much an arc has to be less than half a circle. */
        const val TANGENT_TOLERANCE = PI / 180

        /** Half of the longest track that counts as none. */
        const val STUB = 250
        const val MOST_GROWTH = 30.0
    }
}

/** The via at [handle] and the lines from there, all of which start there. */
private fun World.fanout(handle: ViaHandle): List<RoutedItem> {
    val links = joint(handle.at, handle.layers.start, handle.net)?.links ?: return emptyList()
    var hasVia = false
    return links.mapNotNull { item ->
        when (item) {
            is RoutedVia -> if (hasVia) null else item.also { hasVia = true }

            is LinkedItem -> assembleLine(item).run {
                if (originIndex != 0) line.reverse()
                line
            }

            else -> null
        }
    }
}

/** The place on [path] that is nearest to [p], or a corner near there that is not sharp if that is one that is. */
private fun anchorNear(path: Polyline, p: Point): Point {
    val nearest = path.nearestPoint(p)
    val index = path.indexOf(nearest)
    if (index < 0 || !isSharpAt(path, index)) return nearest
    for (offset in 1 until path.size) {
        val corners = listOf(index + offset, index - offset).filter { it in path.indices && !isSharpAt(path, it) }.map { path[it] }
        corners.minByOrNull { it.squaredDistanceTo(p) }?.let { return it }
    }
    return nearest
}

private fun isSharpAt(path: Polyline, index: Int): Boolean {
    if (index <= 0 || index >= path.lastIndex) return false
    val before = Direction.of(Segment(path[index - 1], path[index])) ?: return false
    val after = Direction.of(Segment(path[index], path[index + 1])) ?: return false
    return before.cornerWith(after).let { it == Corner.ACUTE || it == Corner.RIGHT || it == Corner.BACK }
}
