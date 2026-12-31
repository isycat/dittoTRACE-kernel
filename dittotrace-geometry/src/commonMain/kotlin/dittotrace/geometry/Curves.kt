package dittotrace.geometry

import dittotrace.maths.rounded

/** What construction snaps to, trims and extends. A [Circle], an [Arc] and a [Box] are only their lines here. */
sealed interface Curve

/** How curves meet, where that is not a plain crossing. */
class CurveContact {
    /** Whether a straight line and a round one, or two round ones, touch without crossing. */
    var isTangent: Boolean = false
        internal set

    /** Whether the curves run along each other for a while. */
    var isOverlapping: Boolean = false
        internal set
}

/** Where two curves meet. A corner of a box may come twice. What is found out about [contact] adds to what it holds. */
fun Curve.meetings(other: Curve, contact: CurveContact? = null): List<Point> = when {
    this is Box -> sides().flatMap { it.meetings(other, contact) }
    other is Box -> other.sides().flatMap { meetings(it, contact) }
    this is Ellipse -> crossingsWith(other)
    other is Ellipse -> other.crossingsWith(this)
    isStraight && other.isStraight -> {
        if (contact != null && !contact.isOverlapping && runsAlong(other)) contact.isOverlapping = true
        listOfNotNull(straightCrossing(other))
    }
    isStraight -> straightWithRound(this, other, contact)
    other.isStraight -> straightWithRound(other, this, contact)
    else -> {
        if (contact != null) noteRoundContact(this, other, contact)
        other.roundCrossings(this)
    }
}

/** The point of a curve nearest to [p]; of a box, of its sides. */
fun Curve.nearestOnLine(p: Point): Point = when (this) {
    is Segment -> nearestPoint(p)
    is Line -> nearestPoint(p)
    is Ray -> nearestPoint(p)
    is Circle -> nearestPoint(p)
    is Arc -> nearestPoint(p)
    is Ellipse -> nearestPoint(p)
    is Box -> sides().map { it.nearestPoint(p) }.minBy { it.squaredDistanceTo(p) }
}

/** The box around a curve, or null where the curve has no end. */
fun Curve.limits(): Box? = when (this) {
    is Segment -> Box.ofCorners(a, b)
    is Line, is Ray -> null
    is Circle -> Box(center.x, center.y, center.x, center.y).inflated(radius)
    is Arc -> box
    is Ellipse -> box
    is Box -> this
}

fun List<Curve>.nearestPoint(p: Point): Point? = map { it.nearestOnLine(p) }.minByOrNull { it.squaredDistanceTo(p) }

private val Curve.isStraight: Boolean get() = this is Segment || this is Line || this is Ray

/** A part of a straight curve. */
private val Curve.piece: Segment
    get() = when (this) {
        is Segment -> this
        is Line -> through
        is Ray -> segment
        else -> error("not a straight curve")
    }

/** The whole circle of a round curve. */
private val Curve.around: Circle
    get() = when (this) {
        is Circle -> this
        is Arc -> Circle(center, radius.rounded())
        else -> error("not a round curve")
    }

/** Whether a point of the endless line or the whole circle is on the curve. */
private fun Curve.reaches(p: Point): Boolean = when (this) {
    is Segment -> contains(p)
    is Ray -> contains(p)
    is Arc -> collides(p, 0, null)
    else -> true
}

private fun Curve.straightCrossing(other: Curve): Point? = when {
    this is Segment && other is Segment -> crossing(other)
    this is Ray && other is Ray -> crossing(other)
    this is Line -> other.crossingWithLine(this)
    other is Line -> crossingWithLine(other)
    this is Ray -> crossing(other.piece)
    else -> (other as Ray).crossing(piece)
}

private fun Curve.crossingWithLine(line: Line): Point? = piece.crossing(line.through, endless = true)?.takeIf { reaches(it) }

private fun straightWithRound(straight: Curve, round: Curve, contact: CurveContact?): List<Point> {
    if (contact != null && !contact.isTangent) {
        val touches = round.around.lineCrossings(straight.piece)
        if (touches.size == 1 && straight.reaches(touches.first()) && round.reaches(touches.first())) contact.isTangent = true
    }
    val all = if (round is Arc) round.lineCrossings(straight.piece) else round.around.lineCrossings(straight.piece)
    return all.toList().filter { straight.reaches(it) }
}

private fun Curve.roundCrossings(other: Curve): List<Point> = when {
    this is Arc && other is Arc -> crossings(other)
    this is Arc -> crossings(other.around)
    other is Arc -> other.crossings(around)
    else -> around.crossings(other.around)
}.toList()

private fun noteRoundContact(a: Curve, b: Curve, contact: CurveContact) {
    if (a.around == b.around) {
        val shares = a !is Arc || b !is Arc || a.collides(b.mid, 0, null) || b.collides(a.mid, 0, null)
        if (shares) contact.isOverlapping = true
        return
    }
    val touches = a.around.crossings(b.around)
    if (touches.size == 1 && a.reaches(touches.first()) && b.reaches(touches.first())) contact.isTangent = true
}

private fun Ellipse.crossingsWith(other: Curve): List<Point> = when (other) {
    is Segment -> crossings(other)
    is Line -> crossings(other.through, endless = true)
    is Ray -> crossings(other.segment, endless = true).filter { other.contains(it) }
    is Circle -> crossings(other)
    is Arc -> crossings(other)
    is Ellipse -> crossings(other)
    is Box -> other.sides().flatMap { crossings(it) }
}

/** Whether two straight curves are on one line and share more than a point. */
private fun Curve.runsAlong(other: Curve): Boolean {
    val mine = piece
    if (!mine.isInLineWith(other.piece)) return false
    val (low, high) = extentAlong(mine)
    val (otherLow, otherHigh) = other.extentAlong(mine)
    return minOf(high, otherHigh) - maxOf(low, otherLow) > SHARED_PART
}

/** From where to where a straight curve goes, measured in lengths of [scale]. */
private fun Curve.extentAlong(scale: Segment): Pair<Double, Double> {
    if (this is Line) return Double.NEGATIVE_INFINITY to Double.POSITIVE_INFINITY
    val a = scale.parameterOf(piece.a)
    val b = scale.parameterOf(piece.b)
    return when {
        this is Ray -> if (b > a) a to Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY to a
        else -> minOf(a, b) to maxOf(a, b)
    }
}

/** Where along the segment [p] is: 0 at the start and 1 at the end. */
fun Segment.parameterOf(p: Point): Double = if (isPoint) 0.0 else position(p).toDouble() / squaredLength

private const val SHARED_PART = 1e-7
