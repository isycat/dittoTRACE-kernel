package dittotrace.geometry

import dittotrace.maths.atan2
import dittotrace.maths.rescale
import dittotrace.maths.rounded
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
    private var marks: PointList? = null
    private var arcList: MutableList<Arc>? = null
    private var boxCache: Box? = null

    @Volatile
    private var sideIndex: BoxIndex? = null
    private var questions = 0

    /** How often the points were changed, for what is kept about them elsewhere. */
    internal var changeCount: Int = 0
        private set

    /** The arcs, in the order they are along the line. */
    val arcs: List<Arc> get() = arcList ?: emptyList()

    private var closedNow = closed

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
    fun isNotEmpty(): Boolean = points.isNotEmpty()

    operator fun get(index: Int): Point = points[index]

    fun first(): Point = points.first()
    fun last(): Point = points.last()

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

    private fun takeMarks(marks: PointList?, arcs: MutableList<Arc>?) {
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

    private fun changed() {
        boxCache = null
        sideIndex = null
        questions = 0
        changeCount++
    }

    // Arcs and the points that are on them.

    private fun marksToChange(): PointList = marks ?: PointList(points.size).also { made ->
        repeat(points.size) { made.add(NO_ARCS) }
        marks = made
    }

    private fun arcsToChange(): MutableList<Arc> = arcList ?: mutableListOf<Arc>().also { arcList = it }

    private fun mark(index: Int): Point = marks?.get(index) ?: NO_ARCS

    /** The index in [arcs] of the arc the segment from [index] is on, or [NO_ARC]. */
    fun arcIndex(index: Int): Int {
        val mark = mark(index)
        return if (mark.x != NO_ARC && mark.y != NO_ARC) mark.y else mark.x
    }

    /** Whether one arc ends and another starts at a point. */
    fun isSharedPoint(index: Int): Boolean {
        if (index >= points.size) return false
        val mark = mark(index)
        return mark.x != NO_ARC && mark.y != NO_ARC
    }

    fun isOnArc(index: Int): Boolean = index < points.size && mark(index) != NO_ARCS

    /** Whether the segment from [index] stands for part of an arc. The one between two arcs that do not meet does not. */
    fun isArcSegment(index: Int): Boolean {
        if (marks == null) return false
        var next = index + 1
        if (next >= points.size) {
            if (next != points.size || !isClosed || !isSharedPoint(0)) return false
            next = 0
        }
        return isOnArc(index) && arcIndex(index) == mark(next).x
    }

    fun isArcStart(index: Int): Boolean = isArcSegment(index) && (isSharedPoint(index) || arcs[arcIndex(index)].start == points[index])

    fun isArcEnd(index: Int): Boolean {
        if (index > points.size - 1) return false
        val previous = if (index == 0) points.size - 1 else index - 1
        return isArcSegment(previous) && (isSharedPoint(index) || arcs[arcIndex(index)].end == points[index])
    }

    private inline fun changeMarks(change: (Int) -> Int) {
        val marks = marks ?: return
        for (i in 0 until marks.size) {
            val mark = marks[i]
            if (mark != NO_ARCS) marks[i] = Point(change(mark.x), change(mark.y))
        }
    }

    /** Leaves an arc's points where they are and forgets that they stand for it. */
    private fun forgetArc(index: Int) {
        val arcs = arcList ?: return
        if (index >= arcs.size) return
        val marks = marksToChange()
        for (i in 0 until marks.size) {
            val mark = marks[i]
            if (mark == NO_ARCS) continue
            fun kept(arc: Int) = if (arc == index) {
                NO_ARC
            } else if (arc > index) {
                arc - 1
            } else {
                arc
            }
            val first = kept(mark.x)
            val second = kept(mark.y)
            marks[i] = if (first == NO_ARC) Point(second, NO_ARC) else Point(first, second)
        }
        arcs.removeAt(index)
        if (arcs.isEmpty()) {
            this.marks = null
            arcList = null
        }
        fixClosingArc()
    }

    /** Forgets every arc, leaving straight lines. */
    fun forgetArcs() {
        marks = null
        arcList = null
    }

    /** Turns the points until the first is not in the middle of an arc. */
    private fun rotateToArcStart() {
        val marks = marks ?: return
        if (points.size <= 1) return
        var turns = 0
        while (turns <= points.size && arcIndex(lastIndexBack(turns)) != NO_ARC && !startsArcRound(lastIndexBack(turns))) turns++
        if (turns == 0 || turns > points.size) return
        points.rotateLeft(points.size - turns)
        marks.rotateLeft(marks.size - turns)
    }

    /** Whether the arc of a point goes on from there, over the end of the line too. */
    private fun startsArcRound(index: Int): Boolean =
        arcIndex(index) == mark((index + 1) % points.size).x && (isSharedPoint(index) || arcs[arcIndex(index)].start == points[index])

    private fun lastIndexBack(turns: Int) = (points.size - turns) % points.size

    private fun mergeEnds() {
        if (isClosed) {
            if (points.size > 1 && points.first() == points.last()) {
                val marks = marks
                if (marks != null) {
                    val arc = arcIndex(marks.size - 1)
                    if (arc != NO_ARC) marks[0] = Point(arc, marks.first().x)
                    marks.removeLast()
                }
                points.removeLast()
                rotateToArcStart()
            }
        } else if (points.size > 1 && isSharedPoint(0)) {
            val marks = marksToChange()
            points.add(points.first())
            marks.add(Point(marks.first().x, NO_ARC))
            marks[0] = Point(marks.first().y, NO_ARC)
        }
    }

    /** Only a shared first point can carry the closing segment of an arc, so an arc that lost it is forgotten. */
    private fun fixClosingArc() {
        if (!isClosed || points.size < 2 || isSharedPoint(0)) return
        val arc = arcIndex(points.size - 1)
        if (arc != NO_ARC && arcs[arc].end != points.last()) forgetArc(arc)
    }

    /**
     * Whether an arc cut down to a [piece] still passes through its points, walked from [from] in steps of [step]: off by
     * no more than twice what the whole arc is, and by no more than a micron where the whole arc is that close.
     */
    private fun pieceFits(whole: Arc, piece: Arc, from: Int, step: Int): Boolean {
        fun offset(arc: Arc, p: Point) = abs((p.toReal() - arc.center.toReal()).length - arc.radius)
        val farEnd = if (step > 0) piece.end else piece.start
        var wholeOff = 0.0
        var pieceOff = 0.0
        var i = from
        repeat(points.size) {
            wholeOff = maxOf(wholeOff, offset(whole, points[i]))
            pieceOff = maxOf(pieceOff, offset(piece, points[i]))
            if (points[i] == farEnd) return pieceOff <= 2 * wholeOff + 1 && (wholeOff > MICRON || pieceOff <= MICRON)
            i = (i + step).mod(points.size)
        }
        return false
    }

    /** Cuts the arc a point is on in two there. With [shared] both pieces hold the point, else the first ends one before. */
    private fun splitArc(index: Int, shared: Boolean = false) {
        if ((!isSharedPoint(index) && isArcStart(index)) || !isOnArc(index)) return
        val marks = marksToChange()
        val arcs = arcsToChange()
        if (isSharedPoint(index) || isArcEnd(index)) {
            if (shared || index == 0) return
            val first = marks[index].x
            val whole = arcs[first]
            val newEnd = points[index - 1]
            val piece = Arc.ofCenter(whole.start, newEnd, whole.center, whole.isClockwise)
            if (newEnd == whole.start || whole.start == whole.end || !pieceFits(whole, piece, index - 1, -1)) {
                forgetArc(first)
                return
            }
            arcs[first] = piece
            marks[index] = Point(marks[index].y, NO_ARC)
            return
        }
        val current = arcIndex(index)
        val whole = arcs[current]
        if (whole.start == whole.end) {
            forgetArc(current)
            return
        }
        val firstEnd = if (shared) index else index - 1
        val before = Arc.ofCenter(whole.start, points[firstEnd], whole.center, whole.isClockwise)
        val after = Arc.ofCenter(points[index], whole.end, whole.center, whole.isClockwise)
        val previousIsOnArc = index > 0 && arcIndex(index - 1) == current
        val keepFirst = shared || (points[firstEnd] != whole.start && previousIsOnArc)
        when {
            !pieceFits(whole, after, index, 1) || (keepFirst && !pieceFits(whole, before, firstEnd, -1)) -> forgetArc(current)
            !shared && points[firstEnd] == whole.start -> {
                // The cut is on the first segment, so the point before it is no longer on the arc.
                val mark = marks[index - 1]
                marks[index - 1] = if (isSharedPoint(index - 1)) Point(mark.x, NO_ARC) else Point(NO_ARC, mark.y)
                arcs[current] = after
                fixClosingArc()
            }
            !keepFirst -> arcs[current] = after
            else -> insertPiece(current, before, after, if (shared) index + 1 else index, if (shared) index else NO_ARC)
        }
    }

    private fun insertPiece(current: Int, before: Arc, after: Arc, firstOfSecond: Int, sharedIndex: Int) {
        val marks = marksToChange()
        val arcs = arcsToChange()
        arcs[current] = before
        arcs.add(current + 1, after)
        // A shared first point of a closed line is where the closing arc ends.
        val firstIsEnd = isSharedPoint(0)
        for (i in 0 until marks.size) {
            val mark = marks[i]
            if (mark == NO_ARCS) continue
            val inSecond = i >= firstOfSecond
            val x = if (mark.x > current || (mark.x == current && (inSecond || (i == 0 && firstIsEnd)))) mark.x + 1 else mark.x
            val y = if (mark.y > current || (mark.y == current && inSecond)) mark.y + 1 else mark.y
            marks[i] = Point(x, y)
        }
        if (sharedIndex != NO_ARC) marks[sharedIndex] = Point(marks[sharedIndex].x, current + 1)
    }

    // Building and changing.

    /** Adds a point, unless it is where the line already ends and [allowDuplicate] is not set. */
    fun add(p: Point, allowDuplicate: Boolean = false) {
        if (points.isNotEmpty() && !allowDuplicate && points.last() == p) return
        points.add(p)
        marks?.add(NO_ARCS)
        changed()
    }

    fun add(x: Int, y: Int) = add(Point(x, y))

    fun add(other: Polyline) {
        if (other.isEmpty()) return
        val shift = arcs.size
        val from = if (isEmpty() || other.first() != points.last()) 0 else 1
        if (other.marks == null) {
            points.addAll(other.points, from)
            marks?.let { marks -> repeat(other.size - from) { marks.add(NO_ARCS) } }
        } else {
            val marks = marksToChange()
            arcsToChange().addAll(other.arcs)
            fun shifted(mark: Point) =
                Point(if (mark.x == NO_ARC) NO_ARC else mark.x + shift, if (mark.y == NO_ARC) NO_ARC else mark.y + shift)
            if (from == 1 && other.isArcSegment(0)) {
                val arc = other.mark(0).x + shift
                val last = marks.last()
                marks[marks.lastIndex] = if (last == NO_ARCS) Point(arc, NO_ARC) else Point(last.x, arc)
            }
            points.addAll(other.points, from)
            for (i in from until other.size) marks.add(shifted(other.mark(i)))
        }
        changed()
        mergeEnds()
    }

    /** Adds an arc as points at most [error] off it. The line keeps the arc itself, without its width. */
    fun add(arc: Arc, error: Int = ARC_ERROR) = add(sampled(arc, error))

    fun insert(index: Int, p: Point) {
        if (index == points.size) {
            add(p)
            return
        }
        if (index > 0 && isOnArc(index)) splitArc(index)
        // A point put before a shared first point lands on the last segment of the closing arc.
        if (index == 0 && isClosed && isSharedPoint(0)) {
            val marks = marksToChange()
            marks[0] = Point(marks[0].y, NO_ARC)
            fixClosingArc()
        }
        points.insert(index, p)
        marks?.insert(index, NO_ARCS)
        changed()
    }

    fun insert(index: Int, arc: Arc, error: Int = ARC_ERROR) {
        if (index > 0 && isOnArc(index)) splitArc(index)
        var position = arcs.size
        for (i in points.size - 1 downTo index) {
            val mark = mark(i)
            if (mark != NO_ARCS) position = maxOf(mark.x, mark.y)
        }
        val marks = marksToChange()
        changeMarks { if (it >= position) it + 1 else it }
        arcsToChange().add(position, arc.withWidth(0))
        val line = arc.toPolyline(error)
        points.insertAll(index, line.points)
        val newMarks = PointList(line.size)
        repeat(line.size) { newMarks.add(Point(position, NO_ARC)) }
        marks.insertAll(index, newMarks)
        changed()
    }

    fun replace(from: Int, to: Int, p: Point) {
        remove(from, to)
        insert(from, p)
    }

    /** Puts [line] in place of the points from [from] to [to], both included. */
    fun replace(from: Int, to: Int, line: Polyline) {
        var start = from
        var end = to
        val added = line.copy()
        if (added.isNotEmpty() && added.first() == points[start]) {
            start++
            added.remove(0)
        }
        if (added.isNotEmpty() && added.last() == points[end] && end > 0) {
            end--
            added.remove(added.lastIndex)
        }
        remove(start, end)
        if (added.isEmpty()) return
        val shift = arcs.size
        points.insertAll(start, added.points)
        val addedMarks = added.marks
        if (marks != null || addedMarks != null) {
            added.changeMarks { if (it == NO_ARC) NO_ARC else it + shift }
            val marks = marks ?: PointList().also { made ->
                repeat(points.size - added.size) { made.add(NO_ARCS) }
                marks = made
            }
            marks.insertAll(start, addedMarks ?: added.marksToChange())
            if (added.arcs.isNotEmpty()) arcsToChange().addAll(added.arcs)
        }
        changed()
    }

    fun remove(index: Int) = remove(index, index)

    /** Removes the points from [from] to [to], both included. Arcs that lose some of their points are cut there. */
    fun remove(from: Int, to: Int) {
        // A point shared by the first and last arc is two points while the line is open.
        val closed = isClosed
        isClosed = false
        removeOpen(from, to)
        isClosed = closed
    }

    private fun removeOpen(from: Int, to: Int) {
        var start = from
        var end = to
        if (start >= points.size || end >= points.size || start > end) return
        if (marks != null) {
            if (!isArcStart(start) && isOnArc(start)) splitArc(start)
            if (isSharedPoint(start)) start++
            if (!isArcEnd(end) && isOnArc(end) && end < points.size - 1) splitArc(end + 1, shared = true)
            if (isSharedPoint(end)) end--
            if (start > end) return
            forgetArcsWithin(start, end)
        }
        points.removeRange(start, end + 1)
        marks?.removeRange(start, end + 1)
        changed()
    }

    private fun forgetArcsWithin(start: Int, end: Int) {
        val lost = mutableSetOf<Int>()
        for (i in start..end) {
            val mark = mark(i)
            if (isSharedPoint(i) && i == start) {
                lost.add(mark.y)
            } else if (isSharedPoint(i) && i == end) {
                lost.add(mark.x)
            } else {
                lost.add(mark.x)
                lost.add(mark.y)
            }
        }
        lost.remove(NO_ARC)
        for (arc in lost.sortedDescending()) forgetArc(arc)
    }

    /** Removes the point, or the whole arc it is on. */
    fun removeShape(index: Int) {
        if (index !in indices) return
        if (!isOnArc(index)) {
            remove(index)
            return
        }
        val arc = arcIndex(index)
        var start = index
        if (!isArcStart(start)) while (start > 0 && arcIndex(start - 1) == arc) start--
        val end = if (!isArcEnd(index) || start == index) nextShape(index) else index
        remove(start, if (end < 0) lastIndex else end)
    }

    /** Moves a point. An arc it is on is forgotten. */
    fun setPoint(index: Int, p: Point) {
        points[index] = p
        while (isOnArc(index)) {
            val mark = mark(index)
            forgetArc(if (mark.x != NO_ARC) mark.x else mark.y)
        }
        changed()
    }

    /** The index where the arc or segment after the one at [index] starts, or -1 where it is the last. */
    fun nextShape(index: Int): Int {
        val last = points.size - 1
        if (index < 0 || index >= last) return -1
        if (!isOnArc(index)) {
            return if (index == last - 1) {
                if (isClosed) last else -1
            } else {
                index + 1
            }
        }
        val arc = arcIndex(index)
        var next = index
        while (next < last && arcIndex(next) == arc) next++
        val mark = mark(next)
        val stillOnArc = mark.x == arc || mark.y == arc
        // The last point of the arc is wanted, not the one after it.
        if (next - index > 1 && !stillOnArc) next--
        return if (next == last && (!isClosed || isArcSegment(next))) -1 else next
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

    fun reversed(): Polyline {
        val line = Polyline(points.copy().also { it.reverse() }, width = width)
        val marks = marks
        if (marks != null) {
            val turned = marks.copy()
            turned.reverse()
            val count = arcs.size
            for (i in 0 until turned.size) {
                val mark = turned[i]
                if (mark == NO_ARCS) continue
                turned[i] = if (mark.y == NO_ARC) Point(count - mark.x - 1, NO_ARC) else Point(count - mark.y - 1, count - mark.x - 1)
            }
            line.takeMarks(turned, arcs.asReversed().mapTo(mutableListOf()) { it.reversed })
        }
        line.closedNow = isClosed
        return line
    }

    /** The part from [from] to [to], both included. An arc that is cut comes back as the arc of its part. */
    fun slice(from: Int, to: Int = lastIndex, error: Int = ARC_ERROR): Polyline {
        val part = Polyline()
        if (marks == null) {
            for (i in from..to) part.add(points[i])
            return part
        }
        var i = from
        if (isArcSegment(from) && !isArcStart(from)) {
            if (from == to) return part.also { it.add(points[from]) }
            i += part.addCutArc(this, from, to)
        }
        val first = i
        while (i != -1 && i <= to) {
            val next = nextShape(i)
            if (isArcStart(i)) {
                if ((next < 0 && to != lastIndex) || next > to) {
                    if (i == to) part.add(points[i]) else part.addCutArc(this, i, to)
                    return part
                }
                part.add(arcs[arcIndex(i)], error)
                if (next < 0) return part
            } else {
                if (i == first) part.add(points[i])
                val nextIsArc = next >= 0 && isArcSegment(next)
                if (!nextIsArc && i < segmentCount && i < to) part.add(segment(i).b)
            }
            i = next
        }
        return part
    }

    /** Adds the points of [line]'s arc from [from] to at most [to] with the arc through them; returns how many they are. */
    private fun addCutArc(line: Polyline, from: Int, to: Int): Int {
        val index = line.arcIndex(from)
        val arc = line.arcs[index]
        val marks = marksToChange()
        val arcs = arcsToChange()
        var i = from
        while (i <= to && line.arcIndex(i) == index) {
            points.add(line.points[i])
            marks.add(Point(arcs.size, NO_ARC))
            i++
        }
        val last = if (from == 0 || line.isArcStart(from)) line.points[to] else points.last()
        arcs.add(Arc.ofCenter(line.points[from], last, arc.center, arc.isClockwise))
        changed()
        return i - from
    }

    /**
     * Makes the point of the line nearest to [p] one of its points and returns its index, or -1 where the line does not
     * pass [p]. With [exact], a point that is already at [p] is the answer.
     */
    fun splitAt(p: Point, exact: Boolean = false): Int {
        val found = indexOf(p)
        if (found >= 0 && exact) return found
        var least = 2
        var at = -1
        for (i in 0 until segmentCount) {
            val segment = segment(i)
            val distance = segment.distanceTo(p)
            // A point very close to one that is there would make a slight dent.
            if (distance < least && segment.a != p && segment.b != p) {
                least = distance
                if (found < 0 || i < found) at = i
            }
        }
        if (at < 0) at = found
        if (at < 0 || points[at] == p) return at
        val index = at + 1
        if (isArcSegment(at)) {
            val arc = arcIndex(at)
            points.insert(index, p)
            marksToChange().insert(index, Point(arc, NO_ARC))
            changed()
            splitArc(index, shared = true)
        } else {
            insert(index, p)
        }
        return index
    }

    /** Splits the line at the points nearest to [start] and [end] into what is before, between and after them. */
    fun splitBetween(start: Point, end: Point): PolylineParts {
        val to = nearestPoint(end, allowInsideArcs = false)
        val from = nearestPoint(start, allowInsideArcs = false)
        var line = copy()
        line.splitAt(to, exact = true)
        line.splitAt(from, exact = true)
        if (line.indexOf(from) > line.indexOf(to)) line = line.reversed()
        val first = line.indexOf(from)
        val last = line.indexOf(to)
        return PolylineParts(line.slice(0, first), line.slice(first, last), line.slice(last))
    }

    fun indexOf(p: Point, tolerance: Int = 0): Int {
        if (tolerance == 0) return points.indexOf(p)
        for (i in points.indices) if ((points[i] - p).length <= tolerance) return i
        return -1
    }

    /** The first segment within [tolerance] of [p], or -1. */
    fun segmentAt(p: Point, tolerance: Int = 1): Int {
        for (i in 0 until segmentCount) if (segment(i).distanceTo(p) <= tolerance) return i
        return -1
    }

    // Moving.

    override fun moved(offset: Point): Polyline = mapped({ it + offset }, { it.moved(offset) })

    override fun rotated(angle: Angle, center: Point): Polyline = mapped({ it.rotated(center, angle) }, { it.rotated(angle, center) })

    fun mirrored(center: Point, flip: Flip): Polyline = mapped({ it.mirrored(center, flip) }, { it.mirrored(center, flip) })

    fun mirrored(axis: Segment): Polyline = mapped({ axis.reflect(it) }, { it.mirrored(axis) })

    private inline fun mapped(point: (Point) -> Point, arc: (Arc) -> Arc): Polyline {
        val line = copy()
        for (i in line.points.indices) line.points[i] = point(line.points[i])
        line.arcList?.let { arcs -> for (i in arcs.indices) arcs[i] = arc(arcs[i]) }
        line.changed()
        return line
    }

    // Tidying.

    /** Drops points that repeat the one before, keeping at least two. */
    fun removeDuplicates() {
        if (dropDuplicates()) changed()
    }

    private fun dropDuplicates(): Boolean {
        if (points.size < LEAST_TO_TIDY) return false
        if (points.size == LEAST_TO_TIDY) {
            if (points[0] == points[1] || points[1] == points[2]) remove(1)
            return false
        }
        var kept = 0
        var i = 0
        val marks = marks
        while (i < points.size) {
            var j = i + 1
            while (j < points.size && points[i] == points[j] && (mark(i) == mark(j) || mark(i) == NO_ARCS || mark(j) == NO_ARCS)) j++
            if (marks != null) marks[kept] = if (marks[i] == NO_ARCS) marks[j - 1] else marks[i]
            points[kept++] = points[i]
            i = j
        }
        points.truncate(kept)
        marks?.truncate(kept)
        return true
    }

    /** Drops points that are within [tolerance] of a straight line between the ones kept. Arcs stay as they are. */
    fun simplify(tolerance: Int = 0) {
        val count = points.size
        if (count < LEAST_TO_TIDY) return
        val keptPoints = PointList(count)
        val keptMarks = if (marks == null) null else PointList(count)
        fun keep(index: Int) {
            keptPoints.add(points[index])
            keptMarks?.add(mark(index))
        }
        var start = 0
        while (start < count) {
            keep(start)
            if (!isClosed && start == count - 2) break
            var end = (start + 2) % count
            while (end != start && (end > start || isClosed) && isStraightBetween(start, end, tolerance)) end = (end + 1) % count
            if (end == (start + 2) % count) {
                start++
            } else {
                val next = (end + count - 1) % count
                if (next <= start) break
                start = next
            }
        }
        if (keptPoints.size == 1 || (!isClosed && points.last() != keptPoints.last())) keep(count - 1)
        points.clear()
        points.addAll(keptPoints)
        marks = keptMarks
        changed()
    }

    private fun isStraightBetween(start: Int, end: Int, tolerance: Int): Boolean {
        val count = points.size
        var i = (start + 1) % count
        while (i != end) {
            if (mark(i).x != NO_ARC || !hitsSegment(points[i], points[start], points[end], tolerance)) return false
            i = (i + 1) % count
        }
        return true
    }

    /**
     * Drops repeated points and, unless [keepInLine], the ones in line with their neighbours. It goes through the points
     * once and measures each against the last one kept, which the router's results depend on.
     */
    fun simplifyOnce(keepInLine: Boolean = false): Polyline {
        if (!dropDuplicates()) return this
        changed()
        val from = points.copy()
        val fromMarks = marks?.copy()
        val count = from.size
        points.clear()
        marks?.clear()
        fun keep(index: Int) {
            points.add(from[index])
            if (fromMarks != null) marks?.add(fromMarks[index])
        }
        fun isFree(index: Int) = fromMarks == null || fromMarks[index] == NO_ARCS
        var i = 0
        while (i < count - 2) {
            val start = from[i]
            var n = i
            if (!keepInLine && isFree(i) && isFree(i + 1)) {
                while (n < count - 2) {
                    val reach = Segment(start, from[n + 2])
                    if (reach.lineDistance(from[n + 1]) > 1 && !reach.isInLineWith(Segment(start, from[n + 1]))) break
                    n++
                }
            }
            keep(i)
            i = maxOf(i, n)
            if (n == count - 2) {
                keep(count - 1)
                return this
            }
            i++
        }
        if (count > 1) keep(count - 2)
        keep(count - 1)
        return this
    }

    // Measuring.

    /** The length along the line, arcs measured as arcs. */
    val length: Long get() {
        var sum = 0L
        for (i in 0 until segmentCount) if (!isArcSegment(i)) sum += segment(i).length
        for (arc in arcs) sum = (sum + arc.length).toLong()
        return sum
    }

    /** The length along the line to [p], on the segment [index] or the first one that passes [p]; -1 where none does. */
    fun lengthTo(p: Point, index: Int = -1): Int {
        var sum = 0
        for (i in 0 until segmentCount) {
            val segment = segment(i)
            val here = when {
                index < 0 -> segment.contains(p)
                index == segmentCount -> i == segmentCount - 1
                else -> i == index
            }
            if (here) return sum + (p - segment.a).length
            sum += segment.length
        }
        return -1
    }

    /** The point [distance] along the line, or its end where that is past it. */
    fun pointAlong(distance: Int): Point {
        if (distance == 0) return points.first()
        var sum = 0
        for (i in 0 until segmentCount) {
            val segment = segment(i)
            val length = segment.length
            if (sum + length >= distance) return segment.a + (segment.b - segment.a).resized(distance - sum)
            sum += length
        }
        return points.last()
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
    private fun indexedSides(): BoxIndex? {
        if (points.size < LEAST_TO_INDEX) return null
        sideIndex?.let { return it }
        if (questions < QUESTIONS_BEFORE_INDEX) {
            questions++
            return null
        }
        return BoxIndex.ofSides(points, isClosed).also { sideIndex = it }
    }

    /** Offers the pair of [p] and the place nearest to it on the first of the sides that are nearest. */
    internal fun offerNearest(p: Point, best: NearestPair) =
        offerNearest(best, Box.ofCorners(p, p), { it.squaredDistanceTo(p) }) { side, squared ->
            best.set(p, side.nearestPoint(p), squared)
        }

    /** Offers the pair of places, on [segment] and here, that are nearest to each other. */
    internal fun offerNearest(segment: Segment, best: NearestPair) =
        offerNearest(best, Box.ofCorners(segment.a, segment.b), { it.squaredDistanceTo(segment) }) { side, squared ->
            val here = side.nearestPoint(segment)
            best.set(segment.nearestPoint(here), here, squared)
        }

    private inline fun offerNearest(best: NearestPair, box: Box, distance: (Segment) -> Long, take: (Segment, Long) -> Unit) {
        val index = indexedSides()
        var least = best.squaredDistance
        var nearest = -1
        if (index == null) {
            for (i in 0 until segmentCount) {
                val squared = distance(segment(i))
                if (squared >= least) continue
                least = squared
                nearest = i
            }
        } else {
            index.forEachWithin(box, { least }) { i ->
                val squared = distance(segment(i))
                if (squared < least || (squared == least && i < nearest)) {
                    least = squared
                    nearest = i
                }
            }
        }
        if (nearest >= 0) take(segment(nearest), least)
    }

    fun isOnEdge(p: Point, accuracy: Int = 0): Boolean = edgeAt(p, accuracy) >= 0

    /** The first segment that passes within [accuracy] of [p], or -1. */
    fun edgeAt(p: Point, accuracy: Int = 0): Int {
        val squared = (accuracy + 1L) * (accuracy + 1L)
        if (points.size == 1) return if (points[0].squaredDistanceTo(p) <= squared) 0 else -1
        for (i in 0 until segmentCount) {
            val segment = segment(i)
            if (segment.a == p || segment.b == p || segment.squaredDistanceTo(p) <= squared) return i
        }
        return -1
    }

    /** Whether the line passes within [distance] of [p]. */
    fun isNear(p: Point, distance: Int): Boolean {
        if (points.size == 1) return points[0].distanceTo(p) <= distance
        for (i in 0 until segmentCount) {
            val segment = segment(i)
            if (segment.a == p || segment.b == p || segment.distanceTo(p) <= distance) return true
        }
        return false
    }

    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long {
        if (isClosed && !outlineOnly && contains(p)) return 0
        var least = Long.MAX_VALUE
        for (i in 0 until segmentCount) least = minOf(least, segment(i).squaredDistanceTo(p))
        return least
    }

    /** The first of the segments nearest to [p]. */
    fun nearestSegment(p: Point): Int {
        var least = Int.MAX_VALUE
        var nearest = 0
        for (i in 0 until segmentCount) {
            val distance = segment(i).distanceTo(p)
            if (distance < least) {
                least = distance
                nearest = i
            }
        }
        return nearest
    }

    /** The point of the line nearest to [p]. Without [allowInsideArcs], one on an arc is moved to the arc's nearer end. */
    fun nearestPoint(p: Point, allowInsideArcs: Boolean = true): Point {
        if (isEmpty()) return Point.ZERO
        if (points.size == 1) return points[0]
        val nearest = nearestSegment(p)
        val segment = segment(nearest)
        if (allowInsideArcs || nearest == 0 || !isArcSegment(nearest)) return segment.nearestPoint(p)
        val end = if ((segment.a - p).length > (segment.b - p).length) nearest + 1 else nearest
        if (end < size && (isArcStart(end) || isArcEnd(end))) return points[end]
        val arc = arcs[arcIndex(nearest)]
        return if ((arc.start - p).length > (arc.end - p).length) arc.end else arc.start
    }

    /** The point of the line, among those it is made of, nearest to the endless line through [line]. */
    fun nearestCornerTo(line: Segment): Point {
        var least = Int.MAX_VALUE
        var nearest = Point.ZERO
        points.forEach {
            val distance = line.lineDistance(it)
            if (distance < least) {
                least = distance
                nearest = it
            }
        }
        return nearest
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

    // Crossings.

    fun crosses(segment: Segment): Boolean {
        val box = Box.ofCorners(segment.a, segment.b)
        for (i in 0 until segmentCount) {
            val side = segment(i)
            if (box.intersects(Box.ofCorners(side.a, side.b)) && side.crosses(segment)) return true
        }
        return false
    }

    fun crosses(other: Polyline): Boolean = crossings(other).isNotEmpty()

    /** Where the line meets [segment], in order from its first end. */
    fun crossings(segment: Segment): List<PolylineCrossing> {
        val found = mutableListOf<PolylineCrossing>()
        for (i in 0 until segmentCount) {
            val at = segment(i).crossing(segment) ?: continue
            found.add(PolylineCrossing(at, i, -1))
        }
        found.sortBy { it.at.squaredDistanceTo(segment.a) }
        return found
    }

    /**
     * Where the two lines meet, in the order of this one. Where they run along each other, the ends of what they share
     * are found, unless [properOnly] leaves those out.
     */
    fun crossings(other: Polyline, properOnly: Boolean = false): List<PolylineCrossing> {
        val found = mutableListOf<PolylineCrossing>()
        if (segmentCount == 0 || other.segmentCount == 0) return found
        val reach = other.points.box
        val sides = Array(other.segmentCount) { other.segment(it) }
        val order = sides.indices.sortedBy { minOf(sides[it].a.x, sides[it].b.x) }
        for (i in 0 until segmentCount) {
            val mine = segment(i)
            val box = Box.ofCorners(mine.a, mine.b)
            if (!box.intersects(reach)) continue
            for (k in order) {
                val its = sides[k]
                if (minOf(its.a.x, its.b.x) > box.right) break
                if (maxOf(its.a.x, its.b.x) < box.left || maxOf(its.a.y, its.b.y) < box.top ||
                    minOf(its.a.y, its.b.y) > box.bottom
                ) {
                    continue
                }
                addCrossings(mine, i, its, k, properOnly, found)
            }
        }
        return found
    }

    private fun addCrossings(mine: Segment, i: Int, its: Segment, k: Int, properOnly: Boolean, found: MutableList<PolylineCrossing>) {
        if (!properOnly && mine.isInLineWith(its)) {
            if (mine.contains(its.a)) found.add(PolylineCrossing(its.a, i, k, isTheirCorner = true))
            if (mine.contains(its.b)) found.add(PolylineCrossing(its.b, i, k + 1, isTheirCorner = true))
            if (its.contains(mine.a)) found.add(PolylineCrossing(mine.a, i, k, isOurCorner = true))
            if (its.contains(mine.b)) found.add(PolylineCrossing(mine.b, i + 1, k, isOurCorner = true))
            return
        }
        val at = mine.crossing(its) ?: return
        found.add(
            PolylineCrossing(
                at,
                if (at == mine.b) i + 1 else i,
                if (at == its.b) k + 1 else k,
                isOurCorner = at == mine.a || at == mine.b,
                isTheirCorner = at == its.a || at == its.b,
            ),
        )
    }

    /** The first place where the line touches or crosses itself, by the order of its segments, or null. */
    fun selfCrossing(): PolylineCrossing? {
        val count = segmentCount
        if (count < 2) return null
        val order = (0 until count).sortedBy { minOf(points[it].x, segment(it).b.x) }
        var best: PolylineCrossing? = null
        val active = mutableListOf<Int>()
        for (k in order) {
            val side = segment(k)
            val left = minOf(side.a.x, side.b.x) - TOUCH_REACH
            active.removeAll { maxOf(points[it].x, segment(it).b.x) < left }
            for (other in active) {
                val first = minOf(k, other)
                val second = maxOf(k, other)
                val known = best
                if (known != null && (first > known.ours || (first == known.ours && second > known.theirs))) continue
                selfCrossing(first, second)?.let { best = it }
            }
            active.add(k)
        }
        return best
    }

    private fun selfCrossing(first: Int, second: Int): PolylineCrossing? {
        val a = segment(first)
        val b = segment(second)
        val boxes = Box.ofCorners(a.a, a.b).inflated(TOUCH_REACH)
        if (!boxes.intersects(Box.ofCorners(b.a, b.b))) return null
        val at = if (first + 1 != second && a.contains(b.a)) {
            b.a
        } else if (a.contains(b.b) && !(isClosed && first == 0 && second == segmentCount - 1)) {
            b.b
        } else {
            a.crossing(b, ignoreEnds = true)
        }
        return at?.let { PolylineCrossing(it, first, second) }
    }

    /** [selfCrossing] with arcs taken as arcs and not as their straight lines. */
    fun selfCrossingWithArcs(): PolylineCrossing? {
        if (arcs.isEmpty()) return selfCrossing()
        val starts = mutableListOf<Int>()
        var next = 0
        while (next != -1) {
            starts.add(next)
            next = nextShape(next)
        }
        fun boxOf(index: Int) = arcIndex(index).let { arc ->
            if (arc == NO_ARC) segment(index).let { Box.ofCorners(it.a, it.b) } else arcs[arc].box
        }
        val boxes = starts.map { boxOf(it) }
        for (i in starts.indices) {
            for (k in i + 1 until starts.size) {
                if (!boxes[i].intersects(boxes[k])) continue
                val first = starts[i]
                val second = starts[k]
                val firstArc = arcIndex(first)
                val secondArc = arcIndex(second)
                val at = when {
                    firstArc == NO_ARC && secondArc == NO_ARC -> selfCrossing(first, second)?.at
                    secondArc == NO_ARC -> crossingOf(arcs[firstArc], segment(second))
                    firstArc == NO_ARC -> crossingOf(arcs[secondArc], segment(first))
                    else -> crossingOf(arcs[firstArc], arcs[secondArc])
                }
                if (at != null) return PolylineCrossing(at, first, second)
            }
        }
        return null
    }

    private fun crossingOf(arc: Arc, segment: Segment): Point? {
        val contact = Contact()
        arc.circle.crossings(segment).forEach {
            val shared = (arc.end == segment.a && isClose(it, segment.a)) || (segment.b == arc.start && isClose(it, segment.b))
            if (!shared && arc.collides(it, 0, contact)) return contact.at
        }
        return null
    }

    private fun crossingOf(first: Arc, second: Arc): Point? {
        first.crossings(second).forEach {
            val shared = (first.end == second.start && isClose(it, first.end)) || (second.end == first.start && isClose(it, second.end))
            if (!shared) return it
        }
        return null
    }

    private fun isClose(a: Point, b: Point) = a.squaredDistanceTo(b) <= 2

    // Comparing.

    /** Whether the points are the same, arcs left out. */
    fun samePoints(other: Polyline): Boolean = points == other.points

    /**
     * Whether the lines look the same once simplified, each point within [tolerance]. With [anyStart] a closed line may
     * start at another point or go the other way.
     */
    fun looksLike(other: Polyline, anyStart: Boolean = false, tolerance: Int = 0): Boolean {
        val mine = copy().also { it.simplify() }.points
        val its = other.copy().also { it.simplify() }.points
        if (mine.size != its.size) return false
        val a = if (anyStart) aroundMiddle(mine) else mine.toList()
        val b = if (anyStart) aroundMiddle(its) else its.toList()
        return a.indices.all { abs(a[it].x - b[it].x) <= tolerance && abs(a[it].y - b[it].y) <= tolerance }
    }

    private fun aroundMiddle(points: PointList): List<Point> {
        var x = 0.0
        var y = 0.0
        points.forEach {
            x += it.x
            y += it.y
        }
        return points.toList().sortedBy { atan2(it.y - y / points.size, it.x - x / points.size) }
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

        private val NO_ARCS = Point(NO_ARC, NO_ARC)

        private fun sampled(arc: Arc, error: Int): Polyline {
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
private const val LEAST_TO_TIDY = 3
private const val MICRON = 1000.0
private const val HALF = 0.5

/** How far a segment's box reaches so that points that count as on it are in it. */
private const val TOUCH_REACH = 2
