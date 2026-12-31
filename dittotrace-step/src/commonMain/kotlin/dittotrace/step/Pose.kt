package dittotrace.step

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Where a part goes: it is turned by [x], [y] and [z], which say where its axes go to, and then moved to [at]. */
data class Pose(val at: Place = Place(0.0, 0.0, 0.0), val x: Place = RIGHT, val y: Place = Place(0.0, 1.0, 0.0), val z: Place = UP) {
    /** A pose that is as this one after the part has been put as [other] says. */
    operator fun times(other: Pose): Pose =
        Pose(turned(other.at).let { Place(it.x + at.x, it.y + at.y, it.z + at.z) }, turned(other.x), turned(other.y), turned(other.z))

    private fun turned(way: Place) = Place(
        x.x * way.x + y.x * way.y + z.x * way.z,
        x.y * way.x + y.y * way.y + z.y * way.z,
        x.z * way.x + y.z * way.y + z.z * way.z,
    )

    companion object {
        fun moved(x: Double, y: Double, z: Double): Pose = Pose(Place(x, y, z))

        /** A turn about the x axis, in degrees against the clock for who looks along it from its tip. */
        fun aboutX(degrees: Double): Pose {
            val (c, s) = turn(degrees)
            return Pose(y = Place(0.0, c, s), z = Place(0.0, -s, c))
        }

        fun aboutY(degrees: Double): Pose {
            val (c, s) = turn(degrees)
            return Pose(x = Place(c, 0.0, -s), z = Place(s, 0.0, c))
        }

        fun aboutZ(degrees: Double): Pose {
            val (c, s) = turn(degrees)
            return Pose(x = Place(c, s, 0.0), y = Place(-s, c, 0.0))
        }

        /** The cosine and the sine, which are exact for quarter turns. */
        private fun turn(degrees: Double): Pair<Double, Double> = when (degrees.mod(CIRCLE)) {
            0.0 -> 1.0 to 0.0
            QUARTER -> 0.0 to 1.0
            CIRCLE / 2 -> -1.0 to 0.0
            CIRCLE - QUARTER -> 0.0 to -1.0
            else -> (degrees * PI * 2 / CIRCLE).let { cos(it) to sin(it) }
        }

        private const val CIRCLE = 360.0
        private const val QUARTER = 90.0
    }
}
