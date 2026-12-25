package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.crossings
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.isInLineWith
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.isOnArc
import dittotrace.geometry.isOnEdge
import dittotrace.geometry.last
import dittotrace.geometry.lineProjection
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.overlaps
import dittotrace.geometry.remove
import dittotrace.geometry.removeShape
import dittotrace.geometry.replace
import dittotrace.geometry.setPoint
import dittotrace.geometry.simplify
import dittotrace.geometry.slice
import dittotrace.geometry.splitAt

/**
 * Routes a single track. It has two parts: the tail, which has gone past things and stays while it can, and the head, which
 * goes from its end to the pointer.
 */
class LinePlacer(private val board: World, private val settings: RoutingSettings, private var sizes: RouteSizes) : Placement {
    /** What is needed to take a fix back. */
    private class Stage(val at: Point, val layer: Int, val placesVia: Boolean, val direction: Direction?, val world: World)

    private val rules = board.rules
    private var head = Line(Polyline(), sizes.trackWidth, LayerRange.of(0), NoNet.LOOSE)
    private var tail = head.copy()

    /** The board with the track that the route starts on cut in two. */
    private var root = board
    private var shove = Shove(root, settings)

    /** The world that the route goes through, which has things moved out of its way. */
    private var current = root

    /** [current] with what a complete route changes besides. */
    private var last: World? = null
    private val stages = ArrayList<Stage>()
    private val trail = PointerTrail()

    private var firstDirection: Direction? = settings.firstDirection
    private var direction: Direction? = firstDirection

    /** Where the head starts, and where the pointer was before. */
    private var headStart = Point.ZERO
    private var lastPointer: Point? = null

    private var isIdle = true
    private var isChained = false
    private var isCorrect = false
    private var startItem: RoutedItem? = null
    private var routeItem: RoutedItem? = null
    private var routeStart = Point.ZERO
    private var endItem: RoutedItem? = null
    private var net = NoNet.LOOSE

    /** Whether the route is only one straight piece from what is fixed. */
    var isStraight: Boolean = false

    override var start: Point = Point.ZERO
        private set
    override var end: Point = Point.ZERO
        private set
    override var layer: Int = 0
        private set
    override var placesVia: Boolean = false
        set(value) {
            field = value
            if (!value) head.removeVia()
        }

    override val nets: List<Int> get() = listOf(net)
    override val world: World get() = last ?: current
    override val hasFixed: Boolean get() = isCorrect || stages.size > 1
    override val traces: List<Line> get() = listOf(trace())

    private fun trace(): Line {
        val path = tail.path.copy()
        path.add(head.path)
        if (path.size > 2) path.simplify()
        return head.copy().also { it.path = path }
    }

    // What the user does.

    override fun start(at: Point, item: RoutedItem?): Boolean {
        isCorrect = false
        start = at
        end = at
        routeStart = at
        stageStart = at
        net = item?.net ?: NoNet.LOOSE
        startItem = item
        routeItem = item
        endItem = null
        placesVia = false
        isChained = false
        firstDirection = settings.firstDirection
        begin()
        trail.clear()
        trail.add(at)
        trail.tolerance = head.width
        trail.start(firstDirection, null)
        trail.ignoresPointer = !settings.hasAutoPosture
        stages.clear()
        stages += Stage(at, layer, placesVia, direction, if (settings.mode == RouteMode.SHOVE) shove.current else current)
        return true
    }

