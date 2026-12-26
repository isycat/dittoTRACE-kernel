package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.simplify
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** One of several tracks that are routed together: where it starts, on what, and its sizes. */
class BundleStart(val at: Point, val item: RoutedItem?, val sizes: RouteSizes) {
    val net: Int get() = item?.net ?: NoNet.LOOSE

    fun with(sizes: RouteSizes) = BundleStart(at, item, sizes)
}

/** How the vias at the end of several tracks stand. */
enum class ViaLine {
    /** In a row across the tracks. */
    ROW,

    /** Each a bit further on than the one beside it, which needs less room across. */
    SLANTED,
}

/** The tracks of a bundle with their order and distances where they go one [way], the first at the left. */
internal class Strip(
    private val board: World,
    val way: Direction,
    starts: List<BundleStart>,
    private val layer: Int,
    private val gap: Int?,
) {
    val starts: List<BundleStart> = starts.sortedBy { way.side(it.at) }

    /** How far apart the middles of tracks beside each other are. */
    val pitches: List<Double> = this.starts.zipWithNext { a, b -> gapBetween(a, b) + (a.sizes.trackWidth + b.sizes.trackWidth) / 2.0 }

    /** How far each track is to the right of the middle. */
    val lanes: List<Double> = centered(pitches)

    /** From one edge of the bundle to the other. */
    val width: Double = lanes.last() - lanes.first() + max(this.starts.first().sizes.trackWidth, this.starts.last().sizes.trackWidth)

    /** How long a side of the trunk has to be for a corner at one of its ends, so that the innermost track can follow. */
    val margin: Double = (width / 2 + this.starts.maxOf { it.sizes.trackWidth } / 2.0) * CORNER

    private fun track(start: BundleStart) =
        RoutedSegment(Segment(start.at, start.at), start.sizes.trackWidth, LayerRange.of(layer), start.net)

    private fun gapBetween(a: BundleStart, b: BundleStart): Int {
        val rules = board.rules
        val first = track(a)
        val second = track(b)
        val least = max(rules.clearance(first, second, isLenient = false), if (a.net == b.net) a.sizes.clearance else 0)
        val ofPair = if (rules.coupledNet(a.net) ==
            b.net
        ) {
            rules.limits(RoutingConstraint.PAIR_GAP, first, second, layer)?.preferred
        } else {
            null
        }
        return ofPair ?: max(least, gap ?: 0)
    }

    /** How far each has to go straight on from what it starts at to be clear of what is beside that. */
    fun exits(ways: Direction = way): List<Int> = starts.map { start ->
        val item = start.item?.takeIf { it.isOf(Kinds.SOLID or Kinds.VIA) } ?: return@map 0
        val box = item.shape(layer)?.box ?: return@map 0
        val corners = listOf(box.origin, box.end, Point(box.left, box.bottom), Point(box.right, box.top))
        val edge = corners.maxOf { ways.ahead(it - start.at) } / ways.stride
        // The diagonal passes the next pad at its corner: that is further off by the root of two than its rail.
        (edge + (start.sizes.clearance + start.sizes.trackWidth / 2.0) * (sqrt(2.0) - 1)).toInt().coerceAtLeast(0)
    }

    fun fan(middle: Rail): Fan = Fan(FanPlan(way, starts.map { it.at }, exits(), lanes, pitches), middle)

    /** Through the middle of where the tracks start. */
    fun middle(): Rail = Rail(way, (way.side(starts.first().at) + way.side(starts.last().at)) / 2)

    /** How far apart the middles of the vias of tracks beside each other are. */
    fun viaPitches(): List<Double> = starts.zipWithNext { a, b -> viaPitch(a, b) }

    private fun viaPitch(a: BundleStart, b: BundleStart): Double {
        val first = RoutedVia(a.at, a.sizes.via, a.net)
        val second = RoutedVia(b.at, b.sizes.via, b.net)
        val radii = (a.sizes.via.diameters.max() + b.sizes.via.diameters.max()) / 2.0
        val drills = (a.sizes.via.drill + b.sizes.via.drill) / 2.0
        val rules = board.rules
        val copper = max(rules.clearance(first, second, isLenient = false), max(a.sizes.clearance, b.sizes.clearance)) + radii
        val holes = max(holeGap(first, second), max(a.sizes.holeToHole, b.sizes.holeToHole)) + drills
        return max(copper, holes)
    }

    private fun holeGap(a: RoutedVia, b: RoutedVia): Int =
        board.rules.clearance(checkNotNull(a.hole), checkNotNull(b.hole), isLenient = false)

    /** How far the middle of a track has to be from that of the via of the one beside it. */
    fun passPitches(): List<Double> = starts.zipWithNext { a, b -> max(passPitch(a, b), passPitch(b, a)) }

    private fun passPitch(via: BundleStart, track: BundleStart): Double {
        val form = RoutedVia(via.at, via.sizes.via, via.net)
        val side = track(track)
        val rules = board.rules
        val copper = rules.clearance(form, side, isLenient = false) + form.diameter(layer) / 2.0
        val hole = rules.clearance(checkNotNull(form.hole), side, isLenient = false) + form.drill / 2.0
        return max(copper, hole) + track.sizes.trackWidth / 2.0
    }

    internal companion object {
        /** The tangent of an eighth of a half turn: what a corner takes of a side for each unit that a track is off the middle. */
        const val CORNER = 0.41421356237309503

        fun centered(pitches: List<Double>): List<Double> {
            val places = pitches.runningFold(0.0, Double::plus)
            return places.map { it - places.last() / 2 }
        }
    }
}

