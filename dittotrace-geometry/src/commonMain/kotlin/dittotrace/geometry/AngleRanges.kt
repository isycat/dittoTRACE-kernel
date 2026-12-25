package dittotrace.geometry

import dittotrace.maths.rounded

/** In [0°, 360°). */
fun Angle.normalized(): Angle {
    var value = folded(degrees, FULL_TURN)
    while (value < -0.0) value += FULL_TURN
    while (value >= FULL_TURN) value -= FULL_TURN
    return Angle(value)
}

/** In (-360°, 0°]. */
fun Angle.normalizedNegative(): Angle {
    var value = folded(degrees, FULL_TURN)
    while (value <= -FULL_TURN) value += FULL_TURN
    while (value > 0.0) value -= FULL_TURN
    return Angle(value)
}

/** In [-90°, 90°], as the direction of a line. */
fun Angle.normalized90(): Angle {
    var value = folded(degrees, HALF_TURN)
    while (value < -QUARTER_TURN) value += HALF_TURN
    while (value > QUARTER_TURN) value -= HALF_TURN
    return Angle(value)
}

/** In (-180°, 180°]. */
fun Angle.normalized180(): Angle {
    var value = folded(degrees, FULL_TURN)
    while (value <= -HALF_TURN) value += FULL_TURN
    while (value > HALF_TURN) value -= FULL_TURN
    return Angle(value)
}

/** In [-360°, 360°). */
fun Angle.normalized720(): Angle {
    var value = folded(degrees, FULL_TURN)
    while (value < -FULL_TURN) value += FULL_TURN
    while (value >= FULL_TURN) value -= FULL_TURN
    return Angle(value)
}

/** The nearest whole multiple of [step], or this angle where [step] is not above zero. */
fun Angle.snapped(step: Angle): Angle = if (step.degrees <= 0.0) this else Angle(step.degrees * (degrees / step.degrees).rounded())

/** The direction, level or upright, that text turned this way is read in. */
fun Angle.keptUpright(): Angle {
    val turned = normalized().degrees
    val level = turned <= EIGHTH_TURN || turned >= FULL_TURN - EIGHTH_TURN ||
        (turned > HALF_TURN - EIGHTH_TURN && turned <= HALF_TURN + EIGHTH_TURN)
    return if (level) Angle.ZERO else Angle.QUARTER
}

fun Angle.roundedTo(digits: Int): Angle {
    var scale = 1.0
    repeat(digits) { scale *= TENTHS }
    return Angle((degrees * scale).rounded() / scale)
}
