package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.isNearlyParallelTo
import dittotrace.geometry.lineProjection
import dittotrace.geometry.position
import dittotrace.geometry.resized
import dittotrace.maths.rescale

/** The gaps between the tracks of a pair that count as coupled. */
data class GapRange(val least: Int? = null, val preferred: Int? = null, val most: Int? = null) {
    operator fun contains(gap: Int): Boolean = (least == null || gap >= least) && (most == null || gap <= most)
}

/** How wide the tracks of a pair are and how far they are apart, copper to copper. */
data class PairForm(
    val width: Int = 0,
    val gap: Int = 0,
    val viaGap: Int = 0,
    val viaDiameter: Int = 0,
    val leastClearance: Int = 0,
    val gaps: GapRange = GapRange(preferred = gap),
) {
    /** From the middle of one track to that of the other. */
    val pitch: Int get() = gap + width

    fun withGap(gap: Int): PairForm = copy(gap = gap, gaps = gaps.copy(preferred = gap))
}

/** The [part] of a [whole] straight side that runs next to one of the other track, and the [piece] of a world that the side is. */
class CoupledSide(val part: Segment, val whole: Segment, val index: Int, val piece: LinkedItem?)

/** Two straight sides of a pair that run next to each other. */
class CoupledSides(val positive: CoupledSide, val negative: CoupledSide)

/** The two tracks of a differential pair, perhaps with a via at the end of each. */
class DiffPair(var positive: Polyline, var negative: Polyline, var form: PairForm = PairForm()) {
    constructor(form: PairForm = PairForm()) : this(Polyline(), Polyline(), form)

    constructor(positive: Line, negative: Line, form: PairForm) : this(positive.path.copy(), negative.path.copy(), form) {
        positiveTrack = positive.copy()
        negativeTrack = negative.copy()
        positiveNet = positive.net
        negativeNet = negative.net
        layers = positive.layers
    }

    var positiveNet: Int = NoNet.NEVER
    var negativeNet: Int = NoNet.NEVER
    var layers: LayerRange = LayerRange.of(0)
    var source: PlacedItem? = null
    internal var positiveTrack = Line(Polyline(), 0, layers, positiveNet)
    internal var negativeTrack = Line(Polyline(), 0, layers, negativeNet)
    internal var positiveVia: RoutedVia? = null
    internal var negativeVia: RoutedVia? = null

    val hasVias: Boolean get() = positiveVia != null
    val isEmpty: Boolean get() = positive.segmentCount == 0 || negative.segmentCount == 0

    /** The track of the positive net. While it is linked to pieces of a world it stays as it is there. */
    val positiveLine: Line get() = positiveTrack.also { if (!it.isLinked) update(it, positive, positiveNet, positiveVia) }
    val negativeLine: Line get() = negativeTrack.also { if (!it.isLinked) update(it, negative, negativeNet, negativeVia) }

    private fun update(line: Line, path: Polyline, net: Int, via: RoutedVia?) {
        line.path = path.copy()
        line.width = form.width
        line.net = net
        line.layers = LayerRange.of(layers.start)
        line.source = source
        if (via != null) line.appendVia(via)
    }

    fun copy(): DiffPair = DiffPair(positive.copy(), negative.copy(), form).also {
        it.positiveNet = positiveNet
        it.negativeNet = negativeNet
        it.layers = layers
        it.source = source
        it.positiveTrack = positiveTrack.copy()
        it.negativeTrack = negativeTrack.copy()
        it.positiveVia = positiveVia
        it.negativeVia = negativeVia
    }

    fun setLines(positive: Line, negative: Line) {
        positiveTrack = positive
        negativeTrack = negative
    }

    fun setPaths(positive: Polyline, negative: Polyline) {
        this.positive = positive
        this.negative = negative
    }

    fun clearLinks() {
        positiveTrack.clearLinks()
        negativeTrack.clearLinks()
    }

    fun appendVias(positive: RoutedVia, negative: RoutedVia) {
        positiveVia = positive
        negativeVia = negative
    }

    fun removeVias() {
        positiveVia = null
        negativeVia = null
        positiveTrack.removeVia()
        negativeTrack.removeVia()
    }

    fun resizeVias(diameter: Int, drill: Int) {
        fun resized(via: RoutedVia) = via.with(form = via.form.copy(mode = ViaForm.Mode.SAME, diameters = listOf(diameter), drill = drill))
        positiveVia = positiveVia?.let(::resized)
        negativeVia = negativeVia?.let(::resized)
    }

    fun add(other: DiffPair) {
        positive.add(other.positive)
        negative.add(other.negative)
    }

