package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.geometry.Angle

/** Reads a length. */
fun KicadReader.length(): Int {
    next()
    return currentLength()
}

fun KicadReader.onlyLength(): Int = length().also { close() }

fun KicadReader.angle(): Angle = Angle(double())

fun KicadReader.onlyAngle(): Angle = angle().also { close() }

fun KicadReader.onlyColor(): Color = Color.ofBytes(int(), int(), int(), double().coerceIn(0.0, 1.0)).also { close() }
