package dittotrace.solver

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MatrixTest {
    private val random = Random(7)

    private fun matrix(rows: Int, columns: Int) = Matrix(rows, columns).apply {
        for (row in 0 until rows) for (column in 0 until columns) this[row, column] = random.nextDouble(-1.0, 1.0)
    }

    @Test
    fun aMatrixIsTheProductOfItsParts() {
        for ((rows, columns) in listOf(9 to 5, 5 to 5, 4 to 7, 1 to 1)) {
            val source = matrix(rows, columns)
            val parts = QrParts(source)
            assertEquals(minOf(rows, columns), parts.rank())
            val q = parts.orthogonal()
            for (row in 0 until rows) {
                for (column in 0 until columns) {
                    val product = (0 until rows).sumOf { q[row, it] * if (it < columns) parts.triangle(it, column) else 0.0 }
                    assertTrue(abs(product - source[row, parts.order[column]]) < 1e-12)
                }
            }
        }
    }

    @Test
    fun equationsAreSolved() {
        val source = matrix(6, 6)
        val wanted = DoubleArray(6) { it - 2.5 }
        val found = solved(source, source * wanted)
        for (i in wanted.indices) assertTrue(abs(found[i] - wanted[i]) < 1e-12)
    }
}
