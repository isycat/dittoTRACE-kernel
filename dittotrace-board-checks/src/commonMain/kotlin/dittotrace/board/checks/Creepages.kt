package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.canChangeOthers
import dittotrace.board.rules.isConnected
import dittotrace.board.rules.readsItems
import dittotrace.board.rules.readsPlaces
import dittotrace.board.shape
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.drawing.covers
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.resized
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.model.copperStack
import dittotrace.work.mapInParallel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The shortest way over the surface of [layer] from the copper of one net, which [first] is of, to that of another. */
internal class Creepage(
    val first: PlacedItem,
    val second: PlacedItem,
    val layer: Layer,
    val length: Double,
    val from: Point,
    val to: Point,
)

/** A straight piece of copper, or of the border of some, that reaches [halfWidth] to all sides of [line]. */
private class Piece(val item: PlacedItem, val line: Segment, val halfWidth: Int) {
    val box: Box get() = Box.ofCorners(line.a, line.b).inflated(halfWidth)
}

/** The copper that a net has on a layer. */
private class Copper(val net: Int, val pieces: List<Piece>) {
    val tree = BoxTree.of(pieces.map { it.box })
    val box: Box = pieces.fold(Box.EMPTY) { box, piece -> box.merged(piece.box) }
}

/** A free way of [length] from the copper of [item] at [from] to [to] on a bend of the edge. */
private class Landing(val item: PlacedItem, val from: Point, val to: Point, val length: Double)