    /** How much longer the positive track is than the negative one. */
    val skew: Long get() = positive.length - negative.length
    val length: Double get() = (positive.length.toDouble() + negative.length.toDouble()) / 2.0

    /** How much of the way the tracks are next to each other. */
    fun coupledLength(): Double = coupledSides().sumOf { it.positive.part.length.toDouble() }

    companion object {
        /** How far apart the ends of two parallel sides may be, off their lines. */
        internal const val PARALLEL_SLACK = 10
        internal const val COUPLED_SHARE = 0.05
        internal const val GAP_SLACK = 10_000
        internal const val SAME_GAP = 100
    }
}

/** For how long two tracks of a pair of [form] are next to each other, or null where they come too close. */
internal fun coupledLength(positive: Polyline, negative: Polyline, form: PairForm): Long? {
    val clearance = minOf(form.leastClearance, form.gaps.least ?: form.leastClearance)
    var total = 0L
    for (i in 0 until positive.segmentCount) {
        val first = positive.segment(i)
        for (j in 0 until negative.segmentCount) {
            val second = negative.segment(j)
            val gap = first.distanceTo(second) - form.width
            if (gap < clearance) return null
            if (gap !in form.gaps || !first.isNearlyParallelTo(second, DiffPair.PARALLEL_SLACK)) continue
            total += first.commonWith(second)?.first?.length ?: 0
        }
    }
    return total
}

/** The parts of this and of the nearly parallel [other] that are next to each other. */
internal fun Segment.commonWith(other: Segment): Pair<Segment, Segment>? {
    val end = position(b)
    val first = position(lineProjection(other.a))
    val last = position(lineProjection(other.b))
    if (maxOf(0, end) <= minOf(first, last) || minOf(0, end) >= maxOf(first, last)) return null
    val places = longArrayOf(0, end, first, last)
    places.sort()
    val way = b - a
    val whole = squaredLength
    fun at(place: Long) = a + Point(rescale(way.x.toLong(), place, whole).toInt(), rescale(way.y.toLong(), place, whole).toInt())
    val mine = Segment(at(places[1]), at(places[2]))
    return mine to Segment(other.lineProjection(mine.a), other.lineProjection(mine.b))
}

/** What a pair starts or ends at: two pads, vias or track pieces, or with null just places. */
data class PairEnds(
    val positive: RoutedItem?,
    val negative: RoutedItem?,
    val positiveAt: Point,
    val negativeAt: Point,
    /** Whether the pair branches off in the middle of two tracks. */
    val isMidway: Boolean = false,
) {
    constructor(positive: RoutedItem, negative: RoutedItem) : this(positive, negative, positive.anchor(0), negative.anchor(0))

    val isDirected: Boolean get() = positive?.isOf(Kinds.TRACK) == true
    val positiveDirection: Direction? get() = directionOf(positive, positiveAt)
    val negativeDirection: Direction? get() = directionOf(negative, negativeAt)

    private fun directionOf(item: RoutedItem?, at: Point): Direction? = when {
        item == null || !item.isOf(Kinds.TRACK) -> null
        item.anchor(0) == at -> Direction.of(item.anchor(0) - item.anchor(1))
        else -> Direction.of(item.anchor(1) - item.anchor(0))
    }

    /** The least width or height of the two. */
    val leastSize: Int get() = if (positive == null || negative == null) 0 else minOf(sizeOf(positive), sizeOf(negative))

    private fun sizeOf(item: RoutedItem): Int = when (item) {
        is LinkedItem -> if (item.isOf(Kinds.TRACK)) item.width else item.shape(-1)?.box?.let { minOf(it.width, it.height).toInt() } ?: 0
        else -> item.shape(-1)?.box?.let { minOf(it.width, it.height).toInt() } ?: 0
    }

    /** The place between the two, and the way on from there that goes towards [cursor]; null where these are just places. */
    fun orientation(cursor: Point): Pair<Point, Point>? {
        if (positive == null || negative == null) return null
        val areSegments = positive is RoutedSegment && negative is RoutedSegment
        val anchor = if (areSegments) 1 else 0
        val first = positive.anchor(anchor)
        val second = negative.anchor(anchor)
        val middle = (first + second) / 2
        val haveWays = areSegments && !positive.segment.isPoint && !negative.segment.isPoint
        if (haveWays && positive.segment.isNearlyParallelTo(negative.segment)) {
            return middle to (positive.segment.b - positive.segment.a).resized((first - second).length)
        }
        val way = (first - second).perpendicular
        return middle to if (way.dot(cursor - middle) < 0) -way else way
    }
}
