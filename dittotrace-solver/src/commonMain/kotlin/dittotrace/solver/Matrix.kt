package dittotrace.solver

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** The least relative step between two numbers. */
internal const val EPSILON = 2.220446049250313e-16

/** A matrix with all its numbers, row after row. */
internal class Matrix(val rows: Int, val columns: Int) {
    val data = DoubleArray(rows * columns)

    operator fun get(row: Int, column: Int): Double = data[row * columns + column]

    operator fun set(row: Int, column: Int, value: Double) {
        data[row * columns + column] = value
    }

    fun copy() = Matrix(rows, columns).also { data.copyInto(it.data) }

    operator fun times(vector: DoubleArray) = DoubleArray(rows) { row ->
        var sum = 0.0
        val start = row * columns
        for (column in 0 until columns) sum += data[start + column] * vector[column]
        sum
    }

    /** The transposed of this times [vector]. */
    fun transposedTimes(vector: DoubleArray): DoubleArray {
        val product = DoubleArray(columns)
        for (row in 0 until rows) {
            val factor = vector[row]
            if (factor == 0.0) continue
            val start = row * columns
            for (column in 0 until columns) product[column] += data[start + column] * factor
        }
        return product
    }

    /** The transposed of this times [other]. */
    fun transposedTimes(other: Matrix): Matrix {
        val product = Matrix(columns, other.columns)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val factor = this[row, column]
                if (factor != 0.0) product.addRow(column, other, row, factor)
            }
        }
        return product
    }

    operator fun times(other: Matrix): Matrix {
        val product = Matrix(rows, other.columns)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val factor = this[row, column]
                if (factor != 0.0) product.addRow(row, other, column, factor)
            }
        }
        return product
    }

    /** Adds [factor] times row [from] of [other] to [row]. */
    fun addRow(row: Int, other: Matrix, from: Int, factor: Double, start: Int = 0) {
        val to = row * columns
        val source = from * columns
        for (column in start until columns) data[to + column] += factor * other.data[source + column]
    }

    fun transposed() = Matrix(columns, rows).also {
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                it[column, row] =
                    this[row, column]
            }
        }
    }

    /** Adds [factor] times the product of the column [a] and the row [b]. */
    fun addProduct(a: DoubleArray, b: DoubleArray, factor: Double) {
        for (row in 0 until rows) for (column in 0 until columns) this[row, column] += factor * a[row] * b[column]
    }

    fun isFinite(): Boolean = data.all { it.isFinite() }

    /** Swaps two rows from the column [start] on. */
    fun swapRows(a: Int, b: Int, start: Int = 0) {
        if (a == b) return
        for (column in start until columns) this[a, column] = this[b, column].also { this[b, column] = this[a, column] }
    }

    fun swapColumns(a: Int, b: Int) {
        if (a == b) return
        for (row in 0 until rows) this[row, a] = this[row, b].also { this[row, b] = this[row, a] }
    }

    /** Where the largest number is of the rows and columns from [from] on, as an index of [data]. */
    fun largest(from: Int): Int {
        var best = -1
        var size = -1.0
        for (column in from until columns) {
            for (row in from until rows) {
                val value = abs(this[row, column])
                if (value > size) {
                    size = value
                    best = row * columns + column
                }
            }
        }
        return best
    }
}

internal fun DoubleArray.dot(other: DoubleArray): Double {
    var sum = 0.0
    for (i in indices) sum += this[i] * other[i]
    return sum
}

internal fun DoubleArray.norm(): Double = sqrt(dot(this))

internal fun DoubleArray.largest(): Double = maxOfOrNull { abs(it) } ?: 0.0

internal fun DoubleArray.isFinite(): Boolean = all { it.isFinite() }

internal operator fun DoubleArray.plus(other: DoubleArray) = DoubleArray(size) { this[it] + other[it] }

internal operator fun DoubleArray.minus(other: DoubleArray) = DoubleArray(size) { this[it] - other[it] }

internal operator fun DoubleArray.times(factor: Double) = DoubleArray(size) { this[it] * factor }

/**
 * The solution of [matrix] x = [right] by elimination with the largest pivots. Unknowns that nothing determines are 0, and where no
 * solution is, that of the equations with the largest pivots is found.
 */