/** The way that a bundle takes: from the fan at its start along a trunk, perhaps up to another fan that ends at places of its own. */
internal class BundleShape(
    val strip: Strip,
    val fan: Fan,
    /** The middle of the bundle from where the fan has come together; null where the tracks do not get so far. */
    val trunk: Polyline?,
    /** The tracks, in the order of the [strip]. */
    val paths: List<Polyline>,
    val hasVias: Boolean = false,
)

/** Works out [BundleShape]s for a [strip] of tracks as if there was nothing in their way. */
internal class BundleShaper(val strip: Strip, turnsLate: Boolean) {
    val finder = TrunkFinder(strip.margin, turnsLate)
    val fan: Fan = strip.fan(strip.middle())

    /** Where the trunk begins. */
    val origin: Point = fan.middle.at(fan.ahead)

    fun wayAt(trunk: Polyline?): Direction =
        trunk?.takeIf { it.segmentCount > 0 }?.let { Direction.of(it.segment(it.segmentCount - 1)) } ?: strip.way

    /** The trunk that goes on from [kept], what was fixed of it, to [to]. Null where [to] is before the fan has come together. */
    fun trunkTo(to: Point, kept: Polyline?): Polyline? {
        if (kept == null) return if (strip.way.ahead(to) <= fan.ahead) null else finder.lead(origin, strip.way, to)
        return joined(kept, finder.lead(kept.last(), wayAt(kept), to))
    }

    fun joined(kept: Polyline?, next: Polyline): Polyline {
        if (kept == null) return next
        return kept.copy().also {
            it.add(next)
            it.simplify()
        }
    }

    /** The tracks beside [trunk]. Null where they can not follow it. */
    fun along(trunk: Polyline): BundleShape? {
        val ends = strip.lanes.map { besideTrunk(trunk, it) ?: return null }
        return BundleShape(strip, fan, trunk, fan.paths.zip(ends) { path, rest -> polyline(path + rest) })
    }

    /** The tracks as far as they get to be level with [to]. */
    fun cutAt(to: Point): BundleShape = BundleShape(strip, fan, null, fan.cutAt(strip.way.ahead(to)).map(::polyline))

    /** The tracks along [trunk], each with a via at its end. Null where there is no room to bring them so far apart. */
    fun withVias(trunk: Polyline?, to: Point, line: ViaLine): BundleShape? {
        if (trunk == null) return viasAhead(to)
        val way = wayAt(trunk)
        val apart = strip.viaPitches()
        val pitches = if (line == ViaLine.ROW) apart else strip.pitches.zip(strip.passPitches(), ::max).zip(apart, ::minOf)
        val along = apart.zip(pitches) { whole, across -> sqrt(max(0.0, whole * whole - across * across)) }.runningFold(0.0, Double::plus)
        val end = way.railThrough(trunk.last())
        val ahead = way.ahead(trunk.last())
        val places = Strip.centered(pitches).zip(along) { side, back -> end.beside(side).at(ahead - (back * way.stride).toRounded()) }
        return endingAt(trunk, places, way, viaExits(pitches, along))
            ?.let { BundleShape(strip, fan, trunk, it, hasVias = true) }
    }

    /**
     * How far each track has to go straight on from its via, so that its diagonal keeps clear of the vias beside it. These are [pitches]
     * to the side of each other and stand back [along] the bundle.
     */
    private fun viaExits(pitches: List<Double>, along: List<Double>): List<Int> {
        val passes = strip.passPitches()
        return strip.starts.mapIndexed { i, start ->
            val beside = listOf(i - 1 to i - 1, i to i + 1).filter { (_, other) -> other in along.indices }
            val needed = beside.maxOf { (pair, other) -> sqrt(2.0) * passes[pair] - pitches[pair] + along[other] - along[i] }
            max(start.sizes.via.diameters.max() / 2.0 + start.sizes.clearance, needed).toInt() + 1
        }
    }