    private fun begin() {
        isIdle = false
        val source = startItem?.takeIf { it.isOf(Kinds.TRACK) }?.source
        head = Line(Polyline(), sizes.trackWidth, LayerRange.of(layer), net, source)
        tail = head.copy()
        lastPointer = null
        headStart = start
        direction = firstDirection
        root = board.branch()
        startItem?.let { if (it is RoutedSegment) root.split(it, start) }
        last = null
        current = root
        shove = Shove(root.branch(), settings)
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        val endDepth = end?.home?.depth
        last = null
        endItem = end
        val isThere = route(to)
        if (placesVia && to == headStart && head.via == null) head.appendVia(viaAt(to))

        val track = trace()
        val hasSides = isThere && track.segmentCount > 0
        val side = end as? RoutedSegment
        val nearest = if (hasSides) side?.let { ledOnto(it.segment, track) } else null
        val place = nearest ?: if (track.path.isEmpty()) headStart else track.path.last()
        this.end = place

        val latest = current.branch()
        last = latest
        if (hasSides && endDepth != null && current.depth >= endDepth) {
            side?.takeIf { it.net == net }?.let { latest.split(it, place) }
            if (settings.removesLoops) latest.removeLoops(track)
        }
        trail.add(to)
        return true
    }

    /** Lets a [track] whose last side goes along [end] stop where the two meet; null where it does not go along it. */
    private fun ledOnto(end: Segment, track: Line): Point? {
        val side = track.path.segment(track.segmentCount - 1)
        if (!side.isInLineWith(end) || !end.overlaps(side)) return null
        val place = end.nearestPoint(side.a)
        track.path.setPoint(track.path.lastIndex, place)
        val part = if (head.path.isNotEmpty()) head else tail
        part.path.setPoint(part.path.lastIndex, place)
        return place
    }

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean {
        val track = trace()
        val endNet = end?.net?.let { agreedNet(track, it) }
        if (!settings.allowsViolations && !isFixable(track)) return false
        val latest = last ?: current.branch()
        last = latest
        if (track.segmentCount == 0) return fixLoneVia(track, latest)

        val isComplete = isLast || endNet == net
        if (isComplete) complete(track, latest, end) else fixPart(track, latest)
        isCorrect = true
        return isComplete
    }

    /** Where violations are allowed, a [track] of no net takes that of what it ends on, or what it ends on that of the track. */
    private fun agreedNet(track: Line, endNet: Int): Int {
        if (settings.mode != RouteMode.MARK_OBSTACLES) return endNet
        if (net > 0) return if (endNet <= 0) net else endNet
        net = endNet
        track.net = net
        return endNet
    }

    /** Fixes [track], but where more is to come for its last side, and starts the next part. */
    private fun fixPart(track: Line, latest: World) {
        val path = track.path
        val keepsAll = settings.fixesAllSegments || path.arcs.isNotEmpty()
        val lastSide = path.segment(if (!keepsAll && path.segmentCount > 1) path.segmentCount - 2 else path.segmentCount - 1)
        put(track, if (placesVia || keepsAll) path.segmentCount else maxOf(1, path.segmentCount - 1), latest)
        val next = if (placesVia || keepsAll || path.size <= 2) path.last() else path[path.size - 2]
        goOn(next, Direction.of(lastSide), track.via != null, latest)
    }

    private fun complete(track: Line, latest: World, end: RoutedItem?) {
        put(track, track.segmentCount, latest)
        if (settings.removesLoops) {
            latest.removeStubs(end, track.path.last())
            latest.removeStubs(routeItem, routeStart)
        }
        shove.lock(latest)
        isIdle = true
    }

    private fun isFixable(track: Line): Boolean {
        val isShoving = settings.mode == RouteMode.SHOVE
        val obstacle = (if (isShoving) shove.current else root).firstObstacle(track) ?: return true
        return isShoving && obstacle.item !is Solid
    }

    private fun fixLoneVia(track: Line, latest: World): Boolean {
        (latest.added.lastOrNull() as? RoutedSegment)?.let(latest::tidyNewLine)
        val via = track.via ?: return false
        latest.add(via.with(lineage = Lineage()))
        shove.lock(latest)
        isIdle = true
        isCorrect = true
        return true
    }