/** The ways between nets on one layer. [longest] is the most that any rule asks for. */
internal class LayerCreepages(
    private val scope: CheckScope,
    private val ways: EdgeWays,
    private val layer: Layer,
    private val longest: Double,
) {
    private val nets: List<Copper> = ArrayList<Piece>().also { list ->
        scope.view.forEach { item -> if (isCopper(item)) addPieces(item, list) }
    }.groupBy { it.item.net }.map { (net, pieces) -> Copper(net, pieces) }.sortedBy { it.net }
    private val isByItem = scope.book.readsItems(ConstraintKind.CREEPAGE) || scope.book.readsPlaces(ConstraintKind.CREEPAGE)

    private fun isCopper(item: PlacedItem): Boolean = item !is FootprintItem && layer in item.layers && scope.hasRing(item, layer) &&
        (item !is DrawnItem || (item.parent == null && item.isConnected))

    private fun addPieces(item: PlacedItem, list: MutableList<Piece>) {
        fun add(line: Polyline, width: Int = 0) {
            for (i in 0 until line.segmentCount) list += Piece(item, line.segment(i), width / 2)
        }
        fun add(shape: Shape) {
            when (shape) {
                is Disc -> list += Piece(item, Segment(shape.circle.center, shape.circle.center), shape.circle.radius)
                is ThickSegment -> list += Piece(item, shape.segment, shape.width / 2)
                is Arc -> add(shape.toPolyline(CURVE_PRECISION), shape.width)
                is CompoundShape -> shape.parts.forEach(::add)
                is PolygonSet -> for (polygon in shape.polygons) polygon.contours.forEach { add(it) }
                else -> PolygonSet().also {
                    shape.addTo(it, CURVE_PRECISION, ErrorSide.OUTSIDE)
                }.polygons.forEach { p -> p.contours.forEach { add(it) } }
            }
        }
        if (item is ZoneItem) item.item.fills[layer]?.let { add(it.polygons) } else item.shape(layer)?.let(::add)
    }

    /** How long a way between nets must be, for the nets that one thread has looked at. */
    private inner class Limits(private val judge: Judge) {
        private val known = HashMap<Long, Double>()

        fun of(a: PlacedItem, b: PlacedItem): Double {
            if (isByItem) return longest
            return known.getOrPut(pairOf(a.net, b.net)) { exact(a, b) }
        }

        fun exact(a: PlacedItem, b: PlacedItem): Double =
            judge.verdict(ConstraintKind.CREEPAGE, a, b, layer).let { if (it.isIgnored) 0.0 else it.floor.toDouble() }
    }

    /** The shortest ways found so far, by the nets that they are between. */
    private class Shortest(val limits: Limits) {
        val ways = HashMap<Long, Creepage>()

        fun limit(a: PlacedItem, b: PlacedItem): Double = min(limits.of(a, b), ways[pairOf(a.net, b.net)]?.length ?: Double.MAX_VALUE)

        fun add(way: Creepage) {
            val known = ways[pairOf(way.first.net, way.second.net)]
            if (known == null || ORDER.compare(way, known) < 0) ways[pairOf(way.first.net, way.second.net)] = way
        }
    }

    fun find(): List<Creepage> {
        val best = Shortest(Limits(Judge(scope.book)))
        addStraight(best)
        val landings = landings()
        val reaching = landings.keys.sorted()
        val bent = mapInParallel(reaching.size, { Judge(scope.book) }) { judge, i ->
            Shortest(Limits(judge)).also { addBent(reaching[i], landings, it, best) }
        }
        for (part in bent) part.ways.values.forEach(best::add)
        return best.ways.values.filter { it.length < best.limits.exact(it.first, it.second) }
    }

    /** Some of the copper of [few], to be compared with all of [many]. */
    private class Work(val few: Copper, val many: Copper, val from: Int)

    /** Looks for straight ways near by first: where there is one, nothing farther away matters for these nets. */
    private fun addStraight(best: Shortest) {
        var pairs = nets.indices.flatMap { i -> (i + 1 until nets.size).map { nets[i] to nets[it] } }
        for (part in PARTS) {
            val reach = longest / part
            val work = pairs.flatMap { (a, b) ->
                val (few, many) = if (a.pieces.size <= b.pieces.size) a to b else b to a
                val limit = min(reach, best.limit(a.pieces[0].item, b.pieces[0].item))
                if (limit <= 0 || !few.box.inflated(limit.toInt() + 1).intersects(many.box)) {
                    emptyList()
                } else {
                    few.pieces.indices.step(CHUNK).map { Work(few, many, it) }
                }
            }
            val found = mapInParallel(work.size, { Judge(scope.book) }) { judge, i ->
                Shortest(Limits(judge)).also { shortest ->
                    val (first, second) = work[i].few.pieces[0].item to work[i].many.pieces[0].item
                    val limit = min(reach, shortest.limits.of(minOf(first, second, BY_NET), maxOf(first, second, BY_NET)))
                    addStraight(work[i], limit, shortest)
                }
            }
            for (each in found) each.ways.values.forEach(best::add)
            pairs = pairs.filter { (a, b) -> pairOf(a.net, b.net) !in best.ways }
        }
    }

    private fun addStraight(work: Work, most: Double, shortest: Shortest) {
        var limit = most
        for (k in work.from until min(work.from + CHUNK, work.few.pieces.size)) {
            val piece = work.few.pieces[k]
            work.many.tree.forEach(piece.box.inflated(limit.toInt() + 1)) { i ->
                val other = work.many.pieces[i]
                val (first, second) = if (piece.item.net < other.item.net) piece to other else other to piece
                val pair = first.line.nearestPoints(second.line)
                val length = max(0.0, sqrt(pair.squaredDistance.toDouble()) - first.halfWidth - second.halfWidth)
                if (length > limit) return@forEach
                val leg = Leg(pair.first.towards(pair.second, first.halfWidth), pair.second.towards(pair.first, second.halfWidth), length)
                if (!isFree(leg, first.item, second.item)) return@forEach
                shortest.add(Creepage(first.item, second.item, layer, length, leg.from, leg.to))
                limit = length
            }
        }
    }

    private fun isFree(leg: Leg, first: PlacedItem, second: PlacedItem?): Boolean =
        ways.isFree(leg, scope.view, layer) { it === first || it === second }

    /** Where the ways of each net reach the edge, by the bend that they reach. */
    private fun landings(): Map<Int, Map<Int, List<Landing>>> {
        val found = mapInParallel(ways.bends.size) { landingsOn(ways.bends[it]) }
        val byNet = HashMap<Int, HashMap<Int, List<Landing>>>()
        found.forEachIndexed { bend, nets -> for ((net, landings) in nets) byNet.getOrPut(net) { HashMap() }[bend] = landings }
        return byNet
    }

    private fun landingsOn(bend: Bend): Map<Int, List<Landing>> {
        val free = HashMap<Int, List<Landing>>()
        for ((net, landings) in candidates(bend)) freeOf(landings, bend).let { if (it.isNotEmpty()) free[net] = it }
        return free
    }

    /** Those that nothing is in the way of. Where a shorter way leads to the same place, one is of no use. */
    private fun freeOf(landings: List<Landing>, bend: Bend): List<Landing> {
        val kept = ArrayList<Landing>()
        for (landing in landings.sortedWith(NEAREST)) {
            val isFurther = kept.any {
                it.length + bend.walk(it.to, landing.to) <= landing.length && ways.walk(bend, it.to, landing.to) != null
            }
            if (!isFurther && isFree(Leg(landing.from, landing.to, landing.length), landing.item, null)) kept += landing
        }
        return kept
    }

    /** The straight ways to [bend] that are short enough, by net. */
    private fun candidates(bend: Bend): Map<Int, List<Landing>> {
        val candidates = HashMap<Int, ArrayList<Landing>>()
        fun add(net: Int, piece: Piece, from: RealPoint, to: RealPoint) {
            val length = max(0.0, (to - from).length - piece.halfWidth)
            if (length >= longest) return
            val start = from.rounded().towards(to.rounded(), piece.halfWidth)
            candidates.getOrPut(net) { ArrayList() } += Landing(piece.item, start, to.rounded(), length)
        }
        for (copper in nets) {
            copper.tree.forEach(bend.box.inflated(longest.toInt())) { i ->
                val piece = copper.pieces[i]
                for ((from, to) in legs(piece, bend)) add(copper.net, piece, from, to)
            }
        }
        return candidates
    }

    private fun legs(piece: Piece, bend: Bend): List<Pair<RealPoint, RealPoint>> {
        val (a, b) = piece.line
        if (bend.isCorner) return listOf(piece.line.nearestPoint(bend.center).toReal() to bend.center.toReal())
        val legs = ArrayList<Pair<RealPoint, RealPoint>>()
        fun add(from: RealPoint, to: RealPoint) {
            if (bend.covers(to)) legs += from to to
        }
        val along = (b - a).toReal()
        val length = along.length
        if (length > 0) {
            val way = along / length
            val middle = (bend.center - a).toReal()
            val position = middle.dot(way)
            for (side in listOf(-bend.radius, bend.radius)) {
                val foot = position + side
                if (foot in 0.0..length) add(a.toReal() + way * foot, bend.center.toReal() + way * side)
            }
        }
        for (end in if (a == b) listOf(a) else listOf(a, b)) {
            if ((end - bend.center).toReal().length > bend.radius) {
                for ((from, to) in tangents(end, 0.0, bend.center, bend.radius)) add(from, to)
            } else if (end != bend.center) {
                val out = (end - bend.center).toReal()
                add(end.toReal(), bend.center.toReal() + out * (bend.radius / out.length))
            }
        }
        for (end in bend.ends) legs += piece.line.nearestPoint(end).toReal() to end.toReal()
        return legs
    }

    /** Adds the ways by the edge from [net] to all nets after it that are shorter than what is [known]. */
    private fun addBent(net: Int, landings: Map<Int, Map<Int, List<Landing>>>, shortest: Shortest, known: Shortest) {
        val from = BentWays(landings.getValue(net), shortest, known)
        for ((other, others) in landings) if (other > net) for ((bend, list) in others) list.forEach { from.addTo(bend, it) }
    }

    /** The ways that start at [own] landings and go along the edge. */
    private inner class BentWays(private val own: Map<Int, List<Landing>>, private val shortest: Shortest, private val known: Shortest) {
        private val starts = starts()
        private val reached = ways.reach(starts.mapValues { it.value.first })

        /** The shortest way to each spot on the bends that the landings are on. */
        private fun starts(): Map<Int, Pair<Double, Landing>> {
            val starts = HashMap<Int, Pair<Double, Landing>>()
            fun add(bend: Int, landing: Landing, spot: Int) {
                val length = landing.length + (ways.walk(ways.bends[bend], landing.to, ways.spots[spot]) ?: return)
                if (length < min(longest, starts[spot]?.first ?: longest)) starts[spot] = length to landing
            }
            for ((bend, list) in own) {
                val spots = ways.spotsOn[bend].toIntArray()
                for (landing in list) for (spot in spots) add(bend, landing, spot)
            }
            return starts
        }

        private fun startOf(spot: Int): Landing {
            var at = spot
            while (reached.before[at] != EdgeWays.START) at = reached.before[at]
            return starts.getValue(at).second
        }

        fun addTo(bend: Int, landing: Landing) {
            for (start in own[bend].orEmpty()) {
                val walk = ways.walk(ways.bends[bend], start.to, landing.to) ?: continue
                offer(start, landing, start.length + walk + landing.length)
            }
            for (spot in ways.spotsOn[bend].toIntArray()) {
                val before = reached.distances[spot] + landing.length
                val walk = (if (before < longest) ways.walk(ways.bends[bend], ways.spots[spot], landing.to) else null) ?: continue
                if (before + walk < longest) offer(startOf(spot), landing, before + walk)
            }
        }

        private fun offer(start: Landing, end: Landing, length: Double) {
            if (length > shortest.limit(start.item, end.item) || length >= known.limit(start.item, end.item)) return
            shortest.add(Creepage(start.item, end.item, layer, length, start.from, end.from))
        }
    }

    private companion object {
        const val CURVE_PRECISION = 500
        const val CHUNK = 256

        /** The parts of the longest way within which nets are compared, one after the other. */
        val PARTS = listOf(64, 8, 1)
        const val HALF_BITS = 32

        fun pairOf(first: Int, second: Int): Long = (first.toLong() shl HALF_BITS) or second.toLong()

        fun Point.towards(other: Point, distance: Int): Point = if (this == other ||
            distance == 0
        ) {
            this
        } else {
            this + (other - this).resized(distance)
        }

        val BY_NET: Comparator<PlacedItem> = compareBy { it.net }
        val NEAREST: Comparator<Landing> = compareBy<Landing> { it.length }.thenBy { it.item.key }.thenBy { it.from }.thenBy { it.to }
        val ORDER: Comparator<Creepage> = compareBy<Creepage> { it.length }.thenBy { it.first.key }.thenBy { it.second.key }
            .thenBy { it.from }.thenBy { it.to }
    }
}

