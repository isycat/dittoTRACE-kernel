package dittotrace.solver

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How far a solution came. [STILL]: it does not move any more though relations do not hold. */
enum class Outcome { SOLVED, STILL, FAILED }

private const val MOST_ROUNDS = 100
private const val CLOSE = 1e-10
private const val ALMOST_NOTHING = 1e-20

/** Finds the values of this part that make its errors 0, by steps between the steepest descent and the one that would do for lines. */
internal fun Part.solve(): Outcome {
    var x = position()
    var errors = errors()
    var slopes = slopes()
    var gradient = slopes.transposedTimes(errors * -1.0)
    var error = errors.dot(errors) / 2
    val tooMuch = 1e6 * error + 1e12
    val reach = Reach()
    var rounds = 0
    while (!(errors.largest() <= CLOSE)) {
        val isStuck = gradient.largest() == 0.0 || reach.length == 0.0 || rounds++ == MOST_ROUNDS
        if (isStuck || error > tooMuch || error.isNaN()) break
        val step = reach.step(slopes, errors, gradient)
        if (step.largest() == 0.0) break
        moveTo(x + step)
        val nextErrors = errors()
        val expected = error - (errors + slopes * step).let { it.dot(it) } / 2
        val gained = error - nextErrors.dot(nextErrors) / 2
        val isBetter = gained > 0 && expected > 0
        if (isBetter) {
            x += step
            errors = nextErrors
            error = errors.dot(errors) / 2
            slopes = slopes()
            gradient = slopes.transposedTimes(errors * -1.0)
        }
        reach.adapt(if (isBetter) expected / gained else -1.0, step.norm())
    }
    moveTo(x)
    return if (errors.largest() <= CLOSE) Outcome.SOLVED else Outcome.FAILED
}

/** How far a step goes at most. */
private class Reach {
    var length = 0.1
    private var shrinking = 2.0
    private var patience = 0

    fun step(slopes: Matrix, errors: DoubleArray, gradient: DoubleArray): DoubleArray {
        val factor = gradient.dot(gradient) / (slopes * gradient).let { it.dot(it) }
        val steepest = gradient * factor
        val straight = solved(slopes, errors * -1.0)
        if (straight.norm() < length) return straight
        val down = steepest.norm()
        if (down >= length) return steepest * (length / down)
        val rest = straight - steepest
        val squared = rest.dot(rest)
        val both = abs(steepest.dot(rest))
        val left = (length + down) * (length - down)
        val root = sqrt(both * both + left * squared)
        return steepest + rest * if (both > 0) left / (both + root) else (root - both) / squared
    }

    /** [ratio]: how much of an improvement was expected for that which came. */
    fun adapt(ratio: Double, step: Double) = when {
        abs(ratio - 1) < 0.2 && step > length / 3 && patience <= 0 -> {
            length *= 3
            shrinking = 2.0
            patience = 0
        }
        ratio < 0.25 -> {
            length /= shrinking
            shrinking *= 2
            patience = 2
        }
        else -> patience--
    }
}

/** Finds the values that make the errors of [hard] 0 and among those the ones where [soft] is off by the least. */
internal fun solve(hard: Part, soft: Part): Outcome {
    val descent = BoundDescent(hard, soft)
    descent.run()
    return descent.outcome()
}

/** Sequential quadratic programming with a line search on the sum of the soft error and the weighted hard ones. */
private class BoundDescent(private val hard: Part, private val soft: Part) {
    private val size = hard.unknowns
    private val start = hard.position()
    private var x = start
    private var gradient = soft.gradient()
    private var slopes = hard.slopes()
    private var errors = hard.errors()
    private var curvature = startingCurvature()
    private var forces = DoubleArray(errors.size)
    private var price = 0.0
    private var moved = Double.POSITIVE_INFINITY

    private fun startingCurvature(): Matrix {
        val slopes = soft.slopes()
        val curvature = slopes.transposedTimes(slopes)
        val scale = (0 until size).maxOfOrNull { curvature[it, it] } ?: 0.0
        for (i in 0 until size) if (scale > 0) curvature[i, i] += FLOOR * scale else curvature[i, i] = 1.0
        return curvature
    }