    /** Puts the first [count] sides of [track] and its via into [latest]. */
    private fun put(track: Line, count: Int, latest: World) {
        var lastPiece: LinkedItem? = null
        var lastArc = -1
        val path = track.path
        for (i in 0 until count) {
            val piece = if (path.isArcSegment(i)) {
                val arc = path.arcIndex(i)
                if (arc == lastArc) continue
                lastArc = arc
                RoutedArc(path.arcs[arc].withWidth(track.width), LayerRange.of(layer), net, track.source)
            } else {
                RoutedSegment(path.segment(i), track.width, LayerRange.of(layer), net, track.source)
            }
            lastPiece = if (latest.addUnlessThere(piece)) piece else null
        }
        track.via?.let { latest.add(it.with(net = net, lineage = Lineage())) }
        lastPiece?.let(latest::tidyNewLine)
    }

    /** Starts the next part of the route at [at]. */
    private fun goOn(at: Point, way: Direction?, hasVia: Boolean, latest: World) {
        firstDirection = way
        if (tail.segmentCount == 0) direction = way
        stages += Stage(stageStart, layer, placesVia, direction, current)
        stageStart = at
        start = at
        startItem = null
        placesVia = false
        isChained = !hasVia
        headStart = at
        direction = firstDirection
        clearRoute()
        current = latest
        last = latest.branch()
        shove.lock(latest)
        restartTrail(at, if (hasVia) null else way, if (hasVia) null else way)
    }

    /** Where the part starts that was begun last. */
    private var stageStart = Point.ZERO

    private fun clearRoute() {
        for (part in listOf(head, tail)) {
            part.path.clear()
            part.removeVia()
        }
    }

    private fun restartTrail(at: Point, way: Direction?, lastWay: Direction?) {
        trail.clear()
        trail.tolerance = head.width
        trail.add(at)
        trail.start(way, lastWay)
    }

    override fun undo(): Point? {
        val stage = stages.lastOrNull() ?: return null
        if (stages.size > 1) stages.removeLast()
        val was = if (head.path.isEmpty()) null else head.path.first()
        clearRoute()
        startItem = null
        headStart = stage.at
        stageStart = stage.at
        start = stage.at
        direction = stage.direction
        placesVia = stage.placesVia
        layer = stage.layer
        head.layers = LayerRange.of(layer)
        tail.layers = head.layers
        restartTrail(stage.at, firstDirection, direction)
        shove.rewindTo(stage.world)
        shove.unlock(stage.world)
        current = if (settings.mode == RouteMode.SHOVE) shove.current else stage.world
        last = current.branch()
        return was
    }

    override fun result(): World? {
        if (!hasFixed) return null
        // What is not fixed yet may have changed more than what is.
        if (settings.mode != RouteMode.SHOVE) return if (isIdle) last else current
        shove.rewindToLock()
        return shove.current
    }

    override fun switchLayer(layer: Int): Boolean {
        if (isIdle) {
            this.layer = layer
            return true
        }
        if (isChained || startItem?.leadsTo(layer) == false) return false
        this.layer = layer
        headStart = start
        direction = firstDirection
        trail.clear()
        clearRoute()
        head.layers = LayerRange.of(layer)
        tail.layers = head.layers
        move(end, null)
        return true
    }

    override fun flipPosture() {
        val track = trace()
        if (!trail.isFlipped && track.segmentCount > 0) trail.start(Direction.of(track.path.segment(0)), null)
        trail.flip()
    }

    override fun resize(sizes: RouteSizes) {
        this.sizes = sizes
        if (isIdle) return
        if (sizes.isTrackWidthChosen || (!hasFixed && startItem !is RoutedSegment)) {
            head.width = sizes.trackWidth
            tail.width = sizes.trackWidth
        }
        head.resizeVia(sizes.via.diameters.first(), sizes.via.drill)
    }

    // The route from one place of the pointer to the next.

    private fun viaAt(at: Point) = RoutedVia(at, sizes.via, net)

