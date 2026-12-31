package dittotrace.schematic.view

import dittotrace.drawing.Figure
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType

/** Half the size of the cross at the end of a pin that is not to be connected. */
internal const val NOT_CONNECTED = 15 * MIL

/** Draws the line of [pin] and the mark at its root, [outer] in size outside of the symbol and [inner] within it. */
internal fun Sketch.drawPin(pin: LibraryPin, pen: Stroke, outer: Int, inner: Int) {
    val root = pin.root
    val out = -pin.direction.step
    val side = Point(out.y, -out.x)
    fun line(a: Point, b: Point) = line(Layer.PIN, a, b, pen)
    fun corner(a: Point, b: Point, c: Point) {
        line(a, b)
        line(b, c)
    }

    /** The side that marks of low levels are on: above, or to the left. */
    val high = if (out.y == 0) Point(0, -1) else Point(-1, 0)
    fun ring() = add(Layer.PIN, Figure.Circle(root + out * outer, outer), pen)
    fun clock() = corner(root + side * inner, root - out * inner, root - side * inner)
    fun low() = corner(root + out * (2 * outer), root + (out + high) * (2 * outer), root)

    if (pin.type == PinType.NO_CONNECT) {
        val size = NOT_CONNECTED
        line(root, pin.at)
        line(pin.at + Point(-size, -size), pin.at + Point(size, size))
        line(pin.at + Point(size, -size), pin.at + Point(-size, size))
        return
    }
    val hasRing = pin.shape == PinShape.INVERTED || pin.shape == PinShape.INVERTED_CLOCK
    line(if (hasRing) root + out * (2 * outer) else root, pin.at)
    when (pin.shape) {
        PinShape.LINE -> Unit
        PinShape.INVERTED -> ring()
        PinShape.CLOCK -> clock()
        PinShape.INVERTED_CLOCK -> {
            clock()
            ring()
        }
        PinShape.INPUT_LOW -> low()
        PinShape.CLOCK_LOW, PinShape.FALLING_EDGE_CLOCK -> {
            clock()
            low()
        }
        PinShape.OUTPUT_LOW -> line(root + high * (2 * outer), root + out * (2 * outer))
        PinShape.NON_LOGIC -> {
            line(root - (out + side) * outer, root + (out + side) * outer)
            line(root - (out - side) * outer, root + (out - side) * outer)
        }
    }
}

/** Draws the icon that says that a pin has other uses: two arrows whose tails join. */
internal fun Sketch.drawAlternatesIcon(center: Point, size: Int, isUpright: Boolean) {
    val pen = Stroke(maxOf(size / 10, 1))
    fun put(x: Double, y: Double): Point {
        val p = Point((x * size).rounded(), (y * size).rounded())
        return center + if (isUpright) Point(p.y, -p.x) else p
    }

    fun arrow(y: Double, tail: Double) {
        line(Layer.PIN_NAME, put(HALF, y), put(tail, y), pen)
        line(Layer.PIN_NAME, put(HALF, y), put(HALF - HEAD_LENGTH, y + HEAD_WIDTH), pen)
        line(Layer.PIN_NAME, put(HALF, y), put(HALF - HEAD_LENGTH, y - HEAD_WIDTH), pen)
    }
    arrow(-ROW, -HALF)
    arrow(ROW, 0.0)
    val middle = put(-ROW * DIAGONAL, ROW * DIAGONAL)
    add(Layer.PIN_NAME, Figure.Arc.through(put(-ROW, 0.0), middle, put(0.0, ROW)), pen)
}

private const val HALF = 0.5
private const val ROW = 0.25
private const val HEAD_LENGTH = 0.15
private const val HEAD_WIDTH = 0.125
private const val DIAGONAL = 0.7071
