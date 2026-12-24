package dittotrace.routing

import dittotrace.board.lengths.ledInto
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import kotlin.math.abs

/** Where a track can go on to, to get closer to being complete. */
class NextAnchor(val at: Point, val layers: LayerRange, val item: RoutedItem)

/** The thing of the net of [from] that is nearest to it and not joined to it by tracks, and which of its anchors that is. */
fun World.nearestUnjoined(
    from: Joint,
    kinds: Int = Kinds.ANY,
    /** Takes out of the second those that something else on the board, such as a zone, joins to one of the first. */
    leavesOutJoined: (List<RoutedItem>, List<RoutedItem>) -> List<RoutedItem> = { _, others -> others },
): Pair<RoutedItem, Int>? {
    val joined = LinkedHashSet<RoutedItem>()
    for (joint in jointsJoinedTo(from)) joined += joint.links
    val others = leavesOutJoined(joined.toList(), itemsOfNet(from.net).filter { it !in joined })
    var best: Pair<RoutedItem, Int>? = null
    var least = Int.MAX_VALUE
    for (item in others) {
        if (!item.isOf(kinds)) continue
        for (i in 0 until item.anchorCount) {
            val distance = (item.anchor(i) - from.at).length
            if (distance >= least) continue
            least = distance
            best = item to i
        }
    }
    return best
}

/** All joints that tracks lead to from [start], and that itself. */
internal fun World.jointsJoinedTo(start: Joint): Collection<Joint> {
    val found = LinkedHashSet<Joint>()
    val pending = ArrayDeque<Joint>()
    found += start
    pending += start
    while (pending.isNotEmpty()) {
        val current = pending.removeFirst()
        for (item in current.links) {
            if (!item.isOf(Kinds.TRACK)) continue
            for (end in 0..1) {
                val next = joint(item.anchor(end), item) ?: continue
                if (found.add(next)) pending += next
            }
        }
    }
    return found
}

/** Where [track], which is not in this world yet, can go on to from its end. */
fun World.nextAnchor(
    track: Line,
    leavesOutJoined: (List<RoutedItem>, List<RoutedItem>) -> List<RoutedItem> = { _, others -> others },
): NextAnchor? {
    if (track.path.isEmpty() || track.net <= 0) return null
    val trial = branch()
    trial.add(track.copy().also { it.clearLinks() })
    val joint = trial.joint(track.path.last(), track) ?: return null
    if (joint.links.size >= (if (track.via == null) 2 else 3)) {
        joint.links.find { it.home !== trial }?.let { return NextAnchor(joint.at, joint.layers, it) }
    }
    val (item, anchor) = trial.nearestUnjoined(joint, leavesOutJoined = leavesOutJoined) ?: return null
    return NextAnchor(item.anchor(anchor), item.layers, item)
}

/** A way that a signal takes from [start] to [end], pads or null where it does not get to one. The lines are cut to the length they count. */
class TunedPath(val items: List<RoutedItem>, val start: Solid?, val end: Solid?)

/** The longest way both ways from [start], through vias and pads. */
fun World.tunedPath(start: LinkedItem): TunedPath {
    val piece = if (start is RoutedVia) trackAt(start) else start
    if (piece == null) return TunedPath(emptyList(), null, null)
    val line = lineOf(piece, followsLocked = true)
    val before = walk(line.path.first(), line.links)
    val after = walk(line.path.last(), line.links)
    val items = before.items.asReversed() + line + after.items
    val first = before.pad?.takeIf { it.parent is PadItem }
    val last = after.pad?.takeIf { it.parent is PadItem }
    if (first == null && last == null) return TunedPath(items, null, null)
    straightenInPads(items, listOf(first, last))
    for ((i, item) in items.withIndex()) {
        val via = (item.parent as? ViaItem)?.item ?: continue
        for (next in listOfNotNull(items.getOrNull(i - 1) as? Line, items.getOrNull(i + 1) as? Line)) {
            next.path = next.path.ledInto(via, rules.boardLayer(next.layers.start))
        }
    }
    return TunedPath(items, first, last)
}