    /** Whether the route goes all the way to [to]. */
    private fun route(to: Point): Boolean {
        var isDone: Boolean
        var isBack = false
        do {
            val oldTail = tail.copy()
            val oldHead = head.copy()
            if (!isBack && settings.followsPointer) reduceTail(to)
            updateHeadStart()
            val parts = routeHead(to)
            isDone = parts != null
            if (parts == null) {
                tail = oldTail
                head = oldHead
                if (tail.path.isEmpty()) startTail()
                updateHeadStart()
            } else {
                updateHeadStart()
                head = parts.first
                tail = parts.second
            }
            isBack = isDone && shortenTail()
        } while (isBack)
        if (isDone && settings.followsPointer && !smoothJoint()) mergeHead()
        lastPointer = to
        val end = if (head.path.isNotEmpty()) head else tail
        return end.path.isNotEmpty() && end.path.last() == to
    }

    private fun startTail() {
        tail.path.add(headStart)
        tail.path.add(headStart, allowDuplicate = true)
    }

    /** Takes back as much of the tail as the head needs to go another way. Whether it does. */
    private fun shortenTail(): Boolean {
        if (cutSelfCrossing()) return true
        return pullBack().also { if (it) head.clear() }
    }

    private fun updateHeadStart() {
        headStart = if (tail.path.isEmpty()) start else tail.path.last()
    }

    private fun directionAt(path: Polyline, side: Int): Direction? =
        if (path.isOnArc(side)) Direction.of(path.arcs[path.arcIndex(side)]) else Direction.of(path.segment(side))

    private fun lastDirection(path: Polyline): Direction? = path.lastIndex.let {
        if (path.isArcSegment(it - 1)) Direction.of(path.arcs[path.arcIndex(it - 1)]) else Direction.of(path.segment(it - 1))
    }

    /** Lets the head start again from the first side of the tail from where the pointer can be reached the same way. */
    private fun reduceTail(to: Point) {
        val path = tail.path
        if (head.segmentCount < 1 || path.segmentCount < 2) return
        var found = -1
        for (i in path.segmentCount - 1 downTo 0) {
            val side = path.segment(i)
            val way = Direction.of(side)
            val shorter = cornerTrace(side.a, to, way?.isDiagonal == true)
            if (shorter.segmentCount < 1) continue
            if (current.firstObstacle(tail.like(shorter)) != null) break
            if (Direction.of(shorter.segment(0)) == way) found = i
        }
        if (found < 0) return
        direction = Direction.of(path.segment(found))
        path.remove(found + 1, path.lastIndex)
        head.path.clear()
    }

    /** Cuts the loop off where the head crosses the tail. */
    private fun cutSelfCrossing(): Boolean {
        if (tail.path.size < 2 || head.path.size < 2) return false
        if (tail.path.first() == head.path.first()) {
            direction = firstDirection
            tail.path.clear()
            return true
        }
        val crossing = tail.path.crossings(head.path).minByOrNull { it.ours } ?: return false
        if (crossing.at == head.path.first() || crossing.at == tail.path.last()) return false
        if (crossing.ours < 2) {
            direction = firstDirection
            tail.path.clear()
            head.path.clear()
        } else {
            direction = Direction.of(tail.path.segment(crossing.ours - 1))
            tail.path.remove(crossing.ours, tail.path.lastIndex)
        }
        return true
    }

    /** Drops the last side of the tail where the head turns back from it. */
    private fun pullBack(): Boolean {
        val path = tail.path
        if (head.path.size < 2 || path.isEmpty()) return false
        when {
            path.size == 1 -> path.clear()

            turnsBack() -> {
                direction = lastDirection(path)
                path.removeShape(path.lastIndex)
                if (path.segmentCount == 0) direction = firstDirection
            }

            else -> return false
        }
        return true
    }

    /** Whether the head starts at a right angle or a sharper one to the end of the tail. */
    private fun turnsBack(): Boolean {
        val corner = directionAt(tail.path, tail.path.size - 2)?.let { directionAt(head.path, 0)?.cornerWith(it) }
        return corner == Corner.RIGHT || corner == Corner.ACUTE
    }

