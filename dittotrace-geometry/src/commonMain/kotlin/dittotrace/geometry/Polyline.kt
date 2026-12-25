package dittotrace.geometry

import dittotrace.maths.rescale
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A line of points, open or closed, some of whose runs may stand for arcs. It is built and changed in place; [copy] first
 * to keep the old one. A run of points knows its arc, so that the arc comes back exact after the points are worked on.
 */
class Polyline(val points: PointList = PointList(), closed: Boolean = false, override var width: Int = 0) :
    Shape(),
    Sided {
    /** For each point the arc it is on as x, and as y a second arc that starts there. Null while there are no arcs. */
    internal var marks: PointList? = null
    internal var arcList: MutableList<Arc>? = null
    private var boxCache: Box? = null

    @Volatile
    private var sideIndex: BoxIndex? = null
    private var questions = 0

    /** How often the points were changed, for what is kept about them elsewhere. */
    internal var changeCount: Int = 0
        private set

    /** The arcs, in the order they are along the line. */
    val arcs: List<Arc> get() = arcList ?: emptyList()

    internal var closedNow = closed

    /** Whether the last point is joined to the first. Closing a line whose ends meet drops the second of the two. */
    override var isClosed: Boolean
        get() = closedNow
        set(value) {
            closedNow = value
            mergeEnds()
        }

    init {
        if (closed) mergeEnds()
    }

    constructor(points: List<Point>, closed: Boolean = false) : this(PointList.of(points), closed)

    constructor(arc: Arc, closed: Boolean = false, error: Int = ARC_ERROR) : this(width = arc.width) {
        add(arc, error)
        isClosed = closed
    }

    val size: Int get() = points.size
    val lastIndex: Int get() = points.size - 1
    val indices: IntRange get() = points.indices
    override val segmentCount: Int get() = maxOf(0, if (isClosed) points.size else points.size - 1)

    fun isEmpty(): Boolean = points.isEmpty()

    operator fun get(index: Int): Point = points[index]

    override fun segment(index: Int): Segment = Segment(points[index], points[if (index + 1 == points.size) 0 else index + 1])

    inline fun forEachSegment(action: (Segment) -> Unit) {
        for (i in 0 until segmentCount) action(segment(i))
    }

    override val box: Box get() = boxCache ?: points.box.let { if (width == 0) it else it.inflated(width) }.also { boxCache = it }

    override val isSolid: Boolean get() = false

    fun copy(): Polyline = Polyline(points.copy(), width = width).also {
        it.takeMarks(marks?.copy(), arcList?.toMutableList())
        it.closedNow = isClosed
    }

    internal fun takeMarks(marks: PointList?, arcs: MutableList<Arc>?) {
        this.marks = marks
        arcList = arcs
    }

    fun clear() {
        points.clear()
        marks = null
        arcList = null
        changed()
        isClosed = false
    }

    internal fun changed() {
        boxCache = null
        sideIndex = null
        questions = 0
        changeCount++
    }

    /** How many arcs and straight segments there are. */
    val shapeCount: Int get() {
        if (points.size < 2) return 0
        var count = 1
        var i = nextShape(0)
        while (i != -1) {
            count++
            i = nextShape(i)
        }
        return count
    }

    // Moving.

    override fun moved(offset: Point): Polyline = mapped({ it + offset }, { it.moved(offset) })

    override fun rotated(angle: Angle, center: Point): Polyline = mapped({ it.rotated(center, angle) }, { it.rotated(angle, center) })

    internal inline fun mapped(point: (Point) -> Point, arc: (Arc) -> Arc): Polyline {
        val line = copy()
        for (i in line.points.indices) line.points[i] = point(line.points[i])
        line.arcList?.let { arcs -> for (i in arcs.indices) arcs[i] = arc(arcs[i]) }
        line.changed()
        return line
    }

    // Measuring.

    /** The length along the line, arcs measured as arcs. */
    val length: Long get() {
        var sum = 0L
        for (i in 0 until segmentCount) if (!isArcSegment(i)) sum += segment(i).length
        for (arc in arcs) sum = (sum + arc.length).toLong()
        return sum
    }

    /** The area inside a closed line, whichever way it goes. */
    val area: Double get() = abs(signedArea)

    /** The area, below zero where the line goes clockwise with y pointing up. */
    val signedArea: Double get() {
        if (!isClosed || points.isEmpty()) return 0.0
        var sum = 0.0
        var before = points.last()
        for (i in points.indices) {
            val p = points[i]
            sum += (before.x.toDouble() + p.x) * (before.y.toDouble() - p.y)
            before = p
        }
        return -sum * HALF
    }

    // Asking about points.

    /**
     * Whether [p] is inside a closed line. A ray to the right of [p] crosses the line an odd number of times then. With an
     * [accuracy] above 1, a point that close to the line counts too.
     */
    override fun contains(p: Point, accuracy: Int): Boolean {
        val count = points.size
        if (!isClosed || count < LEAST_TO_TIDY) return false
        if (p !in (boxCache ?: box)) return accuracy > 1 && isOnEdge(p, accuracy)
        var inside = false
        var a = points[count - 1]
        for (i in 0 until count) {
            val b = points[i]
            if ((a.y >= p.y) != (b.y >= p.y)) {
                val reach = rescale(b.x - a.x, p.y - a.y, b.y - a.y)
                if (p.x - a.x < reach) inside = !inside
            }
            a = b
        }
        return inside || (accuracy > 1 && isOnEdge(p, accuracy))
    }

    /** An index of the sides, where the line is long and was asked about often enough for it to pay. */
    internal fun indexedSides(): BoxIndex? {
        if (points.size < LEAST_TO_INDEX) return null
        sideIndex?.let { return it }
        if (questions < QUESTIONS_BEFORE_INDEX) {
            questions++
            return null
        }
        return BoxIndex.ofSides(points, isClosed).also { sideIndex = it }
    }

    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long {
        if (isClosed && !outlineOnly && contains(p)) return 0
        var least = Long.MAX_VALUE
        for (i in 0 until segmentCount) least = minOf(least, segment(i).squaredDistanceTo(p))
        return least
    }

    // Collisions.

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean {
        if (isClosed && contains(p, clearance)) {
            contact?.distance = 0
            contact?.at = p
            return true
        }
        val limit = clearance.toLong() * clearance
        var least = Long.MAX_VALUE
        var nearest = Point.ZERO
        for (i in 0 until segmentCount) {
            if (isArcSegment(i)) continue
            val near = segment(i).nearestPoint(p)
            val squared = (near - p).squaredLength
            if (squared < least) {
                nearest = near
                least = squared
                if (squared == 0L || (squared < limit && contact == null)) break
            }
        }
        if (contact == null) return isWithin(least, clearance) || arcs.any { it.collides(p, clearance) }
        val isNear = isWithin(least, clearance)
        contact.at = nearest
        contact.distance = if (isNear) sqrt(least.toDouble()).toInt() else Int.MAX_VALUE
        return closerArc(contact) { arc, found -> arc.collides(p, clearance, found) } || isNear
    }

    /** Whether an arc collides; [contact] then holds that of the closest one, where it is closer than what it held. */
    private inline fun closerArc(contact: Contact, collides: (Arc, Contact) -> Boolean): Boolean {
        if (arcs.isEmpty()) return false
        val trial = Contact()
        var isAny = false
        for (arc in arcs) {
            if (!collides(arc, trial)) continue
            isAny = true
            if (trial.distance < contact.distance) {
                contact.distance = trial.distance
                contact.at = trial.at
            }
        }
        return isAny
    }

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (isClosed && contains(segment.a)) {
            contact?.distance = 0
            contact?.at = segment.a
            return true
        }
        val limit = clearance.toLong() * clearance
        var squared = Long.MAX_VALUE
        var nearest = Point.ZERO
        for (i in 0 until segmentCount) {
            if (isArcSegment(i)) continue
            val side = segment(i)
            val gap = side.squaredDistanceTo(segment)
            if (gap < squared) {
                if (contact != null) nearest = side.nearestPoint(segment)
                squared = gap
                if (gap == 0L || (gap < limit && contact == null)) break
            }
        }
        val isNear = isWithin(squared, clearance)
        if (contact == null) return isNear || arcs.any { it.collides(segment, clearance) }
        contact.at = nearest
        contact.distance = if (isNear) sqrt(squared.toDouble()).toInt() else Int.MAX_VALUE
        return closerArc(contact) { arc, found -> arc.collides(segment, clearance, found) } || isNear
    }

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) {
        target.addOutline(copy())
    }

    override fun toString(): String = (if (isClosed) "closed " else "open ") + points

    companion object {
        /** What [arcIndex] gives for a point that is on no arc. */
        const val NO_ARC: Int = -1

        /** How far the points that stand for an arc may be off it: finer than is drawn, since the arc itself is kept. */
        const val ARC_ERROR: Int = Arc.FINE_ERROR / 5

        internal val NO_ARCS = Point(NO_ARC, NO_ARC)

        internal fun sampled(arc: Arc, error: Int): Polyline {
            val line = arc.toPolyline(error)
            if (line.size > 2) {
                val marks = PointList(line.size)
                repeat(line.size) { marks.add(Point(0, NO_ARC)) }
                line.takeMarks(marks, mutableListOf(arc.withWidth(0)))
            }
            return line
        }

        /**
         * A closed line from points that each carry the arcs they are on: [firstArcs] and [secondArcs] are indices in
         * [source], or [NO_ARC].
         */
        internal fun ofMarked(points: PointList, firstArcs: IntArray, secondArcs: IntArray, source: List<Arc>): Polyline {
            val line = Polyline(points)
            val numbers = mutableMapOf<Int, Int>()
            val arcs = mutableListOf<Arc>()
            fun number(arc: Int) = if (arc == NO_ARC) {
                NO_ARC
            } else {
                numbers.getOrPut(arc) { arcs.add(source[arc]).let { arcs.size - 1 } }
            }
            val marks = PointList(points.size)
            for (i in points.indices) marks.add(Point(number(firstArcs[i]), number(secondArcs[i])))
            if (arcs.isNotEmpty()) line.takeMarks(marks, arcs)
            line.isClosed = true
            line.rotateToArcStart()
            return line
        }
    }

    /** The arcs of a point, for work that takes the line apart and puts it together again with [ofMarked]. */
    internal fun firstArc(index: Int): Int = mark(index).x
    internal fun secondArc(index: Int): Int = mark(index).y

    internal val hasArcs: Boolean get() = marks != null
}

