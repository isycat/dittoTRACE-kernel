package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.last
import dittotrace.geometry.resized
import dittotrace.geometry.simplifyOnce

/** What the shover may do with a line that is put in by [Shove.add]. */
data class HeadPolicy(
    /** Whether the ends of the line stay where they are. */
    val locksEnds: Boolean = true,
    /** Whether the line is dragged by its start, so that others leave the way of its end first. */
    val isReversed: Boolean = false,
)

/** What a line or via of the world was at the start of a run, and what has become of it. */
internal class Origin(val policy: HeadPolicy = HeadPolicy(), val isHead: Boolean = false) {
    var line: Line? = null
    var via: RoutedVia? = null
}

/** One go of moving everything in [world] out of the way of some lines and vias. */
internal class ShoveRun(
    private val world: World,
    private val settings: RoutingSettings,
    private val filter: ((RoutedItem, RoutedItem) -> Boolean)?,
    private val clearance: ((RoutedItem, RoutedItem) -> Int)?,
) {
    private enum class Step { DONE, STUCK, WALK }

    /** Something in the way, with the width of the tracks that meet there where they hide a via. */
    private class Hit(val item: RoutedItem, val fanoutWidth: Int = 0)

    private val shover = LineShover(world, clearance)
    private val origins = HashMap<Lineage, Origin>()

    /** What has become of the heads, in their order. */
    val heads = ArrayList<Origin>()

    /** The lines that still have to be looked at, the next one last. */
    private val pending = ArrayList<Line>()
    private val changed = ArrayList<Line>()

    /** Whether the last step moved nothing. */
    private var isIdle = false

    /** The box around all that has changed. */
    var area: Box? = null
        private set

    private fun originOf(line: Line): Origin? = line.links.firstNotNullOfOrNull { origins[it.lineage] }

    private fun originOf(item: RoutedItem): Origin? = (item as? LinkedItem)?.let { origins[it.lineage] }

    /** Puts [line] in as one that others make room for. Whether they could. */
    fun pushHead(line: Line, policy: HeadPolicy): Boolean {
        world.add(line, allowsTwins = true)
        if (line.segmentCount == 0 && line.via == null) return false
        if (policy.locksEnds) {
            if (line.path.isNotEmpty()) world.lockJoint(line.path.first(), line, true)
            if (line.via == null) world.lockJoint(line.path.last(), line, true)
        }
        line.rank = HEAD_RANK
        line.via?.let {
            val via = it.with().also { made -> made.rank = HEAD_RANK }
            line.linkVia(via)
            world.add(via)
        }
        val origin = Origin(policy, isHead = true)
        heads += origin
        for (piece in line.links) origins[piece.lineage] = origin
        return push(line) && settle()
    }

    /** Moves [via] to [to]. Whether others could make room for it. */
    fun pushHead(via: RoutedVia, to: Point): Boolean {
        val origin = Origin()
        heads += origin
        origins[via.lineage] = origin
        return move(via, to - via.at, 0, isFirst = true) == Step.DONE && settle()
    }

    fun removeHeads() {
        for (item in world.added) if (originOf(item)?.isHead == true) world.remove(item)
    }

    /** Works until nothing collides any more. */
    private fun settle(): Boolean {
        for (step in 1..settings.shoveSteps) {
            if (pending.isEmpty()) return true
            val last = pending.last()
            isIdle = false
            // Without a way for a via to go, the next step would be this one again.
            if (step() != Step.DONE || (isIdle && pending.lastOrNull() === last)) return false
        }
        return false
    }

    private fun step(): Step {
        val current = pending.last().copy()
        val hit = nearest(current)?.let { fixed(current, it.item) }
        if (hit == null) {
            pending.removeLast()
            return Step.DONE
        }
        val item = hit.item
        if (item.isOf(Kinds.TRACK)) unwind(item as LinkedItem)
        val rank = item.rank
        if (rank >= 0 && rank > current.rank) {
            if (item is RoutedVia) return yieldTo(current, item, hit)
            if (item is RoutedSegment || item is RoutedArc) return yieldTo(current, item, hit)
        }
        val step = when (item) {
            is RoutedSegment, is RoutedArc -> push(current, item)
            is RoutedVia -> pushVia(current, item, hit, current.rank - 1)
            else -> Step.WALK
        }
        return if (step == Step.WALK) walk(current, hit) else step
    }

    private fun nearest(line: Line): Obstacle? = ORDER.firstNotNullOfOrNull { kinds ->
        world.nearestObstacle(line, ObstacleSearch(kinds, filter = filter, clearance = clearance))
    }

    /** What is hit in truth: tracks that are wider than the via between them would hide it. */
    private fun fixed(current: Line, item: RoutedItem): Hit {
        if (item is RoutedVia) {
            val links = world.joint(item.at, item)?.links.orEmpty()
            val widest = links.maxOfOrNull { if (it.isOf(Kinds.TRACK)) (it as LinkedItem).width else 0 } ?: 0
            return Hit(item, if (widest > 0 && widest >= item.diameter(current.layers.start)) widest + 1 else 0)
        }
        if (item !is RoutedSegment) return Hit(item)
        val layer = item.layers.start
        for (end in 0..1) {
            val via = world.joint(item.anchor(end), item)?.via ?: continue
            if (via.diameter(layer) > item.width) continue
            val wide = via.with(form = via.form.withDiameter(layer, item.width))
            if (world.isInWay(wide, current, current.layers.start, ObstacleSearch.ALL, null)) return Hit(via, item.width + 1)
        }
        return Hit(item)
    }

    // Moving what is in the way.

    private fun aside(current: Line, obstacle: Line): Line? =
        shover.aside(current, obstacle, isReversed = current.segmentCount > 0 && originOf(current)?.policy?.isReversed == true)

    private fun push(current: Line, obstacle: LinkedItem): Step {
        val found = world.lineOf(obstacle, stopsAtLockedJoints = true)
        if (found.hasLockedPieces) return Step.WALK
        val old = tidied(found)
        val new = aside(current, old) ?: return Step.STUCK
        if (obstacle is RoutedArc && new.path.length > MOST_ARC_GROWTH * old.path.length) return Step.WALK
        new.rank = current.rank - 1
        new.path = new.path.simplifyOnce()
        unwind(old)
        replace(old, new)
        return pushed(new)
    }

    /** [line] without needless corners, which is changed in the world too. */
    private fun tidied(line: Line): Line {
        val path = line.path.simplifyOnce()
        if (path.size == line.path.size) return line
        val new = line.copy()
        new.clearLinks()
        new.path = path
        replace(line, new)
        return new
    }

    private fun pushLine(current: Line, obstacle: Line, rank: Int): Step {
        val new = aside(current, obstacle) ?: return Step.STUCK
        replace(obstacle, new)
        new.rank = rank
        return pushed(new)
    }

    private fun pushVia(by: RoutedItem, via: RoutedVia, hit: Hit, rank: Int): Step = move(via, forceOn(via, by, hit), rank)

    /** The way that [via] has to go to be out of the way of [by]. */
    private fun forceOn(via: RoutedVia, by: RoutedItem, hit: Hit): Point {
        val needed = shover.clearance(by, via)
        if (by is Solid) {
            val shape = by.shape(0) ?: return Point.ZERO
            return pushOut(via.shape(maxOf(by.layers.start, via.layers.start)).circle, shape, needed) ?: Point.ZERO
        }
        if (by !is Line) return Point.ZERO
        val layer = by.layers.start
        val wide = if (hit.fanoutWidth > via.diameter(layer)) via.with(form = via.form.withDiameter(layer, hit.fanoutWidth)) else via
        val byVia = by.via?.let { other ->
            val viaClearance = shover.clearance(other, wide)
            other.shapeLayersWith(wide).mapNotNull { pushOut(wide.shape(it).circle, other.shape(it), viaClearance) }
                .maxByOrNull { it.squaredLength }
        }
        if (byVia != null) return byVia
        return if (by.segmentCount == 0) Point.ZERO else pushOut(wide.shape(layer).circle, by.path, needed + by.width / 2) ?: Point.ZERO
    }

    private fun move(via: RoutedVia, force: Point, rank: Int, isFirst: Boolean = false): Step {
        if (force == Point.ZERO) {
            isIdle = true
            return Step.DONE
        }
        val joint = world.joint(via.at, via) ?: return Step.STUCK
        if (!settings.shovesVias || via.isLocked) return Step.WALK
        if (joint.isLocked) return Step.STUCK
        var to = via.at + force
        while (world.joint(to, via) != null) to += force.resized(2)

        val fanout = ArrayList<Pair<Line, Line>>()
        for (item in joint.links) {
            if (!item.isOf(Kinds.TRACK)) continue
            val found = world.assembleLine(item as LinkedItem, stopsAtLockedJoints = true)
            val old = found.line
            if (old.hasLockedPieces) return Step.WALK
            if (found.originIndex == 0) old.reverse()
            val new = old.copy()
            new.clearLinks()
            new.dragCorner(to, new.path.indexOf(via.at))
            new.path = new.path.simplifyOnce()
            fanout += old to new
        }

        val moved = via.with(at = to).also { it.rank = rank }
        if (!isFirst) unwind(via)
        replace(via, moved)
        if (fanout.isEmpty()) return pushed(Line.of(moved).also { it.link(moved) })
        for ((old, new) in fanout) {
            if (!isFirst) unwind(old)
            if (new.segmentCount == 0) {
                world.remove(old)
                continue
            }
            val origin = replace(old, new, allowsTwins = true)
            new.linkVia(moved)
            if (!isFirst) unwind(new)
            new.rank = rank
            origin.line = new.copy()
            if (!push(new)) return Step.STUCK
        }
        return Step.DONE
    }

    // Giving way to what counts more.

    /** Gives [line] the via that it ends at where that is in the way of something. */
    private fun takeHitVia(line: Line) {
        if (line.path.isEmpty() || line.via != null) return
        val via = world.joint(line.path.last(), line)?.via ?: return
        if (world.firstObstacle(via) != null) line.linkVia(via)
    }

    private fun yieldTo(current: Line, piece: LinkedItem, hit: Hit): Step {
        val strong = world.lineOf(piece, stopsAtLockedJoints = true)
        if (pending.isNotEmpty()) drop(pending.lastIndex)
        unwind(strong)
        takeHitVia(current)
        val via = current.via
        val step = if (via != null && world.isInWay(via, piece, current.layers.start, ObstacleSearch.ALL, null)) {
            world.via(via.handle)?.let { pushVia(strong, it, hit, strong.rank + 1) } ?: Step.STUCK
        } else {
            pushLine(strong, current, strong.rank + 1)
        }
        if (!push(strong)) return Step.STUCK
        // A via that stays makes the stronger line go around it, which is its turn now.
        return if (step == Step.WALK) Step.DONE else step
    }

    private fun yieldTo(current: Line, via: RoutedVia, hit: Hit): Step {
        takeHitVia(current)
        val ownVia = current.via
        if (ownVia != null) {
            if (world.isInWay(via, ownVia, via.layers.start, ObstacleSearch.ALL, null)) return pushVia(current, via, hit, via.rank + 1)
            val needed = shover.clearance(ownVia, via)
            if (ownVia.shapeLayersWith(via).any { ownVia.shape(it).collides(via.shape(it), needed) }) {
                return pushVia(current, via, hit, current.rank - 1)
            }
        }
        unwind(current)
        val bare = current.copy()
        bare.clearLinks()
        bare.removeVia()
        val new = asideOfFanout(bare, via) ?: return Step.STUCK
        ownVia?.let(new::appendVia)
        val rank = current.rank
        replace(current, new)
        if (!push(new)) return Step.STUCK
        new.rank = rank
        return Step.DONE
    }

    /** [line] out of the way of [via] and of all that ends at it. */
    private fun asideOfFanout(line: Line, via: RoutedVia): Line? {
        var new = line
        var isAny = false
        for (item in world.joint(via.at, via)?.links.orEmpty()) {
            if (!item.isOf(Kinds.TRACK) || !item.layers.overlaps(line.layers)) continue
            val head = world.lineOf(item as LinkedItem, stopsAtLockedJoints = true)
            head.appendVia(via)
            new = aside(head, new) ?: return null
            isAny = true
        }
        return if (isAny) new else aside(Line.of(via), line)
    }

    /** Leads [current] around what does not move. */
    private fun walk(current: Line, hit: Hit): Step {
        val obstacle = hit.item
        current.via?.let { end ->
            val joint = world.joint(end.at, current) ?: return Step.STUCK
            val via = joint.via
            if (via != null && world.isInWay(via, obstacle, obstacle.layers.start, ObstacleSearch.ALL, null)) {
                return pushVia(obstacle, via, hit, obstacle.rank - 1)
            }
        }
        val cluster = world.clusterAround(obstacle, current.layers.start, MOST_CLUSTER_GROWTH)
        val walkaround = Walkaround(world, settings.walkaroundSteps)
        walkaround.onlyAround = (cluster.items + cluster.items.mapNotNull { it.hole }).toSet()
        val walk = walkaround.route(current, listOf(Walkaround.Way.SHORTEST)).getValue(Walkaround.Way.SHORTEST)
        if (walk.state != Walkaround.State.DONE) return Step.STUCK
        val new = walk.line
        new.clearLinks()
        new.unmark()
        new.path = new.path.simplifyOnce()
        if (new.hasLoops) return Step.STUCK
        // The line that is being shoved has to have a way out still.
        val first = pending.firstOrNull() ?: return Step.STUCK
        val isFree = !world.isInWay(first, new, first.layers.start, ObstacleSearch.ALL, null) || aside(new, first) != null
        if (!isFree) return Step.STUCK
        val rank = if (settings.jumpsOverObstacles) current.rank - 1 else current.rank + SOLID_RANK
        replace(current, new)
        new.rank = rank
        drop(pending.lastIndex)
        return pushed(new)
    }

    // Bookkeeping.

    private fun touch(box: Box?) {
        if (box != null) area = area?.merged(box) ?: box
    }

    private fun replace(old: Line, new: Line, allowsTwins: Boolean = false, countsArea: Boolean = true): Origin {
        if (countsArea) touch(old.changedArea(new))
        old.links.firstOrNull { it is RoutedVia }?.let(old::unlink)
        val origin = originOf(old) ?: Origin()
        world.replace(old, new, allowsTwins)
        for (piece in new.links) origins[piece.lineage] = origin
        origin.line = new.copy()
        return origin
    }

    private fun replace(old: RoutedVia, new: RoutedVia) {
        touch(world.boxOf(old).merged(world.boxOf(new)))
        origins.getOrPut(new.lineage) { Origin() }.via = new
        world.replace(old, new)
    }

    private fun pushed(line: Line): Step = if (push(line)) Step.DONE else Step.STUCK

    private fun push(line: Line): Boolean {
        if (!line.isLinked && line.segmentCount != 0) return false
        forget(line)
        pending += line.copy()
        changed += line.copy()
        return true
    }

    private fun drop(index: Int) = forget(pending.removeAt(index))

    private fun forget(line: Line) {
        changed.removeAll { other -> line.links.any { it !is RoutedVia && other.isLinkedTo(it) } }
    }

    private fun unwind(line: Line) {
        for (piece in line.links) if (piece !is RoutedVia) unwind(piece)
    }

    /** Takes the lines with [piece], which is about to change, off the lists. The via at the end of such a line stays. */
    private fun unwind(piece: LinkedItem) {
        val rest = pending.mapNotNull { line ->
            val via = line.links.lastOrNull { it is RoutedVia } as RoutedVia?
            when {
                !line.isLinkedTo(piece) -> line
                line.via == null || piece is RoutedVia -> null
                via == null -> line
                else -> Line.of(via).also { it.link(via) }
            }
        }
        pending.clear()
        pending += rest
        if (piece !is RoutedVia) changed.removeAll { it.isLinkedTo(piece) }
    }

    /** Makes the lines that have changed simpler, inside [within] alone. */
    fun optimize(within: Box?) {
        val widest = changed.maxOfOrNull { it.width } ?: 0
        val isPlain = settings.cornerMode == CornerMode.MITERED_45 || settings.cornerMode == CornerMode.ROUNDED_45
        val effort = (if (settings.effort == OptimizerEffort.LOW) Effort.MERGE_OBTUSE else Effort.MERGE_SEGMENTS) or
            (if (settings.usesSmartPads && isPlain) Effort.SMART_PADS else 0)
        val optimizer = Optimizer(world, effort, area = within?.inflated(widest))
        repeat(if (settings.effort == OptimizerEffort.LOW) 1 else 2) {
            changed.reverse()
            for (i in changed.indices) {
                val old = changed[i]
                if (originOf(old)?.isHead == true) continue
                val new = old.copy()
                if (!optimizer.optimize(new)) continue
                replace(old, new, allowsTwins = true, countsArea = false)
                changed[i] = new
            }
        }
    }

    private companion object {
        /** What stays is looked for first, for others may move away from it. */
        val ORDER = listOf(Kinds.SOLID, Kinds.VIA, Kinds.TRACK, Kinds.HOLE)
        const val HEAD_RANK = 100_000
        const val SOLID_RANK = 10_000
        const val MOST_CLUSTER_GROWTH = 10.0
        const val MOST_ARC_GROWTH = 2
    }
}