    /** Vias right ahead of where the tracks start, if those places are far enough apart. */
    private fun viasAhead(to: Point): BundleShape? {
        val way = strip.way
        val ahead = way.ahead(to)
        val isClear =
            strip.starts.all { way.ahead(it.at) < ahead } && strip.starts.zipWithNext().zip(strip.viaPitches()).all { (pair, pitch) ->
                (way.side(pair.second.at) - way.side(pair.first.at)) / way.stride >= pitch
            }
        if (!isClear) return null
        return BundleShape(strip, fan, null, strip.starts.map { Polyline(listOf(it.at, way.railThrough(it.at).at(ahead))) }, hasVias = true)
    }

    /**
     * The tracks along [trunk], of which the last side can be shorter for it, to [places], where they go [way]. The places are in the
     * order of the strip.
     */
    fun endingAt(trunk: Polyline, places: List<Point>, way: Direction, exits: List<Int>): List<Polyline>? {
        val back = way.opposite
        val plan = FanPlan(back, places.asReversed(), exits.asReversed(), strip.lanes.map { -it }.asReversed(), strip.pitches.asReversed())
        val end = Fan(plan, back.railThrough(trunk.last()))
        val corner = if (trunk.segmentCount > 1) trunk[trunk.size - 2] else trunk.first()
        val room = if (trunk.segmentCount > 1) strip.margin else 0.0
        if (way.ahead(corner) + (room * way.stride).toRounded() > -end.ahead) return null
        val sides = strip.lanes.map { besideTrunk(trunk, it) ?: return null }
        return strip.lanes.indices.map { i -> polyline(fan.paths[i] + sides[i].dropLast(1) + end.paths[places.lastIndex - i].asReversed()) }
    }

    /** The tracks from where they start to [targets], one for each in the order of the strip, that are to be reached by going [way]. */
    fun landing(targets: Strip, places: List<Point>, way: Direction, kept: Polyline?): BundleShape? {
        val from = kept?.last() ?: origin
        val start = wayAt(kept)
        val back = way.opposite
        val exits = targets.exits(back)
        val lanes = strip.lanes.map { -it }.asReversed()
        val isStraight = start == way && abs(way.side(from) - way.side(targets.middle().at(0))) / way.stride < 2 * strip.margin
        val middle = Rail(back, if (isStraight) back.side(from) else targets.middle().side)
        val end = Fan(FanPlan(back, places.asReversed(), exits, lanes, strip.pitches.asReversed()), middle)
        val trunk = joined(kept, finder.link(from, start, middle.at(end.ahead), way) ?: return null)
        val sides = strip.lanes.map { besideTrunk(trunk, it) ?: return null }
        val paths = strip.lanes.indices.map { i ->
            polyline(fan.paths[i] + sides[i].dropLast(1) + end.paths[places.lastIndex - i].asReversed())
        }
        return BundleShape(strip, fan, trunk, paths)
    }

    private fun polyline(points: List<Point>): Polyline = Polyline().also { path ->
        for (p in points) path.add(p)
        path.simplify()
    }
}

/** The way in which a bundle best leaves [starts] for [to]: ahead, and so that the tracks are far enough apart from the start. */
internal fun World.bestStrip(starts: List<BundleStart>, to: Point, layer: Int, gap: Int?): Strip {
    val first = starts.map { outwardWay(it) }.distinct().singleOrNull()
    if (first != null) return Strip(this, first, starts, layer, gap)
    val center = Point((starts.sumOf { it.at.x.toLong() } / starts.size).toInt(), (starts.sumOf { it.at.y.toLong() } / starts.size).toInt())
    return Direction.entries.map { Strip(this, it, starts, layer, gap) }.maxBy { strip -> score(strip, center, to) }
}

private fun score(strip: Strip, center: Point, to: Point): Double {
    val way = strip.way
    val sides = strip.starts.map { way.side(it.at) / way.stride }
    val aheads = strip.starts.map { way.ahead(it.at) / way.stride }
    val room = sides.zipWithNext { a, b -> b - a }.zip(strip.pitches) { found, needed -> minOf(1.0, found / needed) }.min()
    val across = sides.last() - sides.first()
    val along = aheads.max() - aheads.min()
    val by = to - center
    val distance = by.length.toDouble()
    val towards = if (distance == 0.0) 0.0 else way.ahead(by) / way.stride / distance
    return ROOM_WEIGHT * room + LEVEL_WEIGHT * across / max(1.0, sqrt(across * across + along * along)) + towards
}

/** The way that the track which [start] is the end of goes there; null where it is no end of a track. */
private fun World.outwardWay(start: BundleStart): Direction? {
    val piece = start.item as? RoutedSegment ?: return null
    if (joint(start.at, piece)?.links?.size != 1) return null
    val far = if (piece.segment.a == start.at) piece.segment.b else piece.segment.a
    return Direction.of(start.at - far)
}

private const val ROOM_WEIGHT = 1.5
private const val LEVEL_WEIGHT = 2.0
