package dittotrace.board.handles

import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.rotated

/**
 * A rectangle as [box] is, turned by [angle] about its middle. Its corners are numbered from the upper left one clockwise, before the
 * turn, and each side has the number of the corner that it starts at.
 */
internal data class TurnedBox(val box: Box, val angle: Angle = Angle.ZERO) {
    private val middle = box.center

    val corners: List<Point> get() = box.corners().toList().map(::onBoard)
    val center: Point get() = middle

    fun onBoard(p: Point): Point = if (angle.isZero) p else p.rotated(middle, angle)

    fun upright(p: Point): Point = if (angle.isZero) p else p.rotated(middle, -angle)

    fun withCorner(index: Int, to: Point, least: Point): TurnedBox = with(sidesAt(index), upright(to), least)

    fun withSide(index: Int, to: Point, least: Point): TurnedBox = with(setOf(index), upright(to), least)

    /** This with the sides of the handles [ids] moved by [way]. */
    fun shifted(ids: Set<HandleId>, way: Point, least: Point): TurnedBox {
        val sides = ids.flatMapTo(HashSet()) { if (it.isSide) listOf(it.index) else sidesAt(it.index) }
        val own = if (angle.isZero) way else way.rotated(Point.ZERO, -angle)
        return with(sides, Point(box.left, box.top) + own, Point(box.right, box.bottom) + own, least)
    }

    private fun with(sides: Set<Int>, to: Point, least: Point) = with(sides, to, to, least)

    /** This with the [sides] at the coordinates of [upper] and [lower], but not smaller than [least]. */
    private fun with(sides: Set<Int>, upper: Point, lower: Point, least: Point): TurnedBox {
        val width = maxOf(least.x, LEAST)
        val height = maxOf(least.y, LEAST)
        var left = if (LEFT in sides) upper.x else box.left
        var top = if (TOP in sides) upper.y else box.top
        var right = if (RIGHT in sides) lower.x else box.right
        var bottom = if (BOTTOM in sides) lower.y else box.bottom
        if (LEFT in sides) {
            left = minOf(left, right - width)
        } else if (RIGHT in sides) {
            right = maxOf(right, left + width)
        }
        if (TOP in sides) {
            top = minOf(top, bottom - height)
        } else if (BOTTOM in sides) {
            bottom = maxOf(bottom, top + height)
        }
        val new = Box(left, top, right, bottom)
        return if (angle.isZero) TurnedBox(new) else TurnedBox(new.moved(onBoard(new.center) - new.center), angle)
    }

    companion object {
        const val TOP: Int = 0
        const val RIGHT: Int = 1
        const val BOTTOM: Int = 2
        const val LEFT: Int = 3
        const val CORNERS: Int = 4

        /** The least length of a side, a thousandth of an inch. */
        const val LEAST: Int = 25_400

        fun sidesAt(corner: Int): Set<Int> = setOf(corner, (corner + CORNERS - 1) % CORNERS)
    }
}
