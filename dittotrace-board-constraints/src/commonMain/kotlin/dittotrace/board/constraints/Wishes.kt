package dittotrace.board.constraints

import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Ellipse
import dittotrace.geometry.Line
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.nearestOnLine
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.snapping.SnapPlace
import dittotrace.solver.Apart
import dittotrace.solver.Distance
import dittotrace.solver.LineAt
import dittotrace.solver.OnLine
import dittotrace.solver.PointAt
import dittotrace.solver.RelationSystem
import dittotrace.solver.Same

/** What a solution of [numbers] is to come near to besides what it must meet. The [turned] items shall keep their length. */
internal class Wishes(private val bodies: Map<Uuid, Body>, private val numbers: Numbers, private val turned: Set<Uuid>) {
    private val system = numbers.system

    /** Wishes that [number] were [value], as it is now. */
    fun wish(number: Int, value: Double = system[number], weight: Double = 1.0, tag: Int = RelationSystem.WISH): Unit =
        system.add(Same(number, system.add(value)), tag, weight)

    fun wish(point: PointAt, weight: Double = 1.0) {
        wish(point.x, weight = weight)
        wish(point.y, weight = weight)
    }

    fun wish(point: PointAt, at: Point) {
        wish(point.x, numbers.x(at.x))
        wish(point.y, numbers.y(at.y))
    }

    private fun wishToStay(body: Body) {
        body.leading.forEach { wish(it, STAY) }
        body.radius?.let { wish(it, weight = STAY) }
    }

    fun wishOthersToStay(edited: Set<Uuid>) {
        for (body in bodies.values) if (body.held.id !in edited && !body.held.isLocked) wishToStay(body)
    }

    fun wishCornersToStay(ids: Set<Uuid>) {
        for (id in ids) (bodies[id] as? PolygonBody)?.takeIf { !it.held.isLocked }?.let(::wishToStay)
    }

    fun wishSizesToStay(tag: Int) {
        for (id in turned) {
            val body = bodies[id]?.takeIf { !it.held.isLocked } ?: continue
            if (body is SegmentBody) {
                val (start, end) = body.points
                system.add(Distance(start, end, system.add(numbers.distance(start, end))), tag)
            } else if (body is ArcBody) {
                wish(body.radius, tag = tag)
            }
        }
    }

    /** Wishes that the [points] kept their places beside each other. */
    fun wishToGoTogether(points: List<PointAt>) {
        val first = points.first()
        for (point in points.drop(1)) {
            system.add(Apart(first.x, point.x, system.add(system[point.x] - system[first.x])), RelationSystem.WISH)
            system.add(Apart(first.y, point.y, system.add(system[point.y] - system[first.y])), RelationSystem.WISH)
        }
    }

    /** Wishes that [at], less [shift], were in [place]. */
    fun wish(at: PointAt, place: SnapPlace, shift: Point, from: Point) {
        fun line(through: RealPoint, direction: RealPoint) {
            val start = through + shift.toReal()
            val end = start + direction * (SNAP_LINE / direction.length)
            system.add(OnLine(at, LineAt(numbers.add(start.rounded()), numbers.add(end.rounded()))), RelationSystem.WISH)
        }

        fun line(segment: Segment) = line(segment.a.toReal(), (segment.b - segment.a).toReal())

        fun circle(center: Point, radius: Double) =
            system.add(Distance(at, numbers.add(center + shift), numbers.addLength(radius)), RelationSystem.WISH)
        when (place) {
            is SnapPlace.At -> wish(at, place.point + shift)
            is SnapPlace.AtX -> wish(at.x, numbers.x(place.x + shift.x))
            is SnapPlace.AtY -> wish(at.y, numbers.y(place.y + shift.y))
            is SnapPlace.Along -> line(place.through.toReal(), place.direction)
            is SnapPlace.On -> when (val curve = place.curve) {
                is Segment -> line(curve)
                is Line -> line(curve.through)
                is Ray -> line(curve.segment)
                is Circle -> circle(curve.center, curve.radius.toDouble())
                is Arc -> circle(curve.center, curve.radius)
                is Ellipse, is Box -> wish(at, curve.nearestOnLine(from) + shift)
            }
        }
    }

    fun wishUntoldToStay(body: Body, told: Set<Int>) {
        val own = body.points.flatMap { listOf(it.x, it.y) }
        for (number in own) if (number !in told) wish(number, weight = STAY)
        body.radius?.let { radius -> wish(radius, weight = if (own.any { it in told }) 1.0 else STAY) }
    }

    private companion object {
        /** How much smaller the wish is that what nobody touched stays where it is. */
        const val STAY = 1e-4
        const val SNAP_LINE = 1_000_000.0
    }
}