private fun World.trackAt(via: RoutedVia): LinkedItem? {
    val joint = joint(via.at, via)
    val track = if (joint?.isPassedThroughVia == true) joint.links.find { it.isOf(Kinds.TRACK) } else null
    return track as LinkedItem? ?: linesFrom(via) { false }.firstOrNull()?.links?.find { it.isOf(Kinds.TRACK) }
}

/** Makes lines go straight to the middle of the pads they end in, those of [ends] first. */
private fun World.straightenInPads(items: List<RoutedItem>, ends: List<Solid?>) {
    val lines = items.filterIsInstance<Line>()
    val seen = LinkedHashSet<PadItem>()
    fun straighten(pad: PadItem) {
        if (!seen.add(pad)) return
        for (line in lines) line.path = line.path.ledInto(pad.placed, rules.boardLayer(line.layers.start))
    }
    for (end in ends) (end?.parent as? PadItem)?.let(::straighten)
    for (line in lines) {
        for (p in listOf(line.path.first(), line.path.last())) {
            val pad = at(p).find { it is Solid && it.net == line.net }?.parent as? PadItem
            if (pad != null) straighten(pad)
        }
    }
}

/** The lines of the net of [via] that end on it, though perhaps not in its middle. */
private fun World.linesFrom(via: RoutedVia, isKnown: (RoutedItem) -> Boolean): List<Line> {
    val search = ObstacleSearch(Kinds.TRACK, ignoresOwnNet = false, clearance = { _, _ -> 0 }, overridesExempt = true)
    val lines = ArrayList<Line>()
    val seen = HashSet<RoutedItem>()
    for (obstacle in findObstacles(via, search)) {
        val piece = obstacle.item as? LinkedItem ?: continue
        if (piece.net != via.net || piece in seen || isKnown(piece)) continue
        val ring = via.shape(piece.layers.start)
        if (!ring.collides(piece.anchor(0)) && !ring.collides(piece.anchor(1))) continue
        val line = lineOf(piece, followsLocked = true)
        seen += line.links
        lines += line
    }
    return lines
}

private class PadWalk(val items: List<RoutedItem>, val pad: Solid?)

/** A step of a way that is looked for: what it adds to that of [before]. */
private class WayStep(val before: WayStep?, val at: Point, val added: List<RoutedItem>, val length: Long, seen: Collection<RoutedItem>) {
    private val seen = HashSet(seen)

    fun see(item: RoutedItem) {
        seen += item
    }

    operator fun contains(item: RoutedItem): Boolean = generateSequence(this) { it.before }.any { item in it.seen }

    fun items(): List<RoutedItem> = generateSequence(this) { it.before }.toList().asReversed().flatMap { it.added }
}

/** The longest way on from [start] that does not go through [seen]. */
private fun World.walk(start: Point, seen: List<LinkedItem>): PadWalk {
    var best = PadWalk(emptyList(), null)
    var longest = -1L
    val pending = ArrayList<WayStep>()
    pending += WayStep(null, start, emptyList(), 0, seen)
    fun offer(step: WayStep, pad: Solid?, last: RoutedItem? = null) {
        if (step.length <= longest) return
        longest = step.length
        best = PadWalk(step.items() + listOfNotNull(last), pad)
    }

    fun goOn(step: WayStep, line: Line, through: RoutedVia?) {
        val first = line.path.first()
        val last = line.path.last()
        val isForward = (first - step.at).squaredLength <= (last - step.at).squaredLength
        val via = (through?.parent as? ViaItem)?.item
        val counted = (if (via == null) line.path else line.path.ledInto(via, rules.boardLayer(line.layers.start))).length
        pending += WayStep(step, if (isForward) last else first, listOfNotNull(through, line), step.length + counted, line.links)
    }

    var steps = 0
    while (pending.isNotEmpty() && steps++ < MOST_STEPS) {
        val step = pending.removeLast()
        val here = at(step.at).filter { it.net == seen[0].net && it !in step }
        val pad = here.firstNotNullOfOrNull { it as? Solid }
        val via = here.find { it is RoutedVia && !it.isVirtual } as RoutedVia?
        if (pad != null) {
            offer(step, pad)
            step.see(pad)
            for (item in here) if (item.isOf(Kinds.TRACK)) goOn(step, lineOf(item as LinkedItem, followsLocked = true), null)
        } else if (via != null) {
            step.see(via)
            val lines = linesFrom(via) { it in step }
            for (line in lines) goOn(step, line, via)
            if (lines.isEmpty()) offer(step, null, via)
        } else {
            offer(step, null)
        }
    }
    return best
}

