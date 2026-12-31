package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.reversed
import dittotrace.geometry.simplify
import dittotrace.geometry.slice

/** Follows the pointer to tell which way a new track is to leave its start: straight, or by a diagonal. */
class PointerTrail {
    private var trail = Polyline()
    private var direction: Direction? = null
    private var lastDirection: Direction? = null
    private var isSettled = false

    /** How far the pointer has to go before its way tells something, in part. */
    var tolerance: Int = 0

    /** Whether only the pieces before the track count, and not the pointer. */
    var ignoresPointer: Boolean = false

    /** Whether the direction was [flip]ped by hand. It stays then. */
    var isFlipped: Boolean = false
        private set

    fun clear() {
        isSettled = false
        isFlipped = false
        trail = Polyline()
    }

    /** Sets the direction to begin with, and that of the piece the track goes on from. */
    fun start(direction: Direction?, last: Direction?) {
        this.direction = direction
        lastDirection = last
    }

    fun add(p: Point) {
        if (trail.segmentCount > 2) {
            val step = Segment(trail.last(), p)
            val limit = tolerance.toLong() * tolerance
            val back = (0 until trail.segmentCount - 2).firstOrNull { trail.segment(it).squaredDistanceTo(step) <= limit }
            if (back != null) trail = trail.slice(0, back)
        }
        trail.add(p)
        trail.simplify()
    }

    /** From where the trail begins to where the pointer is. */
    val lead: Point get() = if (trail.size < 2) Point.ZERO else trail.last() - trail.first()

    fun flip() {
        direction = direction?.turned(1)
        isSettled = true
        isFlipped = true
    }

    /** The way that a track to [p] is to leave its start. */
    fun direction(p: Point): Direction? {
        val last = lastDirection
        when {
            isFlipped -> Unit
            trail.size >= 2 -> follow(p)
            last != null -> direction = if (ignoresPointer) last.turned(1) else last
        }
        return direction
    }

    /** Finds the direction from the area between the trail and each of the ways to [p]. */
    private fun follow(p: Point) {
        val start = trail.first()
        val distance = Segment(start, p).length.toDouble()
        val straight = loop(cornerTrace(start, p, false))
        val diagonal = loop(cornerTrace(start, p, true))
        val ratio = straight.area / (diagonal.area + 1.0)
        if (isSettled && distance < UNLOCK_DISTANCE * tolerance) {
            isSettled = false
            trail = Polyline().also { it.add(start) }
        }
        if (!ignoresPointer) {
            val straightWay = firstDirection(straight)
            val diagonalWay = firstDirection(diagonal)
            direction = if (leadsDiagonal(distance, ratio)) diagonalWay else straightWay
            lastDirection?.let { goOn(it, straightWay, diagonalWay) }
        }
        if (!isSettled && distance > LOCK_DISTANCE * tolerance) isSettled = true
    }

    /** Whether to go diagonally: what the [ratio] of the two areas says once the pointer is far enough away, or as before. */
    private fun leadsDiagonal(distance: Double, ratio: Double): Boolean {
        val isFar = !isSettled && distance > LEAST_DISTANCE * tolerance
        val tells = isFar && trail.copy().also { it.isClosed = true }.area > tolerance * distance
        return when {
            tells && ratio > AREA_RATIO + AREA_SLACK -> true
            tells && ratio < 1.0 / AREA_RATIO - AREA_SLACK -> false
            else -> direction?.isDiagonal == true
        }
    }

    private fun loop(way: Polyline): Polyline {
        way.add(trail.reversed())
        way.isClosed = true
        way.simplify()
        return way
    }

    private fun firstDirection(path: Polyline): Direction? = if (path.segmentCount > 0) Direction.of(path.segment(0)) else null

    /** Keeps the angle to the piece before, which went [last], wide. */
    private fun goOn(last: Direction, straightWay: Direction?, diagonalWay: Direction?) {
        if (straightWay == last || diagonalWay == last) {
            direction = last
            return
        }
        val now = direction ?: return
        val other = if (now.isDiagonal) straightWay else diagonalWay
        val angle = other?.cornerWith(last)
        when (now.cornerWith(last)) {
            Corner.BACK -> direction = other
            Corner.ACUTE -> if (angle == Corner.RIGHT) direction = other
            Corner.RIGHT -> if (angle == Corner.OBTUSE) direction = other
            else -> Unit
        }
    }

    private companion object {
        const val AREA_RATIO = 1.3
        const val AREA_SLACK = 0.25
        const val LEAST_DISTANCE = 6
        const val LOCK_DISTANCE = 30
        const val UNLOCK_DISTANCE = 10
    }
}