    /** Makes the corners between the tail and the head simpler. */
    private fun smoothJoint(): Boolean {
        val whole = trace()
        if (trail.isFlipped || !Optimizer(current, Effort.FANOUT_CLEANUP).optimize(whole)) return smoothEndOfTail()
        if (whole.segmentCount < 1) return false
        head = whole
        direction = Direction.of(whole.path.segment(0))
        tail.path.clear()
        return true
    }

    private fun smoothEndOfTail(): Boolean {
        val path = tail.path
        if (path.shapeCount < LOOK_BACK) return false
        val from = maxOf(0, path.size - LOOK_BACK - 1)
        val joint = path.slice(from)
        if (head.path.isNotEmpty()) joint.add(head.path.slice(0, minOf(2, head.path.lastIndex)))
        val line = tail.like(joint)
        if (!Optimizer(current, Effort.MERGE_SEGMENTS).optimize(line)) return false
        head.path.clear()
        path.replace(from, path.lastIndex, line.path)
        path.simplify()
        direction = Direction.of(line.path.segment(line.path.segmentCount - 1))
        return true
    }

    /** Makes the head a part of the tail once it has enough corners, so that it starts again from the pointer. */
    private fun mergeHead() {
        head.path.simplify()
        tail.path.simplify()
        val path = head.path
        val hasTail = tail.path.shapeCount > 0
        if (path.shapeCount < LEAST_TO_MERGE || (hasTail && path.first() != tail.path.last())) return
        if ((0 until path.segmentCount - 1).any { isSharp(Direction.of(path.segment(it)), Direction.of(path.segment(it + 1))) }) return
        if (hasTail && isSharp(directionAt(path, 0), lastDirection(tail.path))) return
        tail.path.add(path)
        tail.path.simplify()
        direction = lastDirection(tail.path)
        path.clear()
    }

    private fun isSharp(a: Direction?, b: Direction?): Boolean {
        val corner = if (a == null || b == null) null else a.cornerWith(b)
        return corner == null || corner == Corner.ACUTE || corner == Corner.BACK
    }

    // The head.

    /** The new head to [to] and the new tail, or null where there is no way. */
    private fun routeHead(to: Point): Pair<Line, Line>? = when (settings.mode) {
        RouteMode.MARK_OBSTACLES -> headOverObstacles(to)
        RouteMode.WALK_AROUND -> headAround(to)
        RouteMode.SHOVE -> headShoving(to)
    }

    private fun headOverObstacles(to: Point): Pair<Line, Line> {
        lead(head, to, RouteMode.MARK_OBSTACLES)
        val obstacle = current.nearestObstacle(head)
        if (obstacle != null) {
            val clearance = rules.clearance(obstacle.item, head, isLenient = false)
            val hull = current.hullFor(obstacle.item, clearance, head.width, layer)
            // A pointer that is only just in the way means the place next to it.
            val nearest = if (settings.cornerMode.isSquare) hull.box.nearestPoint(to) else hull.nearestPoint(to)
            if ((nearest - to).length < head.width / 2) lead(head, nearest, RouteMode.MARK_OBSTACLES)
        }
        return head.copy() to tail.copy()
    }

    private fun headEffort(): Int {
        val isPlain = settings.cornerMode == CornerMode.MITERED_45 || settings.cornerMode == CornerMode.ROUNDED_45
        return (if (settings.effort == OptimizerEffort.LOW) 0 else Effort.MERGE_SEGMENTS) or
            (if (settings.usesSmartPads && isPlain && !trail.isFlipped) Effort.SMART_PADS else 0)
    }

    private fun headAround(to: Point): Pair<Line, Line>? {
        val (whole, isViaFree) = walk(to, Kinds.ANY, RouteMode.WALK_AROUND) ?: return null
        if (current.firstObstacle(whole) != null) return null
        val (newHead, newTail) = parted(whole)
        if (placesVia && isViaFree) newHead.appendVia(viaAt(newHead.path.last()))
        Optimizer(current, headEffort()).optimize(newHead)
        return newHead to newTail
    }

