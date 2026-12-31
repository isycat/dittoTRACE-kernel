package dittotrace.solver

import kotlin.math.hypot
import kotlin.math.sqrt

/** A direction in which a point can go, of length 1. */
data class Way(val x: Double, val y: Double)

/**
 * The ways in which each of [points] can go while the relations hold: none, one where it only slides along a line, or both axes where
 * it goes anywhere.
 */
fun RelationSystem.motions(points: List<PointAt>): List<List<Way>> {
    val open = Open(this)
    return points.map { waysBy(open.left(it.x, it.x), open.left(it.x, it.y), open.left(it.y, it.y)) }
}

/** Which of [numbers] can still change while the relations hold. */
fun RelationSystem.changing(numbers: List<Int>): Set<Int> {
    val open = Open(this)
    return numbers.filterTo(HashSet()) { open.left(it, it) > FREE * FREE }
}

/** What the relations of [system] leave open. */
private class Open(system: RelationSystem) {
    private val slots = IntArray(system.size) { -1 }
    private val held: List<DoubleArray>

    init {
        var unknowns = 0
        for (number in slots.indices) if (system.isFree(number)) slots[number] = unknowns++
        val hard = system.relations.filter { it.tag != RelationSystem.WISH }
        held = if (unknowns == 0) emptyList() else directions(Part(hard, slots, unknowns, system.values).slopes())
    }

    /** How far the free directions move the numbers [a] and [b] together. */
    fun left(a: Int, b: Int): Double {
        val (one, other) = slots[a] to slots[b]
        if (one < 0 || other < 0) return 0.0
        return (if (one == other) 1.0 else 0.0) - held.sumOf { it[one] * it[other] }
    }
}

/** Directions of length 1 square to each other that span the rows of [slopes]: what the relations don't let the unknowns do. */
private fun directions(slopes: Matrix): List<DoubleArray> {
    val found = ArrayList<DoubleArray>()
    for (row in 0 until slopes.rows) {
        val way = DoubleArray(slopes.columns) { slopes[row, it] }
        val length = way.norm()
        if (length == 0.0) continue
        var left = way * (1 / length)
        // Twice, as the first time leaves what rounding made of it.
        repeat(2) { for (other in found) left -= other * left.dot(other) }
        val rest = left.norm()
        if (rest > INDEPENDENT) found += left * (1 / rest)
    }
    return found
}

/** The ways that are left by how far the free directions move a point, a matrix of [xx], [xy] and [yy]. */
private fun waysBy(xx: Double, xy: Double, yy: Double): List<Way> {
    val half = (xx + yy) / 2
    val spread = sqrt(((xx - yy) / 2).let { it * it } + xy * xy)
    val most = half + spread
    return when {
        most <= FREE * FREE -> emptyList()
        half - spread > most * ONE_WAY -> listOf(Way(1.0, 0.0), Way(0.0, 1.0))
        else -> (
            if (xx >=
                yy
            ) {
                Way(most - yy, xy)
            } else {
                Way(xy, most - xx)
            }
            ).let { (x, y) -> hypot(x, y).let { Way(x / it, y / it) } }.let(::listOf)
    }
}

/** What is left of a row that says nothing new. */
private const val INDEPENDENT = 1e-8

/** How far a point moves at least with the free directions if it moves at all. */
private const val FREE = 1e-6

/** Up to this part of the larger one, squared, the other way is none. */
private const val ONE_WAY = 1e-8
