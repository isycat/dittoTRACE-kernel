package dittotrace.geometry

import dittotrace.maths.rounded
import dittotrace.maths.roundedHypotenuse
import kotlin.math.abs
import kotlin.math.sqrt

/** The line of a circle, as construction uses it; [Disc] is the filled shape. */
data class Circle(val center: Point, val radius: Int) : Curve {
    /** Whether [p] is on the line, to within [ON_LINE] units. */
    fun contains(p: Point): Boolean {
        val distance = roundedHypotenuse(p.x.toLong() - center.x, p.y.toLong() - center.y)
        return distance in radius.toLong() - ON_LINE..radius.toLong() + ON_LINE
    }

    /** The point of the line nearest to [p]; for the centre it is the one to the right. */
    fun nearestPoint(p: Point): Point {
        val offset = p - center
        return (if (offset == Point.ZERO) Point(1, 0) else offset).resized(radius) + center
    }

    fun nearestPoint(p: RealPoint): RealPoint {
        val middle = center.toReal()
        val offset = p - middle
        return (if (offset.x == 0.0 && offset.y == 0.0) RealPoint(1.0, 0.0) else offset).resized(radius.toDouble()) + middle
    }

    /** The point of the line farthest from [p]; for the centre it is the one to the right. */
    fun farthestPoint(p: Point): Point {
        val offset = center - p
        return (if (offset == Point.ZERO) Point(1, 0) else offset).resized(radius) + center
    }

    /** Where two circles cross: none, one or two points. Circles about one centre have none. */
    fun crossings(other: Circle): PointList {
        val found = PointList(2)
        val dx = other.center.x.toLong() - center.x
        val dy = other.center.y.toLong() - center.y
        val d = roundedHypotenuse(dx, dy)
        val r1 = radius.toLong()
        val r2 = other.radius.toLong()
        if (d == 0L || d > r1 + r2 || d < abs(r1 - r2)) return found
        // With this centre at zero and the other at (d, 0), the crossings are at (x, ±y).
        val x = (d * d + r1 * r1 - r2 * r2) / (2 * d)
        val squared = r1 * r1 - x * x
        if (squared < 0) return found
        val y = sqrt(squared.toDouble()).rounded()
        val angle = Angle.of(dx.toDouble(), dy.toDouble())
        found.add(Point(x.toInt(), y).rotated(-angle) + center)
        if (y != 0) found.add(Point(x.toInt(), -y).rotated(-angle) + center)
        return found
    }

    /** Where the line meets a segment. */
    fun crossings(segment: Segment): PointList {
        val all = lineCrossings(segment)
        val found = PointList(2)
        all.forEach { if (segment.contains(it)) found.add(it) }
        return found
    }

    /** Where the circle meets the endless line through [line]: none, one where they touch, or two. */
    fun lineCrossings(line: Segment): PointList {
        val found = PointList(2)
        val middle = line.lineProjection(center)
        val distance = roundedHypotenuse(middle.x.toLong() - center.x, middle.y.toLong() - center.y)
        if (distance > radius.toLong() + ON_LINE) return found
        if (distance >= radius.toLong() - ON_LINE) {
            found.add(middle)
            return found
        }
        val half = sqrt((radius.toLong() * radius - distance * distance).toDouble()).toInt()
        val offset = (line.b - line.a).resized(half)
        found.add(offset + middle)
        found.add(-offset + middle)
        return found
    }

    companion object {
        /** How far from the line of a circle a point may be and still count as on it. */
        const val ON_LINE: Int = 4

        /**
         * The circle that touches the lines of [first] and [second] and passes through [p]: a fillet, where one is
         * drawn through a point. Null where there is none.
         */
        fun touching(first: Segment, second: Segment, p: Point): Circle? =
            if (first.isNearlyParallelTo(second)) between(first, second, p) else inCorner(first, second, p)

        private fun between(first: Segment, second: Segment, p: Point): Circle? {
            val middle = Segment(first.a, second.lineProjection(first.a)).center
            val radius = (middle - first.a).length
            val centers = Circle(p, radius).lineCrossings(first.parallelThrough(middle))
            return if (centers.isEmpty()) null else Circle(nearer(centers.first(), centers.last(), first.a), radius)
        }

        /** Every circle that touches both sides of a corner is another one scaled about the corner. */
        private fun inCorner(first: Segment, second: Segment, p: Point): Circle? {
            val corner = first.lineCrossing(second) ?: return null
            if (p == corner) return Circle(p, 0)
            val bisector = Segment(corner, arcMiddle(farther(first.a, first.b, corner), farther(second.a, second.b, corner), corner))
            return onBisector(first, second, bisector, p)
        }

        /** The circle through [p] that touches both lines, whose middle is on their [bisector]. */
        private fun onBisector(first: Segment, second: Segment, bisector: Segment, p: Point): Circle? {
            val corner = bisector.a
            val trialCenter = bisector.lineProjection(p)
            val trial = Circle(trialCenter, first.lineDistance(trialCenter))
            val images = trial.lineCrossings(Segment(corner, p))
            if (images.isEmpty()) return null
            val image = nearer(images.first(), images.last(), corner)
            val onFirst = first.lineProjection(trialCenter)
            val onSecond = second.lineProjection(trialCenter)
            // The touching point farther from p loses less to rounding.
            val useFirst = (onFirst - p).squaredLength > (onSecond - p).squaredLength
            val side = if (useFirst) first else second
            val touch = Segment(if (useFirst) onFirst else onSecond, image).parallelThrough(p).lineCrossing(side)
            val center = touch?.let { side.perpendicularThrough(it).lineCrossing(bisector) } ?: return null
            return Circle(center, side.lineDistance(center))
        }

        private fun farther(a: Point, b: Point, from: Point) = if ((a - from).length > (b - from).length) a else b
        private fun nearer(a: Point, b: Point, to: Point) = if ((a - to).length <= (b - to).length) a else b
    }
}