    private fun headShoving(to: Point): Pair<Line, Line>? {
        val (whole, isViaFree) = walk(to, Kinds.SOLID, RouteMode.SHOVE) ?: return null
        shove.keptWorld = endItem?.home
        if (placesVia && isViaFree) whole.appendVia(viaAt(whole.path.last()))
        shove.clearHeads()
        shove.add(whole)
        val isShoved = shove.run()
        current = shove.current
        if (!isShoved) return headAround(to)
        val shoved = (if (shove.isAnyChanged) shove.line(0) else null) ?: whole
        val (newHead, newTail) = parted(shoved)
        shoved.via?.let(newHead::appendVia)
        Optimizer(current, headEffort()).optimize(newHead)
        return newHead to newTail
    }

    /** [whole] parted into a head and a tail that goes on as far as the old one. */
    private fun parted(whole: Line): Pair<Line, Line> {
        val newHead = tail.like(Polyline())
        val newTail = tail.like(Polyline())
        val path = whole.path.copy()
        val old = tail.path
        if (path.size <= 1 || old.size <= 1) {
            newHead.path = path
            return newHead to newTail
        }
        if (path.isOnEdge(old.last())) path.splitAt(old.last())
        val changed = old.indices.firstOrNull { path.indexOf(old[it]) < 0 } ?: old.lastIndex
        val at = minOf(changed, path.lastIndex)
        if (at > 0) newTail.path = path.slice(0, at)
        newHead.path = path.slice(at)
        return newHead to newTail
    }

    /** The whole route to [to] around all of [kinds], perhaps with a via, and whether that can be there. */
    private fun walk(to: Point, kinds: Int, mode: RouteMode): Pair<Line, Boolean>? {
        val whole = head.copy().also { it.clearLinks() }
        val direct = head.copy()
        var target = to
        var isViaFree = true
        repeat(if (placesVia) 2 else 1) {
            direct.clear()
            isViaFree = lead(direct, target, mode)
            val path = walkOnce(direct, to, kinds) ?: return null
            whole.path = path
            target = path.last()
        }
        direct.via?.let { whole.appendVia(it.with(at = whole.path.last())) }
        return if (whole.via != null && !isViaFree) null else whole to isViaFree
    }

    private fun walkOnce(direct: Line, to: Point, kinds: Int): Polyline? {
        val track = tail.like(tail.path.copy().also { it.add(direct.path) })
        track.path.simplify()
        val length = track.path.length.toDouble()
        val walkaround = Walkaround(current, settings.walkaroundSteps)
        walkaround.kinds = kinds
        walkaround.clustersOwnNet = true
        val walks = walkaround.route(track, listOf(Walkaround.Way.COUNTER_CLOCKWISE, Walkaround.Way.CLOCKWISE))
        val ways = listOf(Walkaround.Way.CLOCKWISE, Walkaround.Way.COUNTER_CLOCKWISE).map { walks.getValue(it) }
        for (walk in ways) if (walk.state == Walkaround.State.DONE) shorten(walk.line, kinds)
        val (first, second) = ways.map { if (it.state == Walkaround.State.STUCK) Long.MAX_VALUE else it.line.path.length }
        val best = if (ways[1].state == Walkaround.State.DONE && second < first) {
            ways[1]
        } else {
            ways[0].takeIf { it.state == Walkaround.State.DONE }
        }
        if (best != null && minOf(first, second) < 2.0 * length * settings.mostWalkaroundHugging) return best.line.path
        // Too far around: as near to the pointer as the way goes.
        return ways.filter { it.state != Walkaround.State.STUCK }.mapNotNull {
            nearestEnd(
                it.line.path,
                to,
                length * settings.mostWalkaroundHugging,
            )
        }
            .asReversed().minByOrNull { (to - it.last()).length }
    }

