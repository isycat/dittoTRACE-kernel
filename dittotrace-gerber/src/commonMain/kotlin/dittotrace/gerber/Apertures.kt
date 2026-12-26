package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import kotlin.math.abs

/** A tool that draws: a shape about its middle, and what it is used for. */
internal data class Aperture(val shape: Shape, val function: ApertureFunction?) {
    sealed interface Shape

    /** A round pen, or a round pad where [isPad]. The two are never the same aperture. */
    data class Round(val diameter: Int, val isPad: Boolean) : Shape

    data class Rectangle(val size: Point) : Shape

    data class Oval(val size: Point) : Shape

    data class RegularPolygon(val diameter: Int, val corners: Int, val angle: Angle) : Shape

    data class RoundedRectangle(val size: Point, val radius: Int, val angle: Angle) : Shape

    data class TurnedRectangle(val size: Point, val angle: Angle) : Shape

    /** [size] is the length and the width, in that order. */
    data class TurnedOval(val size: Point, val angle: Angle) : Shape

    /** Three to eight corners, or any number with a macro of its own where [isFree]. */
    data class Polygon(val corners: List<Point>, val angle: Angle, val isFree: Boolean) : Shape
}

/** The apertures of a file, in the order they were first used. */
internal class Apertures(private val format: GerberFormat) {
    private val all = mutableListOf<Aperture>()
    private val numbers = HashMap<Aperture, Int>()

    /** The numbers of polygons that may be the same but for rounding, by what is quickly compared. */
    private val polygons = HashMap<List<Any?>, MutableList<Int>>()
    private val macros = mutableListOf<List<Point>>()
    private val macrosBySize = HashMap<Int, MutableList<Int>>()

    /** The number of [aperture] in the file. */
    fun number(aperture: Aperture): Int = numbers.getOrPut(aperture) {
        val shape = aperture.shape
        if (shape is Aperture.Polygon) polygonNumber(aperture, shape) else added(aperture)
    }

    private fun added(aperture: Aperture): Int {
        all += aperture
        return all.lastIndex + FIRST_NUMBER
    }

    private fun polygonNumber(aperture: Aperture, shape: Aperture.Polygon): Int {
        if (shape.isFree) macro(shape.corners)
        val alike = polygons.getOrPut(listOf(shape.isFree, shape.corners.size, shape.angle, aperture.function)) { mutableListOf() }
        val known = alike.find { isAlmost((all[it - FIRST_NUMBER].shape as Aperture.Polygon).corners, shape.corners) }
        return known ?: added(aperture).also { alike += it }
    }

    private fun macro(corners: List<Point>): Int {
        val alike = macrosBySize.getOrPut(corners.size) { mutableListOf() }
        return alike.find { isAlmost(macros[it], corners) } ?: macros.size.also {
            macros += corners
            alike += it
        }
    }

    private fun isAlmost(a: List<Point>, b: List<Point>) = a.indices.all { i ->
        abs(a[i].x - b[i].x) <= ROUNDING && abs(a[i].y - b[i].y) <= ROUNDING
    }

    /** The definitions of all apertures and of the macros they need. */
    fun definitions(): String = buildString {
        val used = usedMacros()
        if (used.isNotEmpty()) {
            append("G04 Aperture macros list*\n")
            used.forEach(::append)
            append("G04 Aperture macros list end*\n")
        }
        all.forEachIndexed { i, aperture ->
            aperture.function?.let {
                if (it.isSlot) append("G04 aperture for slot hole*\n")
                append(format.line(it.attribute))
            }
            append("%ADD").append(i + FIRST_NUMBER).append(definition(aperture.shape)).append("*%\n")
            if (aperture.function != null) append(format.line("TD"))
        }
    }

    private fun usedMacros(): List<String> = buildList {
        val shapes = all.map { it.shape }
        if (shapes.any { it is Aperture.RoundedRectangle }) add(ApertureMacros.roundedRectangle)
        if (shapes.any { it is Aperture.TurnedOval }) add(ApertureMacros.turnedOval)
        if (shapes.any { it is Aperture.TurnedRectangle }) add(ApertureMacros.turnedRectangle)
        val sizes = shapes.filterIsInstance<Aperture.Polygon>().filterNot { it.isFree }.map { it.corners.size }.toSet()
        if (TRAPEZOID in sizes) add(ApertureMacros.polygon(TRAPEZOID))
        if (sizes.any { it != TRAPEZOID }) CHAMFERED_SIZES.forEach { add(ApertureMacros.polygon(it)) }
        macros.forEachIndexed { i, corners -> add(ApertureMacros.freePolygon(i, corners)) }
    }

    private fun definition(shape: Aperture.Shape): String = when (shape) {
        is Aperture.Round -> "C,${millimetres(shape.diameter)}"
        is Aperture.Rectangle -> "R,${millimetres(shape.size.x)}X${millimetres(shape.size.y)}"
        is Aperture.Oval -> "O,${millimetres(shape.size.x)}X${millimetres(shape.size.y)}"
        is Aperture.RegularPolygon -> "P,${millimetres(shape.diameter)}X${shape.corners}X${places(shape.angle.degrees)}"
        is Aperture.RoundedRectangle -> roundedRectangle(shape)
        is Aperture.TurnedRectangle ->
            "${ApertureMacros.TURNED_RECTANGLE},${millimetres(shape.size.x)}X${millimetres(shape.size.y)}X${places(shape.angle.degrees)}"
        is Aperture.TurnedOval -> turnedOval(shape)
        is Aperture.Polygon -> polygon(shape)
    }

    private fun roundedRectangle(shape: Aperture.RoundedRectangle): String {
        // No side may be of no length: some readers refuse that.
        val x = maxOf(LEAST_SIDE, shape.size.x / 2 - shape.radius)
        val y = maxOf(LEAST_SIDE, shape.size.y / 2 - shape.radius)
        val corners = listOf(Point(-x, -y), Point(x, -y), Point(x, y), Point(-x, y)).map { it.rotated(-shape.angle) }
        val places = corners.joinToString("") { "${millimetres(it.x)}X${millimetres(it.y)}X" }
        return "${ApertureMacros.ROUNDED_RECTANGLE},${millimetres(shape.radius)}X${places}0"
    }

    private fun turnedOval(shape: Aperture.TurnedOval): String {
        val reach = Point((shape.size.x - shape.size.y) / 2, 0)
        val start = reach.rotated(shape.angle)
        val end = (-reach).rotated(shape.angle)
        val ends = listOf(start.x, -start.y, end.x, -end.y).joinToString("") { "${millimetres(it)}X" }
        return "${ApertureMacros.TURNED_OVAL},${millimetres(shape.size.y)}X${ends}0"
    }

    private fun polygon(shape: Aperture.Polygon): String {
        val angle = places(shape.angle.degrees)
        if (shape.isFree) return "FreePoly${macro(shape.corners)},$angle"
        val places = shape.corners.joinToString("") { "${millimetres(it.x)}X${millimetres(-it.y)}X" }
        return ApertureMacros.ofCorners(shape.corners.size) + "," + places + angle
    }

    private companion object {
        /** Lower numbers are commands. */
        const val FIRST_NUMBER = 10
        const val LEAST_SIDE = 10
        const val TRAPEZOID = 4
        val CHAMFERED_SIZES = listOf(3, 5, 6, 7, 8)

        /** How far corners of the same shape can be apart after they were turned back. */
        const val ROUNDING = 2
    }
}
