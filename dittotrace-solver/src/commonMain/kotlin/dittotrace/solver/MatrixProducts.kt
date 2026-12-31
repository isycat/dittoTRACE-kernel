package dittotrace.solver

internal operator fun Matrix.times(vector: DoubleArray) = DoubleArray(rows) { row ->
    var sum = 0.0
    val start = row * columns
    for (column in 0 until columns) sum += data[start + column] * vector[column]
    sum
}

internal operator fun Matrix.times(other: Matrix): Matrix {
    val product = Matrix(rows, other.columns)
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            val factor = this[row, column]
            if (factor != 0.0) product.addRow(row, other, column, factor)
        }
    }
    return product
}

/** The transposed of this times [vector]. */
internal fun Matrix.transposedTimes(vector: DoubleArray): DoubleArray {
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
internal fun Matrix.transposedTimes(other: Matrix): Matrix {
    val product = Matrix(columns, other.columns)
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            val factor = this[row, column]
            if (factor != 0.0) product.addRow(column, other, row, factor)
        }
    }
    return product
}

internal fun Matrix.transposed() = Matrix(columns, rows).also {
    for (row in 0 until rows) {
        for (column in 0 until columns) {
            it[column, row] =
                this[row, column]
        }
    }
}

/** Adds [factor] times the product of the column [a] and the row [b]. */
internal fun Matrix.addProduct(a: DoubleArray, b: DoubleArray, factor: Double) {
    for (row in 0 until rows) for (column in 0 until columns) this[row, column] += factor * a[row] * b[column]
}