/** Nets that are nearer to each other over the surface of the board than rules allow. */
internal object CreepageCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.CREEPAGE)
    override val kinds = listOf(ConstraintKind.CREEPAGE)

    override fun isNeeded(scope: CheckScope): Boolean = scope.reach(ConstraintKind.CREEPAGE) > 0

    override fun isTouchedBy(item: PlacedItem): Boolean = item.isOnSurface || (item is FootprintItem && item.parts.any { it.isOnSurface })

    private val PlacedItem.isOnSurface: Boolean get() = Layer.EDGE_CUTS in layers || layers.intersects(LayerSet.ALL_COPPER) || hole != null

    override fun check(desk: Desk) {
        val reported = HashSet<Pair<ItemKey, ItemKey>>()
        for (way in desk.scope.creepages.values.flatten()) {
            if (!reported.add(way.first.key to way.second.key)) continue
            val verdict = desk.verdict(ConstraintKind.CREEPAGE, way.first, way.second, way.layer)
            val (limit, actual) = measures(verdict.least, way.length, false)
            val place = Place(way.from, Violation.Span(way.from, way.to))
            desk.report(
                BoardCheck.CREEPAGE,
                listOf(way.first, way.second),
                place,
                way.layer,
                "${verdict.title} creepage $limit; actual $actual",
                verdict.rule,
            )
        }
    }

    /**
     * All ways on [scope] that are too short, layer by layer from the front. Layers on which nothing has changed since [older]
     * have the ways that they had there.
     */
    fun find(scope: CheckScope, older: CheckScope?): Map<Layer, List<Creepage>> {
        if (!isNeeded(scope) || scope.settings.severity(BoardCheck.CREEPAGE) == Severity.IGNORED) return emptyMap()
        val longest = scope.reach(ConstraintKind.CREEPAGE).toDouble()
        val touched = if (older == null ||
            scope.book.canChangeOthers(ConstraintKind.CREEPAGE, scope.changed)
        ) {
            scope.copper
        } else {
            touched(scope, older)
        }
        val ways by lazy(LazyThreadSafetyMode.NONE) { EdgeWays(scope, longest) }
        return scope.copper.copperStack().associateWith { layer ->
            older?.creepages?.get(layer)?.takeIf { layer !in touched }
                ?: LayerCreepages(scope, ways, layer, longest).find().sortedWith(compareBy({ it.first.net }, { it.second.net }))
        }
    }

    /** The layers of copper on which ways can be others than in [older]. */
    private fun touched(scope: CheckScope, older: CheckScope): LayerSet {
        var layers = LayerSet.NONE
        scope.view.changesSince(older.view) { _, before, after ->
            for (state in listOfNotNull(before, after)) {
                for (item in if (state is FootprintItem) state.parts else listOf(state)) {
                    val isOfEdge = Layer.EDGE_CUTS in item.layers || (item is PadItem && item.item.kind == Pad.Kind.HOLE)
                    layers = layers or if (isOfEdge) scope.copper else item.layers
                }
            }
        }
        return layers
    }
}