/** The pair that [start] is a piece of, where the other track runs next to it. */
fun World.pairOf(start: RoutedItem): DiffPair? {
    val other = rules.coupledNet(start.net)
    if (other == null || start !is LinkedItem || !start.isOf(Kinds.TRACK)) return null
    val line = lineOf(start, allowsWidthChange = false)
    val candidates = itemsOfNet(other, Kinds.TRACK).filter { it.layers == start.layers }
    val target = start.shape(-1)?.center ?: return null
    val search = PartnerSearch(candidates, target)
    search.offer(start)
    if (search.partner == null) {
        val neighbours = LinkedHashSet<RoutedItem>()
        for (end in 0..1) joint(start.anchor(end), start)?.links?.filterTo(neighbours) { it !== start }
        for (neighbour in neighbours) search.offer(neighbour)
    }
    val own = search.own ?: return null
    val partner = search.partner ?: return null
    val otherLine = lineOf(partner, allowsWidthChange = false)
    val isNegative = rules.polarity(start.net) < 0
    val gap = when {
        own is RoutedSegment -> own.segment.let { abs((it.b - it.a).cross(it.b - partner.anchor(1)) / it.length).toInt() }
        own is RoutedArc && partner is RoutedArc -> abs(own.arc.radius - partner.arc.radius).toInt()
        else -> return null
    }
    val form = PairForm(line.width, gap - line.width)
    return DiffPair(if (isNegative) otherLine else line, if (isNegative) line else otherLine, form)
}

/** Looks for the track piece next to another that is closest to it and then to [target]. */
private class PartnerSearch(private val candidates: List<RoutedItem>, private val target: Point) {
    var own: LinkedItem? = null
        private set
    var partner: LinkedItem? = null
        private set
    private var leastGap = Long.MAX_VALUE
    private var leastToTarget = Long.MAX_VALUE

    fun offer(item: RoutedItem) {
        for (candidate in candidates) {
            val gap = squaredGap(item, candidate) ?: continue
            if (gap > leastGap) continue
            val toTarget = candidate.shape(-1)!!.squaredDistanceTo(target)
            if (toTarget >= leastToTarget) continue
            leastToTarget = toTarget
            leastGap = gap
            own = item as LinkedItem
            partner = candidate as LinkedItem
        }
    }

    private fun squaredGap(item: RoutedItem, candidate: RoutedItem): Long? {
        if (item is RoutedSegment && candidate is RoutedSegment && item.width == candidate.width) {
            val isBeside = item.segment.isNearlyParallelTo(candidate.segment, DiffPair.PARALLEL_SLACK) &&
                item.segment.commonWith(candidate.segment) != null
            return if (isBeside) candidate.segment.squaredDistanceTo(item.segment) else null
        }
        if (item is RoutedArc && candidate is RoutedArc && item.width == candidate.width) {
            val slack = DiffPair.PARALLEL_SLACK.toLong()
            if ((candidate.arc.center - item.arc.center).squaredLength > slack * slack) return null
            val gap = (item.arc.radius - candidate.arc.radius).toLong()
            return gap * gap
        }
        return null
    }
}

private const val MOST_STEPS = 10_000
