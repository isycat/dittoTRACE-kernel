package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Points scattered over the unit square, no two nearer than [distance] and no larger gap than one more would fill. They also
 * keep that distance across the edges, so that the square can be laid out like tiles. The same [seed] gives the same
 * points. This is Bridson's method.
 */
fun scatteredPoints(distance: Double, seed: Int): List<RealPoint> {
    if (distance <= 0.0 || distance > HALF) return emptyList()
    return Scatter(distance, MersenneTwister(seed)).points()
}

private class Scatter(private val distance: Double, private val random: MersenneTwister) {
    // Whole cells must fill the square, or points on either side of the edge would not find each other.
    private val side = maxOf(3, ceil(sqrt(2.0) / distance).toInt())
    private val cells = IntArray(side * side) { -1 }
    private val points = mutableListOf<RealPoint>()
    private val active = IntList()

    fun points(): List<RealPoint> {
        val y = random.nextReal()
        add(RealPoint(random.nextReal(), y))
        while (active.isNotEmpty()) {
            val place = random.nextInt(active.size)
            val next = freeNear(points[active[place]])
            if (next != null) {
                add(next)
            } else {
                active[place] = active.last()
                active.removeLast()
            }
        }
        return points
    }

    private fun add(p: RealPoint) {
        cells[cellOf(p.y) * side + cellOf(p.x)] = points.size
        active.add(points.size)
        points.add(p)
    }

    private fun cellOf(position: Double) = floor(position / (1.0 / side)).toInt().mod(side)

    private fun freeNear(p: RealPoint): RealPoint? {
        repeat(TRIES) {
            val angle = random.nextReal() * 2.0 * PI
            val away = distance + random.nextReal() * distance
            val x = p.x + away * cos(angle)
            val y = p.y + away * sin(angle)
            val candidate = RealPoint(x - floor(x), y - floor(y))
            if (isFree(candidate)) return candidate
        }
        return null
    }

    private fun isFree(p: RealPoint): Boolean {
        val column = cellOf(p.x)
        val row = cellOf(p.y)
        for (dy in -REACH..REACH) {
            for (dx in -REACH..REACH) {
                val other = cells[(row + dy).mod(side) * side + (column + dx).mod(side)]
                if (other >= 0 && isNear(points[other], p)) return false
            }
        }
        return true
    }

    private fun isNear(a: RealPoint, b: RealPoint): Boolean {
        fun gap(from: Double, to: Double) = (to - from).let {
            when {
                it > HALF -> it - 1.0
                it < -HALF -> it + 1.0
                else -> it
            }
        }
        val dx = gap(b.x, a.x)
        val dy = gap(b.y, a.y)
        return dx * dx + dy * dy < distance * distance
    }

    private companion object {
        const val TRIES = 30

        /** How many cells away a point that is too near can be. */
        const val REACH = 2
    }
}

/** The random numbers of Matsumoto and Nishimura's MT19937, and the ranges Boost makes of them. */
class MersenneTwister(seed: Int) {
    private val state = IntArray(SIZE)
    private var next = SIZE

    init {
        state[0] = seed
        for (i in 1 until SIZE) {
            val before = state[i - 1]
            val mixed = before xor (before ushr 30)
            state[i] = SEED_FACTOR * mixed + i
        }
    }

    private fun nextBits(): Long {
        if (next == SIZE) refill()
        val bits = state[next++]
        val first = bits xor (bits ushr 11)
        val second = first xor ((first shl 7) and FIRST_MASK)
        val third = second xor ((second shl 15) and SECOND_MASK)
        val fourth = third xor (third ushr 18)
        return fourth.toLong() and MOST
    }

    private fun refill() {
        for (i in 0 until SIZE) {
            val y = (state[i] and Int.MIN_VALUE) or (state[(i + 1) % SIZE] and Int.MAX_VALUE)
            state[i] = state[(i + STEP) % SIZE] xor (y ushr 1) xor (if (y and 1 != 0) TWIST else 0)
        }
        next = 0
    }

    /** At least 0 and less than 1. */
    fun nextReal(): Double = nextBits() / (MOST + 1.0)

    /** At least 0 and less than [count]. */
    fun nextInt(count: Int): Int {
        if (count == 1) return 0
        val share = MOST / count + (if (MOST % count == count - 1L) 1 else 0)
        while (true) {
            val value = nextBits() / share
            if (value < count) return value.toInt()
        }
    }

    private companion object {
        const val SIZE = 624
        const val STEP = 397
        const val SEED_FACTOR = 1812433253
        const val TWIST = 0x9908b0df.toInt()
        const val FIRST_MASK = 0x9d2c5680.toInt()
        const val SECOND_MASK = 0xefc60000.toInt()
        const val MOST = 0xffffffffL
    }
}
