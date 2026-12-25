package dittotrace.board.generators

import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Via
import dittotrace.board.find
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.largestClearance
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.drawing.covers
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.MersenneTwister
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.collides
import dittotrace.geometry.covers
import dittotrace.geometry.deflate
import dittotrace.geometry.distanceTo
import dittotrace.geometry.intersect
import dittotrace.geometry.scatteredPoints
import dittotrace.geometry.simplify
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.unite
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.floor
import kotlin.math.roundToInt

/** Finds the places for the vias of [stitch], each like [via]. The items that [isOwn] says were made for it are not in the way. */
internal class StitchPlacer(
    private val book: RuleBook,
    private val stitch: ViaStitch,
    private val via: Via,
    private val pitch: Int,
    private val isOwn: (PlacedItem) -> Boolean,
) {
    private val facts = book.facts
    private val board = facts.board
    private val view = facts.view
    private val judge = Judge(book)
    private val radius = via.width(Layer.FRONT_COPPER) / 2
    private val finish = board.setup.vias
    private val copper = (via.layers and board.layers.enabled and LayerSet.ALL_COPPER).toList()
    private val field = stitch.outline.box
    private val largestClearance = book.largestClearance()

    /** The cells of the vias, as [ViaStitch.cell] counts them. */
    fun cells(): Set<Point> {
        if (via.net == Nets.NONE || stitch.outline.size == 0) return emptySet()
        val region = region()
        if (region.isEmpty()) return emptySet()
        fun fits(p: Point) = region.covers(p) && isClear(p)
        return when {
            stitch.isGuard -> fence(::fits)
            stitch.hasGrid -> grid(region.box, ::fits)
            else -> scattered(region.box, ::fits)
        }
    }

    /** Where the middle of a via can be to join zones of its net on two layers or more. */
    private fun region(): PolygonSet {
        val fills = copper.mapNotNull { layer -> copperOn(layer).takeIf { it.isNotEmpty() } }
        val region = PolygonSet()
        val covered = PolygonSet()
        for (fill in fills) {
            val both = fill.copy()
            both.intersect(covered)
            region.unite(both)
            covered.unite(fill)
        }
        region.intersect(PolygonSet(mutableListOf(Polygon(mutableListOf(stitch.outline)))))
        if (region.isNotEmpty()) region.deflate(radius, CornerStyle.ROUNDED, ERROR)
        return region
    }

    /** The zones of the net on [layer]: what they fill, or all they are to fill where a fence may still change that. */
    private fun copperOn(layer: Layer): PolygonSet {
        val sum = PolygonSet()
        view.forEach(layer, field) { item ->
            if (item !is ZoneItem || item.item.rule != null || item.net != via.net) return@forEach
            (if (stitch.isGuard) item.outline else item.item.fills[layer]?.polygons)?.let(sum::add)
        }
        if (sum.isNotEmpty()) sum.simplify()
        return sum
    }

    private fun isClear(p: Point): Boolean {
        val here = via.copy(at = p)
        val item = ViaItem(ItemKey(-1), here, here.layersWith(finish))
        val ring = Disc(Circle(p, radius))
        val hole = Disc(Circle(p, via.drill / 2))
        val reach = Box(p.x, p.y, p.x, p.y).inflated(radius + largestClearance)
        var isClear = true
        view.forEachDrilled(reach) { other -> isClear = isClear && (isOwn(other) || isClearOfHole(item, ring, hole, other)) }
        for (layer in copper) {
            if (!isClear) return false
            view.forEach(layer, reach) { other -> isClear = isClear && (isOwn(other) || isClearOf(item, ring, hole, other, layer)) }
        }
        return isClear
    }

    private fun least(kind: ConstraintKind, item: ViaItem, other: PlacedItem, layer: Layer): Int {
        val verdict = judge.verdict(kind, item, other, layer)
        return if (verdict.hasLeast) maxOf(0, verdict.least) else 0
    }

    private fun isClearOfHole(item: ViaItem, ring: Disc, hole: Disc, other: PlacedItem): Boolean {
        val taken = other.hole ?: return true
        if (taken.collides(hole, least(ConstraintKind.HOLE_TO_HOLE, item, other, Layer.UNDEFINED), null)) return false
        val layer = if (other is PadItem) Layer.FRONT_COPPER else copper.first()
        return other.net == item.net || !taken.collides(ring, least(ConstraintKind.HOLE_CLEARANCE, item, other, layer), null)
    }

    private fun isClearOf(item: ViaItem, ring: Disc, hole: Disc, other: PlacedItem, layer: Layer): Boolean {
        if (other is ZoneItem) return isClearOfZone(item, ring, hole, other, layer)
        val isSameNet = other.net == item.net
        val shape = other.shape(layer)
        val hasHole = other is PadItem || other is ViaItem
        if (shape == null || (isSameNet && !hasHole)) return true
        return !shape.collides(ring, least(ConstraintKind.CLEARANCE, item, other, layer), null) &&
            (isSameNet || !shape.collides(hole, least(ConstraintKind.HOLE_CLEARANCE, item, other, layer), null))
    }

    /** A zone of another net makes room for the via inside its outline when it is filled again, but a teardrop does not. */
    private fun isClearOfZone(item: ViaItem, ring: Disc, hole: Disc, zone: ZoneItem, layer: Layer): Boolean {
        zone.item.rule?.let { return !it.forbidsVias || !zone.outline.collides(ring, 0, null) }
        val fill = zone.shape(layer)
        val isWithin = zone.net == item.net || (zone.item.teardrop == null && zone.outline.contains(item.item.at))
        if (fill == null || isWithin) return true
        return !fill.collides(ring, least(ConstraintKind.CLEARANCE, item, zone, layer), null) &&
            !fill.collides(hole, least(ConstraintKind.HOLE_CLEARANCE, item, zone, layer), null)
    }

    private inline fun grid(box: Box, fits: (Point) -> Boolean): Set<Point> {
        val shift = stitch.gridShift
        val rows = (box.top - shift.y).floorDiv(pitch)..(box.bottom - shift.y).floorDiv(pitch)
        val columns = (box.left - shift.x).floorDiv(pitch)..(box.right - shift.x).floorDiv(pitch)
        val cells = LinkedHashSet<Point>()
        for (row in rows) {
            for (column in columns) if (fits(stitch.place(Point(column, row)))) cells += Point(column, row)
        }
        return cells
    }

    private fun scattered(box: Box, fits: (Point) -> Boolean): Set<Point> {
        val size = maxOf(1, pitch * TILE_PITCHES)
        val random = MersenneTwister(stitch.seed)
        val left = random.nextReal() * size
        val top = random.nextReal() * size
        fun tiles(from: Int, to: Int, shift: Double) = floor((from - shift) / size).toInt()..floor((to - shift) / size).toInt()
        val places = LinkedHashSet<Point>()
        for (row in tiles(box.top, box.bottom, top)) {
            for (column in tiles(box.left, box.right, left)) {
                TILE.map { Point(((column + it.x) * size + left).roundToInt(), ((row + it.y) * size + top).roundToInt()) }
                    .filterTo(places) { it in box && fits(it) }
            }
        }
        return places
    }

    private fun fence(fits: (Point) -> Boolean): Set<Point> {
        val guarded = board.nets.find(stitch.guardedNet.orEmpty()) ?: return emptySet()
        val probe = ViaItem(ItemKey(-1), via, via.layersWith(finish))
        val way = PolygonSet()
        val tracks = PolygonSet()
        view.forEach { item ->
            val isWire = item is TrackItem || item is ViaItem
            if (!isWire || item.net != guarded || !item.box.intersects(field)) return@forEach
            val layer = if (item is TrackItem) item.item.layer else Layer.FRONT_COPPER
            val gap = radius + least(ConstraintKind.CLEARANCE, probe, item, layer) + ERROR + SLACK
            item.addTo(way, layer, gap, ERROR, ErrorSide.OUTSIDE)
            item.addTo(tracks, layer, 0, ERROR, ErrorSide.OUTSIDE)
        }
        way.simplify()
        tracks.simplify()
        return fenceAlong(way, tracks, pitch, fits).toSet()
    }

    companion object {
        private const val ERROR = 5_000
        private const val SLACK = 2_000
        private const val NEAREST = 0.7

        /** The side of the square of scattered places that is laid out again and again, in pitches. */
        const val TILE_PITCHES: Int = 8
        private const val TILE_SEED = 0x542c21fc
        val TILE by lazy { scatteredPoints(1.0 / TILE_PITCHES, TILE_SEED) }

        /**
         * Places along the outlines of [way], [pitch] from each other, that [fits] likes. Two may be nearer to each other than
         * most of the pitch only where one of the [guarded] tracks is between them.
         */
        fun fenceAlong(way: PolygonSet, guarded: PolygonSet, pitch: Int, fits: (Point) -> Boolean): List<Point> {
            val places = ArrayList<Point>()
            if (pitch <= 0) return places
            val least = (pitch * NEAREST).toLong()
            val near = HashMap<Point, MutableList<Point>>()
            fun square(p: Point) = Point(p.x.floorDiv(least.toInt()), p.y.floorDiv(least.toInt()))
            fun hasRoom(p: Point): Boolean {
                val middle = square(p)
                for (x in -1..1) {
                    for (y in -1..1) {
                        val crowded = near[middle + Point(x, y)].orEmpty().any {
                            it.squaredDistanceTo(p) < least * least && !guarded.collides(Segment(p, it), 0)
                        }
                        if (crowded) return false
                    }
                }
                return true
            }
            for (polygon in way.polygons) {
                for (p in polygon.outline.placesEach(pitch)) {
                    if (!fits(p) || !hasRoom(p)) continue
                    places += p
                    near.getOrPut(square(p)) { ArrayList() } += p
                }
            }
            return places
        }

        /** Places on the line, the first after half of [pitch]. */
        private fun Polyline.placesEach(pitch: Int): Sequence<Point> = sequence {
            var done = 0.0
            var next = pitch / 2.0
            for (i in 0 until segmentCount) {
                val side = segment(i)
                val length = side.a.distanceTo(side.b)
                if (length < 1.0) continue
                while (next <= done + length) {
                    val share = (next - done) / length
                    yield(
                        Point(
                            (side.a.x + share * (side.b.x.toDouble() - side.a.x)).roundToInt(),
                            (side.a.y + share * (side.b.y.toDouble() - side.a.y)).roundToInt(),
                        ),
                    )
                    next += pitch
                }
                done += length
            }
        }
    }
}
