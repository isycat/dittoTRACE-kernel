package dittotrace.step

import dittotrace.geometry.RealPoint
import kotlin.math.hypot

/**
 * A line around an area seen from above, in millimetres with y going up. It goes from corner to corner and back to the first: around
 * an area against the clock, and around a hole in one with it, so that what is solid is always on the left.
 */
class Contour(val corners: List<Corner>) {
    /** A corner and the way from there to the next one: straight, or on a circle [about] a point, against the clock where [turnsLeft]. */
    class Corner(val at: RealPoint, val about: RealPoint? = null, val turnsLeft: Boolean = true)
}

/** A circle at the height [z] that the wall of a round hole goes through. */
data class Ring(val z: Double, val radius: Double)

/**
 * A round hole about [center] with its [rings] from the top down. Between two rings its wall is a cylinder, a cone, or where they have
 * the same height a flat step. It ends where its last ring is, even if that is within the body, or starts there with its first.
 */
class Bore(val center: RealPoint, val rings: List<Ring>) {
    /** A plain hole from [top] to [bottom]. */
    constructor(
        center: RealPoint,
        radius: Double,
        top: Double,
        bottom: Double,
    ) : this(center, listOf(Ring(top, radius), Ring(bottom, radius)))

    val widest: Double get() = rings.maxOf { it.radius }
}

/** What is around a body: a line. */
sealed interface Rim {
    class Line(val contour: Contour) : Rim

    class Circle(val center: RealPoint, val radius: Double) : Rim
}

/**
 * A body with flat faces at [top] and [bottom] and the area within [rim] but for its [holes] and [bores]. These may not touch each other
 * or the rim. Where [top] is [bottom] it is only a face, seen from above where [isFront].
 */
class Slab(
    val rim: Rim,
    val bottom: Double,
    val top: Double,
    val holes: List<Contour> = emptyList(),
    val bores: List<Bore> = emptyList(),
    val isFront: Boolean = true,
) {
    val isSheet: Boolean get() = top - bottom < THINNEST

    private companion object {
        const val THINNEST = 1e-6
    }
}

internal operator fun RealPoint.minus(other: RealPoint): RealPoint = RealPoint(x - other.x, y - other.y)

internal val RealPoint.length: Double get() = hypot(x, y)