/** A line taken apart at two points. */
class PolylineParts(val before: Polyline, val between: Polyline, val after: Polyline)

/**
 * Where two lines meet. [ours] and [theirs] are the segments, or the corners where the crossing is at one; [theirs] is -1
 * where the other line is a single segment.
 */
data class PolylineCrossing(
    val at: Point,
    val ours: Int,
    val theirs: Int,
    val isOurCorner: Boolean = false,
    val isTheirCorner: Boolean = false,
)

private const val LEAST_TO_INDEX = 32
private const val QUESTIONS_BEFORE_INDEX = 4
internal const val LEAST_TO_TIDY = 3

/** Adds a point, unless it is where the line already ends and [allowDuplicate] is not set. */
fun Polyline.add(p: Point, allowDuplicate: Boolean = false) {
    if (points.isNotEmpty() && !allowDuplicate && points.last() == p) return
    points.add(p)
    marks?.add(Polyline.NO_ARCS)
    changed()
}

fun Polyline.add(x: Int, y: Int) = add(Point(x, y))

fun Polyline.add(other: Polyline) {
    if (other.isEmpty()) return
    val shift = arcs.size
    val from = if (isEmpty() || other.first() != points.last()) 0 else 1
    if (other.marks == null) {
        points.addAll(other.points, from)
        marks?.let { marks -> repeat(other.size - from) { marks.add(Polyline.NO_ARCS) } }
    } else {
        val marks = marksToChange()
        arcsToChange().addAll(other.arcs)
        fun shifted(mark: Point) = Point(
            if (mark.x ==
                Polyline.NO_ARC
            ) {
                Polyline.NO_ARC
            } else {
                mark.x + shift
            },
            if (mark.y == Polyline.NO_ARC) Polyline.NO_ARC else mark.y + shift,
        )
        if (from == 1 && other.isArcSegment(0)) {
            val arc = other.mark(0).x + shift
            val last = marks.last()
            marks[marks.lastIndex] = if (last == Polyline.NO_ARCS) Point(arc, Polyline.NO_ARC) else Point(last.x, arc)
        }
        points.addAll(other.points, from)
        for (i in from until other.size) marks.add(shifted(other.mark(i)))
    }
    changed()
    mergeEnds()
}

/** Adds an arc as points at most [error] off it. The line keeps the arc itself, without its width. */
fun Polyline.add(arc: Arc, error: Int = Polyline.ARC_ERROR) = add(Polyline.sampled(arc, error))

fun Polyline.mirrored(center: Point, flip: Flip): Polyline = mapped({ it.mirrored(center, flip) }, { it.mirrored(center, flip) })

fun Polyline.mirrored(axis: Segment): Polyline = mapped({ axis.reflect(it) }, { it.mirrored(axis) })

fun Polyline.first(): Point = points.first()

fun Polyline.last(): Point = points.last()

fun Polyline.isNotEmpty(): Boolean = points.isNotEmpty()