    private fun shorten(line: Line, kinds: Int) {
        Optimizer(current, Effort.MERGE_SEGMENTS).optimize(line)
        val (newHead, newTail) = parted(line)
        Optimizer(current, Effort.MERGE_SEGMENTS, kinds).optimize(newHead)
        line.path = newTail.path.also { it.add(newHead.path) }
    }

    /** [path] up to where it is nearest to [pointer] within the first [most] of it, or the longest part of it that is free. */
    private fun nearestEnd(path: Polyline, pointer: Point, most: Double): Polyline? {
        if (path.isEmpty()) return null
        val places = ArrayList<Point>()
        var last = path.last()
        var length = 0L
        for (i in 0 until path.segmentCount) {
            val side = path.segment(i)
            places += side.a
            val near = side.nearestPoint(pointer)
            if (near != side.a && near != side.b) places += near
            length += side.length
            if (length > most) {
                last = side.b
                break
            }
        }
        places += last
        val nearest = places.minBy { (it - pointer).length }
        freePart(path, nearest, 0)?.let { return it }
        var longest: Polyline? = null
        for (place in places) longest = freePart(path, place, longest?.length ?: 0) ?: longest
        return longest
    }

    private fun freePart(path: Polyline, end: Point, least: Long): Polyline? {
        val whole = path.copy()
        val at = whole.splitAt(end)
        if (at < 0) return null
        val part = whole.slice(0, at)
        return if (part.length < least || current.firstObstacle(head.like(part)) != null) null else part
    }

    /** Lets [line] go the direct way to [to], with its via as near as there is room. Whether there is any. */
    private fun lead(line: Line, to: Point, mode: RouteMode): Boolean {
        val way = trail.direction(to)
        val corners = if (isStraight) CornerMode.MITERED_45 else settings.cornerMode
        if (trail.isFlipped) dropLoneTail()
        line.layers = LayerRange.of(layer)
        line.path = directWay(to, if (tail.path.isEmpty()) way else direction, corners)
        if (!placesVia) return true
        val via = viaAt(to).with(net = line.net)
        val place = clearPlace(via, to, mode) ?: return false
        if (mode != RouteMode.MARK_OBSTACLES) line.path = cornerTrace(headStart, place, way?.isDiagonal == true, corners)
        line.appendVia(via.with(at = place))
        return true
    }

    /** Where there is room for [via] that is to be at [to]; just there where obstacles are only marked. */
    private fun clearPlace(via: RoutedVia, to: Point, mode: RouteMode): Point? {
        if (mode == RouteMode.MARK_OBSTACLES) return to
        val kinds = if (mode == RouteMode.WALK_AROUND) Kinds.ANY else Kinds.SOLID
        return listOf(to - headStart, to - (lastPointer ?: headStart))
            .firstNotNullOfOrNull { current.clearPlace(via, it, kinds, settings.viaPushSteps) }
    }

    /** Drops a tail of one side where the head goes on the same way or is as short. */
    private fun dropLoneTail() {
        if (tail.segmentCount != 1 || head.segmentCount == 0) return
        val isSameWay = Direction.of(tail.path.segment(0)) == Direction.of(head.path.segment(0))
        if (!isSameWay && head.segmentCount != 1) return
        headStart = tail.path.first()
        tail.clear()
    }

    private fun directWay(to: Point, way: Direction?, corners: CornerMode): Polyline {
        val path = when {
            headStart == to -> Polyline()

            settings.isFreeAngle && settings.mode == RouteMode.MARK_OBSTACLES -> Polyline().also {
                it.add(headStart)
                it.add(to)
            }

            else -> cornerTrace(headStart, to, way?.isDiagonal == true, corners)
        }
        if (isStraight && path.segmentCount > 1) {
            val end = path.segment(0).lineProjection(path.last())
            path.remove(path.lastIndex)
            path.setPoint(1, end)
        }
        return path
    }

    private companion object {
        /** How many sides of the tail are looked at together with the head. */
        const val LOOK_BACK = 3
        const val LEAST_TO_MERGE = 3
    }
}
