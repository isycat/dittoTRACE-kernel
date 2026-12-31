package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.distanceTo
import dittotrace.work.StopSign
import kotlin.math.abs
import kotlin.math.max

/**
 * Moves tracks and vias of [world] away from the edge of the board, from holes, pads and each other, where there is room for that. What
 * joins what stays as it is, and no more vias are needed. Only things for which [isMovable] says so are moved.
 */
class ComfortPass(
    private val world: World,
    private val isMovable: (PlacedItem) -> Boolean,
    /** Nothing is moved out of this, unless it is null. */
    private val area: Box? = null,
    private val stop: StopSign = StopSign.NEVER,
    /** Whether tracks that go the same way stay right beside each other, instead of as far apart as there is room for. */
    private val keepsBundles: Boolean = false,
) {
    /** A place where tracks end: at a via, at a pad, or at each other. */
    internal class Node(var at: Point, val net: Int, var via: RoutedVia?, val canMove: Boolean) {
        val traces = ArrayList<Trace>()
        var isSettled = !canMove

        /** The pad that tracks end in here, where they may end somewhere else in it. */
        var pad: Solid? = null
    }

    /** A track from one node to another. */
    internal class Trace(val line: Line, var points: List<Point>, val ends: List<Node>) {
        var items: List<RoutedSegment> = emptyList()
            set(value) {
                field = value
                box = value.fold(Box.EMPTY) { box, item -> box.merged(item.shape(0).box) }
            }
        var box: Box = Box.EMPTY
            private set

        /** Which of its pieces are joined to others of the net on their way, so they have to stay. */
        var pinned: Set<Segment> = emptySet()
        var isSettled = false
    }

    internal val comfort = Comfort(world, keepsBundles)
    private val nodes = LinkedHashMap<Pair<Point, Joint>, Node>()
    private val traces = ArrayList<Trace>()

    /** Whether anything was moved. */
    var hasMoved = false
        private set

    fun run() {
        collect()
        do {
            moveEachAlone()
            val isAny = keepsBundles && BundleMoves(world, this, traces, nodes.values, stop).run()
            hasMoved = hasMoved || isAny
        } while (isAny && ++sweeps < MOST_ROUNDS)
    }

    private var sweeps = 0

    private fun moveEachAlone() = repeat(MOST_ROUNDS) {
        var isAny = false
        for (trace in traces) {
            if (stop.isUp()) return
            if (!trace.isSettled) isAny = ease(trace) || isAny
        }
        for (node in nodes.values) {
            if (stop.isUp()) return
            isAny = centred(node) || isAny
            if (!node.isSettled) isAny = ease(node) || isAny
        }
        hasMoved = hasMoved || isAny
        if (!isAny) return
    }

    // Finding what there is.

    private fun RoutedItem.isMine(): Boolean = (this is RoutedSegment || this is RoutedVia) && !isLocked && parent?.let(isMovable) == true

    private fun collect() {
        val taken = HashSet<RoutedItem>()
        val pieces = world.all.filter { it is RoutedSegment && it.isMine() }
        for (piece in pieces) {
            if (piece !is RoutedSegment || !taken.add(piece)) continue
            val items = ArrayDeque(listOf(piece))
            val points = ArrayDeque(listOf(piece.segment.a, piece.segment.b))
            follow(piece, points.last(), taken) { item, at ->
                items.addLast(item)
                points.addLast(at)
            }
            if (points.first() != points.last()) {
                follow(piece, points.first(), taken) { item, at ->
                    items.addFirst(item)
                    points.addFirst(at)
                }
            }
            val line = Line(Polyline(), piece.width, piece.layers, piece.net)
            val ends = listOf(nodeAt(points.first(), piece), nodeAt(points.last(), piece))
            val trace = Trace(line, points.toList(), ends)
            trace.items = items.toList()
            trace.pinned = items.filter { isPinned(it, trace) }.mapTo(HashSet()) { it.segment }
            for (end in ends.toSet()) end.traces += trace
            traces += trace
        }
    }

    /** Goes on from [first] past [from] as long as there is one piece like it, and calls [action] with each and its other end. */
    private inline fun follow(first: RoutedSegment, from: Point, taken: HashSet<RoutedItem>, action: (RoutedSegment, Point) -> Unit) {
        var piece = first
        var at = from
        while (true) {
            val next = world.joint(at, piece)?.links?.singleOrNull { it !== piece } as? RoutedSegment ?: return
            if (next.width != piece.width || !next.isMine() || !taken.add(next)) return
            at = if (next.segment.a == at) next.segment.b else next.segment.a
            piece = next
            action(piece, at)
        }
    }

    private fun nodeAt(at: Point, piece: RoutedSegment): Node {
        val joint = checkNotNull(world.joint(at, piece))
        return nodes.getOrPut(at to joint) {
            val links = joint.links.filter { !it.isVirtual }
            val vias = links.filterIsInstance<RoutedVia>()
            val canMove = links.size > 1 && vias.size <= 1 && links.all { it.isMine() } && !isOnOthers(at, piece, links)
            Node(at, piece.net, vias.singleOrNull(), canMove).also { node ->
                if (vias.isEmpty() && links.all { it is Solid || it.isMine() }) node.pad = padsAt(at, piece).singleOrNull()
            }
        }
    }

    /** Whether something else of the net is at [at] than the [links] that end there. */
    private fun isOnOthers(at: Point, piece: RoutedSegment, links: List<RoutedItem>): Boolean {
        val probe = links.firstOrNull { it is RoutedVia } ?: RoutedSegment(Segment(at, at), piece.width, piece.layers, piece.net)
        return touching(probe).any { it !in links }
    }

    /** The pads of the net of [piece] that a track like it reaches at [at]. */
    private fun padsAt(at: Point, piece: RoutedSegment): List<Solid> =
        touching(RoutedSegment(Segment(at, at), piece.width, piece.layers, piece.net)).filterIsInstance<Solid>()
            .filter { it.isRoutable && it.shape(piece.layers.start)?.distanceTo(at) == 0 }

    /** What of its own net [probe] touches. */
    private fun touching(probe: RoutedItem): List<RoutedItem> {
        val found = ArrayList<RoutedItem>()
        for (layer in probe.layers.start..probe.layers.end) {
            val shape = probe.shape(layer) ?: continue
            world.near(world.boxOf(probe), LayerRange.of(layer)) { item ->
                val isOther = item !== probe && !item.isVirtual && item.net == probe.net && item !in found
                if (isOther && item.shape(layer)?.let { it.clearanceTo(shape) == 0 } == true) found += item
                true
            }
        }
        return found
    }

    /** Whether something is joined to [piece] on its way that does not end where the [trace] does. */
    private fun isPinned(piece: RoutedSegment, trace: Trace): Boolean {
        val known = trace.items.toHashSet<RoutedItem>()
        for (end in trace.ends) {
            world.joint(end.at, piece)?.links?.let(known::addAll)
            // A pad that it ends in is joined there, wherever else it goes over it.
            known += padsAt(end.at, piece)
        }
        return touching(piece).any { it !in known }
    }

    // Moving tracks.

    /** A stretch of a track to be replaced: the points from [from] to [to] by [points], for so much [gain]. */
    private class Offer(val from: Int, val to: Int, val points: List<Point>, val gain: Double)

    /** Moves pieces of [trace] as long as that makes it better, and says whether any was moved. */
    private fun ease(trace: Trace): Boolean {
        var isAny = false
        repeat(MOST_SWEEPS) {
            var isBetter = false
            var i = 0
            while (i < trace.points.lastIndex) {
                val offers = ArrayList<Offer>()
                offersFor(trace, i, offers)
                cutsFrom(trace, i, offers)
                val best = offers.sortedByDescending { it.gain }.take(MOST_TRIES).firstOrNull { isFree(trace, it) }
                if (best != null) {
                    replace(trace, trace.points.subList(0, best.from) + best.points + trace.points.subList(best.to + 1, trace.points.size))
                    isBetter = true
                }
                i++
            }
            isAny = isAny || isBetter
            if (!isBetter) {
                trace.isSettled = true
                return isAny
            }
        }
        return isAny
    }

    private fun isFree(trace: Trace, offer: Offer): Boolean =
        offer.points.zipWithNext().all { (a, b) -> Segment(a, b) in trace.pinned || isFree(Segment(a, b), trace.line) }

    private fun isFree(segment: Segment, line: Line): Boolean =
        isInside(segment.a) && isInside(segment.b) && world.firstObstacle(RoutedSegment(segment, line.width, line.layers, line.net)) == null

    internal fun isInside(at: Point): Boolean = area?.contains(at) != false

    /** What moving the piece after the point [i] aside, or a part of it, would gain. */
    private fun offersFor(trace: Trace, i: Int, offers: MutableList<Offer>) {
        val points = trace.points
        val piece = Segment(points[i], points[i + 1])
        val way = directionOf(piece.a, piece.b) ?: return
        if (piece in trace.pinned) return
        val tight = comfort.tightParts(piece, trace.line)
        val length = stepsOf(piece.a, piece.b)
        val aside = way.perpendicular
        val scale = if (aside.x == 0 || aside.y == 0) 1.0 else DIAGONAL
        val parts = (listOf(0.0..1.0) + tight).distinct()
        for (side in listOf(1, -1)) {
            for (step in if (tight.isEmpty()) emptyList() else STEPS) {
                val by = (step * scale).toInt()
                parts.mapNotNullTo(offers) { part ->
                    val from = (part.start * length).toInt().let { if (it <= 2 * by) 0 else it - by }
                    val to = (part.endInclusive * length).toInt().let { if (it >= length - 2 * by) length else it + by }
                    offer(trace, i, Shift(way, aside * side, by, from, to, length))
                }
            }
            // As far as it takes for a piece beside it to vanish.
            vanishing(trace, i, aside * side).mapNotNullTo(offers) { offer(trace, i, Shift(way, aside * side, it, 0, length, length)) }
        }
    }

    /** Ways straight from the point [i] to one of those that follow, with one bend at most. */
    private fun cutsFrom(trace: Trace, i: Int, offers: MutableList<Offer>) {
        val points = trace.points
        for (j in i + 2..minOf(i + LONGEST_CUT, points.lastIndex)) {
            if (Segment(points[j - 1], points[j]) in trace.pinned || Segment(points[j - 2], points[j - 1]) in trace.pinned) return
            for (startsDiagonal in listOf(true, false)) {
                val way = cornerTrace(points[i], points[j], startsDiagonal, CornerMode.MITERED_45)
                offer(trace, i, j, tidied(List(way.size) { way[it] }))?.let(offers::add)
            }
        }
    }

    /** Moves the part between [from] and [to] of a piece along [way] so many steps as [by] to the side of [aside]. */
    internal class Shift(val way: Point, val aside: Point, val by: Int, val from: Int, val to: Int, val length: Int)

    /** How far the piece after [i] has to go to the side [aside] for the one before it or after it to be of no length. */
    internal fun vanishing(trace: Trace, i: Int, aside: Point, most: Int = STEPS.last()): List<Int> = buildList {
        val points = trace.points
        val square = aside.dot(aside).toInt()
        fun add(corner: Point, other: Point) {
            val way = directionOf(corner, other) ?: return
            val slope = way.dot(aside).toInt()
            if (slope > 0) (stepsOf(corner, other).toLong() * slope / square).toInt().let { if (it <= most) add(it) }
        }
        if (i > 0) add(points[i], points[i - 1])
        if (i + 2 < points.size) add(points[i + 1], points[i + 2])
    }

    private fun offer(trace: Trace, i: Int, shift: Shift): Offer? =
        shifted(trace, i, shift)?.let { (from, to, news) -> offer(trace, from, to, news) }

    /** The points from the first number to the second one of [trace], and what they are when the piece after the point [i] has made the [shift]. */
    internal fun shifted(trace: Trace, i: Int, shift: Shift): Triple<Int, Int, List<Point>>? {
        val points = trace.points
        val a = points[i]
        val b = points[i + 1]
        val head = if (shift.from == 0) joined(trace, a, points.getOrNull(i - 1), shift) else null
        val tail = if (shift.to == shift.length) joined(trace, b, points.getOrNull(i + 2), shift) else null
        val off = shift.aside * shift.by
        val jog = shift.way * shift.by
        val start = if (head != null) listOf(head) else (a + shift.way * shift.from).let { listOf(a, it, it + jog + off) }
        val end = if (tail != null) listOf(tail) else (a + shift.way * shift.to).let { listOf(it - jog + off, it, b) }
        val along = end.first() - start.last()
        // It has to go the same way still, or there is nothing left of it.
        if (along.dot(shift.way) < 0) return null
        val from = if (head != null) i - 1 else i
        val to = if (tail != null) i + 2 else i + 1
        val before = if (head != null) listOf(points[from]) else emptyList()
        val after = if (tail != null) listOf(points[to]) else emptyList()
        return Triple(from, to, tidied(before + start + end + after))
    }

    /** Where the piece that is moved by [shift] meets the one from its [corner] to [other], if it still does. */
    private fun joined(trace: Trace, corner: Point, other: Point?, shift: Shift): Point? {
        if (other == null || Segment(corner, other) in trace.pinned || Segment(other, corner) in trace.pinned) return null
        val way = directionOf(corner, other) ?: return null
        val slope = way.dot(shift.aside).toInt()
        if (slope == 0) return null
        val steps = shift.by.toLong() * shift.aside.dot(shift.aside) / slope
        return if (steps > stepsOf(corner, other)) null else corner + way * steps.toInt()
    }

    private fun offer(trace: Trace, from: Int, to: Int, news: List<Point>): Offer? {
        val points = trace.points
        val before = priceOf(trace, points.subList(from, to + 1), points.getOrNull(from - 1), points.getOrNull(to + 1))
        val after = priceOf(trace, news, points.getOrNull(from - 1), points.getOrNull(to + 1), before)
        return if (before - after > LEAST_GAIN) Offer(from, to, news, before - after) else null
    }

    /** What the way over [points] costs, with the corners to what is [ahead] of it and [behind] it; more than [most] is not looked at. */
    internal fun priceOf(trace: Trace, points: List<Point>, ahead: Point?, behind: Point?, most: Double = Comfort.NEVER): Double {
        var price = 0.0
        val all = listOfNotNull(ahead) + points + listOfNotNull(behind)
        for (i in 1 until all.lastIndex) price += Comfort.priceOfCorner(all[i - 1], all[i], all[i + 1])
        for (i in 1 until points.size) price += points[i - 1].distanceTo(points[i])
        for (i in 1 until points.size) {
            if (price > most) return Comfort.NEVER
            val piece = Segment(points[i - 1], points[i])
            val length = points[i - 1].distanceTo(points[i])
            val isNow = most == Comfort.NEVER
            val whole = if (isNow) priceNow(piece, trace.line) else comfort.priceOf(piece, trace.line, most - price + length)
            // What is near by leave of the rules now may stay so, which the exact look at it later tells.
            if (whole == Comfort.NEVER) return if (isNow) price + length else Comfort.NEVER
            price += whole - length
        }
        return price
    }

    /** What pieces cost, as long as nothing is moved. */
    internal val known = HashMap<Pair<Segment, Line>, Double>()

    private fun priceNow(piece: Segment, line: Line): Double = known.getOrPut(piece to line) { comfort.priceOf(piece, line) }

    /** Puts [trace] on its new way, and has all near it looked at again. */
    private fun replace(trace: Trace, points: List<Point>) {
        val news = tidied(points)
        val before = trace.box
        val old = trace.items.associateByTo(HashMap()) { it.segment }
        val items = news.zipWithNext { a, b ->
            old.remove(Segment(a, b)) ?: old.remove(Segment(b, a))
                ?: RoutedSegment(Segment(a, b), trace.line.width, trace.line.layers, trace.line.net).also(world::add)
        }
        old.values.forEach(world::remove)
        trace.points = news
        trace.items = items
        unsettle(trace.box.merged(before).inflated(FARTHEST))
        known.clear()
    }

    internal fun unsettle(box: Box) {
        for (trace in traces) if (trace.box.intersects(box) && trace.items.any { it.shape(0).box.intersects(box) }) trace.isSettled = false
        for (node in nodes.values) if (node.canMove && node.at in box) node.isSettled = false
    }

    // Moving vias and forks.

    private fun ease(node: Node): Boolean {
        var isAny = false
        var left = MOST_MOVES
        while (left-- > 0 && moved(node)) isAny = true
        node.isSettled = true
        return isAny
    }

    /** Has the tracks that end at [node], which is somewhere in a pad, end in the middle of it, if that is any better. */
    private fun centred(node: Node): Boolean {
        val middle = node.pad?.shape(node.traces.first().line.layers.start)?.box?.center ?: return false
        val isOdd = node.traces.any { it.ends[0] === it.ends[1] || it.pinned.isNotEmpty() }
        if (node.at == middle || isOdd) return false
        val now = node.traces.sumOf { priceOf(it, it.points, null, null) } + OFF_MIDDLE + node.at.distanceTo(middle)
        val place = placeAt(node, middle, now) ?: return false
        put(node, place)
        return true
    }

    private fun moved(node: Node): Boolean {
        val loops = node.traces.any { it.ends[0] === it.ends[1] || it.pinned.isNotEmpty() }
        val best = (if (loops) null else placeFor(node)) ?: return false
        val via = node.via
        val new = best.via
        if (via != null && new != null) {
            world.remove(via)
            world.add(new)
            node.via = new
            unsettle(world.boxOf(new).merged(world.boxOf(via)).inflated(FARTHEST))
        }
        put(node, best)
        return true
    }

    private fun put(node: Node, place: Place) {
        node.at = place.at
        node.traces.forEachIndexed { i, trace -> replace(trace, place.ways[i]) }
    }

    /** A place for a node, with its [via] there and the [ways] of its tracks. */
    private class Place(val at: Point, val via: RoutedVia?, val ways: List<List<Point>>, val price: Double)

    /** The best place near [node] for it, if there is a better one. */
    private fun placeFor(node: Node): Place? {
        val ofVia = node.via?.let(comfort::priceOf)?.takeIf { it != Comfort.NEVER } ?: 0.0
        val before = node.traces.sumOf { priceOf(it, it.points, null, null) } + ofVia
        val bare = node.traces.sumOf { trace -> trace.points.zipWithNext { a, b -> a.distanceTo(b) }.sum() }
        if (before - bare < WORTH) return null
        var best: Place? = null
        for (way in WAYS) {
            for (step in STEPS) {
                val at = node.at + way * (if (way.x == 0 || way.y == 0) step else (step * DIAGONAL).toInt())
                best = placeAt(node, at, best?.price ?: (before - LEAST_GAIN)) ?: best
            }
        }
        return best
    }

    /** What it would be like with [node] at [at], if that is possible and costs less than [most]. */
    private fun placeAt(node: Node, at: Point, most: Double): Place? {
        val via = node.via?.with(at = at, parent = null)
        var price = via?.let(comfort::priceOf) ?: 0.0
        val ways = ArrayList<List<Point>>()
        for (trace in node.traces) {
            val (points, cost) = (if (price < most) wayTo(trace, node, at) else null) ?: return null
            price += cost
            ways += points
        }
        return if (price < most && isFree(node, via, ways)) Place(at, via, ways, price) else null
    }

    /** The cheapest way of [trace] when its end at [node] is at [at], from its first point to its last one, and what it costs. */
    internal fun wayTo(trace: Trace, node: Node, at: Point): Pair<List<Point>, Double>? {
        val isFirst = trace.ends[0] === node
        val points = if (isFirst) trace.points else trace.points.asReversed()
        val ways = ArrayList<List<Point>>()
        for (next in 1..minOf(LOOK_AHEAD, points.lastIndex)) {
            for (startsDiagonal in listOf(true, false)) {
                val lead = cornerTrace(at, points[next], startsDiagonal, CornerMode.MITERED_45)
                ways += tidied(List(lead.size) { lead[it] } + points.subList(next + 1, points.size))
            }
        }
        slid(points, at)?.let { ways += it }
        return ways.filter { it.size > 1 }.map { it to priceOf(trace, it, null, null) }.minByOrNull { it.second }
            ?.let { (way, price) -> (if (isFirst) way else way.asReversed()) to price }
    }

    /** [points] with the first piece moved to go through [at] and as long as it takes to meet the next one. */
    private fun slid(points: List<Point>, at: Point): List<Point>? {
        if (points.size <= 2) return null
        val way = directionOf(points[0], points[1]) ?: return null
        val next = directionOf(points[1], points[2]) ?: return null
        val slope = way.cross(next)
        if (slope == 0L) return null
        val steps = way.cross(at - points[1]) / slope
        val corner = points[1] + next * steps.toInt()
        val isGood = steps <= stepsOf(points[1], points[2]) && (corner - at).let { it.cross(way) == 0L && it.dot(way) >= 0 }
        return if (isGood) tidied(listOf(at, corner) + points.subList(2, points.size)) else null
    }

    private fun isFree(node: Node, via: RoutedVia?, ways: List<List<Point>>): Boolean {
        val old = node.via
        if (via != null) {
            val search = ObstacleSearch(limit = 1, filter = { item, _ -> item !== old && (item as? Hole)?.owner !== old })
            if (world.firstObstacle(via, search) != null || isNearOwnPad(via, checkNotNull(old))) return false
        }
        return node.traces.indices.all { i ->
            val trace = node.traces[i]
            val known = trace.items.mapTo(HashSet()) { it.segment }
            ways[i].zipWithNext().all { (a, b) -> Segment(a, b) in known || Segment(b, a) in known || isFree(Segment(a, b), trace.line) }
        }
    }

    /** Whether [via] would come nearer to a pad of its own net than [old] is, so near that it takes the solder from it. */
    internal fun isNearOwnPad(via: RoutedVia, old: RoutedVia): Boolean {
        val gap = world.ownPadGap(via, PAD_TO_VIA)
        return gap < PAD_TO_VIA && gap <= world.ownPadGap(old, PAD_TO_VIA)
    }

    internal companion object {
        const val DIAGONAL = 0.7071

        /** How far things are moved at a time, in nanometres. */
        val STEPS = listOf(50_000, 100_000, 200_000, 350_000, 500_000, 700_000, 1_000_000)
        val WAYS = listOf(Point(0, -1), Point(1, -1), Point(1, 0), Point(1, 1), Point(0, 1), Point(-1, 1), Point(-1, 0), Point(-1, -1))

        /** How far from what was moved others may find that they are better elsewhere now. */
        const val FARTHEST = 1_500_000
        const val LEAST_GAIN = 50_000.0
        const val WORTH = 100_000.0
        const val MOST_ROUNDS = 6
        const val MOST_MOVES = 12
        const val MOST_SWEEPS = 4
        const val MOST_TRIES = 6
        const val LOOK_AHEAD = 3
        const val LONGEST_CUT = 8

        /** How much longer tracks may be to end in the middle of a pad. */
        const val OFF_MIDDLE = 2_000_000.0
        const val PAD_TO_VIA = 50_000

        /** One step from [a] to [b], where that is a whole number of eighths of a turn from straight up. */
        fun directionOf(a: Point, b: Point): Point? {
            val x = b.x - a.x
            val y = b.y - a.y
            val isEven = (x == 0) != (y == 0) || (x != 0 && abs(x) == abs(y))
            return if (isEven) Point(x.compareTo(0), y.compareTo(0)) else null
        }

        fun stepsOf(a: Point, b: Point): Int = max(abs(b.x - a.x), abs(b.y - a.y))

        /** [points] without those that are twice there or in the middle of a straight piece. */
        fun tidied(points: List<Point>): List<Point> {
            val all = ArrayList<Point>()
            for (at in points) {
                if (all.lastOrNull() == at) continue
                if (all.size > 1) {
                    val before = all.last() - all[all.size - 2]
                    val after = at - all.last()
                    if (before.cross(after) == 0L && before.dot(after) > 0) all.removeLast()
                }
                all += at
            }
            return all
        }
    }
}