internal fun solved(matrix: Matrix, right: DoubleArray): DoubleArray {
    val lu = matrix.copy()
    val values = right.copyOf()
    val columns = IntArray(lu.columns) { it }
    val size = min(lu.rows, lu.columns)
    val pivots = DoubleArray(size)
    var used = 0
    while (used < size) {
        val at = lu.largest(used)
        if (lu.data[at] == 0.0 || lu.data[at].isNaN()) break
        lu.swapRows(used, at / lu.columns)
        values[used] = values[at / lu.columns].also { values[at / lu.columns] = values[used] }
        lu.swapColumns(used, at % lu.columns)
        columns[used] = columns[at % lu.columns].also { columns[at % lu.columns] = columns[used] }
        val pivot = lu[used, used]
        pivots[used] = abs(pivot)
        for (row in used + 1 until lu.rows) {
            val factor = lu[row, used] / pivot
            if (factor == 0.0) continue
            lu.addRow(row, lu, used, -factor, start = used + 1)
            values[row] -= factor * values[used]
        }
        used++
    }
    val least = EPSILON * size * (pivots.maxOrNull() ?: 0.0)
    val rank = (0 until used).count { pivots[it] > least }
    val solution = DoubleArray(lu.columns)
    for (row in rank - 1 downTo 0) {
        var value = values[row]
        for (column in row + 1 until rank) value -= lu[row, column] * solution[columns[column]]
        solution[columns[row]] = value / lu[row, row]
    }
    return solution
}

/** [source] taken apart into an orthogonal matrix, an upper triangle and the order of its columns, by the largest pivots. */
internal class QrParts(source: Matrix) {
    private val parts = source.copy()
    private val size = min(source.rows, source.columns)
    private val factors = DoubleArray(size)
    private val swappedRows = IntArray(size) { it }

    /** The column of the source that each column of the triangle is. */
    val order = IntArray(source.columns) { it }
    private var found = size

    init {
        var largest = 0.0
        for (k in 0 until size) {
            val at = parts.largest(k)
            val pivot = abs(parts.data[at])
            if (k == 0) largest = pivot
            if (!(pivot > largest * EPSILON * size)) {
                found = k
                break
            }
            swappedRows[k] = at / parts.columns
            // The reflections before, kept in the columns to the left, stay as they were.
            parts.swapRows(k, swappedRows[k], start = k)
            val column = at % parts.columns
            parts.swapColumns(k, column)
            order[k] = order[column].also { order[column] = order[k] }
            reflect(k)
        }
    }

    private fun reflect(k: Int) {
        var tail = 0.0
        for (row in k + 1 until parts.rows) tail += parts[row, k] * parts[row, k]
        val head = parts[k, k]
        if (tail == 0.0) return
        val length = if (head >= 0) -sqrt(head * head + tail) else sqrt(head * head + tail)
        for (row in k + 1 until parts.rows) parts[row, k] /= head - length
        factors[k] = (length - head) / length
        parts[k, k] = length
        for (column in k + 1 until parts.columns) parts.applyReflection(k, column)
    }

    private fun Matrix.applyReflection(k: Int, column: Int) {
        if (factors[k] == 0.0) return
        var sum = this[k, column]
        for (row in k + 1 until rows) sum += parts[row, k] * this[row, column]
        sum *= factors[k]
        this[k, column] -= sum
        for (row in k + 1 until rows) this[row, column] -= sum * parts[row, k]
    }

    /** How many columns do not depend on others. A pivot counts that is more than [precision] of the largest. */
    fun rank(precision: Double = EPSILON * size): Int {
        val largest = (0 until found).maxOfOrNull { abs(parts[it, it]) } ?: return 0
        return (0 until found).count { abs(parts[it, it]) > largest * precision }
    }

    fun triangle(row: Int, column: Int): Double = if (row <= column) parts[row, column] else 0.0

    fun orthogonal(): Matrix {
        val q = Matrix(parts.rows, parts.rows)
        for (i in 0 until parts.rows) q[i, i] = 1.0
        for (k in found - 1 downTo 0) {
            for (column in 0 until parts.rows) q.applyReflection(k, column)
            q.swapRows(k, swappedRows[k])
        }
        return q
    }
}

/** For each column past the [rank] the columns of the source that it depends on, with itself. */
internal fun QrParts.dependentColumns(rank: Int): List<List<Int>> = (rank until order.size).map { column ->
    // What of each independent column makes up this one.
    val shares = DoubleArray(rank)
    for (row in rank - 1 downTo 0) {
        var value = triangle(row, column)
        for (later in row + 1 until rank) value -= triangle(row, later) * shares[later]
        shares[row] = value / triangle(row, row)
    }
    (0 until rank).filter { abs(shares[it] * triangle(it, it)) > EXACT }.map { order[it] } + order[column]
}

private const val EXACT = 1e-10