    private fun isFinite() = gradient.isFinite() && slopes.isFinite()

    fun run() {
        val tooMuch = 1e6 * hard.error() + 1e12
        for (round in 1 until MOST_ROUNDS) {
            if (!isFinite()) return
            val (step, inverse) = boundStep() ?: return
            val last = x
            search(step, inverse)
            val way = x - last
            val before = gradient - slopes.transposedTimes(forces)
            gradient = soft.gradient()
            slopes = hard.slopes()
            errors = hard.errors()
            if (round > 1) learn(way, gradient - slopes.transposedTimes(forces) - before)
            moved = way.norm()
            val error = hard.error()
            if ((moved <= CLOSE && error <= ALMOST_NOTHING) || error > tooMuch || error.isNaN()) return
        }
    }

    /** The step to the least of the soft error, taken for a parabola, where the hard ones, taken for lines, are 0. */
    private fun boundStep(): Pair<DoubleArray, Matrix>? {
        val count = slopes.rows
        val parts = QrParts(slopes.transposed())
        if (count > size || parts.rank() != count) return null
        val q = parts.orthogonal()
        val inverse = Matrix(size, count)
        val ordered = Matrix(size, count)
        for (row in 0 until size) {
            for (column in count - 1 downTo 0) {
                var value = q[row, column]
                for (later in column + 1 until count) value -= ordered[row, later] * parts.triangle(column, later)
                ordered[row, column] = value / parts.triangle(column, column)
            }
        }
        for (row in 0 until size) for (column in 0 until count) inverse[row, parts.order[column]] = ordered[row, column]
        val back = inverse * errors
        if (count == size) return back * -1.0 to inverse
        val free = Matrix(size, size - count)
        for (row in 0 until size) for (column in 0 until size - count) free[row, column] = q[row, count + column]
        val bent = free.transposedTimes(curvature * free)
        val rest = solved(bent, free.transposedTimes(curvature * back - gradient))
        return free * rest - back to inverse
    }

    private fun search(step: DoubleArray, inverse: Matrix) {
        val from = x
        val lastForces = forces
        val newForces = inverse.transposedTimes(curvature * step + gradient)
        var part = min(1.0, hard.longestStep(step))
        val sum = errors.sumOf { abs(it) }
        if (sum > 0) price = max(price, (gradient.dot(step) + max(0.0, step.dot(curvature * step) / 2)) / (sum / 2))
        val before = soft.error() + price * sum
        val slope = gradient.dot(step) - price * sum
        fun tried(position: DoubleArray): Double {
            x = position
            hard.moveTo(position)
            soft.moveTo(position)
            errors = hard.errors()
            return soft.error() + price * errors.sumOf { abs(it) }
        }
        var now = tried(from + step * part)
        while (now > before + ENOUGH * part * slope) {
            // The way back to where the hard ones hold may be all that is missing.
            now = tried(x - inverse * errors)
            if (now < before + ENOUGH * part * slope) break
            part = if (part / 2 < SHORTEST) 0.0 else part / 2
            now = tried(from + step * part)
            if (part == 0.0) break
        }
        forces = lastForces + (newForces - lastForces) * part
    }

    /** Takes in how the gradient changed by [change] along [way]. */
    private fun learn(way: DoubleArray, change: DoubleArray) {
        val along = change.dot(way)
        if (along == 0.0) return
        val old = curvature * way
        curvature.addProduct(change, change, 1 / along)
        curvature.addProduct(old, old, -1 / way.dot(old))
    }

    fun outcome(): Outcome {
        if (!isFinite()) {
            hard.moveTo(start)
            soft.moveTo(start)
            return Outcome.FAILED
        }
        return when {
            hard.error() <= ALMOST_NOTHING -> Outcome.SOLVED
            moved <= CLOSE -> Outcome.STILL
            else -> Outcome.FAILED
        }
    }

    private companion object {
        const val FLOOR = 1e-10
        const val ENOUGH = 0.25
        const val SHORTEST = 1e-8
    }
}
